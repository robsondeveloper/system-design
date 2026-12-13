# EC-01 — Etapa 4: escalar a geração de IDs

## O que foi feito

Até a Etapa 3 havia uma instância do app e um Postgres. Cada link criado era uma ida à sequence, a instância era ponto único de falha e o mapeamento código→URL existia num único disco. Esta etapa ataca os três pontos:

```
cliente ─▶ nginx (10180) ─┬─▶ app1 (bloco de IDs + LRU local) ─┬─▶ Redis
                          └─▶ app2 (bloco de IDs + LRU local) ─┴─▶ Postgres primário ──WAL──▶ réplica ──▶ pg_dump agendado
```

- **Alocação de IDs em blocos** (`BlockIdCounter`, `IdCounters.reserveBlock`): cada instância reserva 10.000 números numa única instrução atômica (`UPDATE counters SET value = value + 10000 ... RETURNING value`) e os distribui da memória. O contador central passa a receber uma chamada a cada 10.000 links por instância, e não uma por link. É o padrão (`COUNTER=block`). A `sequence` continua disponível para o antes/depois.
- **Duas instâncias atrás do nginx** (`nginx/default.conf`), em round-robin, com health check passivo e failover de GET para a outra instância. As duas usam a mesma imagem e se diferenciam só por `SHORTENER_INSTANCEID`, que vai no header `X-Instance`.
- **Réplica do Postgres por streaming replication** (`postgres/primary-init.sh`, `postgres/replica-entrypoint.sh`): física, assíncrona por padrão, com replication slot. A replicação síncrona fica atrás de `PG_SYNC_STANDBY=replica1`, para o experimento.
- **Backup agendado** (`postgres/backup.sh`, serviço `backup`): `pg_dump -Fc` lido da réplica, um por hora por padrão, guardando os 24 mais recentes em `./backups`. Um `--once` serve aos testes e ao experimento de restore.
- **Métricas novas:**
  - `id_counter_db_calls_total`: idas ao contador central, em qualquer variante do contador;
  - `id_block_reservations_total`;
  - `id_block_remaining`: o que se perde se a instância morrer agora;
  - `shortener_config` ganhou `id_block_size` e `instance`.

  Os scripts k6 leem o `/metrics` de cada instância e somam (`INSTANCES` em `load/lib/shortener.js`). Pelo load balancer, cada leitura cairia numa instância diferente.

| Requisito | Onde | Teste |
|-----------|------|-------|
| Aceite: reiniciar uma instância não gera código repetido | `BlockIdCounter` | `BlockAllocationTest.restartingAnInstanceNeverRepeatsANumber` (Postgres real), `BlockIdCounterTest.restartSkipsTheRestOfTheBlockAndNeverRepeats`; experimento 2 abaixo |
| Duas instâncias nunca dividem um número | `IdCounters.reserveBlock` | `BlockAllocationTest.twoInstancesInParallelNeverShareANumber`, `concurrentReservationsGetContiguousDisjointBlocks` |
| Uma ida ao contador por bloco | `BlockIdCounter`, `ShortenerConfig.idCounter` | `BlockCounterApiTest.reservesOneBlockPerHundredLinks`, `ConcurrentCreationApiTest` (1.000 links, no máximo 1 ida) |
| Réplica recebe os links e recusa escritas | `postgres/*.sh` | `ReplicationTest` (mesmos scripts do compose) |
| Backup da réplica restaura os links | `postgres/backup.sh` | `ReplicationTest.aBackupTakenFromTheReplicaRestoresTheLinks` |
| Aceites das Etapas 2 e 3, RF-01 a RF-04 | | os testes das etapas anteriores, sem mudança |

## Como rodar

```bash
cd implementations/EC-01-encurtador-url/etapa-3 && docker compose down   # mesmas portas
cd ../etapa-4
docker compose up -d --build

curl -i -X POST localhost:10180/api/links -H 'Content-Type: application/json' -d '{"url":"https://example.com/artigo"}'
# X-Instance: app2 / {"code":"iRk5qlO",...}; repita e veja app1 e app2 se alternarem
docker compose logs app1 app2 | grep 'bloco de IDs'      # app2 [1, 10000], app1 [10001, 20000]
docker compose exec postgres psql -U shortener -c 'SELECT application_name, state, sync_state, replay_lag FROM pg_stat_replication'
docker compose exec postgres-replica psql -U shortener -c 'SELECT count(*) FROM links'
ls backups/                                              # o primeiro dump sai na subida
```

