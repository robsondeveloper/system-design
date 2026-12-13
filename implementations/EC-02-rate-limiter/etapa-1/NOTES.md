# EC-02 — Etapa 1: fixed window em memória, um gateway

## O que foi feito

Dois serviços Spring Boot num projeto Maven com um módulo por serviço (`backend/gateway`, `backend/upstream`):

- **Upstream fictício** com as três rotas do EC: `POST /api/login`, `POST /api/links`, `GET /api/links/{code}`. Não tem lógica de verdade. Conta o que **chega** até ele em `upstream_requests_total{route}`.
- **Gateway** na porta de entrada (`localhost:10280`):
  - `RateLimitFilter`: filtro do servlet que decide antes de qualquer trabalho. Permitida, segue para o proxy; excedida, `429` na hora.
  - `FixedWindowRateLimiter`: um contador por cliente num `ConcurrentHashMap`, zerado quando o relógio entra num minuto novo.
  - `ClientIdentifier`: `user:<X-User-Id>` para logados, `ip:<IP da conexão>` para anônimos.
  - `ProxyController`: encaminha método, caminho, query, headers e corpo, e devolve a resposta do upstream como veio.
- **Métricas em `/metrics`** (o gateway não limita o próprio `/metrics` e `/health`):
  - `ratelimit_decisions_total{decision="allowed"|"rejected"}`
  - `ratelimit_clients_tracked`: clientes com estado no mapa, que é a memória que o limiter ocupa
  - `gateway_upstream_failures_total`: upstream fora do ar, respondido com `502`
  - no upstream, `upstream_requests_total{route}`

| Requisito | Onde | Teste |
|-----------|------|-------|
| RF-01 gateway que encaminha | `ProxyController` | `GatewayApiTest.forwardsMethodPathQueryHeadersAndBodyToTheUpstream`, `upstreamErrorStatusIsPassedThrough` |
| RF-02 por conta e por IP | `ClientIdentifier` | `ClientIdentifierTest` (IPs distintos, `X-Forwarded-For` forjado), `GatewayApiTest.loggedUsersAreLimitedByAccount`, `anonymousClientsAreLimitedByIp` |
| RF-03 100/min, configurável | `GatewayProperties`, `application.yml` | os testes rodam com 10/min; `FixedWindowRateLimiterTest.allowsUpToTheLimitThenRejects` |
| RF-04 `429` + `Retry-After`, sem fila | `RateLimitFilter` | `eleventhRequestGets429WithRetryAfterAndNeverReachesTheUpstream`, `FixedWindowRateLimiterTest.resetIsTheEnd...`, `retryAfterIsNeverZero` |
| RF-05 headers `X-RateLimit-*` | `RateLimitFilter` | `allowsUpToTheLimitWithRateLimitHeadersOnEveryResponse` |
| RF-06 regras por endpoint | **fora desta etapa**: é a Etapa 4 | |

## Como rodar

```bash
cd implementations/EC-02-rate-limiter/etapa-1
docker compose up -d --build              # limite padrão: 100/min
RATE_LIMIT=10 docker compose up -d        # o lab do curso

curl -i localhost:10280/api/links/abc -H 'X-User-Id: alice'
# 404 (resposta do upstream) com X-RateLimit-Limit, -Remaining, -Reset
curl -s -X POST localhost:10280/api/links -H 'Content-Type: application/json' -d '{"url":"https://example.com"}'
curl -s localhost:10280/metrics | grep -E '^ratelimit|^gateway'

docker compose down
```

Testes (não precisam de Docker: não há banco nem Redis nesta etapa): `cd backend && ./mvnw test`. São 27 testes. No gateway, unitários do limiter (relógio injetável) e do identificador, e de API contra um upstream de mentira (o `HttpServer` do JDK) que conta o que recebe. No upstream, as três rotas.

Os scripts k6 rodam num container na rede do compose, que alcança o gateway e também o upstream direto:

