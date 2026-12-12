# EC-01 — Etapa 3: cache no caminho de leitura

## O que foi feito

Até a Etapa 2, cada clique era uma leitura no Postgres: 200 cliques no mesmo link davam 200 leituras, e a CPU do banco subia junto com o tráfego. Esta etapa põe um cache de duas camadas na frente do banco, e o banco passa a ser lido só nos misses.

```
GET /{code} → LRU local (memória do app) → Redis → Postgres (fonte da verdade)
```

- **Redis em cache-aside** (`RedisLinkCache`): a chave `link:<código>` guarda a URL longa, sem TTL. No miss, o app lê o Postgres e grava no Redis. Criar um link não escreve no cache.
- **Redis configurado como cache** (compose): `maxmemory 64mb` e `maxmemory-policy allkeys-lru`, sem persistência (`--save ""`, `--appendonly no`). Quando enche, sai o link usado há mais tempo.
- **Falha do Redis não derruba o redirect** (RNF-04):
  - timeout de 20 ms nos comandos;
  - com a conexão caída, o Lettuce recusa o comando na hora (`REJECT_COMMANDS`) em vez de enfileirar;
  - qualquer erro vira miss e o redirect segue para o banco;
  - o Redis fica fora do `/health`;
  - a conexão é aberta na subida, e o app sobe mesmo com o Redis fora.
- **LRU local** (`LruCache`): 1.000 códigos na memória do app, implementado à mão com `HashMap` e lista duplamente ligada. É o que absorve a hot key.
- **Single flight** (`SingleFlight`): misses simultâneos do mesmo código viram uma ida só ao Redis e ao banco. Os outros esperam o resultado do primeiro.
- **Tudo desligável por configuração**, para o antes/depois no mesmo build: `LOCAL_CACHE_SIZE=0`, `REDIS_CACHE=false`, `COALESCE=false`.
- **Métricas novas:**
  - `cache_requests_total{layer=local|redis, result=hit|miss|error}`;
  - `cache_writes_total{result=ok|error}`;
  - `cache_coalesced_total`;
  - `cache_local_size` e `cache_local_evictions`;
  - `shortener_config` ganhou `local_cache_size`, `redis_cache` e `coalesce`.

  O `db_reads_total{query="redirect"}` agora conta só os misses.

| Requisito | Onde | Teste |
|-----------|------|-------|
| Aceite: 200 requisições ao mesmo código geram 1 leitura no banco | `LinkResolver` | `CacheApiTest.twoHundredRedirectsToTheSameCodeReadTheDatabaseOnce`, `twoHundredConcurrentRedirectsToAColdCodeReadTheDatabaseOnce` |
| Aceite: com o Redis parado, o redirect continua funcionando | `RedisLinkCache`, `ShortenerConfig` | `RedisFrozenApiTest` (Redis travado com `docker pause`), `RedisUnreachableApiTest` (conexão recusada) |
| Cache-aside: miss lê o banco e grava no Redis, sem TTL | `LinkResolver.loadRemote` | `CacheApiTest.aMissIsWrittenToRedisWithoutTtl`, `RedisOnlyCacheApiTest` |
| `allkeys-lru`: populares ficam, mortos saem | compose, `RedisContainers` | `RedisLruEvictionTest`; contraste com `RedisNoEvictionTest` |
| LRU local | `LruCache` | `LruCacheTest` |
| Cache stampede | `SingleFlight` | `SingleFlightTest`, os testes concorrentes acima |
| RF-01 a RF-04 continuam | | os testes das Etapas 1 e 2, sem mudança |

Arquivos novos, em `backend/src/main/java/dev/systemdesign/shortener/`: `LinkResolver`, `RedisLinkCache`, `LruCache`, `SingleFlight`. O `LinkController` pede a URL ao `LinkResolver`, e o `LinkService` ficou só com a criação.

## Como rodar

```bash
cd implementations/EC-01-encurtador-url/etapa-2 && docker compose down   # mesmas portas
cd ../etapa-3
docker compose up -d --build

curl -X POST localhost:10180/api/links -H 'Content-Type: application/json' -d '{"url":"https://example.com/artigo"}'
# {"code":"iRk5qlO","short_url":"http://localhost:10180/iRk5qlO"}
curl -i localhost:10180/iRk5qlO                          # 302; o primeiro clique erra o cache
docker compose exec redis redis-cli GET link:iRk5qlO     # https://example.com/artigo
curl -s localhost:10180/metrics | grep -E '^(cache_|db_reads)'
```