Testes (precisam de Docker): `cd backend && ./mvnw test`. São 99: os 82 da Etapa 3 e mais 17 (bloco em memória, bloco no Postgres, API com blocos de 100, replicação e backup). Leva ~40 s.

| Variável do `up` | Padrão | Uso |
|------------------|--------|-----|
| `COUNTER` | `block` | `sequence` é o contador das Etapas 1 a 3 (use um volume novo: veja Surpresas) |
| `ID_BLOCK_SIZE` | `10000` | números por reserva |
| `PG_SYNC_STANDBY` | vazio | `replica1` liga a replicação síncrona |
| `BACKUP_INTERVAL`, `BACKUP_KEEP` | `3600`, `24` | segundos entre dumps, quantos guardar |
| as da Etapa 3 | | cache, scrambler, hash, 301 |

## Decisões

**O bloco vem de um `UPDATE ... RETURNING`, não de uma sequence com `INCREMENT BY`.** As duas são atômicas. Com o `UPDATE`, o tamanho do bloco é um parâmetro da chamada: cada instância pode pedir o seu, e o teste usa 10 ou 100 sem migration. A linha é a mesma das variantes da Etapa 2, então `update-returning` é literalmente o bloco de tamanho 1. O custo é um lock de linha por reserva, desprezível a uma reserva a cada 10.000 links.

**A reserva roda em autocommit, fora de qualquer transação.** Se ela voltasse atrás com o rollback de um INSERT que falhou, a próxima reserva entregaria de novo números que a instância já pode ter distribuído. Quem consome números nunca devolve: falhas viram lacuna, nunca repetição.

**10.000 por bloco.** Com os ~12 links/s do curso divididos entre 2 instâncias, cada uma vai ao contador a cada ~14 min. Um restart desperdiça no máximo 10.000 números. 62⁷ ≈ 3,5 trilhões, e os 3,6 bilhões de links de 10 anos usam 0,1% do espaço, então daria para desperdiçar um bloco por restart durante séculos. Um bloco maior quase não ganha nada: de 1 ida a cada 10.000 para 1 a cada 100.000. Um bloco muito menor faz o contador voltar a pesar.

**A reserva acontece dentro do lock da instância.** Enquanto um bloco é reservado (~1 ms), as outras criações da instância esperam. Isso acontece uma vez a cada 10.000 links. Pedir o próximo bloco em segundo plano quando o atual chega a 10% eliminaria a espera, mas traria uma thread, um estado a mais (dois blocos) e um caso de erro a mais. Com a espera rara, não compensa.

**Lacunas são aceitáveis, repetições não.** O bloco só existe na memória. No experimento 2, cada restart e cada SIGKILL jogou fora o resto do bloco: 110 mil números reservados para 46 mil links. Nada depende de os códigos serem consecutivos: o RF-03 pede unicidade, e o embaralhamento já esconde a ordem.

**As duas instâncias precisam do mesmo segredo do embaralhamento.** O Feistel é uma bijeção só para uma chave fixa. Com chaves diferentes, o número 5 da app1 e o número 9.000 da app2 poderiam virar o mesmo código. O compose passa a chave pela âncora comum `x-app`.

**O app não lê da réplica.** Ler os misses do cache na réplica tiraria leituras do primário, mas a réplica está atrás. Medido: até ~3 ms e ~15 KB de WAL com 8.000 criações/s. Quem cria um link e clica nele logo em seguida (o caso mais comum) pode receber 404 da réplica. E o primário não precisa de ajuda: com o cache da Etapa 3, o link viral chegou ao banco 1 vez em 720 mil cliques. A réplica existe pela durabilidade (RNF-02), não pela capacidade de leitura.

**Replicação assíncrona por padrão.** A síncrona garante que um commit está em dois discos antes de responder ao cliente. Medido no experimento 4: −12% de criações por segundo e +0,6 ms no p50. O problema não é esse custo, é a disponibilidade. Com uma réplica só, ela vira dependência das escritas: réplica fora, criação parada (experimento 5). Em produção, a resposta é síncrona com duas réplicas e quórum (`ANY 1 (r1, r2)`). Aqui, o assíncrono e o backup são o meio-termo: perder o primário custa no máximo os últimos milissegundos de links.

**Replication slot.** Sem o slot, o primário recicla WAL que a réplica ainda não recebeu, e uma réplica que ficou fora por muito tempo precisa ser refeita do zero. O custo é o oposto: uma réplica abandonada faz o primário guardar WAL para sempre e encher o disco. Em produção, `max_slot_wal_keep_size` limita isso.

