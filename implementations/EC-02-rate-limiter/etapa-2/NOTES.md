# EC-02 — Etapa 2: sliding window log e token bucket

## O que foi feito

Partindo da Etapa 1 (um gateway com estado em memória), o fixed window virou uma de três implementações da interface `RateLimiter`, escolhida por config (`gateway.rate-limit.algorithm`, ou `ALGORITHM` no compose):

| Algoritmo | Classe | Estado por cliente | Ao estourar, `Retry-After` = |
|---|---|---|---|
| `fixed-window` | `FixedWindowRateLimiter` (Etapa 1) | início da janela + contador | tempo até a virada do minuto |
| `sliding-log` | `SlidingWindowLogRateLimiter` | instantes das aceitas nos últimos 60 s (até `limit`) | tempo até a mais antiga sair da janela |
| `token-bucket` (padrão) | `TokenBucketRateLimiter` | fichas + instante do último refill | tempo até a próxima ficha |

- **Token bucket com dois botões separados**:
  - `capacity` é a rajada máxima. Vazio, vale o limite: 100.
  - `refill-per-second` é a taxa sustentada. Vazio, vale limite/janela: 100/60 ≈ 1,67 ficha/s.
  - No compose: `TB_CAPACITY` e `TB_REFILL_PER_SECOND`.
- **Headers com o mesmo significado nos três**, para o cliente não precisar saber qual algoritmo roda:
  - `X-RateLimit-Limit`: o limite, ou a capacidade do balde;
  - `X-RateLimit-Remaining`: quantas cabem agora, sem esperar;
  - `X-RateLimit-Reset`: quando `Remaining` volta ao máximo, se o cliente parar;
  - `Retry-After`: quando a próxima requisição passa.
- **Métricas:** `ratelimit_decisions_total` e `ratelimit_clients_tracked` ganharam o rótulo `algorithm`. Os scripts k6 descobrem por ele qual algoritmo está rodando.

| Requisito | Onde | Teste |
|-----------|------|-------|
| Os dois algoritmos atrás da mesma interface, por config | `RateLimiter`, `GatewayConfig.rateLimiter` | `FixedWindowApiTest`, `SlidingLogApiTest`, `TokenBucketApiTest`: os 9 testes de API da Etapa 1 rodam contra cada algoritmo |
| Token bucket: capacidade e refill configuráveis em separado | `GatewayProperties.RateLimit.capacity()`, `refillPerSecond()` | `TokenBucketRateLimiterTest.capacityAndRateAreIndependent` |
| `Retry-After` calculado do estado do algoritmo | `Decision.of`, chamado por cada algoritmo | `*ApiTest.clientPassesAgainWhenRetryAfterSaysSo` (1 ms antes ainda é `429`, no instante exato passa), `retryAfterAndResetComeFrom...` nos testes unitários |
| Critério de aceite: teste determinístico de cada algoritmo, com a borda da janela | `MutableClock` | `windowEdgeLetsTwiceTheLimitThroughInOneSecond` (fixed: 20), `windowEdgeLetsOnlyTheLimitThrough` (sliding: 10), `windowEdgeIsLimitedByTheCapacity` (token: 10 com capacidade 10, 20 com capacidade 20) |
| RF-01 a RF-05 continuam valendo | | os mesmos testes de API, agora × 3 |

## Como rodar

```bash
cd implementations/EC-02-rate-limiter/etapa-2
docker compose up -d --build                                    # token bucket, 100/min
ALGORITHM=sliding-log docker compose up -d                      # troca o algoritmo
RATE_LIMIT=10 ALGORITHM=token-bucket TB_CAPACITY=20 docker compose up -d

curl -si localhost:10280/api/links/abc -H 'X-User-Id: alice' | grep -i ratelimit
curl -s localhost:10280/metrics | grep -E '^ratelimit'

docker compose down
```

Testes: `cd backend && ./mvnw test`. São 62: 57 no gateway e 5 no upstream. Não precisam de Docker, porque não há banco nem Redis nesta etapa.

| Variável do `up` | Padrão | Uso |
|------------------|--------|-----|
| `ALGORITHM` | `token-bucket` | `fixed-window`, `sliding-log` ou `token-bucket` |
| `RATE_LIMIT` | `100` | limite por janela; no token bucket, base da capacidade e da taxa |
| `RATE_WINDOW` | `60s` | tamanho da janela |
| `TB_CAPACITY` | vazio (= `RATE_LIMIT`) | rajada do token bucket |
| `TB_REFILL_PER_SECOND` | vazio (= `RATE_LIMIT` / janela) | taxa sustentada do token bucket |