Testes (precisam de Docker para o Testcontainers): `cd backend && ./mvnw test`. São 82: os 58 da Etapa 2, com o lab sem cache trocado pelos testes de cache, e mais os do LRU, do single flight, do Redis travado, inacessível e cheio. Os testes do Redis cheio e do Redis travado sobem containers próprios; a suíte leva ~30 s.

| Variável do `up` | Padrão | Uso |
|------------------|--------|-----|
| `LOCAL_CACHE_SIZE` | `1000` | códigos no LRU local; `0` desliga a camada |
| `REDIS_CACHE` | `true` | `false` desliga a camada Redis |
| `COALESCE` | `true` | `false` desliga o single flight (experimento do stampede) |
| `REDIS_TIMEOUT` | `20ms` | timeout dos comandos no Redis |
| `REDIS_MAXMEMORY`, `REDIS_POLICY` | `64mb`, `allkeys-lru` | memória e política de despejo do Redis |
| `SCRAMBLER`, `COUNTER`, `CODE_STRATEGY`, `HASH_LENGTH`, `REDIRECT_STATUS`, `LOG_LEVEL` | como na Etapa 2 | experimentos 2, 3, 4 e 6 |

`LOCAL_CACHE_SIZE=0 REDIS_CACHE=false COALESCE=false` é o caminho de leitura da Etapa 2.

## Decisões

**Cachear sem medo: o mapeamento nunca muda.** Em quase todo sistema com cache, o problema é a cópia ficar velha: o dado muda no banco e o cache continua servindo o valor antigo. Daí vêm TTL, invalidação e as corridas entre as duas. Aqui o código `aB3dE9x` aponta para a mesma URL desde a criação e para sempre: nenhuma rota altera ou apaga um link. Qualquer cópia, em qualquer camada e de qualquer idade, está certa. Por isso:
- **nenhuma camada tem TTL.** Quem tira links do Redis é a falta de memória (`allkeys-lru`), e do LRU local é a falta de espaço;
- **não existe invalidação.** Nada precisa avisar o Redis nem as instâncias de que um link mudou;
- **o LRU local pode existir.** Com N instâncias (Etapa 4), cada uma tem o seu, e não há como invalidar os N. Com dados imutáveis, não é preciso.

A Etapa 5 quebra essa premissa: desativar e expirar um link mudam o mapeamento, e cada camada vai precisar de TTL ou de invalidação.

**Os 404 não ficam em cache.** "Não existe" não é imutável. Os códigos saem embaralhados, então um código que dá 404 hoje pode ser criado amanhã. Cachear o 404 traria de volta a staleness que o resto do desenho evita: o link recém-criado responderia 404 até a entrada expirar. O custo é que um robô sorteando códigos chega ao banco em todo palpite (cache penetration). A defesa contra isso é limitar tentativas (EC-02) ou um filtro de Bloom dos códigos existentes, não um cache de ausências.

**Cache-aside, e criar não escreve no cache.** O primeiro clique num link novo é sempre um miss. É isso que o lab do curso mede (1 leitura, não 0). Escrever no Redis ao criar (write-through) economizaria esse miss, mas encheria a memória com links que talvez ninguém clique. O LRU os tiraria depois, mas só depois de empurrar para fora links que estavam sendo usados.

**`allkeys-lru`, não `volatile-lru` nem o padrão.** O padrão do Redis é `noeviction`: cheio, ele recusa as escritas. O `volatile-lru` só despeja chaves com TTL, e aqui nenhuma tem, então na prática também recusaria. Com `allkeys-lru`, o Redis guarda o que está sendo clicado, e a memória define quantos links cabem, não quais. O `RedisNoEvictionTest` mostra a diferença: com `noeviction`, o link que viraliza depois de o cache encher nunca entra, e todo clique nele vai ao banco.

**Timeout de 20 ms.** Um GET no Redis leva ~0,2 ms aqui, e o fallback é uma leitura no Postgres de ~0,2 ms (com rede de produção, de 0,5 a 1 ms). O timeout é o quanto um Redis travado pode atrasar cada redirect. Esperar muito mais que o fallback custa não compensa, e um timeout falso custa só uma leitura no banco. O experimento 7 mostra o efeito: com o Redis travado, o p50 vira exatamente 20,5 ms. O custo de um timeout curto também apareceu: com a JVM fria ou a CPU disputada, alguns comandos passam dos 20 ms e viram leituras no banco (ver experimento 5).

