# EC-02 — Etapa 4: produção, com regras por endpoint e falhas

## O que foi feito

A Etapa 3 deixou o limite correto com três gateways, mas com dois problemas de produção:
- **um limite só para tudo**: o login aceitava 100 tentativas de senha por minuto, e quem criava links ficava sem poder ler;
- **o Redis como ponto único de falha**: com ele fora, toda requisição esperava 2 s e levava `500`, inclusive as que não precisavam de limite nenhum.

Esta etapa resolve os dois:

| O quê | Onde | Teste |
|---|---|---|
| **RF-06:** regras por rota em arquivo (`rules.yml`): login 5/min, criar link 100/min, ler link 10.000/min, o resto 100/min | `rules.yml`, `RateLimitRules`, `RateLimitRule` | `RateLimitRulesTest` (7: escolha por método e caminho, regra padrão, primeira que casa, validação, o `rules.yml` do jar); `GatewayApiTest.loginHasItsOwnStricterLimitAndItsOwnBucket`, `...exhaustingReadsDoesNotBlockLogin`, `...routesWithoutARuleUseTheDefaultRule` |
| **Um balde por regra e cliente:** `rl:tb:{regra}:{cliente}` | `RateLimitFilter`, `RedisTokenBucket` | os mesmos |
| **Timeout de 50 ms** no Redis (era 2 s) | `application.yml` (`spring.data.redis.timeout`) | `RedisOutageTest.redisFrozen...`: cada resposta degradada leva entre 45 ms e 1 s |
| **Modo de falha por regra:** `open` deixa passar, `closed` responde `503` com `Retry-After` | `RateLimitFilter.onStoreFailure` | **Critério de aceite:** `RedisOutageTest` com o Redis travado (`docker pause`) e parado (`docker stop`) |
| **Conexão caída falha na hora**, sem esperar o timeout | `RedisClientConfig` (`REJECT_COMMANDS`) | `RedisOutageTest.redisStoppedConnectionLost...`: 20 logins seguidos, todos `503`, cada um abaixo de 45 ms |
| **Volta sozinho** quando o Redis volta (reconexão de 10 ms a 1 s) | `RedisClientConfig.fastReconnect` | `RedisOutageTest.whenRedisComesBackTheLimitIsEnforcedAgain` |
| **`/health` não depende do Redis** | `application.yml` (`management.health.redis.enabled: false`) | `RedisOutageTest` (health `200` com o Redis travado) |
| Latência acrescentada p50/p99 | `load/gateway-overhead.js` | Experimento 7 |

Métricas novas ou mudadas:
- `ratelimit_decisions_total{rule, decision}`, com `decision` = `allowed`, `rejected`, `fail-open` ou `fail-closed`;
- `ratelimit_store_errors_total{reason}`, com `reason` = `timeout` (Redis travado) ou `unavailable` (conexão caída);
- `ratelimit_decision_duration_seconds{result}`, com `result` = `ok` ou `store-error`, e p50/p99;
- `ratelimit_buckets_tracked`: as chaves no Redis, ou -1 com ele fora.

Headers novos: `X-RateLimit-Rule` diz qual regra pegou a requisição. `X-RateLimit-Degraded: fail-open` marca a resposta que passou sem limite.

**O que saiu da Etapa 3:** o estado em memória, o Redis ingênuo, o fixed window e o sliding log. Eles existiam para comparar, e a comparação está na Etapa 3. A Etapa 4 é o desenho escolhido: token bucket no Redis com Lua, porque cada regra é "capacidade e taxa", e é isso que o token bucket parametriza. Ficaram o `ClientIdentifier` (`X-Forwarded-For` só do proxy confiável), o proxy, o upstream e o nginx, sem mudança. O script Lua também é o mesmo; só a chave ganhou a regra.

## Como rodar