**Backup lido da réplica, com fallback para o primário.** O `pg_dump` lê a tabela inteira. Na réplica, isso não disputa cache nem I/O com as escritas. Se a réplica estiver fora, o backup sai do primário mesmo: mais caro, mas um backup que não acontece é pior.

**Backup, além da réplica.** A réplica copia tudo, inclusive os erros: um `DELETE FROM links` sem `WHERE` chega a ela em milissegundos. O backup é a cópia que fica no passado. Um backup que nunca foi restaurado é só uma esperança, por isso o `load/backup-restore.sh` e o teste restauram de verdade.

**Restaurar um backup exige avançar o contador.** O dump guarda o valor do contador do momento em que foi feito. Depois de restaurar, os links criados depois do dump se perderam, mas os códigos deles já estão com os usuários. Se o contador voltasse atrás, esses códigos seriam entregues de novo, e um link antigo passaria a apontar para a URL de outra pessoa: a falha que o RF-03 proíbe, e um risco de segurança. O procedimento de restore precisa somar uma margem ao contador (ex.: o maior valor visto nos logs de reserva, ou +1 bilhão) antes de reabrir as criações. O mesmo vale para a promoção de uma réplica assíncrona (experimento 6).

**nginx: round-robin, health check passivo, failover só de GET.** Qualquer instância atende qualquer requisição (sem sticky session), porque o bloco e o LRU local são só otimizações. O nginx livre não tem health check ativo: ele descobre que uma instância caiu quando uma requisição falha, e então a tira da rotação por 5 s. A requisição que falhou vai para a outra instância, se for idempotente. Um POST que já chegou a uma instância nunca é reenviado (é o padrão do nginx, sem `non_idempotent`), porque reenviar um POST talvez processado criaria dois links para o mesmo pedido. Um POST com conexão recusada não chegou a sair, e é reenviado. `resolve` no upstream faz o nginx subir sem as instâncias e achar o IP novo de um container recriado.

**A entrada é o nginx, as instâncias ficam expostas só para inspeção.** O `short_url` aponta para `localhost:10180`, o load balancer. As portas 10181 e 10182 servem para ler o `/metrics` de cada instância e para o "antes" (uma instância sem load balancer).

## Trade-offs

| | `sequence` (Etapas 1 a 3) | Blocos (Etapa 4) |
|---|---|---|
| Idas ao contador por link | 1 | 1/10.000 |
| Instância reinicia | nada se perde | até 10.000 números viram lacuna |
| Ordem dos números = ordem de criação | sim | não (cada instância tem seu intervalo) |
| Contador fora do ar | nenhuma criação | cada instância cria até o fim do bloco (mas aqui o contador e a tabela estão no mesmo Postgres, então o INSERT falharia de qualquer jeito) |
| Estado na instância | nenhum | o bloco atual |

| Replicação | Commit confirmado quando | Custo medido | Réplica fora | Perda ao perder o primário |
|---|---|---|---|---|
| assíncrona (padrão) | gravado no primário | nenhum | nada muda | os últimos ms de links (lag medido ≤ 3 ms) |
| síncrona, 1 réplica | gravado nos dois | −12% criações/s, +0,6 ms p50 | **criações param** | nada |
| síncrona, quórum de 2 (não feito) | gravado no primário e em uma das duas | ~o da síncrona | nada muda com uma fora | nada |

## Alternativas descartadas

- **Snowflake / IDs de 64 bits com ID da máquina e timestamp.** Gera IDs sem nenhuma coordenação, mas um ID de 64 bits em base62 tem 11 caracteres, e o RF-03 pede no máximo 7. Também exige relógios bem comportados e um ID único por instância.
- **UUID.** 22 caracteres em base62. Mesmo truncado, vira o problema de colisão do hashing (Etapa 1).
- **Contador no Redis (`INCRBY`).** Atômico e rápido, mas o Redis desta arquitetura é cache, sem persistência (Etapa 3). Um contador que volta a zero num restart repete números. Com AOF e `fsync always`, o Redis vira um segundo banco a proteger.
- **ZooKeeper/etcd distribuindo os intervalos.** É o desenho clássico do encurtador em entrevista. Aqui, o Postgres já é a fonte da verdade e já precisa estar de pé para o INSERT, então outro sistema distribuído só traria uma peça a mais para operar e para cair.
- **Intervalos fixos por instância (app1 com os pares, app2 com os ímpares, ou faixas pré-definidas).** Zero coordenação, mas acrescentar uma terceira instância exige redistribuir as faixas, e um ID de instância duplicado por engano gera códigos repetidos sem nenhum erro.
- **Ler da réplica.** Ver Decisões.
- **Failover automático (Patroni, repmgr).** Promover a réplica sozinho exige decidir que o primário morreu de verdade. Sem quórum, uma partição de rede promove a réplica com o primário vivo, e os dois aceitam escritas (split brain), e com elas blocos de IDs repetidos. É assunto de consenso (EC-19, EC-20). Aqui a promoção é manual (experimento 6).
- **Backup físico contínuo (`pg_basebackup` + arquivo de WAL, PITR).** Restaura até um segundo antes do erro, enquanto o `pg_dump` volta até uma hora. É o que se faria em produção. O EC pede `pg_dump`, que mostra a diferença entre réplica e backup com menos peças.
- **Pré-buscar o próximo bloco.** Ver Decisões.

