# EC-01 — Etapa 5: expiração, contagem de cliques e desativação

## O que foi feito

Até a Etapa 4, um link valia para sempre, ninguém sabia quantas vezes ele era clicado, e um link que apontava para um golpe não tinha como ser tirado do ar. As três coisas tinham o mesmo motivo: o desenho se apoiava num mapeamento código→URL imutável. Era isso que deixava cachear sem TTL e sem invalidação em três camadas e duas instâncias. Esta etapa acrescenta os três follow-ups e paga o preço de o mapeamento passar a mudar.

```
POST   /api/links               {"url": "...", "expires_at": "2027-01-01T00:00:00Z"}   (expires_at opcional)
GET    /{code}                  302 | 404 (não existe) | 410 (expirado ou desativado)
GET    /api/links/{code}/stats  cliques consolidados, estado, expiração
DELETE /api/links/{code}        204 | 404 | 503 (banco marcou, cache não confirmou)
```

- **Expiração (RF-05).** A coluna `expires_at` é opcional. O estado do link (`Link.state`) é calculado na leitura, pelo relógio, e não por um job que marque os vencidos. O cache guarda o link inteiro (`A|D <expires_at> <url>`), não só a URL, então uma cópia em cache vence junto com o link. O TTL da chave no Redis nunca passa da expiração.
- **Desativação (RF-07).** `UPDATE ... SET disabled = true`, e então a invalidação das três camadas, nesta ordem:
  1. o LRU local desta instância;
  2. o Redis, sobrescrito com uma marca de desativado, que fica no lugar da chave em vez de apagá-la;
  3. o LRU local das outras instâncias, avisadas pelo pub/sub do Redis.

  O LRU local ganhou um TTL de 30 s, que limita o pior caso de uma instância que perdeu o aviso. As chaves do Redis ganharam um TTL máximo de 1 h.
- **Contagem de cliques (RF-06).** O `ClickCounter` tem quatro estratégias, trocadas por `CLICKS`:
  - `none`: o redirect da Etapa 4;
  - `db`: um `UPDATE` por clique, o "antes";
  - `redis`: `HINCRBY` por clique, consolidado no Postgres;
  - `memory`, o padrão: soma na memória da instância e consolida a cada 5 s.

  Os cliques ficam numa tabela à parte, `link_clicks`.
- **410 Gone** para expirado e desativado, e o 410 também fica em cache: os dois estados são finais. O 404 continua fora do cache.
- **Métricas novas:**
  - `redirects_total{result=expired|disabled}`;
  - `clicks_recorded_total`, `clicks_lost_total`, `clicks_persisted_total` e `clicks_pending`;
  - `clicks_flush_seconds`;
  - `db_writes_total{query="clicks"}`;
  - `cache_invalidations_total{layer="local"}` e `cache_local_ttl_expired_total`;
  - `links_disabled_total`;
  - `cache_writes_total{result="skipped"}`, quando o `SET NX` encontra a chave;
  - `shortener_config` ganhou `click_strategy`, `click_flush_interval`, `local_ttl` e `broadcast_invalidation`.

| Requisito | Onde | Teste |
|-----------|------|-------|
| RF-05: expiração opcional | `Link.state`, `LinkController`, `V3__expiration_disable_clicks.sql` | `ExpirationApiTest` (cria, valida, 410, link em cache que vence, stats), `RedisLinkCacheTest.stateIsComputedAtReadTime` |
| RF-05: o TTL do cache não passa da expiração | `RedisLinkCache.ttl` | `RedisLinkCacheTest.ttlNeverOutlivesTheExpiration`, `ExpirationApiTest.aCachedLinkStopsRedirectingTheMomentItExpires`; experimento 3 |
| RF-06: cliques sem atrasar o redirect | `ClickCounter` e as três implementações, `ClickStore`, `ClickFlusher` | `MemoryClickCountApiTest` (300 cliques → 1 escrita; nenhum clique perdido nem contado duas vezes durante o flush; consolida no desligamento), `RedisClickCountApiTest`, `DbClickCountApiTest`; experimentos 1 e 4 |
| RF-07: desativar, marcar no banco e invalidar o cache | `LinkService.disable`, `LinkResolver.invalidate`, `RedisLinkCache.markDisabled` | `DisableApiTest` (410 com o link em cache, idempotência, pub/sub de outra instância, `SET NX` contra a corrida, mudar só o banco não basta), `LocalTtlApiTest`, `RedisUnreachableApiTest.disablingWithRedisDownIsDoneInTheDatabaseButReports503`; experimento 2 |
| Aceites das Etapas 1 a 4 | | os testes das etapas anteriores, com dois ajustes: o valor no Redis mudou de formato, e a chave ganhou TTL |