```bash
cd implementations/EC-02-rate-limiter/etapa-4
docker compose up -d --build                         # 3 gateways, regras do rules.yml, timeout de 50 ms

# login: 5 passam, a 6ª é 429 (Retry-After 12)
for i in $(seq 7); do curl -s -o /dev/null -w '%{http_code} ' -X POST localhost:10280/api/login \
  -H 'Content-Type: application/json' -H 'X-User-Id: alice' -d '{"username":"a","password":"b"}'; done; echo

docker compose stop redis                            # ou: docker compose pause redis
curl -i -X POST localhost:10280/api/login -H 'Content-Type: application/json' -d '{"username":"a","password":"b"}'  # 503
curl -i localhost:10280/api/links/abc                # passa: X-RateLimit-Degraded: fail-open
docker compose start redis                           # ou: docker compose unpause redis

redis-cli -p 10279 --scan --pattern 'rl:*'           # rl:tb:login:user:alice, ...
docker compose down
```

Para mudar uma regra, edite `backend/gateway/src/main/resources/rules.yml` (montado nos gateways) e rode `docker compose restart gateway-1 gateway-2 gateway-3`.

| Variável do `up` | Padrão | Uso |
|---|---|---|
| `REDIS_TIMEOUT` | `50ms` | `2s` reproduz a Etapa 3; `1ms` mostra o timeout curto demais |

Testes: `cd backend && ./mvnw test`. Precisam de Docker, porque o Testcontainers sobe o Redis. São 50:
- 45 no gateway: `ClientIdentifierTest` (11), `GatewayApiTest` (13), `RateLimitRulesTest` (7), `RedisOutageTest` (4), `RedisTokenBucketTest` (9) e `ThreeGatewaysTest` (1);
- 5 no upstream.

O `RedisOutageTest` tem um Redis só dele, porque o trava e o derruba.

## Decisões

**Regras num arquivo próprio, carregado pelo Spring.** O `application.yml` importa `${GATEWAY_RULES_FILE:classpath:rules.yml}`. Rodando no host vale o arquivo do jar; no compose, `file:/config/rules.yml` aponta para o mesmo arquivo, montado do código-fonte. Há um arquivo só, e a regra muda sem rebuild. O Spring faz o *binding* (encanamento). O que é do EC está à mão: a ordem das regras, o casamento por método e caminho, a regra padrão e a validação.

**Vale a primeira regra que casar, como num firewall.** É a semântica mais fácil de prever lendo o arquivo. O preço é que a ordem importa: uma `/api/**` antes da `/api/login` esconde a do login (`RateLimitRulesTest.firstMatchingRuleWins`). O header `X-RateLimit-Rule` existe para depurar isso. Os caminhos usam o `PathPattern` do Spring (`/api/links/{code}`, `/**`), o mesmo dos controllers.

**Regra inválida derruba a partida.** Capacidade 0, nome repetido, padrão inválido ou falta de `failure-mode` viram exceção quando o gateway sobe, e não um limite errado em produção. O `failure-mode` não tem padrão de propósito: abrir ou fechar é decisão de quem escreve a regra. A `default-rule` é obrigatória: toda rota tem algum limite.

**Um balde por regra e cliente** (`rl:tb:login:ip:1.2.3.4`). Gastar as 5 tentativas de login não tira nada das leituras, e o contrário. A alternativa, um balde por cliente com um "custo" por rota (login gasta 20 fichas, leitura gasta 1), protege a capacidade total do serviço, mas não impede 5 logins por minuto sem estourar as leituras. O EC pede limites independentes.

**Timeout de 50 ms.** A decisão normal leva ~0,12 ms (p50) e ~0,4–1,7 ms (p99) no Experimento 7. 50 ms dá folga para pausas de GC e para a máquina ocupada sem deixar um Redis travado segurar as threads do Tomcat. Com 2 s (Etapa 3), 300 req/s viram 600 requisições presas esperando; com 50 ms, 15. O Experimento 7 mostra o outro lado: com 1 ms, 6,8% das decisões normais estouram e passam sem limite.

