# EC-01 — Etapa 1: MVP com contador + base62

## O que foi feito

App Spring Boot + Postgres. `POST /api/links` cria o link, `GET /{code}` redireciona com `302`.

- **Contador global → base62.** Uma sequence do Postgres (`link_id_seq`) dá o número, e o `Base62` o transforma em código: 1 → `1`, 62 → `10`, 62⁷ − 1 → `ZZZZZZZ`.
- **Estratégia hash, só para o experimento.** SHA-256 da URL truncado em N caracteres, com retry e sufixo na colisão. As duas estratégias implementam `CodeGenerator` e são escolhidas por `SHORTENER_CODE_STRATEGY=counter|hash`.
- **Métricas em `/metrics`:**
  - `db_reads_total{query="redirect"|"collision_check"}`: SELECTs na tabela `links`. É o número que o lab do curso observa.
  - `redirects_total{result="found"|"not_found"}`
  - `links_shortened_total{strategy}`
  - `code_generation_retries_total{strategy}`: vezes que o código proposto já existia.

| Requisito | Onde | Teste |
|-----------|------|-------|
| RF-01 criar link | `LinkController.create`, `LinkService.create` | `LinkApiTest.createsAShortLinkWithUpToSevenBase62Characters`, `rejectsInvalidUrls` |
| RF-02 redirect | `LinkController.redirect` | `redirectsToTheOriginalUrlWith302`, `unknownCodeReturns404` |
| RF-03 até 7 caracteres, nunca repete | sequence com `MAXVALUE 62⁷−1` + PRIMARY KEY | `everyCreationGetsADistinctCode`, `Base62Test`, `HashStrategyApiTest.collisionsAreRetriedAndCodesStayUnique` |
| RF-04 não enumerável | **não atendido de propósito**: é a Etapa 2 | experimento 3 abaixo |

Arquivos principais, em `backend/src/main/java/dev/systemdesign/shortener/`: `Base62`, `CounterCodeGenerator`, `HashCodeGenerator`, `LinkService` (laço de criação e retry), `LinkRepository` (SQL e `db_reads_total`). A migração fica em `backend/src/main/resources/db/migration/V1__create_links.sql`.

## Como rodar

```bash
cd implementations/EC-01-encurtador-url/etapa-1
docker compose up -d --build

curl -X POST localhost:10180/api/links -H 'Content-Type: application/json' -d '{"url":"https://example.com/artigo"}'
# {"code":"1","short_url":"http://localhost:10180/1"}
curl -i localhost:10180/1        # 302, Location: https://example.com/artigo
curl -s localhost:10180/metrics | grep -E '^(db_reads|redirects|links_shortened|code_generation)'

psql -h localhost -p 10132 -U shortener shortener   # senha: shortener

docker compose down       # mantém os dados; "down -v" apaga o volume do Postgres
```

Testes (precisam de Docker para o Testcontainers): `cd backend && ./mvnw test`. São 27 testes: unitários do base62 e do hash, e de API com Postgres de verdade.

Os scripts k6 rodam num container na rede do compose, sem precisar de k6 no host:

```bash
docker compose run --rm k6 run /scripts/<script>.js
```

| Variável do `up` | Padrão | Uso |
|------------------|--------|-----|
| `CODE_STRATEGY` | `counter` | `hash` para o experimento 2 |
| `HASH_LENGTH` | `7` | caracteres do código na estratégia hash |
| `REDIRECT_STATUS` | `302` | `301` para o experimento 6 |
| `LOG_LEVEL` | `INFO` | `DEBUG` loga cada redirect servido |

## Decisões

**Sequence do Postgres como contador.** O banco já existe e a sequence resolve as duas garantias do RNF-03: o `nextval` é atômico, então duas requisições simultâneas nunca recebem o mesmo número, e não volta atrás nem num rollback nem num crash. Como base62 é uma bijeção, números distintos viram códigos distintos. Por isso o contador nunca precisa conferir se o código já existe. Custo: uma ida ao banco a mais por criação. A 12 escritas/s isso não importa.

**`MAXVALUE 3521614606207` (62⁷ − 1) na sequence.** Quem garante o limite de 7 caracteres do RF-03 é o banco: quando os números acabarem, o `nextval` falha em vez de gerar um código de 8 caracteres.

**A sequence começa em 1.** Os primeiros códigos são `1`, `2`, `3`... O RF-03 aceita "até 7 caracteres". Começar em 62⁶ faria todos os códigos terem 7 caracteres, mas eles continuariam sequenciais. Começando em 1, o problema da Etapa 2 fica à vista.

