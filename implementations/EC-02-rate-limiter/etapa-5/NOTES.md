# EC-02 — Etapa 5: otimizações de grande escala

## O que foi feito

A Etapa 4 deixou o limiter correto e com modo de falha por regra, mas com dois custos que crescem com a escala:
- **uma ida ao Redis por requisição, inclusive as recusadas.** Um script que martela o login a 200 req/s, já bloqueado, custava 200 scripts Lua por segundo no Redis. Um Redis faz ~100 mil ops/s: o limiter é o que satura primeiro.
- **um Redis só**: o teto de capacidade de uma máquina e, quando cai, todos os clientes degradam de uma vez.

Esta etapa faz as duas otimizações do EC:

| O quê | Onde | Teste |
|---|---|---|
| **Contador local sincronizado** (a abordagem descrita para a Stripe): regras `sync: periodic` decidem numa cópia do balde no gateway e mandam o gasto ao Redis a cada 200 ms | `LocalSyncedBuckets`, `token_bucket_sync.lua`, `SyncScheduler` | `LocalSyncedBucketsTest` (8), `ThreeGatewaysTest.periodicRuleIsLooseBetweenSyncs...`, `GatewayApiTest.aPeriodicRuleIsDecidedInTheGateway` |
| **Dívida:** o que passou a mais entre dois acertos vira saldo negativo no Redis (teto: −capacidade) e bloqueia o cliente até o refill pagar | `token_bucket_sync.lua` | `LocalSyncedBucketsTest.betweenSyncs...`, `...inTheLongRunTheDebtKeepsTheAverageAtTheRuleRate` |
| **Cliente bloqueado é recusado sem ir ao Redis** (regras `every-request`), até o instante exato da próxima ficha | `BlockedClients` | `GatewayApiTest.aBlockedClientIsRejectedLocallyUntilItsNextTokenArrives` |
| **Sharding:** 3 Redis, cliente → `CRC32(cliente) % 3`; todos os baldes de um cliente no mesmo shard | `RedisShards` | `RedisShardsTest` (4), `ThreeGatewaysTest` (com 2 shards), `RedisOutageTest` |
| **Falha isolada por shard:** só os clientes do shard que caiu degradam | `RedisShards.call` (saúde por shard) | `RedisOutageTest.redisFrozenOnlyTheClientsOfThatShardDegrade` |
| **`failure-mode: local`:** com o Redis fora, as regras periodic continuam limitando no balde local, em vez de deixar passar tudo | `LocalSyncedBuckets`, `RateLimitRules` (validação) | `LocalSyncedBucketsTest.withRedisFrozen...`, `RedisOutageTest` |

Regras do `rules.yml` nesta etapa:

| Regra | Capacidade | `sync` | `failure-mode` | Por quê |
|---|---|---|---|---|
| `login` | 5/min | `every-request` | `closed` | 5 fichas: errar por 3 gateways × 5 seria triplicar o limite de tentativas de senha |
| `create-link` | 100/min | `every-request` | `open` | é o critério da Etapa 3 (500 concorrentes → exatamente 100) |
| `read-link` | 10.000/min | `periodic` | `local` | o tráfego mais pesado; algumas dezenas de leituras a mais não importam num limite de 10.000 |
| `default` | 100/min | `every-request` | `open` | o RF-03 |

Métricas novas ou mudadas:
- `ratelimit_redis_calls_total{shard, op, rule}`, com `op` = `acquire` (decisão no Redis), `first-contact` ou `sync`. É o número que a etapa reduz;
- `ratelimit_decisions_total{rule, decision, where}`: `where` = `redis`, `local` (decidido sem ir ao Redis) ou `none` (fail-open/closed);
- `ratelimit_decision_duration_seconds{source, result}`, com `source` = `redis` ou `local`;
- `ratelimit_store_errors_total{shard, reason}` e `ratelimit_buckets_tracked{shard}`, agora por shard;
- `ratelimit_local_buckets` (cópias locais), `ratelimit_blocked_clients` (bloqueios guardados) e `ratelimit_sync_duration_seconds` (uma rodada de acertos).