**`REJECT_COMMANDS` com a conexão caída.** Por padrão, o Lettuce guarda os comandos numa fila enquanto reconecta, e cada um espera o timeout inteiro. Quando o processo do Redis morre, o socket fecha e o Lettuce sabe na hora: não há por que esperar. Com `REJECT_COMMANDS`, a requisição degradada custa o mesmo que uma normal, ou menos (Experimento 6: p50 de 0,7 ms no login com `stop`, contra 51 ms com `pause`). O timeout continua sendo o que pega o Redis travado com a conexão aberta.

**Reconexão de 10 ms a 1 s.** O padrão do Lettuce vai até 30 s entre tentativas. Com ele, um Redis que voltou em 1 s deixaria o gateway até meio minuto em modo degradado. O teto de 1 s custa uma tentativa de conexão por segundo, por gateway, enquanto o Redis está fora. A volta medida: 0,5 s depois do `start` e 0,1 s depois do `unpause`.

**O `/health` não olha o Redis.** O Actuator incluiria o Redis no health, e o `/health` daria `503` com ele fora (medido na Etapa 3). Um load balancer com health check tiraria os três gateways do ar de uma vez: o fail-open viraria fail-closed para o sistema inteiro. O gateway continua saudável sem o Redis; o que degrada é o limite, e isso aparece em `ratelimit_store_errors_total`.

**Na falha, sem `X-RateLimit-Limit/Remaining/Reset`.** O limiter não sabe quantas fichas o cliente tem, e inventar um número seria pior que não dizer. O RF-05 ("toda resposta permitida inclui...") vale para as respostas que o limiter decidiu; a degradada leva `X-RateLimit-Degraded: fail-open` no lugar.

**`503` com `Retry-After: 5` no fail-closed, e não `429`.** O cliente não passou do limite: é o serviço que não consegue garantir o limite agora. O `503` diz isso. O `Retry-After` é um palpite, porque não há como saber quando o Redis volta: 5 s evitam que o cliente martele a cada 100 ms sem deixá-lo esperando um minuto por uma queda que costuma durar o tempo de um restart.

**Um log na queda e um na volta, por gateway.** A Etapa 3 imprimia uma stack trace por requisição: 1.675 por gateway em 20 s de queda, justo quando o sistema já está mal. Agora um `WARN` na primeira falha e um `INFO` na primeira resposta depois dela. O resto é contado na métrica.

**Aquecimento na partida.** A primeira requisição pagaria a conexão, o `PING` e o carregamento de classes da JVM fria, e estouraria os 50 ms: um login legítimo levaria `503` logo depois do deploy. Um `ApplicationRunner` faz 5 chamadas ao Redis antes de o gateway atender. Se o Redis estiver fora, o gateway sobe assim mesmo.

**Os testes de API rodam com timeout de 2 s.** Gateway, upstream, cliente e rajadas de 200 a 500 requisições dividem a mesma JVM, e lá os 50 ms mediriam a máquina de teste, não o Redis. O timeout curto é testado onde é o assunto, no `RedisOutageTest`, com o valor do `application.yml`.

## Trade-offs

| | Fail-open | Fail-closed |
|---|---|---|
| Com o Redis fora | o tráfego passa, sem limite | a rota para (`503`) |
| Protege | a disponibilidade | a segurança da rota (força bruta) |
| Risco | um abusador passa livre enquanto durar a queda | um usuário legítimo não entra |
| Nesta etapa | criar link, ler link, regra padrão | login |

