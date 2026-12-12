# EC-01 — Etapa 2: códigos imprevisíveis e contador seguro sob concorrência

## O que foi feito

A Etapa 1 deixou dois problemas: o código é sequencial (quem subtrai 1 do próprio código acha o link do vizinho) e o contador só é correto porque a sequence do Postgres é atômica, o que nada no código mostrava. Esta etapa resolve o primeiro e põe o segundo à prova.

- **Contador → embaralhamento → base62.** O número do contador passa por uma bijeção secreta de [0, 62⁷) em [0, 62⁷) antes do base62, e o código tem sempre 7 caracteres. São três funções, escolhidas por `SHORTENER_SCRAMBLER`:
  - `feistel` (padrão): rede de Feistel de 10 rodadas com HMAC-SHA256 e chave secreta, mais cycle walking para caber em 62⁷;
  - `affine`: o exemplo do curso, `(n × P + K) mod 62⁷`. Fica para o experimento, porque dois códigos consecutivos entregam o P;
  - `none`: sem embaralhamento, o "antes" da Etapa 1 no mesmo build.
- **Race condition do contador.** Uma tabela `counters` e cinco formas de contar, lado a lado em `IdCounters`, escolhidas por `SHORTENER_COUNTER`:
  - `sequence` (padrão, o mesmo da Etapa 1);
  - `naive`: SELECT, soma 1 no Java, UPDATE;
  - `naive-transaction`: o mesmo, dentro de uma transação;
  - `update-returning`: `UPDATE ... SET value = value + 1 RETURNING value`;
  - `select-for-update`: o ingênuo com `FOR UPDATE` numa transação.
- **Métrica nova:** `shortener_config{strategy, counter, scrambler}`, para cada script k6 dizer o que mediu. As da Etapa 1 continuam.

| Requisito | Onde | Teste |
|-----------|------|-------|
| RF-04 não enumerável | `FeistelScrambler`, `CounterCodeGenerator` | `LinkApiTest.neighbouringNumbersAreNotLinks`, `differenceBetweenConsecutiveCodesRevealsNothing`, `FeistelScramblerTest.differenceBetweenConsecutiveCodesHasNoPattern` |
| RF-03 continua: 7 caracteres, nunca repete | a função é bijetora | `FeistelScramblerTest.isABijectionOnSmallDomains`, `consecutiveIdsGiveDistinctCodes`, `AffineScramblerTest.isABijectionOnASmallDomain`, `LinkApiTest.createsAShortLinkWithSevenBase62Characters` |
| RNF-03 sob concorrência | `IdCounters.sequence` | `IdCounterRaceTest.atomicCountersNeverRepeatANumber` (também `update-returning` e `select-for-update`) |
| Aceite: 1.000 criações concorrentes geram 1.000 códigos distintos | | `ConcurrentCreationApiTest`: 1.000 × 201, 1.000 códigos, zero retries |
| Race condition demonstrada | `IdCounters.naive`, `naiveTransaction` | `IdCounterRaceTest.naiveCountersRepeatNumbersUnderConcurrency`, `naiveCounterPassesASequentialTest`, `NaiveCounterApiTest` |
| Fraqueza do afim | `AffineScrambler` | `AffineScramblerTest.twoConsecutiveCodesLeakTheMultiplierAndTheNeighbours` |

Arquivos novos, em `backend/src/main/java/dev/systemdesign/shortener/`: `IdScrambler`, `AffineScrambler`, `FeistelScrambler`, `IdCounter`, `IdCounters`. A migração `V2__create_counters.sql` cria a tabela do experimento; a `V1` é a da Etapa 1.

## Como rodar

```bash
cd implementations/EC-01-encurtador-url/etapa-1 && docker compose down   # mesmas portas
cd ../etapa-2
docker compose up -d --build

curl -X POST localhost:10180/api/links -H 'Content-Type: application/json' -d '{"url":"https://example.com/artigo"}'
# {"code":"iRk5qlO","short_url":"http://localhost:10180/iRk5qlO"}
curl -i localhost:10180/iRk5qlO     # 302, Location: https://example.com/artigo
curl -s localhost:10180/metrics | grep -E '^(shortener_config|code_generation|links_shortened)'

docker compose down -v    # apaga o banco: necessário entre rodadas com contadores diferentes (ver Decisões)
```