## Como rodar

```bash
cd implementations/EC-01-encurtador-url/etapa-4 && docker compose down   # mesmas portas
cd ../etapa-5
docker compose up -d --build

curl -X POST localhost:10180/api/links -H 'Content-Type: application/json' \
     -d '{"url":"https://example.com/promo","expires_at":"2027-01-01T00:00:00Z"}'
# {"code":"iRk5qlO","short_url":"http://localhost:10180/iRk5qlO","expires_at":"2027-01-01T00:00:00Z"}
curl -i localhost:10180/iRk5qlO                              # 302
sleep 6 && curl localhost:10180/api/links/iRk5qlO/stats      # "clicks":1, "state":"active"
docker compose exec redis redis-cli GET link:iRk5qlO         # A 1798761600000 https://example.com/promo
curl -i -X DELETE localhost:10180/api/links/iRk5qlO          # 204
curl -i localhost:10181/iRk5qlO; curl -i localhost:10182/iRk5qlO   # 410 nas duas instâncias
docker compose exec redis redis-cli GET link:iRk5qlO         # D 1798761600000 https://example.com/promo
```

Testes (precisam de Docker): `cd backend && ./mvnw test`. São 128: os 99 da Etapa 4 e mais 29 (expiração, desativação, TTL local, as três estratégias de contagem, formato do valor no Redis). Leva ~50 s.

| Variável do `up` | Padrão | Uso |
|------------------|--------|-----|
| `CLICKS` | `memory` | `none` (Etapa 4), `db` (o "antes"), `redis` |
| `CLICK_FLUSH_INTERVAL` | `5s` | de quanto em quanto tempo `memory` e `redis` gravam no Postgres |
| `LOCAL_CACHE_TTL` | `30s` | pior caso de uma instância sem o aviso continuar redirecionando um link desativado |
| `REDIS_CACHE_TTL` | `1h` | pior caso no Redis, se a marca de desativado não foi gravada |
| `BROADCAST_INVALIDATION` | `true` | `false`: as outras instâncias só esquecem pelo `LOCAL_CACHE_TTL` |
| as das Etapas 3 e 4 | | cache, contador, scrambler, réplica |

## Decisões

### Expiração

**O estado é calculado na leitura, não por um job.** Expirar não exige que alguém mude alguma coisa: basta o relógio passar do `expires_at`. Um job que marcasse os vencidos a cada minuto deixaria o link valendo até a rodada seguinte, e ainda precisaria invalidar o cache. Com o `expires_at` dentro do valor em cache, cada camada decide sozinha, sem invalidação. No experimento 3, o 410 veio do LRU local, sem ir ao banco.

**O TTL não passa da expiração, mas não é ele quem garante.** O EC alerta que o TTL do cache não pode passar da expiração. Isso é obrigatório num cache que guarda só a URL, como o das Etapas 3 e 4: lá o TTL seria a única coisa entre o link vencido e o redirect. Aqui o valor leva o `expires_at`, então o TTL é a segunda linha de defesa. Também solta a memória na hora em que a chave deixa de servir.

**410, e não 404, para expirado e desativado.** O 404 diz que não existe. O 410 diz que existiu e não volta, e clientes e buscadores podem esquecer o link. Os dois estados são finais, porque não há como reativar nem prorrogar. Por isso o 410 fica em cache como qualquer valor, e o link desativado que continua recebendo cliques (o golpe já espalhado) não martela o banco: 100 cliques num link desativado deram no máximo 1 leitura (`DisableApiTest`).

