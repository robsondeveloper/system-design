# EC-24 — Top-K de vídeos mais vistos

- **Fonte:** [vídeo 11](https://www.youtube.com/watch?v=y-tA2NW4LNY&t=227s) 00:03:47 – 01:30:20 (roteiro em 00:03:47, requisitos em 00:06:33, entidades e API em 00:19:25, design de alto nível em 00:22:51, leitura em 00:32:14, escrita em 00:37:45, consultas em 00:53:24, janelas deslizantes em 01:02:41, aproximação em 01:11:05, bancos especializados em 01:25:08)
- **Dificuldade:** avançado
- **Relação com outros ECs:**
  - As visualizações chegam por um tópico do log do EC-22, particionado por vídeo (00:23:23).
  - A janela, o watermark, o checkpoint e o upsert do agregado vêm do EC-23. O novo aqui é ordenar bilhões de itens e responder em dezenas de milissegundos.
  - O cache pré-computado e a falha do cron que manda todo mundo ao banco são o stampede do EC-13.
  - A janela deslizante por soma incremental é a do rate limiter (EC-02), com contagens por vídeo em vez de uma por cliente.
- **Conceitos de system design:** top-K, cardinalidade, janela fixa (tumbling) vs deslizante, pré-agregação por hora, dia e mês, índice `(janela, views)`, sharding por vídeo, merge de top-K locais, cache pré-computado com fallback para a janela anterior, folga de capacidade para recuperar, checkpoint, janela deslizante por soma e subtração, eventos atrasados, count-min sketch, heap de candidatos, modelo turnstile, séries temporais e cardinalidade

## Objetivo de aprendizado
Responder "os K vídeos mais vistos" na última hora, dia, mês e desde sempre, em dezenas de milissegundos, com centenas de milhares de visualizações por segundo entrando. Três lições:
- A leitura rápida é uma lista que já está ordenada. O trabalho vai para a escrita (pré-agregação) e para o índice.
- Recuperar de uma queda exige folga: com o dobro da capacidade necessária, recuperar 45 minutos de atraso leva 45 minutos.
- A aproximação troca memória por um erro que se conhece de antemão: ~42 MB de sketch contra até 64 GB de tabela exata.

## Contexto
O exemplo do vídeo: os vídeos mais vistos do YouTube, com 70 bilhões de visualizações por dia (00:38:45) e ~4 bilhões de vídeos (00:40:16). O resto do YouTube fica fora: as visualizações já estão num tópico (00:23:23).

Premissas:
- janelas fixas (00:10:21): última hora, último dia, últimos 28 dias como "mês" (00:10:46) e desde sempre. Janelas arbitrárias ficam fora (00:11:10);
- K ≤ 1.000 (00:22:04), por isso a resposta não precisa de paginação;
- **escala de laboratório:** 1 milhão de vídeos com popularidade Zipf e 20 mil visualizações por segundo, configuráveis. O gerador também produz eventos atrasados.

## Requisitos funcionais
- [ ] RF-01 — `GET /views/top-k?window=hour|day|month|all&k=` devolve a lista ordenada de `{ video_id, views }` (00:21:11).
- [ ] RF-02 — Janelas fixas para hora, dia e mês, e o total desde sempre.
- [ ] RF-03 — (Etapa 4) Janela deslizante para a última hora, andando de minuto em minuto.
- [ ] RF-04 — Visualizações atrasadas entram na janela do horário em que aconteceram, ou num contador explícito de descartadas.
- [ ] RF-05 — (Etapa 5) Um modo aproximado, configurável, com o erro medido contra o exato.

## Requisitos não funcionais
- RNF-01 — Leitura em dezenas de milissegundos no p99 (00:16:33).
- RNF-02 — Uma visualização entra no top-K em até 1 minuto (00:13:43). Isso limita o TTL do cache (00:14:16).
- RNF-03 — Resultado exato nas Etapas 1 a 4 (00:18:21).
- RNF-04 — Escrita no ritmo do laboratório com folga para recuperar uma queda dentro de uma janela de hora.
- RNF-05 — Tudo mensurável: lag do consumidor, linhas escritas por segundo, idade do top-K servido, eventos atrasados aceitos e descartados, memória do estado e, na Etapa 5, precisão e erro do aproximado.

## Estimativas de capacidade
- **Escrita** (00:39:10): 70 bilhões ÷ 86.400 s ≈ 810 mil por segundo. O vídeo divide por 100 mil e chega a 700 mil, 14% abaixo. É conta de cabeça e não muda a decisão, mas o pico fica acima dos dois números.
- **Uma escrita por visualização** (00:44:11): a ~10 mil escritas por segundo por Postgres, seriam 70 shards.
- **Tabela de contagens** (00:40:16 – 00:41:01): 4 bilhões de vídeos × 16 bytes = 64 GB. Por hora, até 1,5 TB por dia, bem menos na prática porque só aparece quem teve visualização naquela hora (00:41:49).
- **Pré-agregação** (00:46:18): agregando na memória e gravando uma vez por hora, as escritas passam a depender de quantos vídeos tiveram visualização na hora, não de quantas visualizações houve. Com tabelas de hora, dia e mês, cada um desses vídeos custa 3 upserts por hora (00:57:09). O vídeo não estima esse número. Se 100 milhões de vídeos tiverem visualização numa hora, são ~83 mil upserts por segundo, ainda uns 9 shards. O laboratório mede a distribuição com Zipf.
- **Índice em `views`** (00:27:06): o índice deixa a leitura instantânea, mas cada `UPDATE ... views = views + 1` move a entrada no índice, e no Postgres alterar uma coluna indexada impede a atualização no lugar (HOT). Com uma escrita por visualização, o índice custa caro; com a pré-agregação, ele quase não custa.
- **Merge dos top-K locais** (00:44:50 – 00:45:14): o top-1000 global está na união dos top-1000 de cada shard. Isso vale porque cada vídeo vive inteiro num shard só. Com a chave salgada do EC-23, ou com shards por tempo, os tops locais não bastam.
- **Recuperação** (00:48:57 – 00:50:11): um consumidor com capacidade igual à taxa nunca recupera atraso. Com o dobro, recupera 1 s de atraso a cada 2 s. Caindo aos 45 minutos de uma hora e relendo desde o início dela, termina no minuto 90, e a hora fecha com 30 minutos de atraso. As contas conferem. Com checkpoint a cada 5 minutos (00:50:29), o atraso fica em até 5 minutos.
- **Janela deslizante no Flink** (01:08:31): uma janela de 1 mês andando de minuto em minuto são 30 × 1.440 = 43.200 janelas abertas ao mesmo tempo, cada uma com estado por vídeo.
- **Count-min sketch** (01:13:19): com largura w = 2²⁰ e profundidade d = 5, são ~42 MB em contadores de 64 bits. O erro fica abaixo de (e / w) × N com probabilidade 1 − e⁻⁵ ≈ 99,3%. Numa semana (N ≈ 490 bilhões de visualizações), isso dá até ~1,3 milhão de visualizações a mais por vídeo. O sketch nunca conta a menos (01:17:52).

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| GET | `/views/top-k?window=hour\|day\|month\|all&k=` | `{ window_start, as_of, items: [{ video_id, views }], approximate }`. `as_of` diz a idade do resultado |
| GET | `/views/top-k?window=sliding_hour&k=` | Etapa 4 |
| POST | `/admin/recompute?window=&start=` | Refaz uma janela a partir das tabelas de minuto ou de hora |
| GET | `/metrics` | Os contadores do RNF-05 |

## Modelo de dados
- **Etapa 1:** `video_views(video_id PK, views)` com índice em `views`.
- **Janelas fixas:** `video_views_hour`, `_day` e `_month` com `(window_start, video_id, views)`, chave primária `(window_start, video_id)` e índice `(window_start, views DESC)`. Mais `video_views_all(video_id, views)` com índice em `views` (00:59:42).
- **Janela deslizante (Etapa 4):** `video_views_minute(minute, video_id, views)` e `video_views_sliding_hour(video_id, views)`, mais `sliding_state(window, last_applied_minute)` para a soma e a subtração não serem aplicadas duas vezes.
- **Cache:** `topk:{window}:{window_start}` → a lista pronta, com TTL longo (00:36:45).
- **Sketch (Etapa 5):** a matriz d × w de contadores, mais um heap de candidatos com 5 × K entradas (01:23:48).

## Arquitetura alvo
```mermaid
flowchart LR
  T[[Tópico de visualizações<br/>EC-22, chave = vídeo]] --> A[Agregadores<br/>um por grupo de partições]
  A -.->|checkpoint| CK[(Checkpoints)]
  A -->|upsert por hora, dia, mês| S1[(Shard 1)]
  A --> S2[(Shard 2)]
  A --> SN[(Shard N)]
  CR[Cron de top-K] -->|top-K de cada shard| S1 & S2 & SN
  CR -->|merge| C[(Redis<br/>top-K pronto)]
  U[Clientes] --> G[API] --> C
```

## Plano de implementação incremental

**Etapa 1 — Contador por vídeo no Postgres** (00:22:51 – 00:32:14)
- Um consumidor do tópico faz `UPDATE ... views = views + 1` por visualização (00:25:45). A consulta é `ORDER BY views DESC LIMIT k` com índice em `views` (00:27:06).
- **Mostrar a escrita:** subir a taxa até o banco saturar, com e sem o índice em `views`. Medir updates por segundo e lag.
- **Janelas:** a coluna `hour` e a soma por vídeo (00:29:08). Medir a consulta de 28 dias: ela lê todas as linhas da janela e ordena tudo para devolver K (00:31:43).

**Etapa 2 — Leitura pré-computada** (00:32:14 – 00:37:42)
- **Cache com leitura direta no banco quando falta** (00:33:01): rápido quando acerta e lento quando erra, a "roleta-russa" do vídeo (00:34:28). Medir o p99 com 1% de faltas.
- **Cron que pré-computa** (00:35:09): a cada janela nova, o cron roda a consulta e grava o resultado no Redis. O serviço só lê do cache.
- **Mostrar a falha do cron** (00:35:43): o cache não tem a janela nova, e cada instância vai ao banco ao mesmo tempo. Contar consultas por segundo no banco. Correção do vídeo (00:36:34): entradas com TTL longo e fallback para a janela anterior, com `as_of` dizendo de quando é o dado. Viola o atraso de 1 minuto, mas não derruba o banco.

**Etapa 3 — Escrita: shards, pré-agregação e recuperação** (00:37:45 – 01:00:13)
- Shards por `video_id`, um agregador por grupo de partições do tópico (00:42:56 – 00:43:55). O cron pede o top-K a cada shard e faz o merge (00:44:42).
- **Pré-agregação** (00:46:18): o agregador soma na memória e grava a hora fechada. Depois, as tabelas de dia, mês e desde sempre (00:56:43, 00:59:42), com o índice `(window_start, views)` que deixa a consulta do mês tão rápida quanto a de desde sempre (00:57:38). Medir escritas por segundo no banco antes e depois.
- **Mostrar a recuperação:** `kill -9` num agregador aos 45 minutos da hora. Ele relê o tópico desde o início da hora (00:48:19). Medir o tempo até alcançar com capacidade de 1×, 1,5× e 2× a taxa. Depois, checkpoint do estado e do offset a cada 5 minutos (00:50:29) e a mesma medição.
- **Mostrar o limite do merge:** salgar a chave de um vídeo popular (como no EC-23) e mostrar o top-K global saindo errado com os tops locais.
- **Shard incompleto** (01:01:10): um shard ainda não gravou a hora que os outros já gravaram. O cron detecta (cada shard informa a última hora fechada) e serve a hora anterior em vez de um top-K misturado.

**Etapa 4 — Janela deslizante e eventos atrasados** (01:02:41 – 01:11:05; 00:13:43 – 00:15:28)
- Tabela por minuto e uma tabela da última hora: a cada minuto fechado, soma o minuto novo e subtrai o minuto que saiu da janela (01:04:42 – 01:07:20). O cron passa a rodar a cada minuto (01:07:29).
- **Idempotência da subtração:** se o job cai entre somar e subtrair, rodar de novo subtrai duas vezes. `sliding_state.last_applied_minute` na mesma transação resolve. Teste com `kill -9` no meio.
- **Comparar** com recalcular as 60 somas a cada minuto e com uma janela aberta por passo, como as janelas deslizantes nativas do Flink (01:08:31). Medir escritas por minuto e memória.
- **Eventos atrasados:** o vídeo usa o requisito de 1 minuto como licença para ignorar visualizações que chegam com mais de 1 minuto de atraso (00:15:28). Isso conflita com o requisito de resultado exato (00:18:21): uma visualização atrasada 3 minutos nunca entra. Implementar as duas escolhas:
  - descartar e contar os descartes;
  - aceitar e corrigir a janela já fechada: atualizar o minuto ou a hora no banco e marcar o top-K para recalcular.

  Medir quantos eventos cada escolha afeta com 0,1% e 1% de atrasados.
- **Produto** (01:09:59): janela deslizante para a hora e janela fixa para o mês. O `NOTES.md` diz quanto custaria a deslizante de um mês.

**Etapa 5 — Aproximação: count-min sketch** (01:11:05 – 01:25:08)
- Implementar o sketch com d linhas, cada uma com uma semente diferente na mesma função de hash (01:14:20). Somar incrementa uma célula por linha; consultar devolve o menor valor entre elas (01:16:39).
- **Candidatos** (01:18:25 – 01:19:45): depois de incrementar, consultar a estimativa do vídeo e atualizá-lo num heap de 5 × K se ela passar do menor do heap.
- **Medir contra o exato** (Etapa 3), com Zipf e com distribuição uniforme:
  - precisão do top-K (quantos dos K reais aparecem);
  - erro das contagens;
  - memória por largura e profundidade.
- **Janela deslizante com sketch** (01:22:30): subtrair o que sai da janela, o modelo turnstile. Mostrar o problema que fica: um vídeo fora do heap só é reconsiderado quando recebe uma visualização nova. Se os do heap caem e ele não recebe nada, ele fica de fora mesmo tendo entrado no top-K real.
- **Comparação opcional:** o Redis tem count-min sketch, como diz o vídeo (01:19:57), e também `TOPK.ADD`, que faz o sketch e o heap juntos (HeavyKeeper). O vídeo não cita o segundo. As bibliotecas entram só na comparação.
- **Bancos especializados** (01:25:08): só discutir no `NOTES.md`. Uma correção: o vídeo diz que o Prometheus não ajuda a ordenar entre séries e que seria preciso consultá-lo um bilhão de vezes (01:28:12). A PromQL tem `topk`. O problema real é a cardinalidade: uma série por vídeo são bilhões de séries, e o Prometheus é feito para milhões.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa, com o tópico e os bancos reais do compose.
- [ ] Etapa 1: o `NOTES.md` traz o limite de updates por segundo com e sem índice e o tempo da consulta de 28 dias.
- [ ] Etapa 2: p99 da leitura em dezenas de milissegundos. Com o cron parado, zero consultas ao banco vindas do serviço de leitura, e `as_of` mostra a idade.
- [ ] Etapa 3: o top-K exato bate com uma recontagem do tópico. O `NOTES.md` traz o tempo de recuperação por capacidade, com e sem checkpoint.
- [ ] Etapa 4: a janela deslizante bate com a soma dos 60 minutos, inclusive depois de `kill -9` entre a soma e a subtração. Os atrasados aparecem como corrigidos ou como descartados, nunca somem sem contagem.
- [ ] Etapa 5: o `NOTES.md` traz precisão, erro e memória por largura e profundidade do sketch.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Escrita:** updates por segundo com uma escrita por visualização, com pré-agregação por minuto e por hora.
2. **Índice:** custo de escrita e tempo de leitura com e sem o índice em `views`.
3. **Leitura:** p99 com cache direto, com cron e com o cron falhando.
4. **Recuperação:** tempo até alcançar por capacidade (1×, 1,5×, 2×) e por intervalo de checkpoint.
5. **Merge:** top-K correto com shard por vídeo e errado com chave salgada.
6. **Janela deslizante:** escritas e memória da soma e subtração, do recálculo e de uma janela por passo.
7. **Atrasados:** eventos afetados por política, com 0,1% e 1% de atrasados.
8. **Sketch:** precisão e erro por largura (2¹⁶ a 2²²) e profundidade (3 a 7), com Zipf e uniforme.

## Perguntas para reflexão
- Por que mover o trabalho da leitura para a escrita, e quando isso deixa de valer?
- Quantas vezes mais capacidade você reservaria para recuperar uma queda? Quem paga essa folga quando nada cai?
- O merge dos top-K locais é exato quando cada vídeo está inteiro num shard. Que escolha de chave quebraria isso?
- "1 minuto até aparecer" e "resultado exato" podem conviver com eventos atrasados? Qual dos dois você cederia?
- Uma janela deslizante de 1 mês faz sentido para quem usa o produto?
- Quem perceberia se o top-K estivesse levemente errado, e se importaria (01:11:55)?
- Por que o count-min sketch só erra para cima? Isso favorece que tipo de vídeo?

## Fora de escopo
Top-K por país, categoria ou outra dimensão, janelas arbitrárias (00:11:10), recomendação e tendências, detecção de visualizações falsas, multirregião, Flink como dependência (só na comparação, 00:51:42) e bancos especializados como solução (TimescaleDB, Prometheus, Druid, Pinot, ClickHouse; só discutir, 01:25:08 – 01:30:02).
