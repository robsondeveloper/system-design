# EC-19 — Chave-valor replicado sem líder: relógios, quórum e linearizabilidade

- **Fonte:** [vídeo 8](https://www.youtube.com/playlist?list=PLeKd45zvjcDFUEv_ohr_HdUFe97RItdiB), aulas do Martin Kleppmann. Cada link abre a aula no primeiro trecho citado:
  - [1.3 RPC](https://www.youtube.com/watch?v=S2osKiqQG9s&t=428s): transparência de localização em 00:07:08, mensagens perdidas e retries em 00:07:52;
  - [2.1 dois generais](https://www.youtube.com/watch?v=MDuWnzVnfpI&t=498s): a loja e o pagamento em 00:08:18, salvaguardas de segundo nível em 00:09:54;
  - [2.3 modelos de sistema](https://www.youtube.com/watch?v=y8f7ZG_UnGI&t=318s): partição em 00:05:18, retry com deduplicação em 00:06:12, pacotes presos num switch em 00:15:57, pausa de GC em 00:17:37;
  - [2.4 tolerância a falhas](https://www.youtube.com/watch?v=43TDfUNsM3E&t=54s): disponibilidade em 00:00:54, detector de falhas em 00:04:14, timeout ambíguo em 00:05:55, detector eventualmente perfeito em 00:06:45;
  - [3.1 tempo físico](https://www.youtube.com/watch?v=FQ_2N3AQu0M&t=492s): erro em ppm em 00:08:12, o segundo bissexto de 2012 em 00:18:38, smearing em 00:19:34;
  - [3.2 sincronização](https://www.youtube.com/watch?v=mAyW-4LeXZo&t=122s): NTP em 00:02:02, precisão em 00:03:28, slew em 00:08:00, recusa em ajustar em 00:09:14, duração negativa em 00:12:04, relógio monotônico em 00:13:01;
  - [3.3 causalidade](https://www.youtube.com/watch?v=OKHIdpOAxto&t=197s): skew maior que o atraso em 00:03:17, happens-before em 00:04:26, concorrente não é simultâneo em 00:11:12;
  - [4.1 tempo lógico](https://www.youtube.com/watch?v=x-D8iFU1d-o&t=151s): Lamport em 00:02:31, ordem total com o id do nó em 00:08:53, vetores em 00:11:57, comparação em 00:19:21, "se e somente se" em 00:22:31;
  - [5.1 replicação](https://www.youtube.com/watch?v=mBUCF1WGI_I&t=350s): curtida contada duas vezes em 00:05:50, deduplicação em 00:06:39, "seguindo −20" em 00:07:09, idempotência em 00:08:14, exactly-once em 00:09:42, o retry que desfaz o descurtir em 00:12:20, tombstone em 00:17:12, anti-entropia em 00:18:29, LWW em 00:22:29, vetores e conflito em 00:23:23;
  - [5.2 quóruns](https://www.youtube.com/watch?v=uNxl3BFcKSA&t=34s): falhas correlacionadas em 00:00:34, a tabela em 00:00:56, read-after-write em 00:02:13, r + w > n em 00:06:12, maioria em 00:07:37, read repair em 00:09:28;
  - [7.2 linearizabilidade](https://www.youtube.com/watch?v=noUNH3jDLC0&t=194s): serializabilidade é outra coisa em 00:03:14, tempo real em 00:06:59, quórum não basta em 00:09:14, ABD em 00:12:58 e 00:15:00, escritas concorrentes em 00:15:14;
  - [7.3 consistência eventual](https://www.youtube.com/watch?v=9uCP3qHNbWw&t=53s): o custo da linearizabilidade em 00:00:53, CAP em 00:05:03, consistência eventual forte em 00:08:02, ABD sem relógio em 00:13:31.
- **Dificuldade:** avançado
- **Relação com outros ECs:**
  - O EC-13 (Etapa 5) replica com um primário só e failover. Aqui não há primário: qualquer réplica aceita escrita, e os problemas passam a ser escritas concorrentes e réplicas que divergem.
  - O anel de consistent hashing do EC-05 entra pronto: ele escolhe as N réplicas de cada chave.
  - Os timeouts e o retry do EC-17 entram prontos. O novo aqui é a escrita que falhou para o cliente e mesmo assim ficou numa réplica.
  - A pergunta do EC-12 sobre `message_id` gerado com relógios 50 ms fora de sincronia vira medição na Etapa 1.
  - O verificador de linearizabilidade da Etapa 5 é usado de novo no EC-20. A união de carrinhos da Etapa 4, que ressuscita itens removidos, é o ponto de partida do EC-21.
- **Conceitos de system design:** falha parcial, RPC e transparência de localização, timeout ambíguo (dois generais), modelo de sistema (rede, nós e tempo), detector de falhas eventualmente perfeito, disponibilidade em noves, drift do quartzo em ppm, NTP (slew, step e recusa), relógio de parede vs monotônico, segundo bissexto e smearing, skew vs atraso de rede, happens-before, concorrência, relógio de Lamport, vetor de versão, last-writer-wins (LWW), irmãos (siblings) resolvidos pela aplicação, idempotência, at-most-once, at-least-once e exactly-once, deduplicação, tombstone e sua coleta, anti-entropia, quórum (r + w > n), quórum de maioria, read repair, escrita que falhou mas ficou, falhas correlacionadas, linearizabilidade, ABD (com uma ou várias escritoras), CAP, consistência eventual forte

## Objetivo de aprendizado
Construir um banco chave-valor de 3 a 5 nós em que qualquer réplica aceita leitura e escrita, e ver por que cada peça existe. Três lições:
- O relógio de parede não ordena escritas: o skew entre dois nós pode ser maior que o intervalo entre elas (aula 3.3, 00:03:17). O relógio lógico ordena o que é causal, e só isso.
- Quórum faz a leitura encontrar a última escrita, mas não torna o sistema linearizável (aula 7.2, 00:09:14). Para isso, a leitura precisa garantir que o valor está num quórum antes de responder.
- LWW sempre escolhe um vencedor e descarta o resto sem avisar. Vetores de versão detectam a concorrência e devolvem a decisão à aplicação (aula 5.1, 00:23:23).

## Contexto
Um armazenamento de curtidas de posts (o exemplo da aula 5.1) e de carrinhos de compras (o caso original do Dynamo, da Amazon). O dado é pequeno, a escrita precisa continuar com um nó fora, e a consistência exigida muda de etapa para etapa.
O primeiro conselho do curso vale aqui: se o problema cabe numa máquina, fique nela (aula 1.1, 00:14:05). Este EC existe para sentir o preço de sair dela.

Premissas:
- 5 nós, com N = 3 réplicas por chave escolhidas pelo anel do EC-05. Na Etapa 1, só 3 nós;
- qualquer nó coordena a requisição que recebe;
- cada nó guarda os dados num armazenamento local (SQLite ou um arquivo de log com `fsync`). O objeto de estudo é a replicação, não o motor de armazenamento;
- falhas injetáveis por nó: latência, perda e duplicação de mensagens, partição (toxiproxy ou `iptables` no container), pausa (`SIGSTOP`, a pausa de GC da aula 2.3, 00:17:37), crash e restart com o disco preservado (crash-recovery);
- relógio injetável por nó: `CLOCK_OFFSET_MS`, `CLOCK_DRIFT_PPM` e um passo (`step`) disparado pelo admin, como o NTP faz quando o erro é grande (aula 3.2, 00:08:00).

## Requisitos funcionais
- [ ] RF-01 — `PUT`, `GET` e `DELETE` por chave, em qualquer nó. `N`, `W` e `R` configuráveis por requisição.
- [ ] RF-02 — Curtidas: curtir, descurtir e contar. Um retry não conta duas vezes (aula 5.1, 00:05:50), e um retry atrasado de "curtir" não desfaz um "descurtir" posterior (00:12:20).
- [ ] RF-03 — Carrinho: adicionar e remover itens de vários dispositivos ao mesmo tempo, sem perder nenhuma adição confirmada (Etapa 4).
- [ ] RF-04 — Um delete não ressuscita: nem por read repair, nem por anti-entropia, nem por uma réplica que volta depois de muito tempo fora (Etapa 3).
- [ ] RF-05 — Réplicas que ficaram para trás convergem sozinhas, por read repair e anti-entropia.
- [ ] RF-06 — Três modos de leitura: `one` (local, pode estar velha), `quorum` e `linearizable` (Etapa 5).

## Requisitos não funcionais
- RNF-01 — Disponibilidade: com N = 3 e W = R = 2, um nó fora não muda nada para o cliente.
- RNF-02 — Read-after-write: sem partição, uma leitura com R + W > N vê a escrita confirmada antes dela (aula 5.2, 00:02:13).
- RNF-03 — Nenhuma escrita causalmente posterior perde para uma anterior por causa de relógio (a partir da Etapa 3).
- RNF-04 — Convergência: depois que as escritas param e a rede volta, as réplicas ficam iguais em até 30 s (anti-entropia a cada 5 s, premissa de laboratório).
- RNF-05 — Latência: com um nó lento, o p99 de uma escrita com W = 2 acompanha o segundo nó mais rápido, não o mais lento.
- RNF-06 — Tudo mensurável: escritas por resultado (`ok`, `falhou`, `falhou mas ficou`), leituras divergentes, read repairs, chaves corrigidas pela anti-entropia, irmãos por chave, tombstones e o skew de cada nó.

## Estimativas de capacidade
- **Falhas independentes** (aula 5.2, 00:00:56). Com 1% de chance de cada nó estar fora:
  - pelo menos um fora: 3% com 3 nós, 7% com 7. Quanto mais réplicas, mais certo é ter uma quebrada;
  - a maioria fora: 3 × 10⁻⁴ com 3 nós, 10⁻⁵ com 5, 3 × 10⁻⁷ com 7. Com 10% por nó: 2,8%, 0,9% e 0,3%.

  As contas da aula conferem, mas só valem com falhas independentes, e o próprio Kleppmann avisa que, na prática, elas são correlacionadas (00:00:34): o mesmo rack, a mesma versão com bug, o mesmo segundo bissexto (aula 3.1, 00:18:38). O Experimento 1 mede o efeito.
- **W = N contra quórum:** com W = 3, a escrita só funciona com os três nós de pé: 0,99³ ≈ 97%, ou ~11 dias por ano sem escrita. Com W = 2, ela só falta quando dois caem: ~99,97%, ou ~2,6 horas por ano. A régua da aula 2.4: 99,9% são ~9 horas por ano (00:01:10).
- **Relógio** (aula 3.1, 00:08:12): 1 ppm é ~32 s por ano. Quartzo comum tem de 20 a 50 ppm, de 1,7 a 4,3 s por dia sem NTP. Com NTP numa boa rede, o erro cai para poucos milissegundos (aula 3.2, 00:03:28). Mesmo assim, basta o skew entre dois coordenadores passar do intervalo entre duas escritas para o LWW por relógio de parede jogar fora a segunda. Com 50 ms de skew, duas escritas com 10 ms de intervalo bastam (aula 3.3, 00:03:17).
- **Deduplicar custa disco** (aula 5.1, 00:06:39): para sobreviver a um crash, os IDs de requisição vão para o disco. A 1.000 escritas/s, com IDs de 16 bytes e uma janela de um dia, são 86,4 milhões de IDs, ~1,4 GB por réplica sem contar o índice. Uma operação idempotente (conjunto em vez de contador) dispensa a tabela.
- **Tombstones** (aula 5.1, 00:17:33): a aula deixa a coleta para "outra hora". Um tombstone só pode sumir depois que todas as réplicas o têm. Uma réplica fora por mais tempo que a janela de coleta traz o valor apagado de volta. O Cassandra usa 10 dias por padrão (`gc_grace_seconds`) e exige um reparo de quem ficou fora mais que isso.
- **Vetor de versão:** com uma entrada por cliente, o vetor cresce com o número de clientes que já escreveram a chave. O Dynamo usava uma entrada por nó coordenador e cortava o vetor em 10 entradas. A Etapa 4 mostra o que cada escolha custa.
- **Laboratório:** 5 nós em containers, 10 mil chaves, 200 escritas/s e 1.000 leituras/s cabem num notebook.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| PUT | `/kv/{key}?w=2` | Body `{ value, context? }`. `200 { context }` com W confirmações. `503` sem W confirmações: a escrita falhou para o cliente, mas pode ter ficado em alguma réplica |
| GET | `/kv/{key}?r=2&mode=quorum` | `200 { values: [...], context }`. Mais de um valor são irmãos (Etapa 4). `mode`: `one`, `quorum` ou `linearizable` |
| DELETE | `/kv/{key}` | Body `{ context? }`. Grava um tombstone (Etapa 3) |
| POST, DELETE | `/posts/{id}/likes/{user_id}` | Curtir e descurtir, com header `Request-Id` (Etapa 2) |
| GET | `/posts/{id}/likes/count` | Contagem de curtidas |
| POST, DELETE | `/carts/{user_id}/items/{sku}` | Carrinho (Etapa 4) |
| POST | `/internal/replica/write`, `/internal/replica/read`, `/internal/sync/digest`, `/internal/sync/keys` | Entre réplicas: escrita, leitura, resumo por bucket e troca de chaves da anti-entropia |
| POST | `/admin/clock` | `{ offset_ms, drift_ppm, step_ms }` |
| GET | `/metrics` | Os contadores do RNF-06 |

## Modelo de dados
Cada nó guarda só as chaves de que é réplica:
- **Etapa 1:** `items(key PRIMARY KEY, value, wall_ts)`.
- **Etapa 2:** `processed_requests(request_id PRIMARY KEY, at)`, só para o experimento de deduplicação.
- **Etapa 3:** `items(key PRIMARY KEY, value NULL, deleted, lamport, node_id, deleted_at)`. O par `(lamport, node_id)` é único e totalmente ordenado (aula 4.1, 00:08:53).
- **Etapa 4:** `versions(key, vv JSON, value NULL, deleted)`, com várias linhas por chave enquanto houver irmãos. `vv` mapeia o id de quem escreveu para um contador.
- **Anti-entropia:** 1.024 buckets por hash da chave. Cada bucket guarda o XOR dos hashes de `(key, versão)` das suas chaves, que se atualiza a cada escrita sem reler o bucket. Duas réplicas trocam os hashes dos buckets e depois só as chaves dos buckets que diferem. Uma árvore de Merkle é a mesma ideia em níveis (opcional).

## Arquitetura alvo
```mermaid
flowchart LR
  C[Clientes e gerador de carga] --> CO[Coordenador<br/>qualquer nó]
  CO -->|W de N escritas<br/>R de N leituras| R1[(Réplica 1)]
  CO --> R2[(Réplica 2)]
  CO --> R3[(Réplica 3)]
  CO -. read repair .-> R3
  R1 -.->|anti-entropia| R2
  R2 -.->|anti-entropia| R3
  R3 -.->|anti-entropia| R1
  FI[Injetor de falhas<br/>relógio, perda, partição, pausa] -.-> R2
  C --> H[(Histórico de operações)] --> V[Verificador de<br/>linearizabilidade]
```

## Plano de implementação incremental

**Etapa 1 — Três réplicas, escrita em todas e relógio de parede** (aulas 1.3, 2.1, 2.3, 2.4 e 3.1 a 3.3)
- Três nós. O coordenador grava nos três (W = N = 3) e lê de um (R = 1). Cada valor leva o horário do relógio de parede do coordenador, e cada réplica fica com o maior: LWW por relógio de parede, o padrão de vários bancos.
- As chamadas entre nós têm timeout. Um timeout não diz se a escrita aconteceu (aula 1.3, 00:07:52; aula 2.1, 00:08:18). O coordenador responde `503`, mas a réplica que gravou fica com o valor.
- **Mostrar os problemas:**
  - **disponibilidade:** com um nó fora, 100% das escritas falham. Comparar com a conta das estimativas;
  - **escrita que falhou mas ficou:** com perda de 30% nas respostas, contar as escritas que receberam `503` e aparecem na leitura seguinte;
  - **skew:** `CLOCK_OFFSET_MS=+80` no nó 1. Um cliente grava v1 pelo nó 1 e, 20 ms depois, v2 pelo nó 2. A leitura devolve v1 para sempre. Medir a fração de escritas sequenciais perdidas numa grade de skew (0, 10, 50, 100 e 500 ms) por intervalo entre as escritas (de 1 a 200 ms);
  - **passo do relógio:** medir latências com o relógio de parede e dar `step_ms=-2000` no meio. Aparecem durações negativas (aula 3.2, 00:12:04). Daqui em diante, timeouts e latências usam o relógio monotônico (00:13:01), e o relógio de parede só serve para datas;
  - **pausa:** `SIGSTOP` no nó 2 por 10 s. O detector de falhas por timeout o declara morto. Quando volta, o processo executa escritas que o coordenador já tinha dado como falhas. Medir os falsos positivos do detector com timeouts de 100 ms, 1 s e 5 s (aula 2.4, 00:06:45).

**Etapa 2 — Quórum, read repair e retries que não duplicam** (aula 5.1, 00:04:28 – 00:12:51; aula 5.2)
- 5 nós e o anel do EC-05: as 3 réplicas de uma chave são os 3 próximos nós no anel. O coordenador manda para as 3 e responde depois de W respostas, na escrita, ou de R, na leitura. A leitura fica com o maior timestamp e, em segundo plano, corrige as réplicas atrasadas com o timestamp original (read repair, aula 5.2, 00:09:28).
- **Mostrar** com R = W = 1 e uma réplica 200 ms atrasada: a fração de leituras que não veem a própria escrita. Com R = W = 2, zero, sem partição.
- **Curtidas como contador** (`count = count + 1`), com retry no cliente e 10% das respostas perdidas: contar as curtidas a mais (aula 5.1, 00:05:50) e as contagens negativas depois de descurtir, o "seguindo −20" da aula (00:07:09).
- Duas correções, implementadas e comparadas:
  - **deduplicação** pelo `Request-Id` (00:06:39), com a tabela de IDs no disco. Medir quanto ela cresce;
  - **operação idempotente** (00:08:14): as curtidas viram o conjunto de ids de usuário, e a contagem é o tamanho do conjunto.
- **Mostrar o problema que fica** (00:12:20): curtir, perder a resposta, descurtir, e o retry atrasado do "curtir" chega por último. A curtida volta. Adicionar ao conjunto é idempotente, mas curtir, descurtir e curtir de novo não dá o mesmo que curtir e descurtir. A Etapa 3 resolve.

**Etapa 3 — Tombstones, anti-entropia e relógio de Lamport** (aula 5.1, 00:12:51 – 00:19:21; aula 4.1, 00:02:31 – 00:11:41)
- **Mostrar:** o delete apaga a linha, e uma réplica que perdeu o delete devolve o valor pelo read repair. Para as réplicas, "adicionou, removeu e a remoção se perdeu" é igual a "adicionou e a adição se perdeu numa réplica" (aula 5.1, 00:14:12).
- **Tombstone** (00:17:12): o delete grava um marcador com timestamp, e cada curtida vira `user_id → (presente ou ausente, timestamp)`. O retry atrasado do "curtir" leva o timestamp da requisição original e perde para o "descurtir", que é posterior.
- **Anti-entropia** (00:18:29): a cada 5 s, cada nó compara os hashes dos buckets com outro nó e troca só as chaves dos buckets diferentes. Medir os bytes trocados contra uma cópia completa e o tempo até convergir depois de uma réplica ficar 1 minuto fora sob 200 escritas/s.
- **Relógio de Lamport** no lugar do relógio de parede (aula 4.1, 00:02:31):
  - cada nó guarda o maior contador que já viu;
  - a biblioteca do cliente guarda o maior timestamp que recebeu e o manda em toda requisição. Assim, uma escrita feita depois de outra pelo mesmo cliente sempre ganha, mesmo passando por outro coordenador;
  - repetir o experimento de skew da Etapa 1: zero escritas sequenciais perdidas.
- **Mostrar o limite:** o cliente A grava e avisa o cliente B por fora do sistema (um telefonema), e B grava sem ler antes. Para o Lamport, as duas escritas são concorrentes, e a de B pode perder. A aula 8.2 mostra o mesmo problema no Spanner (00:08:06). A Etapa 4 detecta esse caso, e a Etapa 5 o proíbe.
- **Coleta de tombstones:** apagar os tombstones com mais de `TOMBSTONE_GC` (1 minuto em laboratório). Mostrar a ressurreição: o nó 3 fica fora 2 minutos, volta com o valor antigo, e a anti-entropia o espalha de novo. Duas correções possíveis:
  - o nó que ficou fora mais que a janela só volta depois de um reparo completo (a regra do Cassandra);
  - o tombstone só é coletado depois que as três réplicas confirmaram tê-lo.

**Etapa 4 — Escritas concorrentes: LWW ou irmãos** (aula 5.1, 00:19:21 – 00:25:14; aula 4.1, 00:11:57 – 00:23:41)
- **Mostrar:** 50 clientes adicionam 100 itens cada a 10 carrinhos, lendo e regravando o carrinho inteiro. Com LWW, contar quantas das 5.000 adições confirmadas sumiram (aula 5.1, 00:22:29).
- **Vetor de versão** por chave (aula 5.1, 00:23:23):
  - a leitura devolve todos os irmãos e um contexto, o vetor que junta os de todos;
  - a escrita manda o contexto. A réplica descarta as versões que o contexto domina e guarda as concorrentes como irmãs;
  - a comparação é a da aula 4.1 (00:19:21 – 00:23:01): menor ou igual em todas as posições, ou incomparável.
- A aplicação resolve os irmãos (aula 5.1, 00:24:11): o carrinho é a união dos itens, gravada de volta com o contexto.
- **Quem é o "nó" do vetor?** A aula fala em uma entrada por nó (aula 4.1, 00:12:01). Há duas escolhas:
  - **uma entrada por cliente que escreve:** correta, mas o vetor cresce com o número de clientes;
  - **uma entrada por réplica coordenadora, como no Dynamo:** o vetor fica pequeno, mas duas escritas concorrentes de clientes diferentes pelo mesmo coordenador parecem sequenciais, e uma some. Reproduzir num teste. É o problema que os dotted version vectors do Riak resolvem.
- **Mostrar o problema novo:** a união traz de volta um item removido num dispositivo enquanto outro adicionava. A remoção precisa virar um marcador dentro do valor. Esse conjunto com remoção é um CRDT (EC-21).
- Medir, com a mesma carga: adições perdidas com LWW e com irmãos, número médio de irmãos por leitura e tamanho dos metadados por chave.

**Etapa 5 — Linearizabilidade e partição** (aula 7.2, 00:03:48 – 00:16:10; aula 7.3)
- **Verificador:**
  - o gerador de carga roda num processo só e registra cada operação com início e fim pelo mesmo relógio monotônico;
  - implementar um verificador de linearizabilidade para um registrador, por busca com poda no estilo de Wing e Gong. Muitas chaves, com poucas operações concorrentes em cada, mantêm a busca pequena;
  - Porcupine (Go) e Knossos (Clojure) entram só na comparação.
- **Mostrar** o cenário da aula 7.2 (00:09:14): a escrita chega rápido no nó 1 e atrasa 500 ms nos nós 2 e 3. Um leitor que consulta {1, 2} vê v1. Outro, que começa depois que o primeiro terminou, consulta {2, 3} e vê v0. Cada operação teve quórum, e o verificador acusa a violação. Contar as violações por 10 mil operações com atrasos aleatórios.
- **ABD** (aula 7.2, 00:12:58): se as R respostas divergem, a leitura grava o valor mais novo, com o timestamp original, nas réplicas atrasadas e espera um quórum confirmar antes de responder. Medir o p50 e o p99 da leitura antes e depois, e a fração de leituras que precisou da segunda rodada.
- **Várias escritoras:** a aula trata a escrita como cega (aula 7.2, 00:15:00), com o timestamp vindo do cliente. Isso é o ABD de uma escritora só:
  - com duas, uma escrita que começa depois de outra terminar pode ganhar um timestamp menor (o caso do telefonema da Etapa 3), e o verificador acusa;
  - correção: a escrita primeiro lê o maior timestamp de um quórum e grava com um maior que ele. A escrita passa a custar duas rodadas.
- **Compare-and-swap:** a ABD não o oferece (aula 7.2, 00:16:10), porque ele exige consenso (aula 7.3, 00:12:54). Fica para o EC-20.
- **Partição** (aula 7.3, 00:05:03): isolar o nó 3.
  - do lado da maioria, tudo segue;
  - do lado do nó 3, `quorum` e `linearizable` falham, e `one` responde com o estado local, possivelmente velho;
  - medir a disponibilidade e a idade dos dados lidos em cada lado, e o tempo até convergir quando a rede volta.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa, com os nós reais do compose.
- [ ] Etapa 1: o `NOTES.md` traz a grade de skew por intervalo com a fração de escritas perdidas, e nenhuma medição de duração usa o relógio de parede.
- [ ] Etapa 2: com um nó fora, zero falhas de escrita com W = 2. Com R = W = 2 e sem partição, zero leituras velhas em 10 mil pares de escrita e leitura.
- [ ] Etapa 2: 1.000 curtidas, com 10% das respostas perdidas e retry, dão a contagem exata com cada uma das duas correções. O `NOTES.md` compara o tamanho da tabela de deduplicação com o do conjunto.
- [ ] Etapa 3: curtir, descurtir e o retry atrasado do curtir terminam em "não curtido" em todas as réplicas depois da anti-entropia.
- [ ] Etapa 3: o experimento de skew da Etapa 1 não perde nenhuma escrita sequencial do mesmo cliente. Com um nó fora por 1 minuto, as réplicas ficam iguais em até 30 s depois da volta.
- [ ] Etapa 3: um nó fora por mais tempo que a janela de coleta volta sem trazer o valor apagado.
- [ ] Etapa 4: o teste dos carrinhos não perde nenhuma adição confirmada, e o teste de dois clientes pelo mesmo coordenador reproduz a perda com o vetor por réplica.
- [ ] Etapa 5: o verificador acusa o cenário da aula 7.2 com quórum simples, e o cenário passa com ABD. Com duas escritoras, passa só com a escrita em duas rodadas.
- [ ] Etapa 5: na partição, o lado minoritário recusa `quorum` e `linearizable` em vez de responder errado.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Falhas correlacionadas:** a tabela da aula 5.2 por simulação com falhas independentes, e de novo com um "rack" que derruba dois nós juntos em 30% das falhas. Quanto cai a disponibilidade de escrita com W = 2?
2. **W e R:** latência e disponibilidade com (W, R) = (1, 1), (2, 2), (3, 1) e (1, 3), com um nó lento e com um nó fora.
3. **Skew por intervalo:** a grade da Etapa 1 com relógio de parede e com Lamport.
4. **Detector de falhas:** falsos positivos e tempo de detecção com timeouts de 100 ms, 1 s e 5 s, sob pausas de 0,5 a 10 s.
5. **Deduplicação vs idempotência:** disco usado por cada uma depois de 1 milhão de curtidas.
6. **Anti-entropia:** bytes trocados e tempo até convergir com 64, 1.024 e 16.384 buckets.
7. **Tombstones:** quantos acumulam numa carga com 30% de deletes, e o que a janela de coleta muda.
8. **LWW vs irmãos:** adições perdidas, irmãos por leitura e bytes de metadados, com vetor por cliente e por réplica.
9. **Linearizabilidade:** violações por 10 mil operações com quórum simples, ABD de uma escritora e ABD de várias, e o custo de cada um em latência.
10. **CAP na prática:** em cada lado da partição, quantas requisições falham com `quorum` e quão velhos estão os dados lidos com `one`.

## Perguntas para reflexão
- Uma escrita recebeu `503` e depois apareceu numa leitura. O sistema errou? O que o cliente deveria fazer com um `503`?
- Por que mais réplicas aumentam a chance de alguma estar quebrada e, mesmo assim, aumentam a disponibilidade (aula 5.2, 00:00:56)?
- Com NTP bem configurado, o skew fica em poucos milissegundos. Por que isso não salva o LWW por relógio de parede?
- O Lamport ordena as escritas do mesmo cliente. Que tipo de "antes e depois" ele não enxerga?
- Quando você aceitaria LWW, perdendo escritas concorrentes sem aviso? E quando exigiria irmãos?
- Quando um tombstone pode ser apagado com segurança? Quem sabe que todas as réplicas o viram?
- O que R + W > N garante, exatamente? Em quais experimentos ele não bastou?
- Por que a ABD não precisa de relógio nem de timeout (aula 7.3, 00:13:31), e o consenso precisa?
- Do lado minoritário da partição, o carrinho deveria recusar a adição ou aceitá-la e reconciliar depois?

## Fora de escopo
Sloppy quorum e hinted handoff (o Dynamo aceita a escrita em nós fora da lista quando as réplicas caem; só discutir), entrada e saída de nós com transferência de dados (o anel do EC-05 fica fixo aqui), transações entre chaves, compare-and-swap (EC-20), CRDTs além do conjunto de curtidas da Etapa 3 (EC-21), falhas bizantinas (aula 2.2; EC-27 e EC-28), implementação do NTP (o relógio é simulado) e o segundo bissexto (só discutir: aula 3.1, 00:18:38).