Testes (precisam de Docker para o Testcontainers): `cd backend && ./mvnw test`. São 58: unitários do base62, do hash, do afim e do Feistel, e de API e de concorrência com Postgres de verdade. Os testes do contador ingênuo imprimem quantos números ele repetiu, e os 500 dele aparecem no log com stack trace, de propósito.

| Variável do `up` | Padrão | Uso |
|------------------|--------|-----|
| `SCRAMBLER` | `feistel` | `affine` ou `none` para o experimento 3 |
| `COUNTER` | `sequence` | `naive`, `naive-transaction`, `update-returning`, `select-for-update` para o experimento 4 |
| `FEISTEL_KEY`, `AFFINE_MULTIPLIER`, `AFFINE_OFFSET` | valores de laboratório | os segredos do embaralhamento |
| `CODE_STRATEGY`, `HASH_LENGTH`, `REDIRECT_STATUS`, `LOG_LEVEL` | como na Etapa 1 | experimentos 2 e 6 |

## Decisões

**Feistel como padrão, não o afim do curso.** O afim é bijetor e cumpre a letra do RF-04: decodificar e somar 1 não dá o próximo link. Mas é linear: `f(n + 1) − f(n) = P` para todo n. Quem cria dois links em sequência e subtrai os códigos recebe o P, sem saber nada do segredo, e `meu código − P, − 2P...` são os vizinhos. O experimento 3 achou 50 de 50 links assim. Na rede de Feistel, cada rodada mistura uma metade do número com um HMAC da outra, e a diferença entre códigos consecutivos não se repete (`FeistelScramblerTest` confere 1.000 diferenças distintas). O custo é umas 50 linhas de código.

**Bijeção, não hash.** Embaralhar com um hash também esconderia a ordem, mas um hash junta números diferentes no mesmo resultado, e as colisões da Etapa 1 voltariam. Uma bijeção de [0, 62⁷) nele mesmo leva números distintos a números distintos, e o contador continua sem retry nenhum: 0 em 100 mil criações, como na Etapa 1. Os testes conferem a bijeção em domínios pequenos, todos os números, e o `unscramble` que desfaz o `scramble` é a prova de que nada se perde.

**Por que a rede de Feistel é bijetora.** A rodada faz `(L, R) → (R, L xor F(R))` e é desfeita por `(L, R) = (R' xor F(L'), L')`, qualquer que seja F. Por isso F pode ser um HMAC, que não tem inversa. A rede trabalha em 42 bits (2⁴² ≈ 1,25 × 62⁷). Quando o resultado passa de 62⁷, ela é aplicada de novo até cair dentro (cycle walking), o que mantém a bijeção.

**Código sempre com 7 caracteres.** O número embaralhado cai em qualquer ponto de [0, 62⁷). Sem completar com `0` à esquerda, 1 em 62 códigos sairia com 6 caracteres ou menos. O RF-03 aceita "até 7"; tamanho fixo não diz nada sobre o número.

**O embaralhamento só roda na criação.** O redirect procura o código direto na PRIMARY KEY, sem desfazer nada. O caminho quente não muda, e o segredo não é necessário para servir um clique.

**Segredos na configuração, validados na subida.** P, K e a chave do Feistel vêm de variáveis de ambiente (os padrões são de laboratório). Um P par ou múltiplo de 31 derruba o app na subida: sem inverso, f juntaria dois números no mesmo código. O P padrão é ≈ 62⁷/φ (razão áurea), ímpar e não múltiplo de 31. É o multiplicador do hashing de Fibonacci, que espalha números consecutivos o mais uniformemente possível. Isso deixa a saída com cara de aleatória, mas não a torna segura, como o experimento 3 mostra.

**A sequence continua sendo o contador.** As variantes em tabela existem para o experimento e usam todas a mesma linha, para que a única diferença entre elas seja a atomicidade. A sequence venceu as correções em tabela em vazão (abaixo) e não cria uma linha quente.

**A PRIMARY KEY é a última defesa.** No experimento 4, o contador ingênuo repetiu 3.514 números e nenhum código repetido chegou a um cliente: o `INSERT ... ON CONFLICT DO NOTHING` recusou cada um, e o serviço tentou de novo. O bug de correção virou retries e 500. Com um banco que sobrescreve a chave (um `SET` do Redis, um upsert), cada repetição faria o link de alguém apontar para a URL de outra pessoa, sem erro nenhum.