**O link vencido ou desativado continua na tabela, e o código nunca é reaproveitado.** O contador nunca volta atrás (Etapa 4). Liberar o código faria um link antigo, já impresso num panfleto, levar à URL de outra pessoa. A linha também guarda os cliques para o stats.

### Desativação: o cache deixou de ser "sem medo"

**Banco primeiro, cache depois.** Invalidar o cache antes do `UPDATE` abriria uma janela: um miss nesse intervalo lê o link ainda ativo e o põe de volta no cache. Com o banco primeiro, qualquer leitura feita depois do `UPDATE` já vê o link desativado.

**No Redis, a chave é sobrescrita com uma marca, não apagada (`DEL`).** A corrida clássica do cache-aside com invalidação:

```
leitor:       lê o banco (ativo) ........................... SET link:x "ativo"
desativador:            UPDATE disabled ── DEL link:x
```

Depois do `DEL`, o `SET` atrasado do leitor grava a cópia ativa, e o golpe volta a redirecionar até o TTL. A resposta tem duas partes: o desativador grava a marca `D ...` com `SET`, e o leitor preenche com `SET NX`, que só grava se a chave não existir. Se o leitor chega depois da marca, o NX falha (`cache_writes_total{result="skipped"}`). Se chega antes, a marca o sobrescreve. Sobra uma janela: a marca ser despejada pelo LRU do Redis entre os dois `SET`s. Ela dura milissegundos e só acontece com o Redis sem memória (`DisableApiTest.aLateFillDoesNotOverwriteTheDisabledMark`).

**O LRU local é o problema difícil.** O Redis é um só. O LRU local é um por instância, e só a instância que recebeu o `DELETE` sabe dele. Mudar só o banco não basta: o link continua redirecionando de qualquer LRU que o tenha (`DisableApiTest.changingOnlyTheDatabaseLeavesTheCachedCopyRedirecting`). São três mecanismos, em camadas:
- **pub/sub do Redis** (`link-invalidations`): quem desativa publica o código, e cada instância o apaga do seu LRU. No experimento 2, a outra instância parou em 1 a 7 ms;
- **época de invalidação** no `LinkResolver`: a mesma corrida do Redis, dentro da instância. Uma carga que leu o link ativo e termina depois de o aviso chegar não grava o que leu no LRU. A época é uma só para todos os códigos. Uma invalidação de outro código também descarta a gravação, o que custa no máximo uma ida a mais ao Redis;
- **TTL local de 30 s**: o pub/sub do Redis entrega no máximo uma vez, e não guarda nada. Uma instância desconectada no momento, ou se reinscrevendo depois de o Redis reiniciar, perde o aviso. O TTL é o pior caso. Para o link viral, ele custa uma ida ao Redis a cada 30 s por instância.

**503 quando o cache não confirma.** Com o Redis fora, o `DELETE` marca o banco e apaga o LRU desta instância, mas não grava a marca no Redis nem avisa as outras. A resposta é 503 com `Retry-After: 1`, e não 204: o link está desativado na fonte da verdade, mas cópias antigas podem redirecionar por até 30 s (LRU das outras instâncias) ou 1 h (uma cópia antiga no Redis que volta de uma partição). Desativar um golpe é justamente o caso em que "quase" não serve. O `DELETE` é idempotente: repetir é seguro e termina o serviço. Pelo mesmo motivo o nginx pode reenviá-lo para a outra instância, coisa que ele nunca faz com um POST.

**O Redis continua opcional (RNF-04).** O `RedisMessageListenerContainer` lança exceção no `start()` com o Redis fora, e derrubaria a subida do app. Ele começa desligado, e o `InvalidationSubscriber` tenta inscrevê-lo em segundo plano a cada 5 s, conferindo o sucesso com `isListening()` (ver Surpresas). Depois de inscrito, o próprio container se reinscreve se a conexão cair. Conferido de dois jeitos: reiniciando o Redis, e subindo os apps com o Redis parado e ligando-o depois. Nos dois casos, as desativações seguintes chegaram à outra instância em 1 a 3 ms, nas duas direções.

### Por que desativar (e contar, e expirar) só funciona com 302

