# EC-02 — Etapa 3: vários gateways

## O que foi feito

Até a Etapa 2, um gateway guardava o estado de cada cliente num mapa em memória. Esta etapa põe **três gateways atrás de um nginx em round-robin** e mostra, em três passos, por que contadores locais mentem e como o estado compartilhado precisa ser atualizado:

| `STORE` | Onde fica o estado | Classe | O que acontece com 3 gateways |
|---|---|---|---|
| `memory` | no mapa de cada gateway (Etapa 2) | `FixedWindowRateLimiter`, `SlidingWindowLogRateLimiter`, `TokenBucketRateLimiter` | cada um conta só o que viu: o cliente consegue **3 × o limite** |
| `redis-naive` | no Redis, com `HMGET` → calcula no gateway → `HSET` | `RedisNaiveTokenBucketRateLimiter` (só token bucket) | compartilhado, mas com **race condition**: sob rajada, passam até 5 × o limite |
| `redis-lua` (padrão) | no Redis, num script Lua atômico | `RedisLuaRateLimiter` + `src/main/resources/redis/*.lua` | **exatamente o limite**, qualquer que seja o gateway |

O mesmo build roda os três modos, escolhidos por variável de ambiente, para o antes/depois sair da mesma imagem.

Também entraram:
- **`X-Forwarded-For` só de proxy confiável.** Atrás do nginx, a conexão TCP de todo cliente vem do IP do nginx. O `ClientIdentifier` aceita o header só quando a conexão vem de um IP em `gateway.trusted-proxies`, e lê o header da direita para a esquerda até o primeiro IP que não é proxy confiável.
- **`X-Gateway-Node`** em toda resposta limitada: mostra qual gateway atendeu, e com ele o round-robin.
- **Métricas novas:**
  - `ratelimit_decision_duration_seconds`: o custo de decidir, com p50 e p99;
  - `ratelimit_redis_roundtrips_total`: idas ao Redis, 1 por decisão com Lua e 3 no modo ingênuo;
  - o rótulo `store` em todas as métricas do limiter.
- **Ajuste no token bucket:** o instante do último refill nunca volta no tempo. Foi um bug achado no Experimento 5 (ver Decisões).

| Requisito | Onde | Teste |
|-----------|------|-------|
| 3 gateways atrás de um load balancer round-robin | `docker-compose.yml`, `lb/nginx.conf` | `ThreeGatewaysTest` (3 contextos Spring, rajada alternada entre eles) |
| Estado em memória com 3 gateways: ~3 × o limite | `STORE=memory` | `ThreeGatewaysTest.inMemoryStateLetsThreeTimesTheLimitThrough` (300) |
| Redis com GET → calcula → SET: race condition | `RedisNaiveTokenBucketRateLimiter` | `RedisNaiveTokenBucketTest.readThenWriteLetsTwoRequestsSpendTheSameToken`: uma barreira entre a leitura e a escrita força a intercalação; capacidade 1, passam 2 |
| Corrigir com script Lua atômico | `RedisLuaRateLimiter`, `redis/*.lua` | `RedisNaiveTokenBucketTest.luaScriptLetsOnlyOneThrough`; `Redis{FixedWindow,SlidingWindowLog,TokenBucket}Test` rodam o mesmo contrato dos algoritmos em memória contra o Redis |
| **Critério de aceite:** 500 concorrentes, capacidade 100, 3 gateways → exatamente 100 | | `ThreeGatewaysTest.luaTokenBucketLetsExactlyTheCapacityThroughAcrossThreeGateways` e `...luaSlidingLog...` (100) |
| `X-Forwarded-For` só do proxy confiável | `ClientIdentifier.clientIp` | `ClientIdentifierTest` (11 testes: sem proxy, atrás do nginx, entradas forjadas à esquerda, cadeia de proxies, lixo no header, CIDR, IPv6) |
| RF-01 a RF-05 continuam valendo | | os 9 testes de API, agora contra memória **e** Redis com Lua, nos três algoritmos (`*ApiTest`, `RedisLua*ApiTest`) |

## Como rodar