## Decisões

**Token bucket como padrão.** É o único dos três sem borda e com memória constante por cliente (dois números). Os outros dois têm, cada um, um dos dois problemas. A rajada fica explícita e configurável: com capacidade igual ao limite, o pior caso em qualquer intervalo curto é o limite, e nunca 2 × o limite como no fixed window.

**Refill preguiçoso, sem timer.** Nenhuma thread enche baldes. Cada requisição calcula `tokens = min(capacidade, tokens + decorrido × taxa)` com o relógio. Com 10 milhões de clientes, um timer por balde, ou um varredor, custaria trabalho proporcional aos clientes, mesmo os parados. Assim o custo é proporcional às requisições. É também o que torna possível, na Etapa 3, o refill num script Lua sem estado fora do Redis.

**Tolerância de 1e-9 nas fichas.** O refill soma frações: a 10/min, cada ms vale 1/6.000 de ficha, e somas de `double` assim dão 0,99999999 em vez de 1. Sem a tolerância, o cliente que esperou exatamente o `Retry-After` levaria outro `429` por causa da nona casa decimal. O teste `refillIsContinuousOneTokenEverySixSeconds` pegou o caso. A alternativa seria guardar fichas em inteiros (micro-fichas), mas a taxa 10/60.000 por ms não é inteira de qualquer jeito.

**Sliding log: só as aceitas entram no log.** Assim o log nunca passa de `limit` instantes. Na variante que registra também as rejeitadas, o cliente que insiste nunca volta a passar enquanto não parar, o que pune o abuso. Mas a memória perde o teto: o log do abusador de 1M/hora teria ~17 mil entradas. O teste `rejectedRequestsAreNotLogged` fixa a escolha.

**Sliding log num `long[]` circular que cresce sob demanda.** Ele começa com 4 posições e dobra até caber o limite. Um `ArrayDeque<Long>` gastaria ~3× mais, porque cada `Long` é um objeto de 16 bytes mais a referência. Alocar `long[limit]` de saída gastaria 80 KB por cliente com limite de 10.000, mesmo para quem fez uma requisição.

**Limpeza de estado por algoritmo.** Cada algoritmo sabe quando o estado de um cliente equivale a não ter estado:
- fixed window: quando a janela já passou;
- sliding log: quando o instante mais novo saiu da janela;
- token bucket: quando o balde já teria enchido.

O último é o mais agressivo. No experimento de latência, o token bucket terminou com 10 mil clientes no mapa, contra 66 mil do fixed window e 70 mil do sliding log, com a mesma carga. Um cliente que gastou uma ficha sai do mapa 0,6 s depois.

**Retry-After no instante exato.** Nos três algoritmos o `Retry-After` é o momento em que a próxima requisição passa, arredondado para cima. O teste `clientPassesAgainWhenRetryAfterSaysSo` confere as duas pontas: 1 ms antes ainda é `429`, e no instante exato passa.

## Trade-offs

| | Fixed window | Sliding window log | Token bucket |
|---|---|---|---|
| Borda da janela (limite 10) | 20 passam em 0,8 s | 10 | = capacidade |
| Rajada | `limit` no começo de cada minuto, 2 × `limit` na virada | `limit`, depois de 60 s parado | `capacity`, configurável |
| Taxa sustentada | `limit` por minuto, em degraus | `limit` em qualquer intervalo de 60 s | `refill`, contínua |
| Memória por cliente (medida, 100 por cliente) | 62 bytes | 1.104 bytes, cresce com o limite | 70 bytes |
| Estado vai embora | na virada da janela | 60 s depois da última aceita | quando o balde enche |
| Precisão | aproximada (borda) | exata | exata para o modelo de balde |
| Fácil de explicar ao cliente | sim: "100 por minuto do relógio" | sim: "100 nos últimos 60 s" | menos: "100 de uma vez, depois 1,67/s" |

## Alternativas descartadas

- **Sliding window counter**: a média ponderada entre o contador da janela anterior e o da atual. Tem memória de fixed window e quase a precisão do sliding log. Fica fora porque o EC pede o log e o balde, mas é a escolha de muita produção (Cloudflare) quando o log não cabe.
- **Leaky bucket** (fila que esvazia a taxa constante): suaviza a saída, mas enfileira. O RF-04 pede rejeitar, não enfileirar. Na versão "medidor", sem fila, o leaky bucket equivale ao token bucket.
- **GCRA** (generic cell rate algorithm): o mesmo comportamento do token bucket guardando um único número, o "instante teórico de chegada", sem `double`. Seria a forma de eliminar a tolerância de ponto flutuante. Ficou o token bucket porque o EC descreve o estado `{ tokens, last_refill }`, que é o que o Lua da Etapa 3 vai manipular.
- **Uma interface com o estado separado do algoritmo** (algoritmo puro + store), já pensando no Redis. Seria antecipar a Etapa 3. A interface atual é só o que o filtro precisa.