**Com a conexão caída, recusar na hora (`REJECT_COMMANDS`).** O padrão do Lettuce é enfileirar os comandos até a conexão voltar, e cada um esperaria o timeout. Recusar transforma "Redis desligado" num miss imediato. No experimento 7, com o Redis parado, o p50 subiu de 0,22 para 0,27 ms, e não para 20 ms. A comparação com o padrão do Lettuce não foi medida.

**Depois de um GET que falhou, não tentar o SET.** Se o GET acabou de estourar o timeout, o SET provavelmente estoura também. Sem essa regra, um miss com o Redis travado pagaria dois timeouts (40 ms) em vez de um. O `RedisFrozenApiTest` confere: 40 redirects com o Redis pausado, 40 erros no GET e nenhuma tentativa de SET.

**O Redis fora do `/health`.** O health indicator do Spring Data Redis poria o app em `DOWN` (503) com o Redis parado. O k6 espera o `/health` antes de começar, e na Etapa 4 o load balancer vai olhar para ele. Com o Redis dentro, uma queda do cache tiraria do ar instâncias que servem todos os redirects pelo banco: a camada de performance viraria ponto único de falha. O `RedisUnreachableApiTest.healthStaysUp` confere.

**Abrir a conexão na subida.** O Lettuce conecta no primeiro comando. Numa JVM recém-subida, abrir a conexão (Netty, handshake, classes carregando) passa do `connect-timeout` de 100 ms. Medido com 200 cliques simultâneos logo após o restart, sem single flight: até 89 erros no Redis e 200 leituras no banco. Com um `PING` num `ApplicationRunner` (roda antes de o app aceitar tráfego), caiu para 8 a 25 erros e ~50 leituras. O que sobra é JIT frio, e o single flight resolve: 0 erros e 1 leitura. Se o Redis estiver fora na subida, o `PING` falha, vai para o log, e o app sobe assim mesmo.

**LRU local pequeno: 1.000 códigos.** É só para as hot keys. O Redis é que guarda o conjunto de trabalho. Com URLs de ~100 bytes, 1.000 entradas ocupam ~200 kB por instância. Um LRU local grande duplicaria o Redis em cada instância, e a cópia esquentaria de novo a cada restart.

**Single flight, porque o critério de aceite pede.** "200 requisições ao mesmo código geram 1 leitura" só vale para requisições em sequência. Com o cache-aside puro, as requisições que chegam juntas a um link frio erram o cache antes de a primeira terminar, e todas vão ao banco. Medido com `COALESCE=false`: 10 leituras com 10 VUs (uma por requisição que larga junto), de 6 a 200 com 200 VUs. Com o single flight, 1 leitura em todas as rodadas. A segunda olhada no LRU dentro da carga fecha a última janela: uma requisição que errou o LRU enquanto o líder carregava, mas chegou ao single flight depois de ele terminar, acha o valor ali em vez de virar um segundo líder.

**O LRU à mão.** `LinkedHashMap(accessOrder = true)` com `removeEldestEntry` faz o mesmo em cinco linhas, e o Caffeine faria melhor (W-TinyLFU, leituras sem lock). O LRU é um dos conceitos do EC, então a estrutura fica à mostra: `HashMap` e lista duplamente ligada com sentinelas. Num LRU, até um acerto escreve (move o nó para a frente), então todo `get` pega o lock. Com uma hot key, todas as threads disputam o mesmo lock. A 8.000 req/s isso não apareceu: a seção crítica é meia dúzia de ponteiros.

**Escala do curso.** O curso estima ~11.500 redirects/s, e o link viral chega a 100M cliques/dia (~1.200/s de média) num único código. Um nó Redis atende ~100 mil operações/s, então o Redis sozinho aguentaria tudo. O LRU local não está aqui porque o Redis não dá conta. Ele está porque, num Redis Cluster, uma chave mora num único nó, e todo o tráfego do link viral cairia nele. E porque cada acerto local economiza uma ida pela rede: no experimento 5, a CPU do app caiu de 73% para 56%. Guardar os 3,6 bilhões de links (~150 bytes cada, ~540 GB) não é preciso. O `allkeys-lru` mantém em memória o que está sendo clicado.