```bash
cd implementations/EC-02-rate-limiter/etapa-3
docker compose up -d --build                         # 3 gateways, token bucket no Redis com Lua, 100/min
STORE=memory docker compose up -d                    # antes: estado em memória em cada gateway
STORE=redis-naive docker compose up -d               # Redis sem atomicidade
ALGORITHM=sliding-log docker compose up -d           # qualquer algoritmo, com STORE=memory ou redis-lua

# o round-robin e o limite compartilhado, a olho
for i in 1 2 3 4 5 6; do curl -s -o /dev/null -D - localhost:10280/api/links/abc -H 'X-User-Id: alice' \
  | grep -iE 'x-gateway-node|remaining' | tr -d '\r' | paste -sd' ' -; done

redis-cli -p 10279 --scan --pattern 'rl:*'           # o estado dos clientes
docker compose down
```

Testes: `cd backend && ./mvnw test`. Precisam de Docker, porque o Testcontainers sobe um Redis. São 124:
- 119 no gateway: os 57 da Etapa 2 reorganizados, mais o contrato dos três algoritmos contra o Redis, os 9 testes de API × 3 algoritmos no Redis, o modo ingênuo, os 3 gateways e o `X-Forwarded-For`;
- 5 no upstream.

| Variável do `up` | Padrão | Uso |
|------------------|--------|-----|
| `STORE` | `redis-lua` | `memory`, `redis-naive` (só com `token-bucket`) ou `redis-lua` |
| `ALGORITHM` | `token-bucket` | `fixed-window`, `sliding-log` ou `token-bucket` |
| `RATE_LIMIT`, `RATE_WINDOW`, `TB_CAPACITY`, `TB_REFILL_PER_SECOND` | como na Etapa 2 | |
| `TRUSTED_PROXIES` | `10.202.3.10` (o nginx) | vazio (`TRUSTED_PROXIES=`) mostra o problema do IP atrás do proxy |

## Decisões

**Um script Lua por algoritmo, executado com EVALSHA.** O Redis executa um comando por vez, e um script inteiro conta como um comando: entre o `HMGET` e o `HSET` do script não cabe nenhum comando de outro gateway. É a versão distribuída do `ConcurrentHashMap.compute()` da Etapa 2, que só travava as threads de uma JVM. De quebra, a decisão custa uma ida e volta ao Redis em vez de três. O `DefaultRedisScript` do Spring Data manda só o SHA1 do script (`EVALSHA`) e cai para `EVAL` com o texto inteiro na primeira vez que o Redis não o conhece.

**Os três algoritmos no Redis, e o modo ingênuo só no token bucket.** O contrato de cada algoritmo (`*AlgorithmTest`) roda contra a memória e contra o Redis. O modo ingênuo existe para mostrar a race; um exemplo basta, e o token bucket é o que o EC descreve como GET → calcula → SET. Ele usa a mesma conta da memória (`TokenBucketRateLimiter.step`, extraída nesta etapa como função pura). Assim, a única diferença entre os dois é a trava que falta.

**O instante vai do gateway para o script (`ARGV`), e não do `TIME` do Redis.** Com o `TIME`, todos os gateways dividiriam o mesmo relógio, mas os testes perderiam o relógio controlado (`MutableClock`), que é o que torna determinísticos os testes da borda da janela, do refill e do `Retry-After`. O preço: com relógios fora de sincronia, um gateway adiantado vê fichas que ainda não existem. Com NTP o erro é de milissegundos; aqui todos os containers usam o relógio do mesmo host.

**O último refill nunca volta no tempo.** É um bug que o Experimento 5 achou e os testes não pegavam, porque rodam com o relógio parado ou com refill quase zero. Com o `now` vindo de cada gateway, os scripts chegam ao Redis fora de ordem: a requisição que leu o relógio em t = 0 pode executar depois da de t = 2 ms. Ela gravava `last_refill = 0`, e a próxima creditava de novo os 2 ms. Sob a rajada de 500, isso somou de 4 a 12 fichas que não existiam: passaram 104–112 com teto de 102. Agora `last_refill = max(agora, last_refill)`, no Lua e no `step` em Java. O teste `outOfOrderTimestampsDoNotCreditTheSameRefillTwice` fixa o caso nos três modos. A versão em memória da Etapa 2 tinha o mesmo defeito em escala menor: a thread que lê o relógio antes pode entrar no `compute()` depois.

**TTL em toda chave, calculado pelo próprio algoritmo:**
- fixed window: a chave vence no fim da janela;
- sliding log: quando o instante mais novo sai da janela;
- token bucket: quando o balde já teria enchido.

É a regra de limpeza da Etapa 2 (estado que equivale a "estado nenhum" pode sumir), agora executada pelo Redis. O varredor de 10 s continua só para a memória. No Redis, sem TTL, a memória cresceria com todo cliente que já passou.