## Experimentos

Ambiente das medições: Apple M2 (8 núcleos), Docker Desktop com 8 CPUs e 7,7 GB, k6 no mesmo host. Os números servem para comparar etapas na mesma máquina.

### 1. Lab do curso: limite de 10/min, a 11ª recebe 429

```bash
RATE_LIMIT=10 ALGORITHM=<algoritmo> docker compose up -d
docker compose run --rm k6 run /scripts/lab-10-per-minute.js
```

Nos três algoritmos, para cliente logado e anônimo: 10 passam, a 11ª leva `429`, e chegam 10 ao upstream. O que muda é o `Retry-After` da 11ª:

| Algoritmo | `Retry-After` da 11ª | Por quê |
|---|---|---|
| fixed window | 56 | faltavam 56 s para a virada do minuto |
| sliding log | 60 | as 10 aceitas foram no mesmo segundo; a mais antiga sai em 60 s |
| token bucket | 6 | a próxima ficha chega em 60/10 = 6 s |

### 2. Borda da janela

```bash
RATE_LIMIT=10 ALGORITHM=<algoritmo> [TB_CAPACITY=20] docker compose up -d
docker compose run --rm k6 run /scripts/window-edge.js
```

Duas rodadas de 20 requisições, cada uma com um cliente novo: 20 seguidas no segundo 30, e depois 10 no segundo 59,3 e 10 no segundo 00,1.

| Algoritmo | Meio do minuto | Borda | Entre a 1ª e a última permitida, na borda |
|---|---|---|---|
| fixed window (Etapa 1) | 10 | **20** | 825 ms |
| sliding log | 10 | **10** | 29 ms |
| token bucket, capacidade 10 | 10 | **10** | 28 ms |
| token bucket, capacidade 20 | 20 | 20 | 822 ms |

- **Antes/depois:** com limite de 10 por minuto, o fixed window deixou passar 20 em 0,8 s. O sliding log e o token bucket deixaram passar 10.
- No token bucket, o que passa depende da capacidade, não da virada do minuto. Com capacidade 20, passam 20 no meio do minuto também. Isso é a rajada configurada, não um defeito: o operador escolheu aceitar 20 de uma vez. No fixed window, a rajada de 20 acontece sem ninguém ter escolhido, e só na virada.

### 2b. O cliente que obedece o Retry-After

```bash
RATE_LIMIT=10 ALGORITHM=<algoritmo> docker compose up -d
docker compose run --rm k6 run /scripts/obedient-client.js
```

Um cliente manda requisições sem parar, durante 130 s. Ao levar `429`, ele dorme exatamente o `Retry-After`.

| Algoritmo | Permitidas | `429` | `429` logo depois de esperar | Instantes das permitidas (s) |
|---|---|---|---|---|
| fixed window | 30 | 3 | **0** | 10 em 0, 10 em 55, 10 em 114 |
| sliding log | 30 | 3 | **0** | 10 em 0, 10 em 60, 10 em 120 |
| token bucket | 31 | 22 | **0** | 10 em 0, depois uma a cada 6 s (6, 12,1, 18,1, ...) |

- **O `Retry-After` está certo nos três:** quem obedece nunca levou dois `429` seguidos.
- A forma do tráfego que chega ao upstream muda. O fixed window e o sliding log entregam degraus de 10 por minuto. O token bucket entrega a rajada inicial e depois um fluxo constante, que é mais fácil para o upstream absorver.
- O sliding log, com um cliente que dispara rajadas, também entrega degraus. As 10 aceitas no mesmo instante saem da janela juntas, 60 s depois. Ele garante "no máximo 10 em qualquer intervalo de 60 s", e não "espalhadas".
- Os 22 `429` do token bucket não são desperdício do servidor: cada um custa uma operação no mapa e diz ao cliente exatamente quando voltar (6 s).

### 3. Memória por algoritmo (versão em memória)

```bash
cd backend
./mvnw -q -pl gateway test -Dtest=MemoryExperiment -Dexperiment=memory -Dsurefire.failIfNoSpecifiedTests=false
```