- **Fail-open é um amplificador quando a causa é sobrecarga.** Se o Redis caiu porque o sistema já estava sobrecarregado, abrir o limite deixa passar justamente o excesso que ele barrava, e o upstream pode ser o próximo a cair. A defesa é ter limites fora do Redis também: o `limit_req` do nginx por IP, ou um contador local por gateway que valha como teto grosseiro durante a queda (a ideia da Etapa 5).
- **Um Redis travado ainda custa 50 ms por requisição.** O `REJECT_COMMANDS` só ajuda quando a conexão cai. Com o Redis vivo e lento, toda requisição paga o timeout. Um circuit breaker pularia o Redis depois de N falhas e o testaria de vez em quando. Ficou fora porque é o assunto do EC-17.
- **Um comando que estourou o timeout ainda pode executar.** O gateway desistiu, mas o `EVALSHA` já estava no socket. Quando o Redis destrava, ele roda o script e gasta a ficha. Num `pause` de 20 s, as ~6 mil requisições degradadas gastam fichas depois do fato. Para o limite, isso só o deixa mais apertado logo depois da volta. Seria um problema se o script fizesse algo que não pode ser repetido.
- **Regras generosas quase não ocupam o Redis.** O balde da leitura (10.000/min) ganha uma ficha a cada 6 ms, e a chave vence quando ele enche: quase na hora. No Experimento 7, com 100 mil usuários, o `DBSIZE` no fim era 0. O custo de memória vem das regras apertadas (login), que é onde o estado precisa durar.
- **O arquivo de regras exige restart para mudar.** Recarregar a quente (vigiar o arquivo, ou ler as regras do próprio Redis) evitaria reiniciar os gateways, mas traria a pergunta de qual versão das regras cada gateway está usando num dado instante. Com 3 gateways, um `restart` é mais simples e previsível.

## Alternativas descartadas

- **Um limite por cliente com custo por rota** (login custa 20 fichas): ver Decisões. Protege a capacidade total, mas não dá limites independentes.
- **Fail-open como padrão implícito:** é o padrão da maioria das bibliotecas, e por isso fica esquecido justamente no login. Aqui o `failure-mode` é obrigatório em cada regra.
- **Circuit breaker no Redis:** resolveria o custo de 50 ms com o Redis travado. É o EC-17, e lá o breaker é feito à mão.
- **Fila de comandos do Lettuce (o padrão, `ACCEPT_COMMANDS`):** guardaria os comandos e os mandaria quando o Redis voltasse. Para um rate limit isso não faz sentido: a requisição já foi respondida, e a decisão atrasada não serve para nada.
- **Réplica do Redis com failover (Sentinel):** reduziria quanto tempo o Redis fica fora, mas não elimina a pergunta do que fazer enquanto isso. O failover leva segundos, e o modo de falha continua necessário. Também traz a pergunta de quantas fichas se perdem quando a réplica, atrasada, vira primária.
- **Health check do Redis no `/health` com outro grupo (readiness) e o LB olhando só o liveness:** seria o caminho no Kubernetes. Aqui o nginx não faz health check ativo, e desligar o indicador deixa a intenção explícita.

## Experimentos

Mesmo ambiente da Etapa 3: Apple M2 (8 núcleos), Docker Desktop com 8 CPUs e 7,7 GB, k6 no mesmo host, com outros containers alheios ao EC rodando quase ociosos. O "antes" é a Etapa 3 de pé (`STORE=redis-lua`, limite único de 100/min), medida com os mesmos scripts desta etapa.

### RF-06. Regras por rota

```bash
docker compose run --rm k6 run /scripts/per-route-rules.js
# antes, com a Etapa 3 de pé:
docker run --rm --network ec02-etapa3_default -e GATEWAY_URL=http://lb:80 \
  -v "$PWD/load:/scripts:ro" grafana/k6:2.4.0 run /scripts/per-route-rules.js
```

Um mesmo cliente manda, em sequência, 10 logins, 150 criações de link e 1.000 leituras.

| Rota | Etapa 3 (um balde de 100/min) | Etapa 4 (`rules.yml`) |
|---|---|---|
| `POST /api/login` (10) | **10 passam** | 5 passam; a 6ª é `429` com `Retry-After: 12` |
| `POST /api/links` (150) | 92 passam (o balde já tinha gasto 10 nos logins) | 100 passam; a 101ª é `429` com `Retry-After: 1` |
| `GET /api/links/{code}` (1.000) | **1 passa** (a ficha que entrou no meio-tempo) | 1.000 passam |