**`INSERT ... ON CONFLICT (code) DO NOTHING` em vez de SELECT seguido de INSERT.** A verificação e a gravação acontecem numa instrução atômica, e a PRIMARY KEY decide a unicidade. Com SELECT e depois INSERT, duas requisições poderiam ver "não existe" ao mesmo tempo. O contador não precisaria disso, mas as duas estratégias passam pelo mesmo laço (`LinkService.create`) e contam retries na mesma métrica. Assim o "zero retries" do contador é medido, não deduzido.

**Hash: `hash mod 62ᴺ` em vez dos "primeiros N caracteres".** O curso fala em pegar os primeiros N caracteres do hash. O primeiro dígito de um número grande é enviesado (não é uniforme), e os N dígitos menos significativos não são. O efeito é o mesmo, N caracteres tirados do hash, mas sem viés.

**Hash: a mesma URL devolve o código que já existe.** Se o código proposto colide com uma linha que tem a mesma URL, o serviço devolve o link existente. É a única vantagem real do hash sobre o contador: deduplicação de graça. Com o contador, encurtar a mesma URL duas vezes gera dois códigos.

**`302` por padrão, `301` configurável.** Com `302` todo clique chega ao servidor, e é isso que permite contar cliques, desativar e expirar links (Etapa 5). O custo aparece no experimento 5: cada clique é uma leitura no banco.

**Regex na rota: `/{code:[0-9a-zA-Z]{1,7}}`.** O que não pode ser código (`/favicon.ico`, 8 caracteres) volta 404 sem ir ao banco. Efeito colateral: os códigos dividem o espaço de nomes com as rotas do app. `metrics`, `health` e `error` são códigos base62 válidos, mas as rotas fixas têm prioridade, e um link com um desses códigos ficaria inacessível. Por isso serviços reais servem os links num domínio só deles (bit.ly) e a API em outro.

**Postgres e uma tabela, sem JPA.** O acesso é chave-valor: um código, uma URL, sem joins. A PRIMARY KEY dá o índice da leitura. Com duas consultas, o `JdbcClient` deixa o SQL à vista, e o JPA não acrescentaria nada.

## Trade-offs

| | Contador (padrão) | Hash truncado |
|---|---|---|
| Colisões | nunca | probabilidade = links na tabela / 62ᴺ, cresce com o tempo |
| Idas ao banco por criação | 2 (`nextval` + INSERT) | 1 + 2 por colisão (INSERT recusado + SELECT para conferir a URL) |
| Mesma URL duas vezes | dois códigos | o mesmo código (deduplicação) |
| Estado central | a sequence: ponto único, acessado a cada criação (Etapa 4) | nenhum |
| Enumerável | **sim**: código + 1 é o próximo link (Etapa 2) | não de forma trivial |
| Lacunas | sim, depois de um crash (ver abaixo) | não se aplica |

## Alternativas descartadas

- **`UPDATE counter SET value = value + 1 RETURNING value` numa tabela.** Também é atômico (lock na linha), mas serializa todas as criações nessa linha. A sequence não segura lock de transação. A Etapa 2 volta a esse assunto ao comparar com o contador ingênuo.
- **`INCR` no Redis como contador.** Rápido, mas só é durável com AOF e `fsync` a cada escrita. Sem isso, um crash perde os últimos incrementos e o contador **repete** números, violando o RNF-03. Repetir é pior que pular.
- **Código aleatório + verificação.** Tem as colisões do hash sem a deduplicação.
- **Snowflake / UUID.** Um ID de 64 bits dá 11 caracteres em base62, e um UUID dá 22. Os dois estouram os 7 caracteres do RF-03.
- **Cache.** Fica para a Etapa 3. A Etapa 1 precisa mostrar o problema que o cache resolve.

## Experimentos

Ambiente das medições: Apple M2 (8 núcleos), Docker Desktop com 8 CPUs e 7,7 GB, k6 no mesmo host (disputa CPU com o app). Os números servem para comparar uma etapa com outra na mesma máquina, não como capacidade absoluta. CPU vem do `docker stats` (100% = 1 núcleo).

### 1. Lab do curso: 200 requisições num link

```bash
docker compose run --rm k6 run /scripts/lab-200-redirects.js
```

**Resultado: 200 redirects servidos, 200 leituras no banco.** O teste `LinkApiTest.everyRedirectReadsTheDatabase` registra a mesma coisa. Na Etapa 3 o número esperado é 1.

### 2. Hash vs contador: retries por faixa de tamanho da tabela