Headers novos: `X-RateLimit-Decided-By: redis | local` e `X-RateLimit-Degraded: local` (leitura decidida no balde local com o shard fora).

**O que mudou por baixo:** o gateway não usa mais o starter de Redis do Spring Boot, que monta uma conexão só. `RedisShards` monta uma por shard com o Spring Data Redis e o Lettuce, com as mesmas opções da Etapa 4 (timeout de 50 ms, `REJECT_COMMANDS`, reconexão de 10 ms a 1 s). A configuração passou de `spring.data.redis.*` para `gateway.redis.shards` e `gateway.redis.timeout`.

## Como funciona o contador local

Cada gateway guarda, para cada (regra, cliente) visto há pouco, uma cópia do balde: saldo, instante do saldo e gasto pendente.

1. **Primeiro contato.** O gateway não conhece o cliente e manda ao Redis um script que decide esta requisição e devolve o saldo global. Sem isso, um cliente bloqueado em um gateway ganharia um balde cheio no gateway seguinte.
2. **Cliente frequente.** As requisições seguintes são decididas na cópia, com o mesmo cálculo do script Lua (refill contínuo), sob o lock da cópia. Cada permitida soma 1 ao gasto pendente.
3. **Acerto, a cada 200 ms.** Um thread manda o gasto pendente de cada cópia ao Redis (`token_bucket_sync.lua`). O script desconta esse gasto do balde global e devolve o saldo, que já inclui o que os outros gateways gastaram. A cópia passa a valer esse saldo, menos o que entrou enquanto a chamada estava no ar.
4. **Cliente que sumiu.** Uma cópia sem gasto pendente e sem acerto há 5 intervalos (1 s) é descartada. A próxima requisição desse cliente volta ao passo 1. A cópia nunca fica velha: ou foi acertada há menos de 1 s, ou não existe.

O saldo do Redis **pode ficar negativo**. Se três gateways gastaram 100 cada num balde de 100, as 300 requisições já foram atendidas e não há como desfazê-las. O saldo vai a −200 e o cliente fica bloqueado até o refill pagar a dívida. Assim o limite fica frouxo no curto prazo e exato na média do longo prazo.

## Como rodar

```bash
cd implementations/EC-02-rate-limiter/etapa-5
docker compose up -d --build                         # 3 gateways, 3 Redis, acertos de 200 ms

# leitura: decidida no gateway
curl -si localhost:10280/api/links/abc -H 'X-User-Id: alice' | grep -i x-ratelimit
# login: 5 passam; a 6ª e as seguintes são 429, e depois do primeiro 429 cada gateway recusa sozinho
for i in $(seq 9); do curl -s -o /dev/null -D - -X POST localhost:10280/api/login -H 'Content-Type: application/json' \
  -H 'X-User-Id: alice' -d '{"username":"a","password":"b"}' | grep -i decided-by; done

# em que shard mora cada cliente
for r in redis-0 redis-1 redis-2; do echo "$r: $(docker compose exec -T $r redis-cli --scan --pattern 'rl:*' | tr '\n' ' ')"; done

docker compose stop redis-1                          # só os clientes do shard 1 degradam
docker compose start redis-1
docker compose down
```

| Variável do `up` | Padrão | Uso |
|---|---|---|
| `SHARDS` | `redis-0:6379,redis-1:6379,redis-2:6379` | `SHARDS=redis-0:6379` roda com um Redis só |
| `SYNC_INTERVAL` | `200ms` | intervalo dos acertos das regras periodic |
| `REDIS_TIMEOUT` | `50ms` | como na Etapa 4 |

Portas: `redis-0` em 10279, `redis-1` em 10281 e `redis-2` em 10282. O sufixo 80 é a entrada, e os gateways não são publicados, então 81 e 82 estão livres (ver o comentário no compose).

Testes: `cd backend && ./mvnw test`. Precisam de Docker, porque o Testcontainers sobe os Redis. São 67:
- 62 no gateway: `ClientIdentifierTest` (11), `GatewayApiTest` (15), `LocalSyncedBucketsTest` (8), `RateLimitRulesTest` (9), `RedisOutageTest` (4), `RedisShardsTest` (4), `RedisTokenBucketTest` (9) e `ThreeGatewaysTest` (2);
- 5 no upstream.