Com `302 Found`, o navegador volta ao servidor a cada clique. Cada clique passa pelo `LinkController`, que confere o estado, conta o clique e decide entre redirecionar e devolver 410.

Com `301 Moved Permanently`, o navegador guarda o destino e os cliques seguintes nem saem dele (experimento 6 da Etapa 1). Pela RFC 9111, a 301 pode ser guardada em cache sem prazo quando a resposta não traz `Cache-Control`, e os navegadores fazem isso. Depois do primeiro clique, o servidor fica cego:
- o link desativado continua levando ao golpe em todo navegador que já o abriu, e não existe como mandar o navegador esquecer;
- o link expirado continua funcionando para esses navegadores;
- os cliques nunca chegam para ser contados.

Dá para mandar `301` com `Cache-Control: max-age=60`, e a desativação passa a valer em até 60 s. Mas isso é uma 302 com cache curto, e o link passa a ser "permanente por um minuto".

O mesmo raciocínio vale para uma CDN na frente (fora de escopo): cachear a 302 na borda devolve o problema da 301 em menor escala. A desativação teria de chamar a API de purge da CDN, e a contagem teria de vir dos logs da borda.

### Contagem de cliques

**`memory` é o padrão.** O redirect paga um `merge` num `ConcurrentHashMap`, sem rede. A cada 5 s, cada instância grava a soma de cada código numa instrução só (`INSERT ... SELECT unnest(...) ON CONFLICT DO UPDATE SET clicks = clicks + EXCLUDED.clicks`). O link viral com 75 mil cliques na medição virou 22 instruções no teste inteiro (experimento 1). O preço: uma instância morta sem desligar direito leva junto os cliques ainda não consolidados, até 5 s do tráfego dela (4.041 cliques no experimento 4). No desligamento normal, o `ClickFlusher` consolida antes de sair e não perde nada.

**Por que não a sugestão do EC (`INCR` no Redis).** Ela foi implementada (`CLICKS=redis`) e medida. Matar uma instância não perde clique, porque eles já estão no Redis. Mas:
- o Redis desta arquitetura é cache, sem persistência (Etapa 3). Reiniciar o Redis perde os cliques ainda não consolidados de todas as instâncias;
- cada clique paga uma ida ao Redis, inclusive o link viral, que o LRU local servia sem rede. O p99 subiu de 0,52 ms para 0,83 ms;
- com o timeout de 20 ms herdado do cache, a JVM fria perdeu cliques no aquecimento. Uma parte dos "perdidos" tinha sido aplicada, porque o timeout não diz se o comando chegou (ver Surpresas);
- com o Redis travado, cada redirect esperaria os 20 ms do `HINCRBY`.

Para um contador "bom ter" (premissa do curso), perder alguns segundos de uma instância no SIGKILL é aceitável, e `memory` não põe rede no caminho quente. Para cobrar por clique, nenhuma das duas serve: aí o clique vira um evento num log durável (Kafka) e a contagem é um consumidor (EC-23).

**A consolidação é ordenada por código.** A instrução trava as linhas na ordem em que as processa. Duas instâncias consolidando os mesmos códigos em ordens diferentes dariam deadlock: A trava x e espera y, enquanto B trava y e espera x. Com o lote ordenado (`TreeMap`), a segunda instância só espera a primeira.

**O flush tira o código do mapa junto com o valor (`remove`).** Cliques que chegam durante o flush criam uma entrada nova e ficam para a rodada seguinte. Com um `LongAdder` por código, um clique que pegasse o contador logo antes de o flush removê-lo e somasse depois da leitura se perderia. O teste `noClickIsLostOrDoubleCountedWhileFlushing` põe 8 threads somando 16.000 cliques enquanto outra faz flush sem parar, e confere os 16.000.

**`ClickFlusher` é um `SmartLifecycle` com fase abaixo da do servidor web.** No desligamento, o Tomcat termina as requisições em andamento (graceful shutdown) e só depois o flusher faz a última consolidação. Com `@Scheduled` ou `@PreDestroy`, a ordem não seria garantida, e os cliques das últimas requisições cairiam no mapa depois do flush final.