## Experimentos

Ambiente: o das etapas anteriores (Apple M2, Docker Desktop com 8 CPUs e 7,7 GB, k6 no mesmo host). Agora são 7 containers na mesma máquina. Os números servem para comparar configurações entre si, não como capacidade absoluta.

### 1. Custo do contador: `sequence` × blocos

```bash
docker compose down -v && COUNTER=sequence docker compose up -d
docker compose run --rm k6 run /scripts/counter-throughput.js
docker compose down -v && docker compose up -d     # block, o padrão
docker compose run --rm k6 run /scripts/counter-throughput.js
```

50 VUs criando links sem parar, pelo load balancer, com 20 s de aquecimento descartado e 30 s medidos. Volume novo para cada configuração.

| Contador | Criações medidas (30 s) | p50 | p95 | p99 | Idas ao contador (teste inteiro) | Por link | Retries |
|---|---|---|---|---|---|---|---|
| `sequence` | 211.537 (~7.050/s) | 5,70 ms | 15,48 ms | 24,17 ms | 285.097 | **1,0000** | 0 |
| `block` (10.000) | 251.951 (~8.400/s) | 4,90 ms | 12,56 ms | 18,99 ms | **46** | **0,0001** | 0 |

- **O contador central quase sumiu:** 46 reservas para 441 mil links.
- **A vazão subiu ~19%, não 10.000 vezes.** Cada criação ainda faz um INSERT no mesmo Postgres, e é ele o gargalo. O `nextval` já era barato (não trava nada). O ganho dos blocos é tirar o contador do caminho de cada escrita, para ele poder morar em outro lugar, ficar lento ou cair por um tempo sem parar as criações. A vazão vem junto, mas é secundária.

### 2. Reiniciar e derrubar instâncias durante a carga (critério de aceite)

```bash
load/instance-outage.sh restart   # restart app1 no "during", restart app2 no "after"
load/instance-outage.sh stop      # stop app1 no "during", start no "after"
load/instance-outage.sh kill      # SIGKILL na app1 (sem graceful shutdown), start no "after"
BASE_URL=http://app1:8080 INSTANCES=http://app1:8080 load/instance-outage.sh stop   # "antes": uma instância, sem LB
```

2.000 redirects/s por 2.000 links e 50 criações/s ao mesmo tempo, em 4 fases de 30 s: aquecimento (descartado), `before`, `during` e `after`. No fim, o script confere no banco os links criados no teste, procura nos logs de todas as vidas das instâncias a linha `código repetido pelo contador` e mostra os blocos reservados.

| Cenário | Fase | Erros GET | Erros POST | p99 GET | p99 POST |
|---|---|---|---|---|---|
| **Uma instância, sem LB (antes)** | before | 0% | 0% | 0,60 ms | 1,63 ms |
| | during (parada) | **~99% não atendidas**¹ | **~99%**¹ | | |
| | after (subindo) | 8,7% | 9,3% | 220 ms | 208 ms |
| **restart app1, depois app2** | during | **0%** | **0%** | 1,31 ms | 2,93 ms |
| | after | **0%** | **0%** | 1,71 ms | 4,47 ms |
| **stop app1** | during | **0%** | **0%** | 1,66 ms | 4,34 ms |
| | after (app1 voltando) | 0% | 0% | 2,96 ms | 7,50 ms |
| **SIGKILL app1** | during | **0%** | **0%** | 0,62 ms | 1,63 ms |
| | after | 0% | 0% | 1,33 ms | 3,47 ms |