**Chaves com o algoritmo no prefixo:** `rl:fw:{cliente}:{janela}`, `rl:sl:{cliente}`, `rl:tb:{cliente}`. Trocar de algoritmo sem limpar o Redis não faz um script ler a estrutura do outro (um `HMGET` num sorted set daria `WRONGTYPE`). O modo ingênuo usa a mesma chave e o mesmo formato do Lua do token bucket: trocar entre os dois não exige limpar nada.

**Membro do sorted set = instante + 64 bits aleatórios.** Só o instante faria duas requisições no mesmo milissegundo virarem uma, porque o `ZADD` de um membro repetido só troca o score. O custo aparece no Experimento 3: o membro tem ~30 bytes em vez de 8.

**X-Forwarded-For: o nginx substitui, o gateway lê da direita.** O nginx é a borda e grava `X-Forwarded-For $remote_addr`, descartando o que o cliente mandou. O gateway aceita o header só se a conexão veio do IP do nginx (fixo no compose, `10.202.3.10`). Ele lê o header da direita para a esquerda e para no primeiro IP que não é proxy confiável. Essa regra funciona também atrás de proxies que *acrescentam* ao header (`$proxy_add_x_forwarded_for`, ou uma CDN na frente): o que o cliente forjou fica à esquerda do IP real e nunca é lido. `InetAddress.ofLiteral` valida o IP sem consultar o DNS: um nome de host no header não vira uma consulta DNS por requisição.

**`zone` no upstream do nginx.** Sem ela, cada worker do nginx tem o próprio ponteiro de round-robin, começando no gateway-1. O curl, que abre uma conexão por requisição, caía quase sempre no primeiro, e o round-robin não aparecia. Com a `zone`, a vez fica em memória compartilhada entre os workers.

**Os três gateways são a mesma imagem**, diferenciados por `GATEWAY_NODE_ID` (convenção do repositório para nós iguais). Os gateways ficam sem porta no host: a entrada é o nginx em 10280. O k6 lê o `/metrics` de cada gateway pela rede do compose.

**Timeout do Redis em 2 s, e nada além disso.** O padrão do Lettuce é 60 s. Com o Redis fora, a requisição hoje falha com 500. Decidir entre deixar passar e bloquear, com um timeout de ~50 ms, é a Etapa 4.

## Trade-offs

| | Memória (Etapa 2) | Redis ingênuo | Redis + Lua |
|---|---|---|---|
| Correto com N gateways | não: até N × o limite | não: race sob concorrência | sim |
| Idas ao Redis por decisão | 0 | 3 | 1 |
| Custo da decisão (p50 / p99, medido) | ~1 / 3 µs | 291 / 1.307 µs | 127 / 717 µs |
| Ponto único de falha | não | o Redis | o Redis |
| Lógica do algoritmo | Java | Java | Lua (duplicada da versão Java) |
| Limpeza de estado | varredor a cada 10 s | TTL | TTL |

- **O preço da correção é uma dependência nova no caminho de toda requisição.** O Redis vira ponto único de falha e soma uma ida pela rede a cada decisão. A Etapa 4 decide o que fazer quando ele cai; a Etapa 5 (opcional) reduz as idas com contadores locais sincronizados.
- **O algoritmo agora existe duas vezes**, em Java (memória) e em Lua (Redis). O contrato de testes compartilhado (`*AlgorithmTest`, rodando contra as duas implementações) é o que impede as duas de divergirem. Foi ele que confirmou a correção do refill nas duas ao mesmo tempo.
- **Round-robin espalha o cliente pelos gateways.** Isso é o que faz o contador local mentir. Uma alternativa seria balancear por hash do cliente (sticky): cada cliente sempre no mesmo gateway, e o estado em memória voltaria a ser correto. Mas o balanceador teria de saber identificar o cliente (o `X-User-Id`, o IP), um gateway que cai leva o estado dos seus clientes, e a carga fica desigual quando um cliente é muito maior que os outros.

## Alternativas descartadas