## Trade-offs

| | Sem cache (Etapa 2) | Só Redis | LRU local + Redis (padrão) |
|---|---|---|---|
| Leituras no banco para o link viral | uma por clique | uma por link | uma por link |
| Idas pela rede por clique quente | 1 (Postgres) | 1 (Redis) | 0 |
| Funciona com o Redis fora | sim | sim, pelo banco | sim; as hot keys nem percebem |
| Dado velho possível | não | não, enquanto os links forem imutáveis | não; com links mutáveis (Etapa 5), o LRU local é o mais difícil de invalidar |
| Memória | nenhuma | o conjunto de trabalho, num lugar | + ~200 kB por instância |
| Esquenta de novo após restart | não se aplica | só se o Redis reiniciar (sem persistência) | o LRU, a cada restart do app |

| Timeout do Redis | Com o Redis travado | Com a CPU disputada |
|---|---|---|
| curto (20 ms, o escolhido) | cada miss do LRU custa +20 ms | parte dos acertos vira leitura no banco (timeout falso) |
| longo (ex.: 1 s) | cada miss do LRU custa +1 s, e as threads do Tomcat acabam (a 2.000 req/s, 2.000 requisições presas ao mesmo tempo) | quase nenhum timeout falso |

## Alternativas descartadas

- **`@Cacheable` e o `RedisCacheManager` do Spring.** Escondem o cache-aside, que é o conceito estudado (proibidos pelo `CLAUDE.md` neste EC). Também não dão o controle usado aqui: não tentar o SET depois de um GET que falhou, contar hits e erros por camada, juntar misses.
- **Caffeine no lugar do LRU à mão.** É o que eu usaria em produção: TinyLFU admite um item só se ele for mais popular que o que sairia, e as leituras não pegam lock. Ficou de fora pela convenção "implementar, não importar".
- **TTL nas chaves do Redis.** Não há o que expirar, já que nada fica velho. Com `allkeys-lru`, um TTL só tiraria do cache, na hora errada, links que ainda estão sendo clicados. Volta na Etapa 5, para a expiração.
- **Circuit breaker na frente do Redis.** Com o Redis travado, o breaker pararia de tentar depois de algumas falhas, e os redirects voltariam a ~0,3 ms em vez de 20 ms. É o EC-17. Aqui, o timeout curto e o `REJECT_COMMANDS` limitam o custo, e o experimento 7 mostra o preço que fica: +20 ms por miss do LRU enquanto o Redis estiver travado.
- **Cachear 404 com TTL curto.** Ver Decisões: um link recém-criado responderia 404 por até um TTL.
- **Escrever no Redis ao criar (write-through).** Ver Decisões.
- **Lock distribuído no Redis contra o stampede entre instâncias.** O single flight junta os misses dentro de uma instância. Com N instâncias, o pior caso é N leituras por link frio, e N é pequeno. Um lock no Redis traria prazo, dono que morre segurando o lock e uma ida a mais ao Redis em todo miss.
- **CDN na frente.** Com `302` e `Cache-Control: max-age`, uma CDN guardaria o redirect na borda, e o clique nem chegaria ao app. É o próximo nível de cache para um link viral global. O custo é perder a contagem de cliques (Etapa 5) e a possibilidade de desativar um link antes de o cache da borda expirar. Fora de escopo (só discussão, pelo EC).
- **Persistência no Redis (RDB/AOF).** O cache esquentaria mais rápido depois de um restart, mas o que se perde já está no Postgres. Sem persistência, o Redis não gasta disco nem tempo de fork, e fica claro que ele não é fonte da verdade.

## Experimentos

Ambiente: o mesmo das Etapas 1 e 2 (Apple M2, Docker Desktop com 8 CPUs e 7,7 GB, k6 no mesmo host). Os números servem para comparar configurações na mesma máquina. Cada configuração é um `docker compose up -d --force-recreate app` com as variáveis da tabela.

### 1. Lab do curso: 200 cliques no mesmo link

```bash
docker compose run --rm k6 run /scripts/lab-200-redirects.js               # 10 VUs
docker compose run --rm -e VUS=200 k6 run /scripts/lab-200-redirects.js    # os 200 ao mesmo tempo
```