- **Antes, o login aceitava 100 tentativas por minuto**, o mesmo que qualquer rota. Agora aceita 5.
- **Antes, um cliente que criou links ficava sem ler.** O balde era um só, e as leituras, que são o produto, pagavam pelas escritas.
- Os números da Etapa 3 dependem da ordem das rotas no script; os da Etapa 4 não.

### 6. O Redis cai no meio do tráfego

```bash
./load/redis-outage.sh stop      # ou pause
PROJECT=ec02-etapa3 ./load/redis-outage.sh stop     # antes, com a Etapa 3 de pé
```

São 300 req/s (login 30/s, criar 30/s, ler 240/s, de 100 mil usuários sorteados): 20 s normais, 20 s com o Redis fora, 20 s depois da volta. O script classifica cada resposta pelo que o gateway disse: **normal** quando tem `X-RateLimit-Remaining` (o limiter decidiu) e **degradada** quando não tem.

**Respostas degradadas** (as que chegaram com o Redis fora):

| | Etapa 3, `stop` | Etapa 3, `pause` | Etapa 4, `stop` | Etapa 4, `pause` |
|---|---|---|---|---|
| Login | `500` × 521 | `500` × 534 | **`503` × 620** | **`503` × 604** |
| Criar link | `500` × 523 | `500` × 534 | **`201`** × 620 (fail-open) | **`201`** × 604 |
| Ler link | `500` × 3.850 | `500` × 3.921 | **`200`** × 4.964 (fail-open) | **`200`** × 4.834 |
| p50 / p99 | 2.002 / ~3.700 ms | 2.002 / 2.005 ms | **0,7–1,5 / 3–6 ms** | **51 / 52–54 ms** |
| `/health` durante a queda | `503` | — | `200` | `200` |
| Volta depois do `start`/`unpause` | 0,5 s | — | 0,5 s | 0,1 s |

- **Antes, o Redis fora derrubava o sistema inteiro.** Toda requisição esperava os 2 s do timeout e levava `500`, inclusive as leituras, que não precisavam de limite nenhum. Houve também algumas dezenas de `502` (15 + 10 + 82) no `stop`, que não investiguei. Com 300 req/s × 2 s, até 600 requisições ficavam presas, e as normais que chegavam logo depois esperavam atrás delas: o p99 das respostas *normais* foi de 1,7–2,7 s.
- **Agora, cada regra faz o que diz.** As leituras e criações passam (fail-open), e o login responde `503` (fail-closed) sem chegar ao upstream.
- **`stop` e `pause` custam diferente.** Com a conexão caída, o Lettuce recusa o comando na hora, e a resposta degradada é *mais rápida* que a normal (0,7 ms contra 2 ms no login), porque pula o Redis. Com o Redis travado, só o timeout percebe, e cada requisição paga os 50 ms.
- **Antes, o `/health` ia a `503`.** Um load balancer com health check teria tirado os três gateways do ar.
- A janela degradada da Etapa 3 com `pause` (18,2 s) parece mais curta que a queda (20 s) porque o instante registrado é o da resposta: as primeiras falhas só voltam 2 s depois do `pause`.

### 5. Rajada de 500 com a regra `create-link` (regressão da Etapa 3)

```bash
docker compose run --rm k6 run /scripts/concurrent-burst.js
```

| Rodada | Chegaram ao upstream | Permitidas por gateway | Fail-open |
|---|---|---|---|
| 1 | 100 | 25 / 41 / 34 | 0 |
| 2 | 100 | 11 / 54 / 35 | 0 |
| 3 | 100 | 23 / 46 / 31 | 0 |

A rajada põe 500 scripts na fila do Redis de uma vez (0,2–0,3 s). Era o caso em que o timeout de 50 ms podia virar fail-open e deixar passar mais que a capacidade. Não virou: nenhuma decisão estourou.

### 7. Custo do limiter: p50/p99

```bash
docker compose run --rm -e RATE=2000 k6 run /scripts/gateway-overhead.js
REDIS_TIMEOUT=1ms docker compose up -d     # o timeout curto demais
```