```bash
docker compose down -v && CODE_STRATEGY=hash HASH_LENGTH=4 docker compose up -d
docker compose run --rm k6 run /scripts/hash-vs-counter.js
docker compose down -v && docker compose up -d                       # contador
docker compose run --rm k6 run /scripts/hash-vs-counter.js
```

O script cria 100 mil links com um único VU, em sequência, então a i-ésima criação encontra exatamente i links na tabela. Por isso a tabela precisa começar vazia (`down -v`).

| Links na tabela | Contador | Hash, 4 caracteres (62⁴ ≈ 14,8 mi) | Teoria (4) | Hash, 3 caracteres (62³ = 238 mil) | Teoria (3) |
|---|---|---|---|---|---|
| 0k–10k | 0 | 4 | 3 | 214 (2,1%) | 2,1% |
| 10k–20k | 0 | 5 | 10 | 680 (6,8%) | 6,7% |
| 20k–30k | 0 | 22 | 17 | 1.213 (12,1%) | 11,7% |
| 30k–40k | 0 | 25 | 24 | 1.715 (17,2%) | 17,2% |
| 40k–50k | 0 | 20 | 31 | 2.437 (24,4%) | 23,3% |
| 50k–60k | 0 | 35 | 37 | 3.014 (30,1%) | 30,0% |
| 60k–70k | 0 | 35 | 44 | 3.804 (38,0%) | 37,5% |
| 70k–80k | 0 | 63 | 51 | 4.576 (45,8%) | 45,9% |
| 80k–90k | 0 | 54 | 58 | 5.472 (54,7%) | 55,4% |
| 90k–100k | 0 | 56 | 65 | 6.666 (66,7%) | 66,3% |
| **total** | **0** | **319** | 340 | **29.791** | 29.655 |

- **Teoria.** Com α = links na tabela / 62ᴺ, cada tentativa colide com probabilidade α, e o número esperado de tentativas falhas por criação é α / (1 − α) (distribuição geométrica). Somando sobre as criações, o total é 62ᴺ × (−ln(1 − α) − α).
- Enquanto α é pequeno (4 caracteres), α / (1 − α) ≈ α, e o total fica ≈ n² / (2 × 62ᴺ) = 338: o paradoxo do aniversário. Com a tabela enchendo (3 caracteres), o denominador pesa, e cada retry também pode colidir.
- Com 4 caracteres a curva é linear. Com 3 ela acelera: na última faixa foram 0,67 retry por criação, e cada retry custa um INSERT recusado e um SELECT (`db_reads_total{query="collision_check"}` = 29.791).
- Nenhuma criação esgotou as 10 tentativas (`shortener.max-attempts`), mas com α = 0,42 a chance de falhar 10 vezes seguidas já é 0,42¹⁰ ≈ 1,7 × 10⁻⁴ por criação.
- Com 7 caracteres e os 3,6 bilhões de links do curso, α ≈ 0,1%: retries raros, mas crescendo para sempre. O contador mede zero em qualquer tamanho.
- Os 100 mil links levaram de 34 a 47 s em cada rodada (~0,3 ms por criação). A latência de criação não é o ponto do experimento, porque cada rodada começa com a JVM fria.

### 3. Enumeração

```bash
docker compose run --rm k6 run /scripts/enumeration.js
```

"Outros usuários" criam 50 links com URLs que deveriam ser privadas. O atacante cria o próprio link (`Q` → 52), subtrai 1, 2, 3... e tenta cada código vizinho.

**Resultado: 50 de 50 links de outros usuários encontrados**, por exemplo `P → https://docs.example.com/private/pe44ilxwcwg`. É o problema que a Etapa 2 resolve. O mesmo script deve encontrar 0.

### 5. Hot key: carga num único código

```bash
docker compose run --rm -e RATE=8000 k6 run /scripts/hot-key.js
docker stats ec01-etapa1-postgres-1 ec01-etapa1-app-1        # em outro terminal
```

São 30 s de aquecimento descartado e depois 60 s medidos, à mesma taxa (`constant-arrival-rate`). As latências são do cenário `measure`.

| Taxa | Linhas na tabela | p50 | p95 | p99 | CPU Postgres | CPU app | Leituras por redirect |
|---|---|---|---|---|---|---|---|
| 1.000/s | ~60 | 0,18 ms | 0,25 ms | 0,57 ms | 5% | 10% | 1,000 |
| 4.000/s | ~60 | 0,18 ms | 0,39 ms | 0,63 ms | 17% | 40% | 1,000 |
| 8.000/s | ~60 | 0,17 ms | 0,40 ms | 1,30 ms | 25% | 78% | 1,000 |
| 12.000/s | ~60 | 0,17 ms | 0,48 ms | 1,79 ms | 38% | 108% | 1,000 |
| 8.000/s | 100 mil | 0,17 ms | 0,40 ms | 1,51 ms | 23% | 79% | 1,000 |