O `LocalSyncedBucketsTest` simula três gateways (três `LocalSyncedBuckets` sobre o mesmo Redis), com relógio e acertos controlados à mão. O `ThreeGatewaysTest` sobe três gateways de verdade, com dois shards e acertos reais de 200 ms.

## Decisões

**Contador local por regra, não para tudo.** O contador local erra por até N × o saldo entre dois acertos. No login (5 fichas), isso é triplicar as tentativas de senha. Na leitura (10.000), são algumas dezenas a mais. Por isso o `sync` é escolhido por regra, como o modo de falha da Etapa 4. A decisão tem o mesmo formato: quanto um erro custa nesta rota?

**Dívida com teto de uma capacidade.** Sem a dívida, o excesso entre acertos seria perdoado a cada intervalo, e um abusador nos três gateways conseguiria até 3 × a taxa para sempre. Com dívida sem teto, um Redis fora por minutos (gateways decidindo sozinhos e acumulando gasto pendente) bloquearia clientes legítimos por minutos depois da volta. O teto em −capacidade limita o castigo a pouco mais de um balde de refill: ~1 min nas regras N/min.

**O primeiro contato decide no Redis.** Na primeira versão, o primeiro contato só lia o saldo, e a requisição ia no acerto seguinte. O Experimento 8 mostrou o problema: o cliente que aparece uma vez custava **2** idas ao Redis (ler e acertar), o dobro da Etapa 4. Agora o script do primeiro contato também gasta a ficha (`ARGV[5] = 1`). Quem aparece uma vez custa uma ida, como antes, e quem volta custa quase nada.

**A cópia vive 1 s sem acerto.** Uma cópia de um cliente que sumiu teria um saldo cada vez mais velho, porque os outros gateways continuam gastando. Descartá-la depois de 5 intervalos sem gasto pendente garante que o gateway só decide localmente com informação de menos de 1 s. Também limita a memória: só ficam os clientes ativos agora (100 cópias com 100 usuários, 719 com 100 mil).

**O bloqueio local (`BlockedClients`) é exato; a cópia local não.** Num balde sem fichas, nenhum gateway devolve fichas. As outras requisições do cliente só gastam, e a próxima ficha chega no instante que o Redis calculou. Recusar antes disso sem perguntar dá a mesma resposta que o Redis daria. Por isso as regras every-request continuam exatas e mesmo assim deixam de pagar pelas recusas. Cada gateway aprende o bloqueio por conta própria, na primeira recusa que vê: com 3 gateways, ~3 idas ao Redis por janela de bloqueio em vez de uma por requisição.

**Sharding pelo cliente, com módulo.** Hashear o cliente, e não a chave `regra:cliente`, põe todos os baldes de um cliente na mesma instância. Um shard fora afeta ~1/3 dos clientes por inteiro, em vez de afetar 1/3 das rotas de todos. O script continua atômico porque toca uma chave de um shard. O módulo remapeia ~3/4 dos clientes quando N vai de 3 para 4 (`RedisShardsTest.changingTheShardCountMovesMostClients`). Isso seria grave num cache (EC-05, consistent hashing). Aqui o estado é descartável: o cliente remapeado chega a um shard sem o balde dele e começa com o balde cheio, uma vez.

**CRC32, e não `String.hashCode`.** Os três gateways precisam escolher o mesmo shard. Qualquer hash determinístico serve; o CRC32 está no JDK, é rápido e espalha bem (30 mil clientes: cada shard com 33% ± 5% no teste e 32,9–33,6% no Experimento 8).

**`failure-mode: local` só com `sync: periodic`, e obrigatório nela.** Uma regra periodic sem o Redis continua com a cópia local de qualquer jeito: chamar isso de `open` ou `closed` seria mentir no arquivo. E uma regra every-request não tem cópia local para usar. A validação recusa as duas combinações na partida.