| Configuração | VUs | Leituras no banco | Onde os outros cliques foram servidos |
|---|---|---|---|
| Etapa 2 (`LOCAL_CACHE_SIZE=0 REDIS_CACHE=false COALESCE=false`) | 10 | **200** | |
| padrão | 10 | **1** | 190 a 195 no LRU local, 4 a 9 esperaram a carga do primeiro |
| padrão | 200 | **1** | 182 a 190 no LRU local, 9 a 17 esperaram |
| só Redis (`LOCAL_CACHE_SIZE=0`) | 10 | 1 | 31 no Redis, 168 esperaram |
| só Redis | 200 | 1 | 7 no Redis, 192 esperaram |
| sem single flight (`COALESCE=false`) | 10 | 10 (duas rodadas) | uma leitura por VU: os 10 primeiros cliques largam juntos |
| sem single flight | 200 | 6, 18 | |
| sem single flight, app recém-reiniciado | 200 | 46 a 54 | o resto do LRU e do Redis; de 8 a 25 timeouts falsos no Redis |
| padrão, app recém-reiniciado | 200 | 1 (três rodadas) | 0 erros no Redis |

- **O critério de aceite vale para cliques simultâneos só por causa do single flight.** Sem ele, o número de leituras é o número de requisições que erram o cache antes de a primeira terminar: com 10 VUs, exatamente 10.
- **Com o Redis sozinho, o single flight junta até os acertos.** 168 dos 199 cliques esperaram a carga de outro, e não só a do primeiro miss: enquanto um GET está em andamento, quem pede o mesmo código espera ele. O Redis recebeu 32 GETs em vez de 200.
- Sem o `PING` na subida, a primeira rodada com o app recém-reiniciado e sem single flight deu 144 e 200 leituras, com até 89 erros no Redis (ver Decisões).

### 5. Hot key: carga num único código

```bash
docker compose run --rm -e RATE=8000 k6 run /scripts/hot-key.js
docker stats ec01-etapa3-postgres-1 ec01-etapa3-redis-1 ec01-etapa3-app-1   # em outro terminal
```

8.000 cliques/s num único link. São 30 s de aquecimento descartado e depois 60 s medidos (~480 mil requisições). A CPU é a média de 9 amostras do `docker stats` durante a medição (100% = um núcleo). Duas rodadas por configuração. A segunda pegou a máquina mais carregada, e tudo ficou mais lento, até as configurações sem Redis, então as proporções valem mais que os valores absolutos.

| Configuração | p50 | p95 | p99 | CPU Postgres | CPU Redis | CPU app | Leituras no banco por clique |
|---|---|---|---|---|---|---|---|
| Etapa 1 (referência, outra sessão) | 0,17 ms | 0,40 ms | 1,30 ms | 25% | | 78% | 1,000 |
| sem cache, sem single flight | 0,17 / 0,22 ms | 0,36 / 0,53 ms | 1,95 / 2,87 ms | **24% / 33%** | 0% | 73% / 95% | **1,000** |
| sem cache, com single flight | 0,17 / 0,22 ms | 0,33 / 0,84 ms | 1,43 / 3,52 ms | 16% / 17% | 1% | 75% / 88% | 0,627 / 0,496 |
| só Redis, sem single flight | 0,21 / 0,28 ms | 0,50 / 0,72 ms | 2,73 / 4,13 ms | 3% / 2% | 12% / 15% | 92% / 118% | 0,011 / 0,047 (timeouts) |
| só Redis | 0,20 / 0,36 ms | 0,43 / 2,97 ms | 2,52 / 8,77 ms | 2% / 2% | 10% / 10% | 83% / 114% | 0,000 (2 a 3 leituras no total) |
| **LRU local + Redis (padrão)** | **0,12** / 0,17 ms | 0,39 / 2,22 ms | 1,57 / 7,32 ms | **2% / 3%** | **1% / 1%** | **56%** / 83% | **0,000 (1 leitura no total)** |

Nenhuma configuração teve erro HTTP. O k6 descartou de 195 a 2.013 iterações por rodada (até 0,4%) por falta de VUs livres.