A 12.000/s o k6 descartou 0,16% das iterações (1.121 de 720 mil) por falta de VUs livres: é perto do limite desta máquina.

O que esses números mostram e o que não mostram:
- **O banco não "cai" em escala de laboratório.** Uma linha quente fica no `shared_buffers`, e cada consulta custa microssegundos. O problema é a **proporcionalidade**: cada clique é uma consulta, um empréstimo do pool de 10 conexões e uma ida pela rede. A CPU do Postgres sobe junto com o tráfego (~3% de um núcleo a cada 1.000 req/s aqui), e a única forma de aguentar mais cliques é dar mais trabalho ao banco. Aqui app e banco estão na mesma máquina, com rede de microssegundos. Em produção cada ida custa de 0,5 a 1 ms, e o link viral divide o banco com todos os outros links.
- **O `Postgres` confirma a contagem do app.** Com ~60 linhas o planner prefere `Seq Scan` (a tabela inteira cabe numa página de 8 KB). Com 100 mil linhas ele passa a usar `Index Scan using links_pkey`. Na rodada com 100 mil linhas, `idx_scan` em `pg_stat_user_tables` subiu exatamente o número de redirects mais 1 (718.854 contra 718.853 redirects; o 1 é o INSERT do setup, que consulta o índice no `ON CONFLICT`). Nas rodadas com ~60 linhas, quem acompanhou os redirects foi o `seq_scan`.
- A Etapa 3 repete esta tabela com cache. O alvo é ≈ 0 leitura por redirect e a CPU do Postgres parada.

### 6. 301 vs 302

```bash
REDIRECT_STATUS=301 LOG_LEVEL=DEBUG docker compose up -d
# crie um link e abra http://localhost:10180/<código> duas vezes no navegador
docker compose logs app | grep "redirect code"
```

Conferido aqui só com `curl`: a resposta vem com `301`, e cada requisição gera uma linha `redirect code=1 status=301` no log. O `curl` não guarda redirects, então duas requisições dão duas linhas. **Falta rodar no navegador**: com `301`, o segundo clique não deve gerar linha nenhuma. Volte ao padrão com `docker compose up -d`.

### RNF-03: o contador depois de um crash

```bash
# crie 3 links (códigos 1, 2, 3)
docker compose kill -s SIGKILL postgres && docker compose start postgres
# crie mais 3
```

**Resultado: `1`, `2`, `3` → crash → `y` (34), `z` (35), `A` (36).** Pulou 30 números e não repetiu nenhum. O Postgres grava a sequence no WAL 32 valores adiante, para não escrever um registro de WAL a cada `nextval`, e depois do crash retoma do valor gravado. Ele troca lacunas por desempenho, nunca por repetição. O app voltou sozinho: o pool de conexões descartou as conexões mortas.

## Linha de base para as próximas etapas

| Medida | Etapa 1 | Quem muda |
|---|---|---|
| Leituras no banco para 200 cliques no mesmo link | 200 | Etapa 3 (alvo: 1) |
| Leituras por redirect sob carga (hot key) | 1,000 | Etapa 3 (alvo: ≈ 0) |
| Links vizinhos achados por enumeração | 50 de 50 | Etapa 2 (alvo: 0) |
| Retries do contador em 100 mil criações | 0 | Etapa 2 precisa manter 0 (a função de embaralhamento é bijetora) |
| Idas à sequence por criação | 1 | Etapa 4 (alvo: 1 a cada bloco de IDs) |

## Surpresas no caminho

- **`/metrics` virou um código.** O Spring Boot desliga os exportadores de métricas nos testes. Sem o registro do Prometheus, o endpoint não existia, e o `GET /metrics` caiu na rota `/{code}` como o código `metrics`: 404. Foi a colisão de espaço de nomes descrita acima, acontecendo de verdade. A correção nos testes é `@AutoConfigureMetrics`.
- **`links.created` virou `links_total`.** O formato do Prometheus reserva o sufixo `_created` (horário de criação de um contador), e o Micrometer o corta. A métrica se chama `links_shortened_total`.
- **`docker compose run` recriou o app.** Com `depends_on: app` no serviço do k6, o `run` refazia o app com as variáveis do shell atual e desfazia o `CODE_STRATEGY=hash` passado no `up`. O k6 ficou sem `depends_on`, e os scripts esperam o `/health` sozinhos.
- O Spring Boot 4.2 moveu `server.error.include-message` para `spring.web.error.include-message`.