- **`WATCH`/`MULTI`/`EXEC` (transação otimista)**: lê com `WATCH`, calcula no gateway e grava com `MULTI`/`EXEC`, que falha se a chave mudou no meio. Seria correto, mas sob a rajada do mesmo cliente quase toda transação falharia e precisaria de nova tentativa: 500 requisições disputando a mesma chave viram milhares de idas ao Redis. O Lua não tem disputa: o Redis serializa os scripts.
- **`INCR` + `EXPIRE` soltos para o fixed window**: o `INCR` já é atômico, e o contador ficaria certo. Mas, se o gateway cair entre os dois comandos, a chave fica sem prazo, e o cliente fica barrado para sempre depois da primeira janela cheia. Por isso o fixed window também é um script.
- **Lock distribuído (`SET NX` por cliente)**: serializaria as requisições do cliente, mas com três idas ao Redis (travar, ler e gravar, destravar), mais o problema de um lock órfão se o gateway cair segurando. É reimplementar mal o que o Redis já faz com um script.
- **`server.forward-headers-strategy=native` (o `RemoteIpValve` do Tomcat)**: faz a mesma leitura do `X-Forwarded-For` com proxies confiáveis. Ficou a versão à mão porque o EC pede o cuidado explicitamente, e porque a regra (ler da direita, parar no primeiro não confiável) é o que se precisa entender para configurar qualquer proxy.
- **`TIME` do Redis no script**: ver Decisões. Seria a escolha com gateways em máquinas diferentes e sem confiança no NTP.
- **Redis Cluster ou várias instâncias**: é a Etapa 5. As chaves já têm o cliente inteiro no nome, e é por ele que o hash distribuiria os clientes.

## Experimentos

Ambiente das medições: Apple M2 (8 núcleos), Docker Desktop com 8 CPUs e 7,7 GB, k6 no mesmo host. Os números servem para comparar etapas na mesma máquina. Durante as medições, outros containers alheios ao EC rodavam no Docker (apisix, keycloak, etcd), quase ociosos.

### 1. Lab do curso, agora com 3 gateways

```bash
RATE_LIMIT=10 [STORE=memory] docker compose up -d
docker compose run --rm k6 run /scripts/lab-10-per-minute.js
```

| `STORE` | Logado | Anônimo | `X-RateLimit-Remaining` da 11ª |
|---|---|---|---|
| `memory` | **11 de 11 passam** | **11 de 11 passam** | 6: cada gateway viu ~4 |
| `redis-lua` | 10 passam, a 11ª é `429` com `Retry-After: 6` | idem | 0 |

O round-robin a olho, com `STORE=memory` e limite 10 (6 requisições do mesmo cliente):

```
X-Gateway-Node: gateway-1 X-RateLimit-Remaining: 9
X-Gateway-Node: gateway-2 X-RateLimit-Remaining: 9
X-Gateway-Node: gateway-3 X-RateLimit-Remaining: 9
X-Gateway-Node: gateway-1 X-RateLimit-Remaining: 8
...
```

Cada gateway conta do zero. Com `redis-lua`, o `Remaining` desce 9, 8, 7, ... qualquer que seja o gateway.

### 1b. O IP do cliente atrás do load balancer

```bash
RATE_LIMIT=10 [TRUSTED_PROXIES=] docker compose up -d
curl localhost:10280/api/links/abc                                  # anônimo, do host
curl localhost:10280/api/links/abc -H 'X-Forwarded-For: 6.6.6.6'    # anônimo forjando o IP
docker compose run --rm k6 run /scripts/lab-10-per-minute.js        # anônimo, do container do k6
redis-cli -p 10279 --scan --pattern 'rl:*ip:*'
```

| `TRUSTED_PROXIES` | Chaves dos anônimos no Redis | Lab do anônimo |
|---|---|---|
| `10.202.3.10` (o nginx) | `rl:tb:ip:192.168.65.1` (host) e `rl:tb:ip:10.202.3.7` (k6) | ✓ 10 passam, a 11ª é `429` |
| vazio | só `rl:tb:ip:10.202.3.10`, **o IP do nginx** | ✗ `429` antes da 11ª: o k6 dividiu o contador com os curls do host |

- O `6.6.6.6` forjado não virou chave em nenhum dos dois casos: o nginx substitui o header.
- Sem a configuração, todo anônimo do mundo dividiria um contador só, e um abusador barraria todos.

### 2 e 2b. Borda da janela e cliente que obedece o `Retry-After`

Não mudam com o Redis: a conta é a mesma, e os testes `Redis*Test` e `RedisLua*ApiTest` repetem com relógio controlado os casos medidos na Etapa 2 (borda, `Retry-After` no instante exato, refill contínuo). Os scripts continuam em `load/`.