¹ Com a única instância fora, cada requisição ficou presa até 30 s, e o k6 descartou ~58 mil das 60 mil iterações de cada carga por falta de VUs livres. Das que saíram, 68% (GET) e 93% (POST) falharam.

No banco, depois do `restart` e do `kill` (a segunda rodada de cada, já com o script corrigido):

| | restart | kill |
|---|---|---|
| Links criados no teste (aquecimento incluído) | 6.003 de 6.003 POSTs | 6.001 de 6.001 |
| Códigos repetidos pelo contador (todas as vidas das instâncias) | **0** | **0** |
| Números reservados / links na tabela | 100.000 / 38.383 | 110.000 / 46.384 |

Blocos nos logs, na ordem de reserva: app2 `[1, 10000]`, app1 `[10001, 20000]`, e depois, a cada restart ou kill, um bloco novo sempre depois do maior já entregue (`[20001, 30000]` ... `[100001, 110000]`).

- **O critério de aceite vale:** nenhum número repetido em 8 paradas, restarts e SIGKILLs. O preço é a lacuna: 110 mil números reservados para 46 mil links. Cada vida de instância descarta o resto do bloco.
- **Zero erros até com SIGKILL.** O nginx recebe conexão recusada da instância morta, reenvia a requisição para a outra e tira a morta da rotação por 5 s. Com ~1 ms por requisição, nenhuma estava em andamento na app1 no instante do kill nas duas rodadas. Uma requisição em andamento seria reenviada se fosse GET, e viraria 502 se fosse POST. Não foi observado.
- **O restart é graceful.** O Spring termina as requisições em andamento antes de parar, e as novas vão para a outra instância.
- **Uma instância voltando custa pouco ao cluster** (p99 do POST em 7,5 ms no `after` do `stop`, JVM fria). Sozinha, a mesma volta custou 9% de erros e p99 de 220 ms.

### 3. Lab do curso com duas instâncias

```bash
docker compose run --rm k6 run /scripts/lab-200-redirects.js
docker compose run --rm -e VUS=200 k6 run /scripts/lab-200-redirects.js
```

| VUs | Leituras no banco | |
|---|---|---|
| 10 | 2 | uma por instância |
| 200 | 1 e 2 (duas rodadas) | |

O single flight junta os misses dentro de uma instância, e cada uma tem o seu LRU local. Com N instâncias, o link frio custa até N leituras (a Etapa 3 previu isso, ao descartar o lock distribuído). O critério da Etapa 3 ("200 requisições → 1 leitura") passa a valer por instância.

### 4. Lag da réplica e custo da replicação síncrona

```bash
load/replication-lag.sh                                     # assíncrona
PG_SYNC_STANDBY=replica1 docker compose up -d postgres      # síncrona
load/replication-lag.sh
```

50 VUs criando links sem parar (o `counter-throughput.js`), com o `pg_stat_replication` lido a cada segundo. JVM já aquecida pelas rodadas anteriores, por isso a vazão é maior que a do experimento 1.

| Replicação | Criações medidas (30 s) | p50 | p99 | `replay_lag` | WAL atrás |
|---|---|---|---|---|---|
| assíncrona | 410.676 | 3,06 ms | 11,34 ms | 0,2 a 3 ms | até ~15 KB |
| síncrona | 360.559 (**−12%**) | 3,63 ms | 11,83 ms | 0,3 a 2 ms | (o commit espera o flush na réplica) |

Com a réplica na mesma máquina, a ida e volta custa ~0,6 ms por commit. Entre zonas de disponibilidade, seria de 1 a 2 ms. Entre regiões, dezenas de ms, e a síncrona deixa de ser opção (EC-35).

### 5. Replicação síncrona com a réplica fora

```bash
PG_SYNC_STANDBY=replica1 docker compose up -d postgres
docker compose stop postgres-replica
curl -X POST localhost:10180/api/links -H 'Content-Type: application/json' -d '{"url":"https://example.com/sync-down"}'
```

- **O POST travou:** sem resposta em 8 s. No primário, o INSERT esperava em `wait_event = SyncRep`. O nginx devolveria 504 aos 10 s.
- **Os redirects continuaram** (302 em 14 ms): leituras não esperam a réplica.
- **O link foi gravado quando a réplica voltou, embora o cliente já tivesse desistido.** É a ambiguidade de todo timeout de escrita: "deu erro" não quer dizer "não aconteceu". Repetir o POST criaria um segundo link (inofensivo aqui, grave num pagamento: EC-17, idempotência).