**Um shard que falha na rodada de acertos é pulado no resto dela.** Com o Redis travado, cada acerto espera os 50 ms do timeout; mil cópias levariam 50 s numa rodada só. O gasto delas fica pendente para a próxima.

**Os testes de API rodam sem acertos em segundo plano** (`sync-interval=1h`). O relógio do teste fica parado e salta; um acerto no meio de um salto mudaria a conta, e o teste ficaria instável. Os acertos são testados onde são o assunto: à mão no `LocalSyncedBucketsTest`, e de verdade no `ThreeGatewaysTest`.

## Trade-offs

| | `every-request` (Etapa 4 + bloqueio local) | `periodic` (contador local) |
|---|---|---|
| Idas ao Redis | 1 por requisição permitida; ~0 para quem está bloqueado | ~1 por intervalo por cliente ativo por gateway; 1 por requisição para quem aparece pouco |
| Decisão | ~130 µs (uma ida ao Redis) | ~1 µs (um mapa e um lock) |
| Precisão | exata | até N × o saldo entre dois acertos; exata na média do longo prazo |
| Redis fora | `open` ou `closed` | balde local por gateway (até N × mais frouxo) |
| Bom para | limites pequenos e caros de errar (login) | limites grandes e tráfego pesado (leitura) |

- **O contador local só economiza para quem volta.** O usuário que lê uma vez a cada ~100 s custa um primeiro contato por requisição, exatamente como na Etapa 4 (Experimento 8, fase `light`: 1,000 por requisição). A economia está nos clientes pesados e abusivos, que são quem custa caro. Para tráfego de cauda longa, o ganho é zero.
- **A rajada de um cliente novo em vários gateways ao mesmo tempo é o pior caso.** Os três leem o balde cheio no primeiro contato e cada um gasta a sua cópia: 300 numa capacidade de 100 (`ThreeGatewaysTest`). A dívida bloqueia o cliente depois, mas as 300 já passaram. Para a leitura, com capacidade de 10.000, seriam até 30.000 numa rajada simultânea de um cliente que ninguém conhecia.
- **O acerto aplica o gasto no instante do acerto, não no da requisição.** Se o balde do Redis estava cheio e o acerto chega 200 ms depois, o refill desses 200 ms é perdido (o balde já estava no teto). O erro vai para o lado mais restrito e é de no máximo taxa × intervalo: 33 fichas na leitura.
- **Um acerto que estourou o timeout pode ser cobrado duas vezes.** O `EVALSHA` já estava no socket; quando o Redis destrava, ele roda. O gateway, sem saber, manda o mesmo gasto de novo no acerto seguinte. Escolhi o risco de cobrar duas vezes (no máximo até o teto da dívida) em vez do risco de não cobrar (descartar o pendente a cada timeout deixaria o gasto da queda passar de graça). Tornar o acerto idempotente pediria um número de sequência por (gateway, chave) guardado no Redis.
- **O gasto dos últimos ≤ 200 ms se perde quando um gateway para.** O agendador é encerrado sem um último acerto. Nas regras periodic, isso afrouxa o limite em até um intervalo por deploy.
- **Com o shard travado, o primeiro contato ainda paga os 50 ms.** Só os clientes que o gateway já conhecia são decididos na hora (Experimento 6, `pause`: p50 de 51 ms nas leituras degradadas, porque 100 mil usuários sorteados são quase todos primeiro contato). Pular o Redis depois de N falhas é um circuit breaker: EC-17.
- **Com o Redis fora, o cliente novo de uma regra periodic ganha um balde cheio.** Para quem aparece uma vez, isso equivale a fail-open. O teto local só segura quem insiste, mas é justamente esse cliente que abusa.

## Alternativas descartadas