**Trocar o segredo ou o contador num banco com dados gera colisões.** A garantia "nunca colide" vale para uma permutação e um contador. Com outra chave, o número 1.000 pode cair no código que o número 7 tinha com a chave antiga. Cada criação colide com probabilidade (links na tabela) / 62⁷, e o laço de retry com a PRIMARY KEY absorve. Trocar `COUNTER` de `sequence` para uma variante em tabela é pior: os dois contadores começam em 1 e reentregam os mesmos números. Por isso cada rodada do experimento começa com `down -v`.

## Trade-offs

| | `none` (Etapa 1) | `affine` | `feistel` (padrão) |
|---|---|---|---|
| Código − 1 é um link | sim | não | não |
| Dois códigos meus entregam os vizinhos | sim (Δ = 1) | **sim (Δ = P)** | não |
| Bijetora (zero colisões) | sim | sim, se P coprimo de 62⁷ | sim |
| Custo por criação | nenhum | uma conta com `BigInteger` | ~12 HMACs, invisível no tempo de criação |
| Segredo | nenhum | P e K | uma chave |

| Contador | Correto sob concorrência | Trava | Idas ao banco | Criações/s com 50 VUs (rodada 2) |
|---|---|---|---|---|
| `sequence` | sim | nenhuma | 1 | 8.284 |
| `update-returning` | sim | a linha, até o commit | 1 | 2.532 |
| `select-for-update` | sim | a linha, da leitura ao commit | 3 (SELECT, UPDATE, COMMIT) | 1.531 |
| `naive` | **não** | nenhuma | 2 | 371 (49% de falhas) |
| `naive-transaction` | **não** | a linha, só no UPDATE | 3 | não medido; repete números como o `naive` |

## Alternativas descartadas

- **XOR com um segredo.** É bijetor, mas `n` e `n + 1` costumam diferir só nos bits baixos, e o XOR preserva isso: trocar os últimos bits do próprio código acha os vizinhos.
- **Embaralhar o alfabeto do base62 (o que Hashids e Sqids fazem).** Muda os símbolos, não a ordem. Com alguns códigos, a ordem do alfabeto se reconstrói. A documentação do Sqids avisa que ele não é criptografia.
- **Hash do número, truncado.** Esconde a ordem e traz as colisões de volta (ver "Bijeção, não hash").
- **FF1 de uma biblioteca.** É o que eu usaria em produção. Aqui o embaralhamento é o conceito estudado, então foi implementado (convenção "implementar, não importar"), com HMAC do JDK como primitiva.
- **Guardar o número e calcular o código na volta.** A reversibilidade permitiria `id BIGINT` como chave e um redirect que desfaz o embaralhamento. Não economiza nada (um `VARCHAR(7)` ocupa os mesmos 8 bytes) e amarra todo link existente à chave: trocá-la quebraria todos.
- **Corrigir o ingênuo com REPEATABLE READ ou SERIALIZABLE.** O Postgres detectaria a escrita concorrente e abortaria a segunda transação. Ficaria correto, mas por detecção: a requisição precisaria de um laço de retry só para o contador. O `UPDATE ... RETURNING` evita o conflito em vez de detectá-lo.
- **`synchronous_commit = off` para acelerar as correções em tabela.** Medido abaixo: elimina a diferença de vazão. Descartado porque um crash do Postgres perde os últimos commits (até 3 × `wal_writer_delay` = 600 ms). O cliente já recebeu o código, a linha some, e o contador entrega o mesmo número a outra URL. Viola o RNF-02 e o RNF-03.

## Experimentos

Ambiente: o mesmo da Etapa 1 (Apple M2, Docker Desktop com 8 CPUs e 7,7 GB, k6 no mesmo host). Os números servem para comparar etapas e variantes na mesma máquina.

### 3. Enumeração

```bash
docker compose run --rm k6 run /scripts/enumeration.js                  # feistel
docker compose down -v && SCRAMBLER=affine docker compose up -d && docker compose run --rm k6 run /scripts/enumeration.js
docker compose down -v && SCRAMBLER=none docker compose up -d && docker compose run --rm k6 run /scripts/enumeration.js
```

"Outros usuários" criam 50 links privados. Logo depois o atacante cria dois links seus e tenta dois ataques: o trivial da Etapa 1 (`meu − k`) e o diferencial (`meu − k·Δ`, com Δ = diferença entre os dois códigos dele, módulo 62⁷).