**Cliques numa tabela à parte (`link_clicks`), não numa coluna de `links`.** No Postgres, todo `UPDATE` grava uma versão nova da linha inteira (MVCC). Com o contador em `links`, cada consolidação reescreveria as linhas que o redirect lê, com a URL junto, deixaria versões mortas para o vacuum e mandaria tudo isso no WAL para a réplica. Em `link_clicks`, a linha que muda tem 3 colunas, e `links` continua praticamente imutável.

**O stats é eventualmente consistente.** `clicks` é o que já foi consolidado, até um `flush_interval` atrás, e a resposta diz qual é o intervalo. Com `CLICKS=db`, o número está sempre em dia: é o que essa estratégia compra com uma escrita por clique.

**Conta-se o 302, e só ele.** 404 e 410 não são cliques. Robôs, pré-carregamento de link pelos apps de mensagem e cliques repetidos da mesma pessoa contam. Separá-los é trabalho de analytics, fora do escopo.

**`ALTER TABLE` sem reescrever a tabela.** Desde o Postgres 11, `ADD COLUMN` com `DEFAULT` constante só muda o catálogo. Com os 3,6 bilhões de linhas de 10 anos, a migration leva milissegundos em vez de travar a tabela durante a reescrita.

**Sem autenticação no `DELETE`.** Autenticação está fora do escopo do EC. Em produção, só o dono do link ou a moderação desativam.

## Trade-offs

| Estratégia de cliques | Escritas no Postgres por clique | Rede no redirect | p99 a 3.000/s | Instância morre (SIGKILL) | Redis reinicia | Stats em dia |
|---|---|---|---|---|---|---|
| `none` (Etapa 4) | 0 | nenhuma | 0,55 ms | | | não conta |
| `db` | 1 | 1 ida ao Postgres | **24,4 ms** | não perde | não perde | sempre |
| `redis` | ~0,0001 | 1 ida ao Redis | 0,83 ms | não perde | **perde o pendente de todas** | até 5 s atrás |
| `memory` (padrão) | ~0,0001 | nenhuma | 0,52 ms | **perde até 5 s da instância** | não perde | até 5 s atrás |

| Desativação, outra instância | Pior caso | Medido |
|---|---|---|
| pub/sub + TTL local (padrão) | até 30 s (aviso perdido) | 1 a 7 ms; em 4 de 150 tentativas, saiu um 302 depois do 204 |
| só TTL local (`BROADCAST_INVALIDATION=false`) | `LOCAL_CACHE_TTL` | 10,0 s com TTL de 10 s; ~1.500 redirects para o "golpe" por tentativa |
| sem TTL e sem aviso (Etapa 4) | para sempre, enquanto o link estiver no LRU | `changingOnlyTheDatabaseLeavesTheCachedCopyRedirecting` |

## Alternativas descartadas

- **Job que marca ou apaga os links vencidos.** O link vale até a rodada seguinte, e o cache precisaria ser invalidado. Apagar a linha ainda perderia os cliques. Calcular o estado na leitura não tem nada disso.
- **`DEL` na desativação.** Perde a corrida com o leitor atrasado (ver Decisões).
- **Só TTL curto, sem pub/sub.** Um golpe redirecionando por mais 30 s em cada instância. Com o pub/sub, em milissegundos, e o TTL fica como rede de segurança.
- **Sem cache local.** Resolveria a invalidação entre instâncias de uma vez, mas devolveria a hot key ao Redis, o problema da Etapa 3.
- **`LISTEN/NOTIFY` do Postgres para a invalidação.** O aviso só sai no commit, na mesma fonte da verdade, e o app não teria de publicar nada depois. Mas exige uma conexão dedicada por instância, não passa por um PgBouncer em modo transação, e o Redis já está no desenho para isso. É uma boa alternativa, não uma errada.
- **Invalidação por CDC (Debezium lendo o WAL).** Nenhuma escrita no banco escapa da invalidação, venha de onde vier. Mas acrescenta Kafka e Debezium para um `UPDATE` raro.
- **Redis Streams ou Kafka para a invalidação.** Entrega pelo menos uma vez, com o que ficou fora relendo o que perdeu. O TTL local já limita o que o pub/sub perde, por bem menos.
- **Kafka para os cliques.** É o desenho certo quando o clique vale dinheiro (EC-23). Aqui, uma peça a mais para um contador "bom ter".
- **Contador como coluna de `links`.** Ver Decisões (MVCC).
- **`LongAdder` por código.** Escala melhor na disputa de um mesmo código, mas perde cliques na corrida com o flush. O lock de um bucket do `ConcurrentHashMap` custa nanossegundos, contra a fila de milissegundos na linha do Postgres.
- **Consolidar no Postgres com uma instrução por código** (`batchUpdate` em autocommit). Um commit e uma descarga do WAL por código. Uma instrução com `unnest` faz um commit só.