- **Dividir o saldo entre os gateways** (cada um pode gastar saldo/N entre acertos): o pior caso passaria a ser exato, mas cada gateway precisaria saber quantos gateways existem agora, e um cliente que só bate num gateway ficaria com 1/N do limite. A dívida resolve o longo prazo sem saber N.
- **Contador local também no login:** ver Decisões. Com 5 fichas e 3 gateways, o erro é do tamanho do limite.
- **Acerto em pipeline** (todos os acertos de um shard numa ida de rede): reduziria as idas de rede do thread de acerto, mas não o número de scripts executados, que é o que custa CPU no Redis. Com a escala do laboratório, uma rodada leva ~0,1 ms por cópia com gasto pendente.
- **Redis Cluster** em vez de sharding no cliente: o Cluster faz o mesmo hash por chave (com hash tags `{cliente}` para manter os baldes juntos) e ainda move slots sem remapear tudo. Ficou de fora porque o EC pede o sharding como conceito, e aqui ele cabe em `RedisShards.index`.
- **Consistent hashing:** ver Decisões. O estado é descartável, e o assunto fica no EC-05.
- **Fail-open nas leituras com o Redis fora** (a Etapa 4): o balde local é um limite de verdade durante a queda, ainda que por gateway. Era o que a Etapa 4 deixava como pendência ("um contador local por gateway que valha como teto grosseiro").

## Experimentos

Mesmo ambiente das etapas anteriores: Apple M2 (8 núcleos), Docker Desktop com 8 CPUs, k6 no mesmo host. **Atenção:** um container de outro projeto (`postgres-lab-ollama`) roda de vez em quando a ~800% de CPU. As medidas de latência abaixo foram feitas com ele ocioso (conferido antes e depois de cada rodada). As rodadas feitas com ele ativo foram descartadas: o p99 direto no upstream foi de 0,6 ms para 6–10 ms. O "antes" é a Etapa 4 de pé, medida com os mesmos scripts e na mesma sessão.

### 8. Idas ao Redis por requisição (novo)

```bash
./load/redis-calls.sh                                  # Etapa 5
PROJECT=ec02-etapa4 ./load/redis-calls.sh              # antes, com a Etapa 4 de pé
```

Quatro fases de 30 s. Para cada uma, o script zera as estatísticas de comandos dos Redis (`CONFIG RESETSTAT`), roda o k6 e soma as chamadas de `EVALSHA`/`EVAL` de todos os shards. A contagem vem do próprio Redis, e vale igual para as duas etapas.

| Fase | Requisições | Etapa 4: scripts no Redis | Etapa 5: scripts no Redis | Por requisição (4 → 5) |
|---|---|---|---|---|
| `heavy`: 20 usuários lendo a 50 req/s cada | 29.858 | 29.797 | 8.202 | 1,00 → **0,27** |
| `light`: 1.000 req/s de 100 mil usuários | 30.001 | 30.001 | 30.001 | 1,00 → 1,00 |
| `login`: 1 script tentando login a 200 req/s | 6.001 | 6.001 | **17** | 1,00 → **0,003** |
| `abuser`: 1 script lendo a 1.000 req/s | 30.001 | 30.001 | **361** | 1,00 → **0,012** |

Quanto passou:

| Fase | Etapa 4 | Etapa 5 | Exato |
|---|---|---|---|
| `login` | 7 | 7 | 5 + 30 s × 5/min = 7,5 |
| `abuser` | 15.000 | 15.002 (1ª versão: 15.018) | 10.000 + 30 s × 166,7/s = 15.000 |

- **O abusador deixou de custar.** Na Etapa 4, as 5.994 recusas do login custaram 5.994 scripts. Agora custam 17 no total: as 7 permitidas, mais ~3 por janela de bloqueio (cada gateway aprende o bloqueio na primeira recusa que vê). O leitor abusivo caiu de 30.001 para 361 (um acerto a cada 200 ms em cada gateway, por 30 s, dá 450 no máximo).
- **E quase não ganhou nada por isso.** O leitor abusivo levou 2 leituras a mais que o exato em 15.000 (0,01%). A dívida devolveu o que os três gateways deixaram passar entre acertos.
- **O cliente pesado custa um acerto por intervalo.** 20 usuários a 50 req/s dão ~3,3 requisições por intervalo de 200 ms em cada gateway: ~1 acerto a cada 3,3 requisições, ou 0,27.
- **O cliente de cauda longa não ganha nada**, e na primeira versão perdia: 59.889 scripts (2,00 por requisição), porque o primeiro contato só lia e o acerto vinha depois. Corrigido fazendo o primeiro contato decidir no Redis (ver Decisões).
- **O sharding espalhou por igual:** na fase `light`, os 30.001 scripts foram 9.877 / 10.085 / 10.039 entre os três Redis (32,9% a 33,6%). Nas fases de um cliente só, tudo cai num shard, como devia.