São 100 mil clientes com limite de 100. A medida é o heap da JVM depois de GCs, antes e depois de encher o limiter, sem contar as chaves (`"user:123"`, iguais em qualquer algoritmo).

| Requisições aceitas por cliente | Fixed window | Sliding log | Token bucket |
|---|---|---|---|
| 1 | 6,7 MB (66 B/cliente) | 11,1 MB (110 B) | 7,1 MB (70 B) |
| 10 | 6,2 MB (62 B) | 20,7 MB (206 B) | 7,0 MB (70 B) |
| 100 (log cheio) | 6,2 MB (62 B) | **110,5 MB (1.104 B)** | 7,0 MB (70 B) |

- O fixed window e o token bucket são constantes: a entrada do mapa (~32 B) mais um registro de dois números (~24–32 B).
- O sliding log cresce com as requisições: 8 bytes por instante, mais a folga do array que dobra (128 posições para 100). Com o log cheio, ele ocupa 18× o espaço do fixed window.
- Na escala do curso, 10 milhões de clientes com o log cheio ocupariam ~11 GB na JVM, contra ~700 MB do token bucket. É a conta do EC (25 GB de sorted sets no Redis contra 500 MB), aqui medida.
- A Etapa 3 repete a medida no Redis, com `MEMORY USAGE`.

### 4 e 5. Linha de base: rajada concorrente de um cliente

```bash
ALGORITHM=<algoritmo> docker compose up -d       # 100/min
docker compose run --rm k6 run /scripts/concurrent-burst.js
```

São 500 requisições concorrentes do mesmo cliente. Chegaram ao upstream:
- fixed window: **100**;
- sliding log: **100**;
- token bucket: **101 e 102**, em duas rodadas.

O token bucket não vazou. A rajada leva ~1,1 s, e nesse tempo entram 1,67 × 1,1 ≈ 2 fichas. O script calcula esse teto (capacidade + refill durante a rajada) e confere contra ele. Com um gateway, os três são exatos. A Etapa 3 mostra o que acontece com três.

### 7. Linha de base: custo do gateway, por algoritmo

```bash
ALGORITHM=<algoritmo> docker compose up -d
docker compose run --rm -e RATE=2000 k6 run /scripts/gateway-overhead.js
```

Mesmo método da Etapa 1: 2.000 req/s, 30 s de aquecimento descartado, 60 s direto no upstream e 60 s pelo gateway, com 100 mil usuários sorteados. Não houve nenhum `429` nem falha.

| Algoritmo | Direto p50 / p99 | Gateway p50 / p99 | Acrescentado p50 / p99 | Clientes no mapa no fim |
|---|---|---|---|---|
| fixed window (Etapa 1) | 0,18 / 0,50 ms | 0,36 / 1,66 ms | +0,18 / +1,16 ms | 52.977 |
| fixed window | 0,19 / 0,51 ms | 0,36 / 1,20 ms | +0,17 / +0,69 ms | 65.657 |
| sliding log | 0,19 / 0,48 ms | 0,36 / 0,90 ms | +0,17 / +0,42 ms | 69.978 |
| token bucket | 0,19 / 0,81 ms | 0,36 / 2,09 ms | +0,17 / +1,28 ms | 10.320 |

- **O algoritmo não aparece na latência.** O p50 acrescentado é o mesmo nos três (+0,17 ms): é o salto de rede extra do proxy. Uma operação num mapa em memória custa microssegundos, qualquer que seja o algoritmo.
- O p99 varia entre rodadas mais do que entre algoritmos. Na rodada do token bucket, o caminho direto também piorou (0,81 ms contra ~0,50 nas outras), sinal de ruído da máquina (GC, k6 disputando CPU) e não do algoritmo.
- O "clientes no mapa" mostra a limpeza agressiva do token bucket: 6× menos estado guardado com a mesma carga.

## Linha de base para as próximas etapas

| Medida | Etapa 1 | Etapa 2 | Quem muda |
|---|---|---|---|
| Passam na borda da janela (limite 10) | 20 | 10 (sliding log e token bucket com capacidade 10) | — |
| `429` seguidos para quem obedece o `Retry-After` | não medido | 0 nos três | — |
| Memória por cliente com 100 aceitas | ~62 B (fixed) | 62 / 1.104 / 70 B | Etapa 3 (no Redis) |
| Rajada de 500, limite 100, **1 gateway** | 100 | 100 / 100 / 101–102 | Etapa 3: 3 gateways em memória deixam passar até 3× |
| Latência acrescentada p50 | +0,18 ms | +0,17 ms | Etapas 3 e 4 (ida ao Redis) |
