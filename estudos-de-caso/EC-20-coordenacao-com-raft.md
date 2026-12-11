# EC-20 — Serviço de coordenação com Raft (tipo etcd)

- **Fonte:** [vídeo 8](https://www.youtube.com/playlist?list=PLeKd45zvjcDFUEv_ohr_HdUFe97RItdiB), aulas do Martin Kleppmann. Cada link abre a aula no primeiro trecho citado:
  - [4.2 ordens de broadcast](https://www.youtube.com/watch?v=A8oamrHf_cQ&t=702s): ordem total em 00:11:42, holdback em 00:14:19, FIFO com ordem total acima do causal em 00:15:44;
  - [4.3 algoritmos de broadcast](https://www.youtube.com/watch?v=77qpCahU3fo&t=616s): sequenciador em 00:10:16, o líder que cai em 00:10:54, dois líderes em 00:11:10, ordem total por Lamport em 00:11:31, nenhum dos dois tolera falhas em 00:13:19;
  - [5.3 máquina de estados](https://www.youtube.com/watch?v=mlWOQuO55PE&t=48s): replicação de máquina de estados em 00:00:48, determinismo em 00:01:24, replicação passiva em 00:05:10;
  - [6.1 consenso](https://www.youtube.com/watch?v=rN6ma561tak&t=77s): failover manual em 00:01:17, consenso e ordem total equivalentes em 00:04:56, Paxos, Raft e Zab em 00:05:18, o modelo em 00:06:38, FLP em 00:07:36, segurança sem relógio em 00:08:41, split brain em 00:11:38, um voto por termo em 00:12:40, dois líderes em termos diferentes em 00:15:10, duas rodadas de votação em 00:17:45;
  - [6.2 Raft](https://www.youtube.com/watch?v=uXEYuDwm7e4&t=14s): nove telas de pseudocódigo em 00:00:14, o que vai para o disco em 00:03:39, timeout aleatório em 00:04:23, log em dia para receber voto em 00:09:35, maioria em 00:13:38, encaminhar ao líder em 00:16:03, heartbeat em 00:17:26, prefixos que batem em 00:21:47, propriedade dos logs em 00:23:14, truncamento em 00:27:38, recuo de uma entrada em 00:33:58, regra de commit em 00:35:14;
  - [7.1 commit atômico](https://www.youtube.com/watch?v=-_rdWB9hN1c&t=263s): commit atômico não é consenso em 00:04:23, 2PC em 00:06:34, participantes travados em 00:11:44, 2PC tolerante a falhas em 00:12:46, voto em nome do suspeito em 00:15:35, só o primeiro voto conta em 00:16:34;
  - [7.2 linearizabilidade](https://www.youtube.com/watch?v=noUNH3jDLC0&t=970s): compare-and-swap linearizável pela ordem total em 00:16:10;
  - [7.3 consistência](https://www.youtube.com/watch?v=9uCP3qHNbWw&t=53s): o custo em 00:00:53, o líder como gargalo em 00:01:12, compare-and-swap equivale a consenso em 00:12:54;
  - [8.2 Spanner](https://www.youtube.com/watch?v=oeycOVX70aE&t=95s), na parte opcional da Etapa 5: Paxos, 2PL e 2PC em 00:01:35, leitura sem lock em 00:02:26, MVCC em 00:04:56, Lamport não basta em 00:08:06, TrueTime em 00:10:17, espera no commit em 00:11:50, 200 ppm em 00:15:53, "4 ms" em 00:16:59.
- **Dificuldade:** avançado
- **Relação com outros ECs:**
  - O EC-13 (Etapa 5) faz failover com um monitor e pergunta por que o Patroni usa consenso para decidir. Este EC implementa esse consenso.
  - O EC-14 usa um update condicional como fencing. Aqui o token de fencing é o índice do log, e o termo faz o mesmo papel entre líderes.
  - O EC-18 (Etapa 3) já mostra o 2PC com `PREPARE TRANSACTION` e os locks presos. Aqui o 2PC clássico só é medido; o novo é a versão que não trava quando o coordenador morre.
  - O verificador de linearizabilidade do EC-19 (Etapa 5) entra pronto. O EC-19 parou no compare-and-swap, que só sai com consenso.
- **Conceitos de system design:** broadcast de ordem total, holdback, sequenciador, ordem total por Lamport, replicação de máquina de estados, determinismo, replicação passiva (o log de commit do banco), failover manual, split brain, consenso equivale a ordem total, Paxos, Multi-Paxos, Raft e Zab, FLP, segurança vs vivacidade, modelo parcialmente síncrono com crash-recovery, termo, um voto por termo, persistência antes de responder (`fsync`), timeout de eleição aleatório, log com o termo em cada entrada, propriedade de casamento dos logs, truncamento do que não foi confirmado, regra de commit do termo atual, recuperação de seguidor atrasado, group commit, leitura linearizável (pelo log, ReadIndex e lease), compare-and-swap linearizável, deduplicação de comandos, token de fencing, commit atômico vs consenso, 2PC e o coordenador que bloqueia, 2PC tolerante a falhas sobre ordem total, MVCC, snapshot consistente com a causalidade, TrueTime, espera no commit (commit wait)

## Objetivo de aprendizado
Implementar o Raft das aulas, as nove telas de pseudocódigo (aula 6.2, 00:00:14), e depois quebrá-lo de propósito para ver cada garantia cair. Três lições:
- Consenso é ordem total com troca segura de líder (aula 6.1, 00:04:56). A troca é a parte difícil: um líder antigo que ainda se acha líder é o caso normal, não a exceção (00:15:10).
- A segurança não depende de relógio; só a vivacidade depende (00:08:41). Um timeout ruim deixa o sistema lento, nunca errado. Tirar o `fsync` ou a checagem de termo deixa o sistema errado.
- Linearizabilidade custa caro: toda escrita, e toda leitura feita do jeito simples, passa pelo líder e por um quórum (aula 7.3, 00:00:53).

## Contexto
Um serviço de coordenação pequeno, como o etcd ou o ZooKeeper: um chave-valor com compare-and-swap, que outros serviços usam para configuração, eleição de líder e locks. Pouco dado e pouca escrita, mas cada resposta precisa estar certa.

Premissas:
- 3 ou 5 nós em containers, com o conjunto fixo (a aula também assume um grupo fixo, aula 4.2, 00:00:48);
- o nó Raft é uma função pura: recebe um evento (mensagem, timeout ou pedido do cliente) e devolve as mensagens a enviar e o que gravar no disco. A rede e o disco ficam por fora. Assim, um teste dirige a ordem exata das mensagens e reproduz qualquer cenário. A biblioteca Raft do etcd é organizada do mesmo jeito;
- o log vai para um arquivo só de acréscimo, com `fsync` antes de responder. Uma flag desliga o `fsync` para os experimentos;
- falhas injetáveis: crash (`kill -9`) e restart, partição, perda, duplicação e atraso de mensagens, pausa (`SIGSTOP`) e relógio com drift (Etapa 4).

## Requisitos funcionais
- [ ] RF-01 — `PUT`, `GET`, `DELETE` e compare-and-swap por chave, todos linearizáveis (aula 7.2, 00:16:10).
- [ ] RF-02 — Qualquer nó aceita o pedido e o encaminha ao líder (aula 6.2, 00:16:03).
- [ ] RF-03 — Com 5 nós e quaisquer 2 fora, tudo continua. Com 3 fora, as escritas esperam ou falham, mas nunca respondem errado.
- [ ] RF-04 — Se o líder morre ou fica isolado, outro é eleito sem intervenção.
- [ ] RF-05 — Cada comando leva `(client_id, seq)`. Um retry depois de uma troca de líder não aplica o comando duas vezes.
- [ ] RF-06 — Lock com token de fencing: `acquire` devolve o índice do log em que o lock foi concedido.
- [ ] RF-07 — (Etapa 5) Uma transação que grava em duas chaves de shards diferentes é atômica.

## Requisitos não funcionais
- RNF-01 — Segurança: dois nós nunca confirmam entradas diferentes no mesmo índice, e uma entrada confirmada nunca some. Um verificador compara os logs depois de cada rodada de caos.
- RNF-02 — Linearizabilidade, conferida pelo verificador do EC-19.
- RNF-03 — Failover: novo líder em menos de 1 s depois da morte do anterior, com timeout de eleição de 150 a 300 ms.
- RNF-04 — Durabilidade: crash e restart de qualquer minoria, em qualquer momento, não perdem entrada confirmada.
- RNF-05 — Latência de escrita: uma ida e volta ao quórum mais um `fsync`.

## Estimativas de capacidade
- **Quantos nós** (aula 6.1, 00:13:46): 2f + 1 nós toleram f falhas. 3 toleram 1, e 5 toleram 2. Com 4, o quórum é 3 (⌈(n + 1) / 2⌉, aula 6.2, 00:13:38), e o sistema tolera 1, como com 3. Número par de nós não compra nada.
- **Timeout de eleição:** precisa ser bem maior que uma ida e volta e bem menor que o intervalo entre falhas. O artigo do Raft sugere de 150 a 300 ms numa rede local, com heartbeat a cada 50 ms. O failover esperado é o timeout mais uma eleição.
- **Seguidor atrasado** (aula 6.2, 00:33:58): o líder recua uma entrada por ida e volta e reenvia o sufixo inteiro a cada tentativa. Um seguidor 10 mil entradas atrás custa 10 mil idas e voltas e 1 + 2 + … + 10.000 ≈ 5 × 10⁷ entradas enviadas. Com 100 bytes por entrada, são ~5 GB para entregar ~1 MB. O Kleppmann avisa que é ineficiente (00:34:19); a Etapa 3 mede e corrige.
- **Throughput:** todas as escritas passam pelo líder (aula 7.3, 00:01:12). Com um `fsync` de 2 a 10 ms por entrada, são de 100 a 500 escritas/s. Agrupando num `fsync` só as entradas que chegam enquanto o anterior roda (group commit), o limite passa a ser a banda do disco e da rede.
- **Leitura:** pelo log, custa o mesmo que uma escrita. Com ReadIndex, uma rodada de heartbeat, sem `fsync`. Com lease, nenhuma rodada, desde que o drift entre os relógios fique abaixo da margem do lease (aula 3.1: de 20 a 50 ppm no quartzo comum).
- **2PC** (aula 7.1, 00:11:44): um coordenador morto depois do prepare deixa os participantes travados até ele voltar. Se a máquina precisar ser trocada, são horas de locks presos. Na versão tolerante a falhas, eles esperam só o timeout do detector, alguns segundos.
- **Spanner** (aula 8.2, 00:15:53): sincronização a cada 30 s com drift assumido de 200 ppm dá 200 × 10⁻⁶ × 30 s = 6 ms. A incerteza vai de ~1 ms a ~7 ms e fica em ~4 ms na média. A conta confere, mas no [artigo do Spanner](https://static.googleusercontent.com/media/research.google.com/en//archive/spanner-osdi2012.pdf) esses números são o erro ε, metade da largura do intervalo. A espera no commit cobre o intervalo inteiro: é de pelo menos 2ε, ~8 ms em média, e não os 4 ms da aula (00:16:59). O artigo diz que essa espera costuma correr em paralelo com a comunicação do Paxos.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| PUT | `/kv/{key}` | Body `{ value, client_id, seq }`. Responde depois que a entrada é confirmada e aplicada |
| GET | `/kv/{key}?read=log\|index\|lease\|local` | Os modos de leitura da Etapa 4 |
| DELETE | `/kv/{key}` | Body `{ client_id, seq }` |
| POST | `/kv/{key}/cas` | Body `{ expected, new, client_id, seq }` → `{ ok, current }` |
| POST | `/locks/{name}/acquire`, `/locks/{name}/release` | `acquire` → `{ token }`, o índice do log da concessão |
| POST | `/txn` | Etapa 5: `{ writes: [{ key, value }] }` com chaves de shards diferentes |
| POST | `/raft/message` | Interna: `VoteRequest`, `VoteResponse`, `LogRequest` e `LogResponse`, com os campos da aula 6.2 |
| GET | `/admin/state` | Papel, termo, líder conhecido, tamanho do log e `commitLength` |
| GET | `/metrics` | Eleições, termos, entradas confirmadas, idas e voltas por recuperação de seguidor, `fsync` por segundo, leituras por modo |

## Modelo de dados
Cada nó usa os nomes da aula 6.2 (00:03:39):
- **no disco, com `fsync` antes de responder:** `currentTerm`, `votedFor`, `log` (lista de `{ term, msg }`) e `commitLength`;
- **em memória, refeitos depois de um crash:** `currentRole`, `currentLeader`, `votesReceived`, `sentLength` e `ackedLength`;
- **máquina de estados**, alimentada pelas entradas confirmadas, em ordem:
  - `kv: key → { value, mod_index }`;
  - `sessions: client_id → { last_seq, last_response }`, para a deduplicação. Ela é replicada com o resto e por isso vale depois de uma troca de líder;
  - `locks: name → { owner, token }`;
- **Etapa 5:** cada shard é um grupo Raft. Os locks de transação (`key → txn_id`) e os votos fazem parte da máquina de estados.

## Arquitetura alvo
```mermaid
flowchart LR
  C[Clientes] --> A[Qualquer nó]
  A -->|encaminha| L[Líder<br/>termo T]
  L -->|LogRequest| F1[Seguidor 1]
  L -->|LogRequest| F2[Seguidor 2]
  F1 -->|LogResponse| L
  F2 -->|LogResponse| L
  L --> D[(Log, termo e voto<br/>com fsync)]
  L --> SM[Máquina de estados<br/>chave-valor, CAS, locks]
  FI[Injetor de falhas] -.-> L
  FI -.-> F1
  C --> H[(Histórico)] --> V[Verificadores de<br/>linearizabilidade e de logs]
```

## Plano de implementação incremental

**Etapa 1 — Ordem total sem consenso** (aula 4.2, 00:11:42 – 00:15:39; aula 4.3, 00:09:39 – 00:13:41; aula 5.3, 00:00:01 – 00:06:54; aula 6.1, 00:00:42 – 00:03:06)
- Um chave-valor replicado como máquina de estados (aula 5.3, 00:00:48): cada réplica aplica os mesmos comandos na mesma ordem. Duas formas de chegar à ordem total, as duas da aula 4.3:
  - **sequenciador** (00:10:16): o nó 1 numera os comandos e os difunde. As réplicas seguram o que chega fora de ordem (holdback, aula 4.2, 00:14:19);
  - **Lamport** (aula 4.3, 00:11:31): cada nó difunde os seus comandos com timestamp de Lamport por links FIFO. Um comando é entregue quando já chegou de todos os outros nós algo com timestamp maior.
- **Determinismo** (aula 5.3, 00:01:24): um comando `SET key = now()` avaliado em cada réplica deixa as réplicas diferentes. Correção: quem ordena avalia o comando uma vez e grava o resultado nele.
- **Mostrar:**
  - o sequenciador morre e as escritas param até alguém intervir (aula 4.3, 00:10:54). No Lamport, basta qualquer nó morrer (00:13:19);
  - **failover manual** (aula 6.1, 00:01:17): um script promove o nó 2 depois de 60 s, fazendo o papel da pessoa acordada às três da manhã (00:02:32). Medir o tempo sem escrita;
  - **split brain** (00:11:38): o nó 1 não morreu, só ficou isolado, e continua numerando. Quando a rede volta, há dois comandos diferentes com o mesmo número. Contar as chaves que divergiram.

**Etapa 2 — Eleição com termos e quórum** (aula 6.1, 00:11:19 – 00:18:03; aula 6.2, 00:00:01 – 00:15:01)
- Papéis (seguidor, candidato e líder), termos, `VoteRequest` e `VoteResponse` como na aula:
  - um voto por termo (aula 6.1, 00:12:40);
  - o voto só vai para quem tem o log pelo menos tão em dia (aula 6.2, 00:09:35);
  - maioria de ⌈(n + 1) / 2⌉ (00:13:38);
  - termo maior sempre vence e faz o nó voltar a seguidor.
- `currentTerm` e `votedFor` vão para o disco com `fsync` antes da resposta (00:03:39). O timeout de eleição é aleatório (00:04:23). O líder manda heartbeat, um `LogRequest` vazio, a cada 50 ms.
- O líder eleito faz o papel do sequenciador da Etapa 1. A replicação com quórum fica para a Etapa 3.
- **Mostrar, com flags que quebram:**
  - `RANDOM_TIMEOUT=false`, com todos os nós começando juntos: votos divididos. Em 100 partidas, contar as eleições até haver líder, com e sem aleatoriedade;
  - `FSYNC_VOTE=false`: o teste dirigido monta o cenário em que um nó vota, cai antes de gravar o voto, volta e vota em outro candidato no mesmo termo. Resultado: dois líderes no mesmo termo;
  - o líder antigo numa partição minoritária (aula 6.1, 00:15:10) continua se achando líder, e `/admin/state` mostra dois líderes em termos diferentes. Ele ainda numera comandos como na Etapa 1, e as réplicas divergem. É o problema da Etapa 3.
- Medir o tempo de failover depois de `kill -9` no líder: p50 e p99 em 100 rodadas.

**Etapa 3 — Replicação do log e commit por quórum** (aula 6.2, 00:15:01 – 00:38:03)
- `LogRequest` e `LogResponse` com prefixo e sufixo, a checagem de que os prefixos batem (00:21:47), o truncamento do que conflita e não foi confirmado (00:27:38) e o `commitLength`. Um comando só é aplicado à máquina de estados, e respondido, depois de confirmado.
- **A regra de commit.** Na aula (00:35:14 – 00:37:26), o líder confirma uma entrada quando a maioria a tem, e a fala não menciona o termo da entrada. As [notas do curso](https://www.cl.cam.ac.uk/teaching/2122/ConcDisSys/dist-sys-notes.pdf) (versão 2021/22, tela 120) acrescentam uma condição: pela contagem, o líder só confirma uma entrada do próprio termo, e as anteriores vêm junto com ela. Implementar com a flag `COMMIT_ONLY_CURRENT_TERM` (ligada por padrão) e reproduzir a Figura 8 do artigo do Raft num teste dirigido com 5 nós:
  1. S1, líder no termo 2, replica a entrada 2 só em S2 e cai;
  2. S5 é eleito no termo 3 com os votos de S3, S4 e S5, grava outra entrada 2 só no próprio log, e cai;
  3. S1 volta, é eleito no termo 4 e replica a entrada 2 (do termo 2) em S3. Agora a maioria a tem. Sem a condição, S1 a confirma e a aplica. Depois cai;
  4. S5 é eleito no termo 5 com os votos de S2, S3 e S4, porque o termo da sua última entrada (3) é maior que o deles (2), e sobrescreve a entrada 2 em todos.

  Com a flag desligada, uma entrada confirmada e aplicada some. Com ela ligada, S1 só confirma a entrada 2 junto com uma entrada do termo 4, e então S5 não consegue mais os votos.
- **Seguidor atrasado:** com o recuo de uma entrada (00:33:58), medir idas e voltas e bytes para um seguidor 10 mil entradas atrás. Correção: quando recusa, o seguidor responde com o tamanho do próprio log, e o líder pula direto para ele.
- **Group commit (opcional):** um `fsync` por lote de entradas. Medir escritas por segundo antes e depois.
- **Caos:** 30 minutos de `kill -9`, restart, partições, perda e duplicação de mensagens, com carga. No fim, o verificador de logs (RNF-01) e o de linearizabilidade.

**Etapa 4 — Máquina de estados linearizável: CAS, deduplicação e leituras** (aula 7.2, 00:16:10 – 00:18:43; aula 5.1, 00:06:13)
- Compare-and-swap pelo log (aula 7.2, 00:16:10), e um contador feito com CAS e retry no cliente.
- **Mostrar:** o líder cai depois de confirmar um CAS e antes de responder. O cliente repete no novo líder, e o contador anda duas vezes. Correção: `(client_id, seq)` na máquina de estados (aula 5.1, 00:06:39). Como a tabela de sessões é replicada, a deduplicação continua valendo depois da troca de líder.
- **Leituras**, quatro modos:
  - `local`: qualquer réplica responde, possivelmente com dado velho;
  - `leader` sem confirmar a liderança: o líder antigo numa partição minoritária responde com dado velho, e o verificador acusa. O Jepsen achou leituras velhas assim no etcd e no Consul em 2014;
  - `log`: a leitura entra no log como um comando, como na aula 7.2 (00:16:38). É linearizável e custa o mesmo que uma escrita;
  - `index` (ReadIndex): o líder anota o `commitLength`, confirma que ainda é líder com uma rodada de heartbeat a uma maioria, espera aplicar até ali e lê o estado local.

  Medir p50, p99 e throughput de cada modo.
- **Lease (opcional):** o líder responde sem rodada nenhuma enquanto o lease vale. Com drift injetado acima da margem, ou com um passo no relógio, o verificador acusa a violação: a segurança passou a depender do relógio, coisa que o Raft não precisava (aula 6.1, 00:08:41).
- **Lock com token de fencing:** `acquire` devolve o índice do log. Um cliente pausado com `SIGSTOP` volta depois que outro pegou o lock e tenta gravar num armazenamento de teste, que recusa tokens menores que o último que viu (o fencing do EC-14).

**Etapa 5 — Commit atômico entre shards** (aula 7.1; aula 8.2 na parte opcional)
- Dois grupos Raft de 3 nós: o shard A fica com as chaves de `a` a `m`, e o B com as de `n` a `z`. Uma transação grava uma chave em cada. Em cada shard, o `prepare` trava as chaves e registra o voto pelo log. `commit` e `abort` também passam pelo log.
- **2PC com coordenador único** (aula 7.1, 00:06:34): matar o coordenador entre o prepare e a decisão. As chaves ficam travadas até ele voltar (00:11:44). O EC-18 já mostra isso com o Postgres; aqui basta medir.
- **2PC tolerante a falhas** (00:12:46):
  - os votos vão para um log de transações com ordem total, um terceiro grupo Raft;
  - um detector de falhas grava "não" em nome do participante que não votou a tempo (00:15:35);
  - só o primeiro voto de cada participante conta (00:16:34), e todos chegam à mesma decisão lendo o mesmo log.

  Medir quanto tempo as chaves ficam travadas quando o coordenador morre, antes e depois.
- **Opcional — snapshot sem lock, como no Spanner** (aula 8.2):
  - MVCC nos shards: cada escrita guarda uma versão com o timestamp do commit (00:04:56);
  - TrueTime simulado: `TT.now()` devolve `[agora − ε, agora + ε]`, com ε em dente de serra de 1 a 7 ms;
  - **mostrar:** sem a espera no commit e com skew injetado, T2 começa depois que T1 terminou (o "usuário" leva o resultado de um para o outro por fora, 00:08:06) e ganha um timestamp menor. Um snapshot entre os dois mostra T2 sem T1;
  - com a espera (00:11:50), isso nunca acontece. Medir a espera média: deve dar ~2ε, perto de 8 ms com ε de 4 ms em média.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa. Os testes dirigidos rodam sobre o nó Raft como função pura, sem rede.
- [ ] Etapa 1: o `NOTES.md` mostra o tempo sem escrita no failover manual e as chaves divergentes do split brain.
- [ ] Etapa 2: com timeout aleatório, há líder em 1 ou 2 eleições em pelo menos 95 de 100 partidas. Com `FSYNC_VOTE=false`, o teste dirigido produz dois líderes no mesmo termo; com `fsync`, não.
- [ ] Etapa 2: failover depois de `kill -9` no líder com p99 < 1 s.
- [ ] Etapa 3: o teste da Figura 8 perde uma entrada confirmada com a flag desligada e passa com ela ligada.
- [ ] Etapa 3: 30 minutos de caos com carga terminam sem entrada confirmada divergente ou perdida, e o histórico passa no verificador de linearizabilidade.
- [ ] Etapa 3: o seguidor 10 mil entradas atrás se recupera em poucas idas e voltas com o salto, e o `NOTES.md` compara com o recuo de uma entrada.
- [ ] Etapa 4: o contador por CAS termina exato depois de 1.000 incrementos com trocas de líder no meio. A leitura `leader` sem confirmação é acusada pelo verificador; `log` e `index` passam.
- [ ] Etapa 5: com o coordenador morto depois do prepare, o 2PC tolerante a falhas destrava as chaves dentro do timeout do detector, e todos os participantes decidem igual.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Failover manual vs eleição:** tempo sem escrita e escritas perdidas em cada um.
2. **Timeout de eleição:** com 50–100, 150–300 e 1.000–2.000 ms. Tempo de failover e eleições desnecessárias numa rede instável (5% de perda).
3. **Pausa do líder:** `SIGSTOP` por 2 s. Quantas eleições acontecem, e o que o líder antigo faz quando volta?
4. **Sem `fsync`:** onde exatamente cada flag quebra a segurança, e quanto o `fsync` custa em latência.
5. **Figura 8:** com e sem a regra do termo atual.
6. **Seguidor atrasado:** idas e voltas e bytes com recuo de uma entrada e com salto, para 100, 1.000 e 10.000 entradas atrás.
7. **Group commit:** escritas por segundo com `fsync` por entrada e por lote.
8. **Leituras:** p50, p99 e throughput de `log`, `index` e `lease`, e as violações de cada um sob partição e drift.
9. **3 vs 5 nós:** latência de escrita e falhas toleradas.
10. **2PC:** tempo de chaves travadas com coordenador único e com a versão tolerante a falhas.
11. **(Opcional) Spanner:** espera média no commit com ε de 1 a 7 ms, e as violações sem a espera.

## Perguntas para reflexão
- Por que consenso e ordem total são o mesmo problema (aula 6.1, 00:04:56)?
- O FLP diz que nenhum algoritmo determinístico garante decidir num sistema assíncrono. O que o Raft deixa de garantir, e quando?
- Um voto por termo impede dois líderes no mesmo termo. Por que dois líderes em termos diferentes não quebram nada?
- O que exatamente precisa ir para o disco antes de responder, e por que os outros campos podem se perder?
- Por que uma entrada que está na maioria dos nós ainda pode ser apagada?
- Uma leitura no líder parece segura. Em que situação ela não é?
- Lease ou ReadIndex: o que cada um supõe sobre os relógios?
- Commit atômico precisa de todos, e consenso precisa de uma maioria (aula 7.1, 00:06:14). Como o 2PC tolerante a falhas usa o segundo para resolver o primeiro?
- O Spanner paga alguns milissegundos de espera em troca de leituras sem lock. Por que relógio lógico não basta lá (aula 8.2, 00:08:06)?
- Seu serviço precisa mesmo de consenso, ou um banco com primário e failover (EC-13) basta?

## Fora de escopo
Mudança de membros do grupo (consenso conjunto ou um nó por vez) e snapshot com compactação do log, em que um seguidor muito atrasado recebe um snapshot (os dois no EC-26), Paxos e Multi-Paxos (só a comparação), consenso bizantino (aula 6.1, 00:09:40; aula 2.2; EC-27), watches e notificações de mudança, leitura em seguidores (os dois aparecem no EC-34, com o ZooKeeper como gerente de uma cadeia que lê em qualquer réplica), multirregião e TrueTime de verdade (GPS e relógio atômico em cada data center, aula 8.2, 00:13:59).