## Experimentos

Ambiente: o das etapas anteriores (Apple M2, Docker Desktop com 8 CPUs e 7,7 GB, k6 no mesmo host, 7 containers). A CPU é uma leitura do `docker stats` no meio da medição. Os números servem para comparar configurações entre si.

### 1. Contar os cliques do link viral

```bash
CLICKS=none   docker compose up -d && docker compose run --rm -e RATE=3000 k6 run /scripts/clicks.js
CLICKS=db     docker compose up -d && docker compose run --rm -e RATE=3000 k6 run /scripts/clicks.js
CLICKS=redis  docker compose up -d && docker compose run --rm -e RATE=3000 k6 run /scripts/clicks.js
CLICKS=memory docker compose up -d && docker compose run --rm -e RATE=3000 k6 run /scripts/clicks.js
```

Um único código, 3.000 redirects/s pelo load balancer, 20 s de aquecimento descartados e 30 s medidos. No fim, o script espera a consolidação e confere o stats contra os 302.

| Estratégia | p50 | p95 | p99 | Escritas de cliques (teste inteiro) | CPU Postgres | CPU réplica | stats.clicks / 302s |
|---|---|---|---|---|---|---|---|
| `none` | 0,19 ms | 0,31 ms | 0,55 ms | 0 | 0% | ~0% | não conta |
| `db` | 0,30 ms | **5,52 ms** | **24,4 ms** | **147.654** (1 por redirect) | **31%** | **24%** | 147.654 / 147.654 |
| `redis` | 0,26 ms | 0,41 ms | 0,83 ms | 21 | 3% | 0% | 148.817 / 148.928 |
| `memory` | 0,19 ms | 0,32 ms | 0,52 ms | 22 | 3% | 0% | 150.006 / 150.006 |

E com o dobro da taxa, só as duas pontas:

| 6.000/s | p50 | p99 | Iterações descartadas pelo k6 (medição) | Vazão real | CPU Postgres | CPU réplica |
|---|---|---|---|---|---|---|
| `db` | **284 ms** | **470 ms** | **75.514 de 180.000** | ~3.400/s | **181%** | 35% |
| `memory` | 0,15 ms | 1,46 ms | 0 | 6.000/s | 0% | 3% |

- **Com uma escrita por clique, o gargalo é uma linha.** Todos os `UPDATE`s do link viral disputam o lock da mesma linha e entram em fila, um commit de cada vez. A 3.000/s a fila já aparece no p95 e no p99. A 6.000/s ela não esvazia: ~3.400 cliques/s é o teto daquela linha, e o resto espera ou é descartado. Num sistema 1.000:1 de leituras, cada leitura passou a ser uma escrita, com WAL indo para a réplica (24% a 35% de CPU só para acompanhar).
- **`memory` custa o mesmo que não contar:** p99 de 0,52 ms contra 0,55 ms, e 22 instruções para 150 mil cliques.
- **`redis` custa uma ida à rede por clique:** p99 de 0,83 ms. E perdeu 111 cliques (0,07%), todos nos primeiros segundos do aquecimento (ver Surpresas).

### 2. Quanto tempo um link desativado continua redirecionando

```bash
docker compose up -d
docker compose run --rm -e TRIALS=50 k6 run /scripts/disable-propagation.js
BROADCAST_INVALIDATION=false LOCAL_CACHE_TTL=10s docker compose up -d
docker compose run --rm -e TRIALS=3 k6 run /scripts/disable-propagation.js
```