### 7. Custo do limiter: p50/p99

```bash
docker compose run --rm -e RATE=2000 k6 run /scripts/gateway-overhead.js              # 100 mil usuários
docker compose run --rm -e RATE=2000 -e USERS=100 k6 run /scripts/gateway-overhead.js # 100 usuários
```

Mesmo método da Etapa 4: 2.000 req/s, 30 s de aquecimento descartado, 60 s direto no upstream e 60 s pela entrada, `GET /api/links/{code}` (regra `read-link`, periodic na Etapa 5). Nenhum `429` e nenhum timeout do Redis em nenhuma rodada.

| | Direto p50 / p99 | Pela entrada p50 / p99 | Acrescentado p50 | Decisão p50 / p99 | Idas ao Redis por decisão |
|---|---|---|---|---|---|
| Etapa 4, 100 mil usuários | 0,19 / 0,80 ms | 0,59 / 5,1 ms | +0,40 ms | 127 / 780–980 µs | 1 |
| Etapa 5, 100 mil usuários | 0,19 / 0,59 ms | 0,58 / 1,66 ms | +0,39 ms | 139 / 311 µs | 1,000 |
| Etapa 4, 100 usuários | 0,20 / 1,08 ms | 0,59 / 4,9 ms | +0,39 ms | 127 / 880–950 µs | 1 |
| Etapa 5, 100 usuários | 0,21 / 0,54 ms | 0,43 / 1,29 ms | **+0,22 ms** | **1 / 2–3 µs** | **0,54** |

- **Com 100 usuários, a decisão sai do caminho da requisição.** A decisão foi de 127 µs (uma ida ao Redis) para 1 µs (um mapa e um lock). O que o gateway acrescenta caiu de +0,39 ms para +0,22 ms; o resto é o proxy (nginx → gateway → upstream).
- **Com 100 mil usuários, nada muda,** e é o esperado. Cada usuário faz uma requisição a cada ~50 s, sempre num primeiro contato: 1,000 ida ao Redis por decisão, como na Etapa 4. As 1.297 chamadas de acerto (0,7%) são os poucos usuários sorteados duas vezes em menos de 1 s no mesmo gateway.
- **Com 100 usuários ainda são 0,54 idas por decisão, e não ~0.** Cada usuário faz 20 req/s, ~6,7 por gateway, ~1,3 por intervalo de 200 ms: quase todo intervalo tem gasto pendente e gera um acerto. A economia cresce com a frequência do cliente (0,27 na fase `heavy` do Experimento 8, 0,012 para o abusador).
- **O p99 pela entrada não dá para comparar.** Na Etapa 4 ele ficou em 4,9–5,1 ms, e na Etapa 5 em 1,3–1,7 ms. Mas a rodada de 100 mil usuários da Etapa 4 teve 786 timeouts do Redis (fail-open) e 7.863 iterações descartadas pelo k6, sinal de um travamento da máquina no meio da fase. O container do outro projeto estava ocioso antes e depois da rodada, mas não foi vigiado durante. Nas medições da própria Etapa 4, o p99 pela entrada variou de 2,4 a 6,6 ms entre rodadas. Só comparo as medianas, que são estáveis entre rodadas (+0,38–0,42 ms em todas as rodadas com decisão no Redis).
- As cópias locais no gateway-1 no fim: 719 com 100 mil usuários (os vistos no último segundo) e 100 com 100.

### 6. Um Redis cai no meio do tráfego

```bash
./load/redis-outage.sh stop        # derruba o redis-1 (o padrão)
./load/redis-outage.sh pause
```