### 3. Memória por algoritmo, no Redis

```bash
cd backend
./mvnw -q -pl gateway test -Dtest=RedisMemoryExperiment -Dexperiment=redis-memory \
  -Dsurefire.failIfNoSpecifiedTests=false -Dclients=20000
```

20 mil clientes, limite 100, scripts Lua de verdade. A primeira coluna de cada algoritmo é o `used_memory` do `INFO memory` antes e depois, dividido por cliente: o custo real, com a chave, o dicionário de chaves e o TTL. Entre parênteses, o `MEMORY USAGE` de uma chave.

| Aceitas por cliente | Fixed window (string) | Sliding log (sorted set) | Token bucket (hash) |
|---|---|---|---|
| 1 | 98 B (56) | 143 B (92) | 124 B (81) |
| 10 | 94 B (56) | 530 B (470) | 122 B (81) |
| 100 (log cheio) | 94 B (56) | **5.202 B (4.246)** | 122 B (81) |
| *Etapa 2, na JVM, com 100* | *62 B* | *1.104 B* | *70 B* |

- **O fixed window e o token bucket continuam constantes**, cerca de 100–120 bytes por cliente. A chave (`rl:tb:user:12345`, ~17 bytes) e as entradas do dicionário e do TTL pesam mais que os dois números.
- **O sliding log cresce com o limite, e no Redis cresce mais que na JVM:** 5,2 KB por cliente com o log cheio, contra 1,1 KB. Cada entrada do sorted set guarda o membro (`1797033600000-9f3c...`, ~30 bytes) além do score. A estimativa do EC (2,5 KB) supõe membros menores; um contador por milissegundo no lugar dos 64 bits aleatórios reduziria o membro à metade.
- **Na escala do curso:** 10 milhões de clientes com o log cheio = **~52 GB** de sliding log, contra ~1,2 GB de token bucket. O token bucket cabe numa máquina; o sliding log pede sharding (Etapa 5), ou a troca pelo sliding window counter.
- O experimento usa janela de 1 dia: o TTL dos scripts corre em tempo real, e com 60 s as primeiras chaves venceriam antes de o enchimento terminar. O tamanho das estruturas não depende da janela.

### 4. Contadores locais mentem: 3 gateways com estado em memória

```bash
STORE=memory [ALGORITHM=sliding-log] docker compose up -d
docker compose run --rm k6 run /scripts/concurrent-burst.js
```

São 500 requisições simultâneas do mesmo cliente, com limite 100, espalhadas pelo nginx (~167 por gateway).

| Algoritmo | Chegaram ao upstream | Permitidas por gateway |
|---|---|---|
| token bucket | 302, 300, 300 | 100 / 101 / 101, depois 100 / 100 / 100 |
| sliding log | 300, 300 | 100 / 100 / 100 |

Cada gateway aplica o limite certo ao que viu, e o cliente leva **3 × o limite**. Com N gateways, N ×. A Etapa 2 media 100 com um gateway só.

### 5. Race condition: Redis sem atomicidade vs. script Lua

```bash
STORE=redis-naive docker compose up -d     # depois: docker compose up -d (redis-lua)
docker compose run --rm [-e VUS=10] k6 run /scripts/concurrent-burst.js
```

Rajada de 500, limite 100. O teto correto inclui as fichas que entram durante a rajada (1,67/s × ~1 s).

| `STORE` | Algoritmo | Chegaram ao upstream | Permitidas por gateway |
|---|---|---|---|
| `redis-naive` | token bucket | **500, 500, 500, 500, 500** | 167 / 167 / 166 |
| `redis-lua`, antes da correção do refill | token bucket | 106, 112, 104 (teto 102) | 32 / 46 / 28, ... |
| `redis-lua` | token bucket | **100, 100, 100, 100** | 26 / 52 / 22, 50 / 25 / 25, ... |
| `redis-lua` | sliding log | 100, 100 | 45 / 22 / 33, ... |
| `redis-lua` | fixed window | 100, 100 | 29 / 41 / 30, ... |

- **O modo ingênuo deixou passar todas as 500.** Quase toda leitura é velha: centenas de requisições leem "99 fichas" (ou "cliente novo"), gravam "98" por cima umas das outras, e o balde nunca esvazia. O estado é compartilhado, mas cada gasto apaga o anterior (*lost update*).
- **Com Lua, exatamente 100,** distribuídas de forma desigual entre os gateways (quem chega primeiro ao Redis leva). O limite vale por cliente, não por gateway.