- **O banco parou.** A CPU do Postgres caiu de 24–33% para 2–3% em qualquer configuração com cache, e o link viral foi lido no banco uma vez em 720 mil cliques. Era o objetivo da etapa: o custo do link viral deixa de ser proporcional aos cliques.
- **A latência quase não mudou, e o Redis sozinho piorou a cauda.** Em laboratório, o Postgres responde a uma linha quente no `shared_buffers` tão rápido quanto o Redis, e os dois estão na mesma máquina que o app. O Redis tem um custo próprio: o Spring usa uma única conexão do Lettuce para todas as threads, e a 8.000 req/s os comandos fazem fila nela. O p99 só com Redis ficou acima do sem cache nas duas rodadas. Essa explicação da fila na conexão é uma hipótese: não testei um pool de conexões. Em produção a conta muda: o banco atende todos os links e as escritas, e uma ida a ele custa mais.
- **O LRU local é a única camada que tira trabalho do app.** Um acerto local não serializa nem atravessa a rede: CPU do app em 56% contra 73–92% nas outras configurações (rodada 1), e o menor p50.
- **Timeouts falsos.** Sem single flight, de 7.689 a 32.486 GETs (1 a 5%) passaram dos 20 ms e foram para o banco. Não são erros para o usuário, só leituras no banco. É o custo do timeout curto com a CPU disputada. Na rodada 1, o `max` parou em 21 ms: o timeout mais o fallback. Com single flight, foram 1 ou 2, porque juntar as requisições tira comandos da fila da conexão.
- **O single flight sozinho já é um cache de milissegundos.** Sem cache nenhum, ele juntou de 37% a 50% dos cliques, que esperaram uma leitura em andamento em vez de fazer a deles. Por isso o "antes" desta tabela é com `COALESCE=false`.

### 7. O Redis cai durante a carga

```bash
LOCAL_CACHE_SIZE=0 docker compose up -d --force-recreate app
load/redis-outage.sh stop     # docker compose stop redis / start redis
load/redis-outage.sh pause    # docker compose pause redis / unpause redis
```

2.000 cliques/s espalhados por 2.000 links, sem o LRU local (todo clique passa pelo Redis). Quatro fases de 30 s: aquecimento (descartado), `before`, `during` (Redis fora) e `after`. O script derruba o Redis no início do `during` e o devolve no início do `after`.

| | Fase | p50 | p95 | p99 | max | Erros HTTP |
|---|---|---|---|---|---|---|
| **Desligado** (`stop`: conexão recusada) | before | 0,22 ms | 0,34 ms | 0,77 ms | 9,5 ms | 0% |
| | during | 0,27 ms | 0,77 ms | 3,18 ms | 24,3 ms | **0%** |
| | after | 0,23 ms | 0,51 ms | 1,34 ms | 12,2 ms | 0% |
| **Travado** (`pause`: nenhuma resposta) | before | 0,22 ms | 0,38 ms | 0,90 ms | 9,9 ms | 0% |
| | during | **20,5 ms** | 20,9 ms | 23,8 ms | 52,6 ms | **0%** |
| | after | 0,22 ms | 0,37 ms | 20,5 ms | 36,5 ms | 0% |

- **A taxa de erro não subiu em nenhum dos dois casos.** É o RNF-04 sob carga.
- **Desligado, o custo é pequeno.** A conexão caída é detectada, o `REJECT_COMMANDS` recusa cada GET na hora, e o redirect vai ao banco: p50 de 0,22 para 0,27 ms. O Lettuce reconectou sozinho 5 s depois do `start` (backoff de reconexão), e o Redis voltou vazio, sem persistência. Os 2.000 links voltaram ao cache no primeiro miss de cada um.
- **Travado, cada clique paga o timeout inteiro.** A conexão TCP continua aberta e nada responde: p50 = 20,5 ms, o timeout mais a leitura no banco. Sem timeout, as requisições ficariam presas para sempre. Pela lei de Little, 2.000 req/s × 20 ms = 40 requisições presas ao mesmo tempo, folgado para as 200 threads do Tomcat. A 10.000 req/s seriam 200, e o app pararia de aceitar requisições. É aí que o circuit breaker (EC-17) entra.
- **A volta do travado não é instantânea.** O p99 do `after` ainda é 20 ms: ao despausar, o Redis responde de uma vez os comandos acumulados, e os primeiros instantes ainda têm timeouts.
- Como o LRU local estava desligado, este é o pior caso. Com ele ligado, as hot keys nem passam pelo Redis.

### `allkeys-lru` com a memória cheia