Cada tentativa cria um link, clica nele nas duas instâncias (agora ele está no LRU local das duas e no Redis), desativa por uma e clica na outra a cada 5 ms até receber 410. A direção inversa é `-e APP1=http://app2:8080 -e APP2=http://app1:8080`.

| Configuração | A outra instância ainda redirecionou por | 302s depois do 204 |
|---|---|---|
| pub/sub (padrão), app1→app2, 50 tentativas (primeira rodada) | p50 1 ms, p99 7 ms | 1 em 4 tentativas, 0 nas outras 46 |
| pub/sub, app1→app2 e app2→app1, 50 tentativas cada (depois da correção) | p50 1 ms, p99 2 a 3 ms | 0 |
| pub/sub depois de `docker compose restart redis`, 10 em cada direção | p50 1 ms | 0 |
| pub/sub com os apps subindo sem o Redis, que é ligado depois, 10 em cada direção | p50 1 ms | 0 |
| sem pub/sub, `LOCAL_CACHE_TTL=10s`, 3 tentativas | **10,0 s** (as três) | **~1.515** por tentativa |

- A instância que recebeu o `DELETE` devolveu 410 logo em seguida em todas as tentativas: ela apaga a própria cópia antes de falar com o Redis.
- **O pub/sub é assíncrono.** O `DELETE` responde quando o Redis aceitou a publicação, não quando a outra instância a processou. Por alguns milissegundos, ela ainda pode redirecionar.
- A primeira rodada só testou a direção app1→app2 e deixou passar um bug: a app1 não recebia aviso nenhum (ver Surpresas).
- Sem o aviso, o golpe redirecionou pelo TTL inteiro. Com o padrão de 30 s, seriam ~4.500 redirects por instância nesse ritmo. É o pior caso do padrão quando um aviso se perde.

### 3. Um link viral expira no meio da carga

```bash
docker compose run --rm -e RATE=2000 -e EXPIRES_IN=15 -e AFTER=15 k6 run /scripts/expiration.js
```

| | Antes do `expires_at` | Depois |
|---|---|---|
| 302 | 33.917 | **0** |
| 410 | **0** | 26.085 |

Leituras no banco durante o teste inteiro: **2** (uma por instância), para 60.002 redirects. A cópia em cache trouxe o `expires_at`, e cada instância passou de 302 para 410 no instante certo, sem ir ao banco e sem invalidar nada.

### 4. Cliques perdidos quando uma instância morre

```bash
load/clicks-kill.sh kill                                   # memory, SIGKILL na app1
load/clicks-kill.sh stop                                   # memory, docker compose stop app1
CLICKS=redis docker compose up -d && load/clicks-kill.sh kill
```

2.000 redirects/s, a app1 derrubada aos 20 s e de volta aos 30 s. Os 302s são contados no k6, porque os contadores do `/metrics` morrem com a instância.

| Estratégia | Como a app1 saiu | 302 recebidos | stats.clicks | Perdidos |
|---|---|---|---|---|
| `memory` | SIGKILL | 80.002 | 75.961 | **4.041** (~4 s dos ~1.000/s da app1) |
| `memory` | `stop` (graceful) | 80.002 | 80.002 | **0** |
| `redis` | SIGKILL | 79.929 | 79.929 | **0** |

O SIGKILL na `memory` levou os cliques somados desde a última consolidação. O pior caso são 5 s do tráfego da instância. O `stop` deu tempo de o `ClickFlusher` consolidar. Na `redis`, os cliques já estavam fora da instância. A conta da `redis` muda se quem reinicia é o Redis: aí todas as instâncias perdem o pendente.

## Antes e depois