**Quanto o modo ingênuo vaza depende da concorrência.** As mesmas 500 requisições, saindo `VUS` de cada vez:

| `VUS` (simultâneas) | 1 | 10 | 50 | 500 |
|---|---|---|---|---|
| Chegaram ao upstream | 103 (teto 104: certo) | **272** | 500 | 500 |

Uma por vez, o modo ingênuo acerta, e é por isso que a race passa em testes sequenciais e em uso normal. Ela aparece com 10 requisições simultâneas, o que é pouco para um script abusivo. No JUnit, `RedisNaiveTokenBucketTest` a reproduz de forma determinística: uma barreira segura as duas requisições entre a leitura e a escrita.

### 7. Custo do limiter: memória vs. Redis

```bash
STORE=<memory | redis-lua | redis-naive> docker compose up -d
docker compose run --rm -e RATE=2000 k6 run /scripts/gateway-overhead.js
```

Mesmo método da Etapa 2: 2.000 req/s, 30 s de aquecimento descartado, 60 s direto no upstream e 60 s pela entrada, com 100 mil usuários sorteados. Não houve nenhum `429` nem falha. A entrada agora é nginx → gateway → upstream. Token bucket nas três rodadas; só o `STORE` muda.

| `STORE` | Direto p50 / p99 | Pela entrada p50 / p99 | Acrescentado p50 | Decisão dentro do gateway p50 / p99 | Idas ao Redis |
|---|---|---|---|---|---|
| *Etapa 2: 1 gateway, sem nginx* | *0,19 / 0,81 ms* | *0,36 / 2,09 ms* | *+0,17 ms* | — | — |
| `memory` | 0,19 / 0,68 ms | 0,43 / 4,0 ms | +0,24 ms | ~1 / 3 µs | 0 |
| `redis-lua` | 0,20 / 1,75 ms | 0,62 / 10,5 ms | **+0,42 ms** | **127 / 717 µs** | 1 |
| `redis-naive` | 0,19 / 0,67 ms | 0,75 / 10,0 ms | +0,56 ms | 291 / 1.307 µs | 3 |

- **O nginx custa ~0,07 ms** no p50: +0,24 ms com estado em memória, contra +0,17 ms da Etapa 2 sem ele.
- **O Redis com Lua custa ~0,13 ms** na mediana da decisão: uma ida e volta pela rede do Docker e a execução do script. É o RNF-02 (≤ ~1 ms), com folga na mediana. O p99 da decisão (0,7 ms) já encosta no limite.
- **O modo ingênuo, além de errado, é mais lento:** três idas ao Redis no lugar de uma, e o dobro do tempo de decisão.
- **O p99 pela entrada piora com o Redis** (4 ms → 10 ms), mas é a medida mais ruidosa. O k6 descartou de 1.100 a 3.000 iterações por rodada por falta de VUs, sinal de que a máquina estava no limite com 5 JVMs, nginx, Redis e k6 juntos. Para comparar caudas, a Etapa 4 repete com a mesma configuração.
- Os percentis da decisão vêm do próprio Micrometer (`publishPercentiles`), que os aproxima por faixas; por isso os três gateways mostram valores idênticos.
- **Redis fora do ar:** toda requisição responde `500` depois de ~2 s, o timeout do comando. Medido com `docker compose stop redis`. É o problema da Etapa 4.

## Linha de base para as próximas etapas

| Medida | Etapa 2 | Etapa 3 | Quem muda |
|---|---|---|---|
| Rajada de 500, limite 100, 3 gateways | não medido (1 gateway: 100) | memória 300, ingênuo 500, **Lua 100** | — |
| Lab do curso com 3 gateways (passam de 11) | — | memória 11, **Lua 10** | — |
| Memória por cliente com 100 aceitas | 62 / 1.104 / 70 B (JVM) | 94 / 5.202 / 122 B (Redis) | Etapa 5 (sharding) |
| Latência acrescentada p50 | +0,17 ms | +0,42 ms (nginx + Redis com Lua) | Etapa 4 (mede p50/p99 com timeout curto) |
| Decisão do limiter p50 / p99 | µs | 127 / 717 µs | Etapa 5 (contador local reduz as idas ao Redis) |
| Redis fora do ar | — | `500` em toda requisição, depois de ~2 s | Etapa 4 (fail-open/closed, timeout de 50 ms) |