| Embaralhamento | Códigos do atacante | Δ | Ataque trivial | Ataque diferencial |
|---|---|---|---|---|
| Etapa 1 | `Q` | | 50 de 50 | não existia |
| `none` | `000000P`, `000000Q` | 1 | 50 de 50 | 50 de 50 |
| `affine` | `xpkNtZv`, `9J3Bmnq` | **2.176.477.521.915 = P** | 0 de 50 | **50 de 50** |
| `feistel` | `Wf0cUU4`, `0o1qfIL` | 235.464.092.447 | **0 de 50** | **0 de 50** |

- Com o afim, o atacante leu o multiplicador secreto na diferença de dois códigos seus e achou todos os vizinhos, como `V5BZBBA → https://docs.example.com/private/fg42os3j1cl`.
- **Não enumerável não quer dizer impossível de adivinhar.** Com os 3,6 bilhões de links do curso em 62⁷ ≈ 3,5 trilhões de códigos, 1 código aleatório em cada ~980 é um link válido. Um robô que sorteia códigos acha links, embaralhados ou não. O RF-04 pede só "não de forma trivial". Contra a adivinhação, a defesa é limitar tentativas (rate limiting, o EC-02) ou usar códigos mais longos.

### 4. Race condition

```bash
docker compose down -v && COUNTER=naive docker compose up -d
docker compose run --rm k6 run /scripts/race-condition.js
# repita com naive-transaction, update-returning, select-for-update e sequence
docker compose exec postgres psql -U shortener -d shortener -c "SELECT value FROM counters"
```

500 criações, 50 em paralelo (`http.batch` num único VU, para contar os códigos distintos). Sem aquecimento: o resultado é uma contagem.

| Contador | 201 | 500 | Códigos distintos entre os 201 | Números repetidos (retries) | Tempo |
|---|---|---|---|---|---|
| `naive` | 249 | 251 | 249 | 3.514 | 1,50 s |
| `naive-transaction` | 333 | 167 | 333 | 2.872 | 1,47 s |
| `update-returning` | 500 | 0 | 500 | 0 | 0,40 s |
| `select-for-update` | 500 | 0 | 500 | 0 | 0,53 s |
| `sequence` | 500 | 0 | 500 | 0 | 0,26 s |

O que os números mostram:
- **O ingênuo repete quase tudo.** No teste direto no contador, sem HTTP (`IdCounterRaceTest`, 500 chamadas em 50 threads), foram de 412 a 462 números repetidos em quatro rodadas. Com 10 conexões no pool, entre o SELECT e o UPDATE de uma requisição até nove outras podem ler o mesmo valor.
- **O ingênuo anda para trás.** Numa segunda rodada (215 criados, 285 falhas, 3.657 retries), o contador terminou em **200 com 215 links gravados**. Uma requisição lenta gravou um valor antigo por cima de um mais novo. Daí em diante, o contador reentrega números já usados, e cada retry colide de novo, até as 10 tentativas acabarem.
- **O estrago fica depois do pico.** Depois dessa rodada, 20 criações **sequenciais**, sem concorrência nenhuma: a primeira deu 500 (os números 201 a 210 já existiam) e houve 15 retries. Quem pagou foi um usuário que chegou depois da corrida.
- **A transação não corrige.** `naive-transaction` repete tanto quanto o `naive`. Em READ COMMITTED o SELECT não trava, e o UPDATE da segunda transação espera a primeira e grava o mesmo valor por cima. A transação faz os passos irem juntos, não impede que outra transação leia o mesmo valor no meio.
- **Todo teste sequencial passa.** `IdCounterRaceTest.naiveCounterPassesASequentialTest` conta 100 números seguidos sem erro com o ingênuo. É assim que esse bug chega à produção.
- **A PRIMARY KEY segurou.** Em todas as rodadas, os códigos distintos são exatamente os 201: nenhum cliente recebeu um código de outro.

### Custo das correções

```bash
docker compose down -v && COUNTER=update-returning docker compose up -d
docker compose run --rm k6 run /scripts/counter-throughput.js
# repita com select-for-update, sequence e naive
```

50 VUs criando links sem parar (modelo fechado). São 20 s de aquecimento descartado e depois 30 s medidos.

| Contador | Criações em 30 s (rodadas 1 / 2 / 3) | Por segundo (rodada 2) | p50 | p95 | p99 | Falhas |
|---|---|---|---|---|---|---|
| `sequence` | 310.989 / 248.516 / 297.791 | 8.284 | 4,8 ms | 14,8 ms | 21,7 ms | 0% |
| `update-returning` | 100.820 / 75.952 / 98.933 | 2.532 | 16,8 ms | 44,4 ms | 63,2 ms | 0% |
| `select-for-update` | 72.460 / 45.915 / — | 1.531 | 25,6 ms | 80,3 ms | 129,1 ms | 0% |
| `naive` | 13.430 / 11.127 / — | 371 (~190 com sucesso) | 114,3 ms | 332,4 ms | 514,5 ms | 48,9% |