Mesmo método da Etapa 3: 2.000 req/s, 30 s de aquecimento descartado, 60 s direto no upstream e 60 s pela entrada (nginx → gateway → upstream), `GET /api/links/{code}` (regra `read-link`) de 100 mil usuários sorteados. Nenhum `429`.

| Rodada | Direto p50 / p99 | Pela entrada p50 / p99 | Acrescentado p50 | Decisão p50 / p99 (dentro do gateway) | Timeouts do Redis |
|---|---|---|---|---|---|
| *Etapa 3, `redis-lua`* | *0,20 / 1,75 ms* | *0,62 / 10,5 ms* | *+0,42 ms* | *127 / 717 µs* | — |
| Etapa 4, rodada 1 | — / 0,53 ms | — / 2,4 ms | — | 123 / 389–438 µs | 0 |
| Etapa 4, rodada 2 | 0,18 / 0,75 ms | 0,58 / 6,6 ms | +0,39 ms | 123 / 1.569–1.700 µs | **18** (0,01%) |
| Etapa 4, rodada 3 | 0,19 / 0,60 ms | 0,57 / 5,1 ms | +0,38 ms | 123–127 / 1.307–1.569 µs | 0 |
| `REDIS_TIMEOUT=1ms` | 0,19 / 0,95 ms | 0,61 / 11,1 ms | +0,42 ms | 135 / 1.503–1.634 µs | **12.094 (6,8%)** |

- **O custo não mudou com as regras:** +0,38–0,39 ms na mediana, contra +0,42 ms da Etapa 3. Casar a regra (`PathPattern`, 4 regras) não aparece na medida. A decisão continua em ~0,12 ms na mediana: uma ida ao Redis e o script. RNF-02 (≤ ~1 ms) atendido na mediana.
- **O p99 da decisão varia de 0,4 a 1,7 ms entre rodadas** na mesma configuração, e o p99 pela entrada vai de 2,4 a 6,6 ms. É a máquina: 5 JVMs, nginx, Redis e k6 no mesmo laptop, e o k6 descartando iterações por falta de VUs.
- **Numa rodada, 18 decisões estouraram os 50 ms** e passaram em fail-open: 0,01%, numa máquina saturada. Num login, seriam 18 usuários com `503`. É o lado ruim de qualquer timeout: ele não distingue o Redis morto do Redis num mau momento.
- **Com 1 ms, o timeout vira o problema.** 6,8% das decisões estouraram e passaram sem limite, e o tempo médio da decisão subiu de ~0,2 ms para 2,9 ms. Cada timeout custa uma exceção, e o comando abandonado continua na conexão; é provável que isso atrase os seguintes, mas não medi a causa. Num login fail-closed, seriam 6,8% de `503` para usuários legítimos sem nada fora do ar. O timeout precisa ficar bem acima da cauda normal: aqui, p99 de ~1,5 ms contra 50 ms.
- `ratelimit_buckets_tracked` terminou em 0 com 100 mil usuários: o balde da leitura enche em milissegundos, e a chave vence junto (ver Trade-offs).

## Linha de base para a próxima etapa

| Medida | Etapa 3 | Etapa 4 | Quem muda |
|---|---|---|---|
| Tentativas de login por minuto por cliente | 100 | **5** | — |
| Leituras depois de 150 criações (de 1.000) | 1 | **1.000** | — |
| Redis fora: login | `500` em ~2 s | **`503` em 0,7 ms (`stop`) / 51 ms (`pause`)** | Etapa 5 (contador local como teto durante a queda) |
| Redis fora: leituras e criações | `500` em ~2 s | **passam (fail-open), 1–6 ms / 51 ms** | Etapa 5 |
| `/health` com o Redis fora | `503` | `200` | — |
| Rajada de 500, capacidade 100, 3 gateways | 100 | 100, sem fail-open | — |
| Latência acrescentada p50 | +0,42 ms | +0,38–0,39 ms | Etapa 5 (contador local reduz as idas ao Redis) |
| Decisão do limiter p50 / p99 | 127 / 717 µs | 123 / 400–1.700 µs | Etapa 5 |