```bash
docker compose run --rm k6 run /scripts/<script>.js
```

| Variável do `up` | Padrão | Uso |
|------------------|--------|-----|
| `RATE_LIMIT` | `100` | requisições por janela por cliente; `10` nos experimentos 1 e 2 |
| `RATE_WINDOW` | `60s` | tamanho da janela, alinhada ao relógio |

## Decisões

**O limiter é um filtro do servlet, não parte do controller.** Ele roda antes do `DispatcherServlet`. A requisição rejeitada não chega a abrir conexão com o upstream: o excesso é barrado antes de virar trabalho, que é o motivo de o limiter ficar no gateway. O teste do RF-04 confere isso no upstream: 11 enviadas, 10 recebidas.

**Janela alinhada ao relógio, não ao primeiro pedido do cliente.** A janela é `agora − (agora mod 60 s)`: 12:34:00 a 12:34:59. É o "zerado a cada minuto do relógio" do EC, e é o que deixa a borda da janela à vista (experimento 2). A variante com a janela aberta no primeiro pedido de cada cliente tem o mesmo defeito, só que em instantes diferentes para cada um.

**`compute()` do `ConcurrentHashMap` para ler, comparar e incrementar.** Com `get()` seguido de `put()`, duas threads leriam 99, as duas passariam e as duas gravariam 100. O `compute()` trava a entrada da chave enquanto a função roda. É a mesma ideia do script Lua da Etapa 3, com uma diferença: aqui só as threads desta JVM se enfileiram. O teste `concurrentRequestsFromOneClientNeverExceedTheLimit` manda 5.000 tentativas de 32 threads: passam exatamente 100.

**As tentativas rejeitadas também incrementam.** Assim uma única operação atômica decide e conta, sem precisar devolver do `compute()` um "passou ou não". O contador ultrapassa o limite (o abusador de 1M/hora chega a ~17 mil por minuto, longe do estouro de um `int`), mas a decisão é `count <= limit`.

**`X-RateLimit-Reset` em segundos Unix (o instante da virada); `Retry-After` em segundos até lá.** O `Retry-After` tem formato fixo (RFC 9110: segundos ou data). O `X-RateLimit-Reset` não é padrão, e o GitHub e o X usam o instante Unix. O rascunho da IETF (`RateLimit-Reset`) usa segundos restantes, porque o instante depende de o relógio do cliente estar certo. O `Retry-After` arredonda para cima e nunca é 0: com 44,6 s faltando, ele diz 45. Arredondando para baixo, o cliente que obedece voltaria 0,6 s cedo e levaria outro `429`.

**Os headers vão também no `429`.** O RF-05 só pede nas permitidas. No `429`, `Remaining: 0` e o `Reset` não custam nada, e o cliente que lê os headers se regula antes de ser barrado.

**IP da conexão, não `X-Forwarded-For`.** O cliente escreve o que quiser nesse header. O teste `anonymousClientsAreLimitedByIp` forja um `X-Forwarded-For` depois de esgotar o limite e continua levando `429`. Nesta etapa o gateway é a borda, então ele sobrescreve o `X-Forwarded-For` que manda ao upstream. Na Etapa 3, com o nginx na frente, todos os anônimos chegariam com o IP do nginx, e o header passa a valer, mas só quando vem do proxy confiável.

**Limpeza das janelas vencidas a cada 10 s.** Sem ela, o mapa guardaria para sempre cada cliente que passou um dia pelo gateway. O `removeIf` do mapa usa remoção condicional por baixo e não apaga a entrada que outra thread acabou de renovar. No experimento de latência, com 100 mil usuários sorteados, o mapa terminou com 53 mil entradas, não 100 mil: são os clientes da janela atual.

**Upstream fictício, não o EC-01.** O RF-01 aceita os dois. O fictício sobe sem banco e já tem as três rotas que a Etapa 4 vai limitar de formas diferentes. Os experimentos medem o gateway, e um Postgres atrás só somaria ruído à latência do upstream.