A variação entre rodadas chega a 25% (k6 e app disputam a mesma CPU), mas a ordem e as proporções se repetem: a sequence faz ~3× mais criações que o `update-returning`, e 4 a 5× mais que o `select-for-update`.

- **O custo é o fsync com a linha travada.** O lock do `update-returning` só sai no commit, e o commit espera o WAL chegar ao disco. As criações passam pela linha uma de cada vez, um fsync por vez. Os INSERTs também esperam o fsync, mas em paralelo: um flush do WAL leva os commits de várias conexões juntos. Para confirmar, repeti com `synchronous_commit = off`: **`update-returning` 474.320 e `sequence` 513.923 criações**. Sem esperar o disco, a diferença quase some. Não é uma correção possível (ver Alternativas descartadas).
- **O `select-for-update` segura o lock por três idas ao banco** (SELECT, UPDATE, COMMIT), contra uma do `update-returning`.
- **A linha quente cria versões.** No `update-returning`, a linha do contador recebeu 117.222 UPDATEs. Cada um cria uma versão nova da linha (MVCC). 99,4% foram HOT (a versão nova fica na mesma página e o índice não é tocado), o autovacuum rodou uma vez, e a tabela de uma linha, com o índice, passou de 32 kB para 448 kB. A sequence não cria versões.
- **Na escala do curso, as três correções servem.** O curso estima ~12 criações/s, e o `select-for-update` sustenta 1.500/s aqui. A sequence fica porque é a mais barata e não tem linha quente. A Etapa 4 tira o contador do caminho de cada criação.
- O `naive` é o pior nos dois sentidos: errado e lento. Cada repetição custa um INSERT recusado, um SELECT e um número novo, e metade das criações termina em 500 depois de 10 tentativas.

### 2. Hash vs contador, de novo com o Feistel

```bash
docker compose down -v && docker compose up -d
docker compose run --rm k6 run /scripts/hash-vs-counter.js
```

**100 mil criações, 0 retries.** A tabela terminou com 100 mil códigos distintos, todos com 7 caracteres (`iRk5qlO`, `Dtr7uMF`, `ulCrBJ9`...). As criações levaram 36 s, dentro da faixa da Etapa 1 (34 a 47 s): o custo do Feistel não aparece.

### O caminho de leitura não mudou

O redirect não toca no embaralhamento. `LinkApiTest.everyRedirectReadsTheDatabase` continua medindo 200 leituras para 200 cliques, e o lab e o hot key não foram medidos de novo.

## Antes e depois

| Medida | Etapa 1 | Etapa 2 | Quem muda depois |
|---|---|---|---|
| Links vizinhos achados com `meu − 1` | 50 de 50 | 0 de 50 | |
| Links vizinhos achados com dois códigos meus | 50 de 50 (Δ = 1) | 0 de 50 (o afim do curso: 50 de 50) | |
| Números repetidos em 500 criações concorrentes | 0 (sequence, não medido) | sequence: 0; ingênuo: 3.514 | |
| Retries do contador em 100 mil criações | 0 | 0 | |
| Leituras no banco para 200 cliques no mesmo link | 200 | 200 | Etapa 3 (alvo: 1) |
| Idas à sequence por criação | 1 | 1 | Etapa 4 (alvo: 1 a cada bloco de IDs) |

## Surpresas no caminho

- **O exemplo do curso cai com dois códigos.** O afim cumpre o que o EC pede ("não de forma trivial"), mas o ataque diferencial custa duas criações e uma subtração. Saber o segredo não é necessário quando a função é linear.
- **O contador ingênuo anda para trás.** Eu esperava números repetidos durante o pico; não esperava que o contador terminasse atrás dos dados e continuasse colidindo sem concorrência nenhuma.
- **O gargalo das correções em tabela é o disco, não o lock.** O UPDATE leva microssegundos. O que custa é segurar a linha enquanto o commit espera o fsync.
- **A mensagem de erro mentia.** A Etapa 1 dizia "o espaço de códigos está saturado" quando as tentativas acabavam, o que só é verdade no hash. Com o contador ingênuo o sintoma é o mesmo e a causa é outra. A mensagem agora cita as duas.