| Medida | Etapa 4 | Etapa 5 |
|---|---|---|
| Expiração | não existe | `expires_at` opcional; 0 redirects depois do vencimento, 410 vindo do cache |
| Cliques por link | desconhecidos | contados; `memory`: 150.006 de 150.006, 22 escritas |
| p99 do link viral a 3.000/s | 0,55 ms (`none`) | 0,52 ms (`memory`); 24,4 ms se contasse no banco a cada clique |
| Escritas no Postgres por redirect | 0 | ~0,0001 (`memory`); 1 com `db` |
| Desativar um link | impossível (só apagando no banco, e o cache continuaria redirecionando) | 410 em 1 a 7 ms nas duas instâncias; pior caso de 30 s se o aviso se perder |
| TTL no cache | nenhum (mapeamento imutável) | local 30 s, Redis 1 h, nunca além da expiração |
| Leituras no banco para o lab de 200 cliques | até 1 por instância | igual (o caminho de leitura só mudou o que guarda) |

## Surpresas no caminho

- **O "perdido" do timeout nem sempre se perdeu.** Na estratégia `redis`, numa rodada, o app contou 420 `HINCRBY`s com erro e mesmo assim gravou mais cliques do que "contados menos perdidos". Só 111 faltaram de verdade. O comando que estoura os 20 ms já foi enviado, e o Redis muitas vezes o executa: o cliente só não esperou a resposta. É a ambiguidade de todo timeout de escrita, a mesma do POST com a réplica síncrona fora (Etapa 4, experimento 5). Os erros aconteceram todos nos primeiros segundos do aquecimento, com a JVM fria. O timeout de 20 ms foi escolhido para leituras de cache, em que errar custa uma ida ao banco, e não para escritas, em que errar custa um clique.
- **O Spring Boot 4.2 já cria um `RedisMessageListenerContainer`,** com o nome `redisMessageListenerContainer`, para os `@RedisListener`. O meu, com outro nome, dava dois beans do mesmo tipo e um erro de injeção. Com o mesmo nome, o meu substitui o automático.
- **O `start()` do container do pub/sub lança exceção com o Redis fora,** e o `RedisUnreachableApiTest` pegou: o app não subia mais sem o Redis, o que quebra o RNF-04 desde a Etapa 3. Daí a inscrição em segundo plano.
- **A instância dizia "inscrito" sem estar inscrita.** Na subida em compose, a app1 falhou a primeira inscrição (JVM fria contra o `connect-timeout` de 100 ms), tentou de novo 5 s depois, não viu exceção e logou "inscrito". Depois de um `start()` que falhou, o container fica marcado como rodando, e o `start()` seguinte volta sem fazer nada. A app1 nunca recebeu um aviso: desativando pela app2, ela redirecionou o "golpe" pelos 30 s inteiros do TTL local. O experimento 2 só desativava pela app1 e não viu. Quem viu foi um teste intermitente, que publicava antes de a inscrição existir. A correção é conferir `isListening()` e chamar `stop()` antes de tentar de novo. Uma falha que o sistema não percebe é pior que uma falha que ele percebe: o TTL local limitou o estrago, que é para isso que ele existe.
- **O Spring Framework 7 pausa os contextos de teste em cache.** Um contexto que não está em uso tem os beans de ciclo de vida parados, e eles são religados quando outra classe de teste o reutiliza, mas só os que têm `autoStartup`. A inscrição era feita por um `ApplicationRunner`, que roda uma vez só, e o contexto compartilhado voltava da pausa sem pub/sub. Passou a ser um `SmartLifecycle` (`InvalidationSubscriber`), que liga e desliga junto com o contexto. Em produção não há pausa, mas o desenho ficou mais certo: o mesmo ciclo de vida para subir, desligar e religar.
- **Mudar o formato do valor no cache é uma migração.** Um teste antigo gravava no Redis a URL pura, no formato da Etapa 4. O código novo falhou ao decodificar, tratou como erro de cache e foi ao banco: 404, sem estrago. O contrário seria pior. Num deploy gradual, uma instância antiga leria `A - https://...` e mandaria o navegador para o `Location: A - https://...`. Aqui cada etapa sobe com um Redis vazio. Em produção, o formato novo iria num prefixo de chave novo (`link:v2:`), e as duas versões conviveriam sem se ler.
- **O `grep` do macOS não entende `\s`.** O `clicks-kill.sh` não achou a linha do resumo do k6 na primeira rodada e mostrou "perdidos: −75.961". Os números estavam no log. Trocado por `[[:space:]]`.