Mesmo tráfego da Etapa 4: 300 req/s (login 30, criar 30, ler 240), 100 mil usuários sorteados, 20 s normais, 20 s com o `redis-1` fora, 20 s depois. Agora uma resposta é **degradada** quando não tem `X-RateLimit-Remaining` ou quando vem com `X-RateLimit-Degraded`.

| | Etapa 4, `stop` (o Redis único) | Etapa 5, `stop` redis-1 | Etapa 5, `pause` redis-1 |
|---|---|---|---|
| Respostas degradadas (de ~6.000 na janela) | **6.204** (todas) | **2.009** (33%) | **2.046** (34%) |
| Login degradado | `503` × 620 | `503` × 172 | `503` × 203 |
| Criar link degradado | `201` × 620 (fail-open) | `201` × 201 (fail-open) | `201` × 204 |
| Ler link degradado | `200` × 4.964 (fail-open, **sem limite**) | `200` × 1.636 (**balde local**) | `200` × 1.639 (balde local) |
| p50 das degradadas | 0,7–1,5 ms | 0,7–1,7 ms | 51–52 ms |
| p50 / p99 das normais | — | 1,1–1,9 / 3–4 ms | 1,2–1,9 / 2–3 ms |
| `/health` | `200` | `200` | `200` |

- **Antes, o Redis fora degradava todos os clientes.** Agora degrada um terço: só os clientes que moram no `redis-1`. Os outros dois terços nem percebem: mesma latência, mesmo limite.
- **As leituras degradadas continuam limitadas.** Na Etapa 4 elas passavam em fail-open, sem limite. Agora o balde local de cada gateway decide. É um limite por gateway (até 3 × mais frouxo), mas existe. Com 100 mil usuários sorteados, ninguém chegou perto dele; o teto só aparece para quem insiste.
- **Com `pause`, a leitura degradada leva 51 ms**, e não microssegundos. Quase toda leitura de 100 mil usuários sorteados é o primeiro contato de alguém, que precisa do Redis e espera o timeout antes de cair no balde local cheio. Só os clientes já conhecidos são decididos na hora (ver Trade-offs).
- O login continua fail-closed. A pendência da Etapa 4 ("contador local como teto durante a queda") foi resolvida para as rotas periodic. No login, ela ficou de fora de propósito: com 5 fichas, o teto por gateway seria 15 tentativas.

### 5. Rajada de 500 com a regra `create-link` (regressão)

```bash
docker compose run --rm k6 run /scripts/concurrent-burst.js
```

| Rodada | Chegaram ao upstream | Permitidas por gateway | Fail-open |
|---|---|---|---|
| 1 | 100 | 34 / 13 / 53 | 0 |
| 2 | 100 | 35 / 35 / 30 | 0 |
| 3 | 100 | 30 / 37 / 33 | 0 |

Com o estado em 3 shards e as regras every-request, o critério da Etapa 3 continua valendo: os pedidos de um cliente caem todos no mesmo shard, e o script Lua os serializa. A mesma rajada numa regra periodic deixa passar 300 (`ThreeGatewaysTest`, medido 3 vezes: 300, 300, 300), e depois disso o cliente fica com dívida de −100.

## Linha de base

| Medida | Etapa 4 | Etapa 5 |
|---|---|---|
| Idas ao Redis por requisição: abusador bloqueado no login | 1,00 | **0,003** |
| Idas ao Redis por requisição: leitor abusivo | 1,00 | **0,012** |
| Idas ao Redis por requisição: cliente pesado (50 req/s) | 1,00 | **0,27** |
| Idas ao Redis por requisição: cauda longa (1 req a cada ~100 s) | 1,00 | 1,00 |
| Leituras permitidas ao abusador em 30 s (exato: 15.000) | 15.000 | 15.002 |
| Rajada simultânea de cliente novo, capacidade 100, 3 gateways | 100 | 100 (every-request) / **300** (periodic) |
| Decisão p50, cliente frequente | 127 µs | **1 µs** |
| Clientes afetados com um Redis fora | todos | **1/3** |
| Leitura com o Redis fora | fail-open, sem limite | balde local por gateway |