### 6. Perder o primário: promover a réplica

```bash
docker compose kill postgres
docker compose exec postgres-replica sh -c 'pg_ctl promote -D "$PGDATA"'
docker compose exec postgres-replica psql -U shortener -c "SELECT count(*) FROM links"
```

- **Nada se perdeu:** 1.295.442 links e o contador em 1.360.000, os mesmos números do primário antes do kill, inclusive o link criado um instante antes. Promovida, a réplica aceitou escritas.
- **Os apps não seguem a réplica sozinhos:** eles continuam apontando para `postgres`. Repontar (DNS, VIP, um proxy como o PgBouncer, ou mudar a config e reiniciar) é o passo que falta para um failover de verdade.
- **Com o primário morto e sem failover:**
  - os links quentes continuaram respondendo pelo LRU local e pelo Redis (302 em 6 ms);
  - links frios e criações esperaram os 30 s do `connection-timeout` do Hikari, e o nginx cortou com 504 aos 10 s;
  - o `/health` respondeu 503 depois de 30 s.

  O timeout curto que a Etapa 3 deu ao Redis falta ao banco. Fica para o EC-17.
- **O perigo da promoção assíncrona são os blocos de IDs.** Se a última reserva de bloco não tivesse chegado à réplica, o primário novo entregaria de novo um bloco que uma instância ainda está usando. A PRIMARY KEY barraria o código repetido de um link novo. Mas um link criado no primário velho e perdido no failover teria o seu código reentregue para outra URL. Antes de reabrir as criações num primário promovido, avance o contador além de qualquer bloco possível. É o mesmo cuidado do restore de um backup (ver Decisões).

### 7. Backup e restore

```bash
load/backup-restore.sh
```

Dump da réplica com 46.387 links: 767 kB, restaurado em ~1 s num banco novo, com as mesmas contagens de links e o mesmo valor do contador da origem. O serviço `backup` faz um dump na subida e depois um a cada `BACKUP_INTERVAL`.

## Antes e depois

| Medida | Etapa 3 | Etapa 4 |
|---|---|---|
| Idas ao contador central por link criado | 1 | **0,0001** (46 em 441 mil) |
| Criações/s (50 VUs, mesmo host) | ~7.050 (`sequence`) | ~8.400 |
| Erros com a instância parada durante a carga | ~99% não atendidas | **0%** (stop, restart e SIGKILL) |
| Códigos repetidos depois de restarts | não se aplica (sequence) | **0** em 8 paradas, restarts e SIGKILLs; lacuna de até 10.000 por restart |
| Cópias do mapeamento código→URL | 1 disco | primário + réplica (≤ 3 ms atrás) + dumps |
| Perder o disco do primário | perde tudo | perde os últimos ms (assíncrona) ou nada (síncrona) |
| Leituras no banco para 200 cliques simultâneos num link frio | 1 | até 1 por instância (1 ou 2) |
| Link viral, hot key, Redis fora | como na Etapa 3 | sem mudança (o caminho de leitura não mudou) |

## Surpresas no caminho

- **Trocar de `block` para `sequence` no mesmo volume gerou 624 mil retries.** A sequence começa do 1 e reentrega os números que os blocos já tinham usado. A PRIMARY KEY barrou todos, e cada criação levou em média 4,5 tentativas. É o problema do restore e da promoção assíncrona em miniatura: dois contadores (ou um contador que volta atrás) para os mesmos códigos. Por isso o experimento 1 usa um volume novo para cada configuração.
- **O `runId` do script de carga era diferente em cada VU.** Variáveis no topo de um script k6 rodam uma vez por VU. A primeira rodada do experimento 2 não achou no banco nenhum link do teste. O `runId` passou para o `setup()`.
- **SIGKILL sem nenhum erro.** Eu esperava alguns 502 de requisições em andamento na instância morta. Com ~1 ms por requisição e 2.050 req/s, há em média duas em andamento no cluster todo a qualquer instante, e nenhuma estava na app1 no momento do kill nas duas rodadas.
- **Os scripts de init do Postgres precisam de permissão de execução.** Montado sem `+x`, o `primary-init.sh` derrubou o primário com `bad interpreter: Permission denied`.
- **O Hikari espera 30 s por uma conexão.** Com o primário morto, os links quentes funcionaram pelo cache, e todo o resto esperou 30 s. O RNF-04 cobre a queda do cache, e ninguém tinha olhado a queda do banco.