**Proxy à mão com `RestClient`, sem o Spring Cloud Gateway.** O proxy cabe numa classe pequena: método, URI já codificada (`build(true)`, senão `%20` vira `%2520`), headers menos os hop-by-hop, corpo, e `exchange()` para repassar 4xx e 5xx em vez de virar exceção. O Spring Cloud Gateway traria o `RedisRateLimiter` pronto, que o `CLAUDE.md` exclui.

## Trade-offs

| | Fixed window em memória |
|---|---|
| Custo por requisição | uma operação no mapa, sem rede: ~0 da latência medida (abaixo) |
| Memória por cliente | ~50 bytes de dados; na JVM, com a chave `String` e a entrada do mapa, ~150 a 200 bytes |
| Precisão | exata dentro de uma janela, mas a borda deixa passar 2 × o limite em ~1 s (experimento 2) |
| Vários gateways | não funciona: cada JVM conta só o que passou por ela (Etapa 3) |
| Gateway reinicia | todos os contadores zeram |
| Rajadas | permite as `limit` de uma vez, no começo de cada janela |

## Alternativas descartadas

- **Fila para o excesso, em vez de `429`.** O RF-04 pede rejeição, e o motivo é de sistema: o abusador continua mandando, a fila cresce sem limite, e o usuário normal espera atrás dele. Rejeitar devolve o custo a quem causou o excesso.
- **`synchronized` no método inteiro.** Também seria correto, mas serializaria todos os clientes numa única trava. O `compute()` trava só a chave (a rigor, o bin do mapa), e clientes diferentes não disputam.
- **Uma `AtomicInteger` por cliente, trocada na virada da janela.** O incremento seria atômico, mas a troca de janela ("é outra janela? então zera") viraria uma segunda operação, com a corrida de volta entre as duas. O `compute()` faz as duas numa só.
- **Sliding window e token bucket.** Ficam para a Etapa 2. Esta etapa precisa mostrar o defeito da borda que eles resolvem.
- **Redis.** Fica para a Etapa 3, depois de mostrar que o estado local quebra com vários gateways.

## Experimentos

Ambiente das medições: Apple M2 (8 núcleos), Docker Desktop com 8 CPUs e 7,7 GB, k6 no mesmo host (disputa CPU com os serviços). Os números servem para comparar etapas na mesma máquina, não como capacidade absoluta.

### 1. Lab do curso: limite de 10/min, a 11ª recebe 429

```bash
RATE_LIMIT=10 docker compose up -d
docker compose run --rm k6 run /scripts/lab-10-per-minute.js
```

O script manda 11 requisições seguidas de um cliente logado e depois de um anônimo. Se faltam menos de 3 s para a janela virar, ele espera a próxima, para as 11 caírem na mesma janela.

**Resultado:** nos dois casos, as 10 primeiras passam com `Remaining` de 9 a 0, e a 11ª leva `429` com `Retry-After: 55`. **Enviadas 11, chegaram ao upstream 10.** O anônimo foi contado pelo IP do container do k6 e não dividiu o contador com o logado, que veio do mesmo IP.

### 2. Borda da janela

```bash
RATE_LIMIT=10 docker compose up -d
docker compose run --rm k6 run /scripts/window-edge.js
```

Duas rodadas de 20 requisições, cada uma com um cliente novo. O script usa o `X-RateLimit-Reset` como relógio, para acertar os segundos do gateway.

| Rodada | Quando | Passaram | Entre a primeira e a última permitida |
|---|---|---|---|
| meio do minuto | 20 seguidas no segundo 30 | **10** de 20 | 25 ms |
| borda | 10 no segundo 59,3 e 10 no segundo 00,1 | **20** de 20 | 826 ms |