Medido nos testes `RedisLruEvictionTest` e `RedisNoEvictionTest`: Redis com 3 MB (o Redis vazio já usa ~1,5 MB), 3.000 links com URLs de ~1 kB e, para cada link frio, um clique nele e um no link viral.

| Política | Chaves despejadas | Link viral: leituras no banco | O que fica no Redis |
|---|---|---|---|
| `allkeys-lru` (compose) | ~1.890 | 1 a 3 em 3.000 cliques | o viral e os ~1.100 frios mais recentes |
| `noeviction` (padrão do Redis) | 0 | 100 em 100 cliques | os primeiros frios, que ninguém mais clica; o viral nunca entra |

O LRU do Redis é aproximado. A cada despejo, ele sorteia 5 chaves (`maxmemory-samples`), guarda as mais ociosas num pool de candidatos e despeja a mais ociosa do pool. E o relógio do LRU tem resolução de 1 s. No teste, os 3.000 links passam em ~2 s, e o link viral empata com os frios do mesmo segundo: às vezes sai (1 a 3 leituras em três rodadas). Com tráfego de verdade, os links mortos estão parados há horas e o empate não acontece.

### 6. 301 vs 302

O cache não muda o experimento: com `301`, o navegador nem chega ao servidor no segundo clique. O cache só torna o servidor mais barato para quem chega.

## Antes e depois

| Medida | Etapa 2 | Etapa 3 | Quem muda depois |
|---|---|---|---|
| Leituras no banco para 200 cliques no mesmo link (lab) | 200 | **1** | |
| Leituras no banco para 200 cliques simultâneos num link frio | 200 | **1** (sem single flight: 6 a 200) | Etapa 4: até 1 por instância |
| Leituras no banco por clique no link viral, a 8.000/s | 1,000 | **0,000** (1 em 720 mil) | |
| CPU do Postgres com o link viral a 8.000/s | 24–33% | **2–3%** | |
| CPU do app com o link viral a 8.000/s | 73–95% | 56–83% | |
| p50 / p99 do link viral a 8.000/s | 0,17 / 1,95 ms | 0,12 / 1,57 ms (rodada 1) | |
| Erros com o Redis desligado / travado durante a carga | não se aplica | **0% / 0%** (p50 0,27 ms / 20,5 ms) | EC-17: breaker para o travado |
| Retries do contador, enumeração | como na Etapa 2 | sem mudança (o caminho de criação não mudou) | |
| Idas à sequence por criação | 1 | 1 | Etapa 4 (alvo: 1 a cada bloco de IDs) |

## Surpresas no caminho

- **O single flight foi exigência, não otimização.** O critério "200 requisições → 1 leitura" passa com cliques em sequência e falha com cliques simultâneos. O lab do curso usa 10 VUs, e o cache-aside puro dá 10 leituras.
- **O Redis não deixou o redirect mais rápido.** Em laboratório, o ganho do cache é a CPU do banco (24–33% → 2–3%), não a latência. Só com o Redis, a cauda até piorou. O LRU local é o que reduz latência e CPU do app.
- **Sem cache nenhum, o single flight já cortou 37 a 50% das leituras do link viral.** O primeiro "antes" medido estava errado por isso, e a linha de base passou a ser `COALESCE=false`.
- **A primeira rajada depois do restart ia toda ao banco.** A conexão preguiçosa do Lettuce estourava o `connect-timeout` com a JVM fria. Resolvido com o `PING` na subida.
- **O timeout curto tem timeouts falsos.** Com a CPU disputada, de 1 a 5% dos GETs passaram dos 20 ms. O log por transição também oscilou nesses momentos: ~300 linhas no minuto de aquecimento de uma rodada, o que ainda é muito menos que uma por falha.
- **O LRU do Redis é aproximado, com relógio de 1 s.** O primeiro teste de despejo exigia "o link viral nunca sai" e falhou: ele saiu uma vez em 3.000 cliques.
- **O `noeviction` não recusa tudo.** O Redis recusa a escrita quando o uso já passou do limite, não quando o item não cabe. Logo depois de encher, o uso oscila em volta do limite, e uma chave pequena às vezes entra. O teste baixa o limite abaixo do uso para simular o cache cheio há tempo.
- **O `PostgreSQLContainer` também é um `GenericContainer`.** Injetar o container do Redis nos testes pediu `@Qualifier`.