**Com limite de 10 por minuto, passaram 20 em menos de 1 segundo.** É o defeito do fixed window: o contador zera de uma vez na virada, e nada lembra que o cliente acabou de gastar o limite. O teste `FixedWindowRateLimiterTest.windowEdgeLetsTwiceTheLimitThroughInOneSecond` registra o mesmo de forma determinística. Na Etapa 2 o sliding window log deve deixar passar 10, e o token bucket depende da capacidade.

### 3. Memória por algoritmo

Fica para as Etapas 2 e 3: o EC mede com `INFO memory` e `MEMORY USAGE` no Redis, que ainda não existe. A referência desta etapa é o `ratelimit_clients_tracked`: um registro por cliente ativo na janela atual, ~150 a 200 bytes cada na JVM.

### 4 e 5. Linha de base: rajada concorrente de um cliente

```bash
docker compose up -d                       # 100/min
docker compose run --rm k6 run /scripts/concurrent-burst.js
```

500 VUs mandam uma requisição cada, ao mesmo tempo, com o mesmo `X-User-Id`.

**Resultado: 100 permitidas, 400 rejeitadas, 100 chegaram ao upstream.** Com um gateway, o contador atômico em memória é exato. É o número que a Etapa 3 vai perder: o mesmo script contra 3 gateways com estado local deve deixar passar até 300 (experimento 4), e com o Redis sem atomicidade, mais de 100 (experimento 5).

### 7. Linha de base: custo do gateway

```bash
docker compose up -d
docker compose run --rm -e RATE=2000 k6 run /scripts/gateway-overhead.js
```

`GET /api/links/{code}` de um link que existe, a 2.000 req/s, em `constant-arrival-rate`. São 30 s de aquecimento descartado batendo nos dois, depois 60 s direto no upstream e 60 s pelo gateway. Pelo gateway, cada requisição vem de um entre 100 mil usuários sorteados: ~1 por usuário por minuto, longe do limite. O que se mede é o custo de passar pelo limiter e pelo proxy.

| Caminho | p50 | p95 | p99 | máx |
|---|---|---|---|---|
| direto no upstream | 0,18 ms | 0,32 ms | 0,50 ms | 7,7 ms |
| pelo gateway | 0,36 ms | 0,57 ms | 1,66 ms | 25 ms |
| **acrescentado** | **+0,18 ms** | +0,25 ms | +1,16 ms | |

- 0 `429` e 0 falhas em 120 mil requisições pelo gateway. No fim, o limiter tinha 52.977 clientes com estado.
- O k6 descartou 595 iterações (0,2%), no aquecimento, quando os dois cenários rodam juntos a 4.000/s.
- **Quase todo o custo é o salto de rede extra, não o limiter.** O gateway é um segundo servidor HTTP: recebe, abre (ou reaproveita) uma conexão com o upstream, copia headers e corpo. A decisão do limiter é uma operação num mapa em memória, na casa dos microssegundos. O p50 dobra porque o caminho passa a ter dois servidores em vez de um. O p99 cresce mais porque são duas JVMs com pausas de GC, e não uma.
- O RNF-02 pede ≤ ~1 ms acrescentado. No p50 sobra folga. Na Etapa 3 o limiter ganha uma ida ao Redis por requisição, e a Etapa 4 repete esta medida para ver quanto ela custa.

## Linha de base para as próximas etapas

| Medida | Etapa 1 | Quem muda |
|---|---|---|
| Requisições que passam na borda da janela (limite 10) | 20 | Etapa 2 (sliding log: 10) |
| Rajada de 500 de um cliente, limite 100, **1 gateway** | 100 | Etapa 3: com 3 gateways em memória, até 300; com Redis e Lua, 100 |
| Latência acrescentada pelo gateway (p50 / p99) | +0,18 ms / +1,16 ms | Etapas 3 e 4 (ida ao Redis) |
| Regras por rota | uma regra para tudo | Etapa 4 |
