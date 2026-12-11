# EC-34 — Armazenamento replicado em cadeia com leitura em qualquer réplica (tipo CRAQ)

- **Fonte:**
  - [vídeo 26](https://www.youtube.com/watch?v=IXHzbCuADt0&t=38s) 00:00:38 – 01:18:28, MIT 6.824 (primavera de 2020), aula 9, "More Replication, CRAQ", Robert Morris. A primeira parte termina o ZooKeeper, que começou na aula anterior. A segunda é a replicação em cadeia. Trechos usados:
    - ZooKeeper:
      - leituras em qualquer réplica, talvez velhas, em 00:00:56; escritas em ordem, e FIFO por cliente, em 00:01:12 – 00:01:51; os usos (o test-and-set do VMware FT, configuração, eleição de mestre) em 00:02:23 – 00:05:43;
      - a API em 00:05:50: znodes comuns, efêmeros e sequenciais em 00:07:21 – 00:08:29, create exclusivo em 00:09:09, operações condicionadas à versão em 00:09:54, exists com watch atômico em 00:10:27 – 00:11:23;
      - o contador: por que put e get não bastam em 00:13:59 – 00:15:19, o laço da mini-transação em 00:15:42 – 00:18:11, o N² sob carga em 00:19:13 – 00:19:54, ~100 MB e não 100 GB em 00:20:17, backoff exponencial aleatório em 00:21:13 – 00:21:47, mini-transações em 00:25:03 – 00:26:42;
      - o lock simples em 00:27:38 – 00:29:54, as intercalações em 00:30:01 – 00:33:28, o efeito manada em 00:35:08 – 00:36:15;
      - o lock sem manada (arquivos sequenciais) em 00:36:31 – 00:41:41; por que listar de novo, o antecessor que morreu, em 00:42:02 – 00:43:53; um cliente acordado por liberação em 00:44:09 – 00:45:33;
      - o lock que não dá atomicidade em 00:49:18 – 00:51:13; limpar o que o dono anterior deixou, ou lock "soft", em 00:51:13 – 00:53:22; o arquivo ready em 00:53:42; o resumo em 00:56:31 – 00:57:13;
    - cadeia:
      - por que o CRAQ: leitura em qualquer réplica sem perder a linearizabilidade em 00:57:22 – 00:58:56;
      - cabeça, cauda, escrita e leitura em 00:59:01 – 01:00:42; linearizável sem falhas em 01:00:52 – 01:01:34;
      - falhas: só dois estados possíveis em 01:01:45 – 01:03:04, a cabeça em 01:03:12, a cauda em 01:03:52, o nó do meio e o reenvio em 01:04:08 – 01:04:33;
      - contra o Raft: a carga do líder em 01:04:54 – 01:05:44, as leituras só no líder em 01:05:51 – 01:06:17, a análise de falhas mais simples em 01:06:24;
      - a cauda que cai com escrita pendente, e a deduplicação, em 01:06:45 – 01:07:19;
      - o nó que decide sozinho e o split brain em 01:07:39 – 01:09:19; o gerente de configuração em 01:09:51 – 01:10:49 ("pode estar morto ou não" em 01:10:16); muitas cadeias em 01:10:56 – 01:11:44; a cabeça que tenta para sempre em 01:11:54;
      - por que não Raft nas cadeias: o gerente decide a divisão dos dados em 01:13:17 – 01:14:20, o Spanner em 01:14:33, o nó lento que atrasa todas as escritas em 01:15:07 – 01:15:56, a maioria e os datacenters distantes em 01:16:04 – 01:16:28;
      - a partição parcial em 01:17:02 – 01:18:19.
  - Onde o vídeo para: a aula termina na cadeia simples e no gerente de configuração (01:18:28). Não chega a mostrar como o CRAQ lê de qualquer réplica. O resto vem de:
    - o [artigo do CRAQ](https://www.usenix.org/legacy/event/usenix09/tech/full_papers/terrace/terrace.pdf) (Terrace e Freedman, USENIX ATC 2009): versões limpas e sujas (§2.3), modos de consistência (§2.4), ZooKeeper (§3.4 e §5.1), test-and-set e mini-transações (§4.1), entrada de nós (§5.3) e as medidas (§6);
    - o [artigo da replicação em cadeia](https://www.cs.cornell.edu/home/rvr/papers/OSDI04.pdf) (van Renesse e Schneider, OSDI 2004): a premissa de fail-stop, o mestre replicado com Paxos, a lista `Sent` e a entrada pela cauda (§3);
    - o [artigo do ZooKeeper](https://pdos.csail.mit.edu/6.824/papers/zookeeper.pdf) (Hunt et al., USENIX ATC 2010): watches que disparam uma vez (§2.1), o znode ready (§2.3) e os locks (§2.4);
    - a [tese do Ongaro](https://web.stanford.edu/~ouster/cgi-bin/papers/OngaroPhD.pdf) (2014), §6.4, sobre leituras no Raft: readIndex, leitura em seguidores e lease;
    - [Kleppmann, "How to do distributed locking"](https://martin.kleppmann.com/2016/02/08/how-to-do-distributed-locking.html) (2016), sobre o fencing token.
  - O que o vídeo erra:
    - **"pode estar morto ou não, não importa"** (01:10:16 – 01:10:22 e 01:11:44): importa para quem lê. O gerente tira da cadeia a cauda que parou de responder a ele, mas ela pode estar viva e só isolada. Um cliente que ainda tem a configuração antiga continua lendo dela. Ela responde com um estado que não recebe mais escritas, porque as novas confirmam na nova cauda. É uma leitura velha, e a linearizabilidade cai. O artigo da cadeia não tem esse caso porque supõe fail-stop: o servidor que falha para, e a parada é detectada (§3). A própria aula descarta essa premissa para a rede (01:08:15). A tese do Ongaro descreve o mesmo problema com o líder do Raft numa partição e conta que leituras velhas assim já foram achadas em duas implementações (§6.4). No CRAQ é pior: todo nó responde leituras, então todo nó removido pode responder com dado velho. A saída é um lease. O nó só responde enquanto o lease vale, e o gerente só o tira da cadeia depois que o lease vence, com folga. Aí a segurança passa a depender de um limite para o drift dos relógios (tese, §6.4.1);
    - **"no Raft, as leituras também passam pelo líder"** (01:05:51 – 01:06:17): no Raft dos labs, sim. A tese do Ongaro (§6.4) descreve seguidores que dividem a carga das leituras. O seguidor pede ao líder o readIndex atual, espera aplicar até ali e lê do próprio estado. O líder confirma a liderança uma vez para muitos pedidos. É o truque da consulta de versão do CRAQ, com o líder no lugar da cauda. A diferença está no caso comum: no CRAQ, o nó com a versão limpa não pergunta nada a ninguém.
  - O que o vídeo omite:
    - **o mecanismo do CRAQ:** cada nó guarda versões limpas e sujas do objeto. A cauda confirma e manda o ack de volta pela cadeia. O nó com a versão suja pergunta à cauda qual versão está confirmada (§2.3). Funciona porque toda escrita passa por todos os nós: cada nó sabe sozinho se há escrita pendente. Num quórum de maioria, a réplica pode ter ficado fora da maioria e não saber;
    - **o ganho depende da escrita:** com 3 nós e só leituras, o CRAQ lê 59.882 vezes por segundo, e a cadeia simples, 20.552 (×2,9). Com escritas saturando a cadeia, cai para 39.873, ~2× (67,7% do ganho só de leitura), porque quase toda leitura fora da cauda vira consulta de versão (§6, Figuras 5, 6 e 8);
    - **a latência de escrita:** cresce linear com a cadeia, de 2,05 ms com 3 nós para 4,51 ms com 6, sem carga (§6, Figura 9). O primário/backup manda às réplicas em paralelo. A cadeia troca latência por menos carga na cabeça, e a vazão de escrita quase não cai (5.514 escritas por segundo com 3 nós, 4.538 com 7), porque as escritas seguem em pipeline;
    - **t − 1 quedas com t nós:** a cadeia de 3 aguenta 2 quedas (artigo da cadeia, §3). O Raft de 3 aguenta 1. A maioria não sumiu, mudou de lugar: está no gerente, que decide quem está vivo;
    - **como o antecessor sabe o que reenviar** (01:04:16): cada nó guarda a lista `Sent` do que repassou e ainda não teve ack da cauda. O artigo troca 4 mensagens para tirar um nó do meio, e o antecessor reenvia só o sufixo que falta (§3, Figura 3);
    - **a entrada de um nó:** o artigo da cadeia põe o nó novo no fim, que é o caso simples. O CRAQ deixa entrar em qualquer ponto, com propagação para trás e quedas no meio da recuperação. O artigo do CRAQ diz que isso pede "cuidado" (§2.5 e §5.3);
    - **o test-and-set na cadeia:** é a mini-transação da primeira parte da aula, feita na cabeça. Ela compara a versão e recusa se houver escrita pendente (§4.1.1). É um por vez: 776 por segundo com 3 nós, contra 5.514 escritas comuns (Figura 5);
    - **os modos mais fracos:** a leitura eventual e a com inconsistência máxima, por tempo ou por número de versões (§2.4);
    - **dois donos do lock ao mesmo tempo:** a aula mostra que o lock do ZooKeeper não dá atomicidade, porque o dono pode cair no meio. Não mostra o dono pausado, que passa do timeout da sessão e acorda achando que ainda tem o lock. O fencing token resolve (Kleppmann, 2016; EC-33);
    - **o custo em bytes do lock sem manada:** são poucas chamadas por liberação, como diz a aula (00:45:18). Mas cada `getChildren` devolve a lista inteira de quem espera, e os bytes crescem com a fila.
- **Dificuldade:** avançado
- **Relação com outros ECs:**
  - O EC-20 implementa o consenso que aqui fica no gerente, dentro do ZooKeeper (que usa o Zab). O EC-20 deixa de fora os watches e a leitura em seguidores, e os dois estão aqui. O lease de leitura do EC-20 volta na Etapa 6.
  - O verificador de linearizabilidade do EC-19 (Etapa 5) entra pronto, como no EC-20.
  - O EC-26 troca membros dentro do consenso. Aqui quem troca é o gerente, de fora, e os nós obedecem. Comparar o aprendiz que alcança os outros (EC-26) com o nó que copia da cauda antes de entrar.
  - O EC-25 traz o detector por amostragem e o nó lento (Lifeguard). Servem de alternativa ao heartbeat do gerente (Etapa 2) e ao problema do nó lento (Etapa 6).
  - O EC-22 traz o ISR do Kafka: o líder espera todas as réplicas em dia, e a lenta sai do conjunto. É uma resposta ao nó lento da Etapa 6.
  - O EC-33 traz o fencing token e o lock do ZooKeeper com prazo. Aqui as receitas de lock são implementadas, e o token é o número sequencial do znode.
  - O EC-13 (Etapa 5) faz failover com um monitor e pergunta por que o monitor precisa de consenso. Aqui o monitor é o gerente, e o consenso fica no ZooKeeper.
- **Conceitos de system design:** replicação em cadeia, cabeça e cauda, commit na cauda, escritas em pipeline, leitura na cauda, primário/backup, carga de rede do líder, fail-stop, gerente de configuração, consenso só na configuração, t − 1 quedas com t nós, lista `Sent` e ack, reconfiguração (cabeça, cauda e meio), entrada pela cauda, deduplicação de pedidos, split brain, ZooKeeper (znodes efêmeros e sequenciais, watch, versão condicional), epoch de configuração, znode ready, muitas cadeias e posição por hash consistente, CRAQ (versões limpas e sujas, consulta de versão), consistência forte, eventual e com inconsistência máxima, test-and-set por versão, incremento na cabeça, mini-transação numa cadeia, efeito manada, lock sem manada, lock não é atomicidade, fencing pelo número sequencial, nó removido que não sabe, lease de leitura e drift, readIndex em seguidor, partição parcial, nó lento

## Objetivo de aprendizado
Replicar objetos para que sobrevivam a quedas, com leituras linearizáveis e uma vazão de leitura que cresce com o número de réplicas. Três lições:
- Separar o consenso da replicação. O consenso decide quem está vivo e como as cadeias estão montadas: pouco dado e mudança rara. Os dados seguem pela cadeia sem votar. Por isso t nós aguentam t − 1 quedas, e a cabeça manda cada escrita uma vez só.
- A propriedade que deixa a cadeia lenta é a mesma que permite ler em qualquer nó. Toda escrita passa por todos, então um nó lento atrasa todas as escritas (01:15:07). Pelo mesmo motivo, cada nó sabe sozinho se tem escrita pendente, e o CRAQ responde a leitura limpa sem perguntar a ninguém.
- Um nó tirado do grupo não sabe que saiu. As escritas se protegem com epoch em cada mensagem. As leituras precisam de lease, e o lease põe a segurança na conta do relógio.

## Contexto
Um armazenamento de objetos num datacenter, com muitos servidores e as chaves divididas em muitas cadeias de 3 réplicas (01:10:56). A carga lê muito mais do que escreve. Um serviço de coordenação guarda quem está vivo e como as cadeias estão montadas.

Premissas:
- **os nós** são processos em containers e guardam tudo em memória, como no artigo do CRAQ (§5.2). Um nó que cai e volta entra como nó novo, vazio. O mesmo programa funciona como cadeia simples ou como CRAQ, por configuração, como no artigo;
- **os links** entre vizinhos são FIFO: uma conexão TCP por par;
- **o ZooKeeper** é um ensemble de 3 em containers, a partir da Etapa 3. O consenso do gerente não é o objeto de estudo aqui (é o do EC-20);
- **os clientes de carga** têm até 50 pedidos pendentes cada um, como no artigo. A mistura de leitura e escrita, o tamanho do objeto (500 B e 5 KB) e a distribuição das chaves (uniforme ou Zipf) são parâmetros;
- **injeção de falhas:** um proxy em cada link (nó–nó, nó–ZooKeeper, cliente–nó) com atraso, perda, partição e partição parcial; pausa (`SIGSTOP`) e morte de processos; um nó lento; defasagem e drift de relógio por processo;
- **o verificador** de linearizabilidade do EC-19 roda por chave sobre o histórico de todos os clientes. Basta conferir cada objeto, porque a linearizabilidade é composicional.

## Requisitos funcionais
- [ ] RF-01 — Escrever e ler um objeto pela chave (CRAQ, §2.1).
- [ ] RF-02 — Escrita na cabeça, propagada pela cadeia e confirmada quando chega à cauda; leitura na cauda (00:59:32 – 01:00:42).
- [ ] RF-03 — (Etapa 2) Sobreviver à queda da cabeça, da cauda e de um nó do meio sem perder escrita confirmada, e repor o tamanho da cadeia com um nó novo.
- [ ] RF-04 — (Etapa 2) Deduplicar a escrita repetida pelo cliente (01:07:08).
- [ ] RF-05 — (Etapa 3) Configuração no ZooKeeper: membros por znodes efêmeros, cadeias com epoch, avisos por watch, e as chaves divididas entre muitas cadeias.
- [ ] RF-06 — (Etapa 4) Ler em qualquer nó da cadeia com consistência forte, e nos modos eventual e com inconsistência máxima (CRAQ, §2.4).
- [ ] RF-07 — (Etapa 5) Incremento e test-and-set por versão numa chave; mini-transação em chaves da mesma cadeia; lock no ZooKeeper, simples e sem manada.
- [ ] RF-08 — (Etapa 6) Leitura com lease: o nó tirado da cadeia para de responder antes de o gerente refazê-la.

## Requisitos não funcionais
- RNF-01 — Linearizabilidade por chave nos modos fortes, conferida pelo verificador, com falhas injetadas. As exceções são as demonstrações de quebra de cada etapa.
- RNF-02 — Durabilidade: com até t − 1 nós caídos numa cadeia de t, nenhuma escrita confirmada ao cliente se perde.
- RNF-03 — Vazão de leitura: no CRAQ só com leituras, pelo menos 2,5× a da cadeia simples com 3 nós.
- RNF-04 — Recuperação: o tempo sem escrita depois de uma queda fica abaixo do timeout de detecção mais 1 s.
- RNF-05 — Tudo mensurável:
  - leituras por nó e por tipo (limpa, suja, consulta de versão) e escritas por segundo;
  - latência de leitura limpa, de leitura suja e de escrita (p50, p99), por tamanho de cadeia;
  - bytes enviados por segundo por nó;
  - tamanho da lista `Sent` e versões sujas por nó;
  - reconfigurações, epoch atual e tempo sem escrita por queda;
  - violações do verificador e idade das leituras velhas;
  - pedidos, notificações e bytes do ZooKeeper por liberação de lock.

## Estimativas de capacidade
Os números vêm do artigo do CRAQ (§6), medidos em máquinas de 3 GHz numa rede de 100 Mbit, com objetos de 500 B:
- **Leitura só de leitura:** cadeia simples com 3 nós, 20.552 por segundo; CRAQ com 3, 5 e 7 nós, 59.882, 99.466 e 138.833. Cresce com o tamanho da cadeia.
- **Leitura com escrita saturando:** o CRAQ de 3 nós cai para 39.873 (a cadeia simples fica em 20.430). As leituras limpas caem para 25,4% do que eram, e as sujas param em 42,3% (Figura 8).
- **Escrita:** 5.514 por segundo com 3 nós e 4.538 com 7. A latência cresce linear: 2,05 ms com 3 nós e 4,51 ms com 6 sem carga, 5,75 e 20,65 ms com carga.
- **Leitura suja:** uma ida e volta a mais, 0,98 ms contra 0,49 ms da limpa, sem carga.
- **Test-and-set:** um por vez, 776 por segundo com 3 nós e 308 com 7.
- **Carga do líder (01:04:54):** objetos de 5 KB a 5 mil escritas por segundo são 25 MB/s por cópia. O líder do Raft com 5 réplicas manda 4 cópias, 100 MB/s (800 Mbit/s, 80% de uma placa de 1 Gbit). A cabeça da cadeia manda uma, 25 MB/s.
- **Quedas:** t nós aguentam t − 1 quedas. Para aguentar 2 quedas, 3 nós na cadeia e 5 num grupo Raft. O gerente, que decide por maioria, é pequeno: 3 ou 5 nós do ZooKeeper.
- **O ZooKeeper aguenta ~100 MB (00:20:17):** a configuração de mil cadeias de 3 nós, ~200 B por cadeia, são ~200 KB.
- **Durante uma queda:** a escrita para até a detecção, alguns segundos no artigo (o timeout da sessão do ZooKeeper). A leitura perde ~1/C da vazão, onde C é o tamanho da cadeia (Figura 10).
- **Efeito manada (00:35:08):** mil clientes esperando o lock simples. Cada liberação acorda todos os que esperam, e cada um tenta criar o znode: ~500 mil pedidos até todos passarem. No lock sem manada são ~3 pedidos por liberação, ~3 mil no total. Mas cada `getChildren` devolve a fila inteira, ~1.000 nomes no começo.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| PUT | `/kv/{key}` | Escrita, na cabeça, com `client_id` e `seq` para deduplicar → `{ version }` |
| GET | `/kv/{key}?mode=strong\|eventual\|bounded&max_versions=&max_ms=` | Leitura em qualquer nó (Etapa 4). Na Etapa 1, só na cauda |
| POST | `/kv/{key}/incr`, `/kv/{key}/cas` | Incremento na cabeça; test-and-set com a versão esperada (Etapa 5) |
| POST | `/tx` | Mini-transação: chaves a comparar, a ler e a escrever, todas na mesma cadeia (Etapa 5) |
| POST | `/internal/propagate`, `/internal/ack`, `/internal/version` | Entre nós, sempre com o epoch: escrita para a frente, ack para trás, consulta de versão à cauda |
| GET | `/config` | Cadeias, cabeça e cauda de cada uma, e o epoch (na Etapa 3, lido do ZooKeeper) |
| GET | `/metrics` | Os contadores do RNF-05 |
| GET | `/admin/history` | O histórico de operações, para o verificador |
| POST | `/admin/falhas` | Atraso, perda, partição e partição parcial por link; pausa, queda e nó lento; drift do relógio |

## Modelo de dados
- **objeto,** em cada nó: chave → lista de versões, cada uma com número, valor e marca limpa ou suja. Na cadeia simples, só a última versão.
- **`Sent`,** em cada nó: as escritas repassadas ao sucessor que ainda não tiveram ack da cauda (artigo da cadeia, §3).
- **deduplicação,** na cabeça: `client_id` → último `seq` e a resposta dele.
- **configuração,** no ZooKeeper (Etapa 3):
  - `/nodes/<id>`: efêmero, com o endereço do nó, como no CRAQ (§5.1);
  - `/chains/<id>`: os membros em ordem, a faixa de chaves e o epoch. O CRAQ deriva os membros de um anel e guarda só a política. Aqui os membros ficam explícitos, a alternativa que o próprio artigo cita (§5.1);
  - `/ready`: some enquanto o gerente muda várias cadeias de uma vez (ZooKeeper, §2.3);
  - `/manager`: efêmero, de quem é o gerente ativo.
- **locks** (Etapa 5): `/locks/<nome>` no lock simples, e `/locks/<nome>/lock-<seq>`, efêmeros e sequenciais, no lock sem manada.
- **fencing** (Etapa 5): em cada chave protegida, o maior token já aceito.

## Arquitetura alvo
```mermaid
flowchart LR
  CL[Clientes] -->|escrita| H[Cabeça]
  H -->|propaga| M[Meio]
  M -->|propaga| T[Cauda]
  T -.ack.-> M
  M -.ack.-> H
  CL -->|leitura| H
  CL -->|leitura| M
  CL -->|leitura| T
  M -.consulta de versão<br/>quando suja.-> T
  G[Gerente de configuração<br/>ativo e reserva] -->|cadeias com epoch| ZK[(ZooKeeper<br/>3 nós)]
  H & M & T -->|znode efêmero| ZK
  ZK -.watch.-> CL
  CL --> V[Verificador de<br/>linearizabilidade]
```

## Plano de implementação incremental

**Etapa 1 — Uma cadeia sem falhas** (00:59:01 – 01:01:34 e 01:04:54 – 01:06:17; artigo da cadeia, §3)
- Uma cadeia fixa de 3 nós, configurada por arquivo. A cabeça recebe a escrita, aplica e repassa. Cada nó faz o mesmo. A cauda aplica e responde. Variante: a cabeça responde depois do ack da cauda, como faz a implementação do CRAQ (§2.2).
- **Pipeline:** um nó repassa a escrita seguinte sem esperar o ack da anterior.
- **Leitura** só na cauda.
- **Linhas de base,** sem eleição, só para medir: o primário que manda às réplicas em paralelo e responde depois de todas (o primário/backup do artigo, §4), e o que responde depois da maioria (o líder do Raft).
- **Mostrar:**
  - o verificador não acusa nada. Ler no nó do meio, que a etapa proíbe, faz o verificador acusar: leituras concorrentes em nós diferentes veem escritas diferentes (CRAQ, §2.2);
  - a vazão de leitura é a de um nó, qualquer que seja o tamanho da cadeia;
  - **a carga do líder:** bytes por segundo enviados pela cabeça, pelo primário e pelo líder de maioria, com 3, 5 e 7 réplicas e objetos de 500 B e 5 KB;
  - **a latência de escrita** por tamanho de cadeia: cresce linear na cadeia e fica fixa no primário. A vazão de escrita quase não cai.

**Etapa 2 — Falhas com um gerente que nunca cai** (01:01:45 – 01:04:33 e 01:06:45 – 01:07:19; artigo da cadeia, §3)
- **O gerente:** um processo único que nunca falha, a premissa do artigo (§3). Cada nó manda heartbeat a ele, e quem para de mandar sai da cadeia. O gerente avisa os vizinhos e os clientes.
- **Os três casos:**
  - a cabeça cai: o sucessor assume;
  - a cauda cai: o antecessor assume, e as escritas pendentes nele confirmam;
  - um nó do meio cai: o antecessor precisa reenviar o que o morto talvez não tenha passado adiante.
- **A lista `Sent` e o ack:** cada nó guarda o que repassou, a cauda manda o ack de volta, e cada nó limpa a lista ao receber. Para tirar um nó do meio, as 4 mensagens do artigo (Figura 3): o gerente avisa o sucessor, que responde com o último número de sequência recebido; o gerente avisa o antecessor, que reenvia só o sufixo.
- **Deduplicação** na cabeça por (`client_id`, `seq`): o cliente que não recebeu a resposta repete a escrita (01:07:08).
- **Repor a cadeia:** o nó novo entra no fim. Ele copia o estado da cauda atual, que continua sendo a cauda durante a cópia, e só depois assume o papel.
- **Mostrar:**
  - matar cabeça, cauda e meio sob carga: zero escritas confirmadas perdidas e zero violações;
  - **sem a lista `Sent`:** o meio cai, e o antecessor não reenvia nada. A escrita fica na cabeça e nunca chega à cauda, e as réplicas divergem sem que nada conserte. Se a cauda cair depois, a escrita aparece do nada. Se a cabeça registrar a deduplicação ao receber o pedido, e não no ack, a repetição do cliente recebe "já feito" de uma escrita que a cauda não tem;
  - **sem deduplicação:** o cliente A escreve x = 1, não recebe a resposta e repete depois que B escreveu x = 2. Um leitor vê x = 1, depois x = 2, depois x = 1 de novo, e o verificador acusa;
  - **t − 1 quedas:** numa cadeia de 3, matar dois nós, um depois do outro, com tempo para reconfigurar. A cadeia continua servindo. Num grupo Raft de 3 (EC-20), a segunda queda para tudo;
  - o tempo sem escrita por queda, em função do timeout do heartbeat.

**Etapa 3 — O gerente no ZooKeeper e muitas cadeias** (01:07:39 – 01:14:20 e 00:53:42; CRAQ, §3.2, §3.4 e §5.1; ZooKeeper, §2.1 e §2.3)
- **Primeiro, o erro de propósito** (01:07:48 – 01:08:49): cada nó decide sozinho que o vizinho morreu. Com uma partição entre a cabeça e o meio, nascem duas cadeias, cada uma aceitando escritas. O verificador acusa, e os dados divergem.
- **O gerente:** a configuração fica no ZooKeeper, e o gerente não guarda estado próprio.
  - **membros:** cada nó cria `/nodes/<id>` efêmero, e o gerente põe um watch nos filhos de `/nodes`. O watch dispara uma vez (ZooKeeper, §2.1): ao ser avisado, o gerente relê e põe outro;
  - **cadeias:** `/chains/<id>` com os membros e um epoch que só cresce. Nós e clientes põem watch e releem;
  - **dois gerentes:** o ativo é quem cria `/manager` efêmero; o reserva espera com watch (o lock simples, 00:27:38). O gerente grava sempre condicionado à versão que leu (00:09:54). Um gerente antigo, pausado, acorda e tenta gravar a configuração velha, e o ZooKeeper recusa;
  - **mudar várias cadeias de uma vez:** o gerente apaga `/ready`, muda as cadeias e recria `/ready`. Quem lê espera `/ready` existir (ZooKeeper, §2.3; 00:53:42).
- **Epoch em toda mensagem entre nós:** o nó recusa propagação e ack com epoch velho ou de quem não é o antecessor na configuração atual. A cabeça antiga, isolada mas viva, não consegue mais empurrar escritas.
- **Muitas cadeias:** as chaves divididas entre cadeias, sobre N nós, e cada nó em várias cadeias. O gerente decide a divisão (01:13:57 – 01:14:20). Duas formas de posicionar: hash consistente, como no CRAQ (§3.2), e nós sorteados por cadeia, como no GFS e no artigo da cadeia. Com o sorteio, a recuperação de uma queda se espalha por mais nós.
- **Mostrar:**
  - o split brain com os nós decidindo, e nenhum com o gerente;
  - **detecção:** tempo sem escrita e falsos positivos com timeout de sessão de 2, 4 e 10 s, com pausas (`SIGSTOP`) de 1, 3 e 6 s;
  - o gerente antigo recusado pela versão, e a cabeça antiga recusada pelo epoch;
  - **sem `/ready`:** um cliente lê a configuração no meio da mudança e vê cadeias com membros de duas versões;
  - **100 cadeias em 20 nós:** quantas cadeias cada queda afeta, e o tempo até todas voltarem a 3 réplicas, por forma de posicionar.

**Etapa 4 — CRAQ: leitura em qualquer nó** (00:57:22 – 00:58:56; CRAQ, §2.3, §2.4 e §6)
- **Versões:** o nó acrescenta a versão nova como suja e repassa. A cauda a marca como limpa (o commit) e manda o ack para trás. Cada nó, ao receber o ack, marca a versão como limpa e apaga as anteriores.
- **Leitura em qualquer nó:** se a última versão é limpa, o nó responde com ela. Se é suja, pergunta à cauda o número da última versão confirmada e responde com essa versão. O nó com certeza a tem, porque toda escrita passou por ele antes de chegar à cauda.
- **Os modos fracos** (§2.4): eventual (a versão mais nova que o nó conhece, mesmo suja) e com inconsistência máxima (no máximo k versões ou t ms além da confirmada).
- **A escolha do nó:** o cliente sorteia o nó da cadeia ou escolhe o menos carregado.
- **Quebrar de propósito:** o nó marca a versão como limpa ao repassá-la, sem esperar o ack. Uma leitura na cabeça vê a versão nova, e uma leitura seguinte na cauda vê a antiga. O verificador acusa.
- **Mostrar:**
  - **as Figuras 4 a 8 do artigo:** vazão de leitura só com leituras, com 3, 5 e 7 nós, contra a cadeia simples; vazão de leitura com escritas crescentes; a divisão entre leituras limpas e sujas;
  - a latência da leitura limpa e da suja (p50, p99);
  - zero violações no modo forte. No eventual, leituras em nós diferentes voltam no tempo. No modo com limite, nada passa do limite;
  - **a cauda só com consultas de versão**, a otimização que o artigo sugere e não mede (§2.3), com escrita pesada.

**Etapa 5 — Contadores, test-and-set e locks** (00:13:59 – 00:26:50 e 00:27:38 – 00:53:57; CRAQ, §4.1; ZooKeeper, §2.4)
- **O contador do ZooKeeper** (00:15:42 – 00:18:11): o cliente lê o valor e a versão e grava condicionado à versão. Se falhar, tenta de novo, sem e com backoff exponencial aleatório (00:21:13).
- **O mesmo contador no CRAQ, de duas formas** (§4.1.1):
  - **test-and-set na cabeça:** compara a versão confirmada mais recente e recusa se houver versão suja pendente. O cliente faz o laço;
  - **incremento na cabeça:** a cabeça aplica sobre a última versão, mesmo suja, e repassa uma escrita completa. O cliente não faz laço, e a cabeça pode juntar vários incrementos num lote.
- **Mini-transação numa cadeia** (§4.1.2): comparar, ler e escrever em chaves da mesma cadeia, com a cabeça como única mediadora. Ela trava as chaves até ficarem limpas, e as escritas nelas deixam de seguir em pipeline (§4.1.3).
- **Locks no ZooKeeper:**
  - **simples** (00:27:38): create efêmero; quem perde põe watch com exists e tenta de novo;
  - **sem manada** (00:36:31; ZooKeeper, §2.4): create efêmero e sequencial, lista os filhos e põe watch só no antecessor. Ao ser avisado, lista de novo, porque o antecessor pode ter desistido em vez de liberar (00:42:43).
- **O que o lock não garante:**
  - **atomicidade** (00:49:28 – 00:51:13): uma transferência entre duas chaves protegida pelo lock, com o dono morto no meio. O próximo dono encontra o estado pela metade. Saídas: a mini-transação da cadeia, ou um marcador de fim, como o `/ready`;
  - **um dono só:** o dono pausado (`SIGSTOP`) além do timeout da sessão acorda achando que tem o lock, e há dois donos ao mesmo tempo. O fencing token é o número sequencial do znode do lock, que cresce a cada dono. A chave protegida recusa a escrita com token menor que o maior já aceito, como no EC-33.
- **Mostrar:**
  - **vazão de incrementos** com 1, 10 e 100 clientes, nas quatro formas: laço sem backoff (o N² da aula, 00:19:13), laço com backoff, test-and-set do CRAQ e incremento na cabeça;
  - **test-and-set contra escrita comum,** por tamanho de cadeia (CRAQ, Figura 5);
  - **locks com 10, 100 e 1.000 clientes esperando:** pedidos, notificações e bytes por liberação, e o tempo para todos passarem pelo lock;
  - **o estado pela metade e os dois donos,** sem e com fencing.

**Etapa 6 — O que a premissa de fail-stop esconde** (01:10:16 – 01:10:22, 01:15:07 – 01:16:28 e 01:17:02 – 01:18:19; artigo da cadeia, §3; tese do Ongaro, §6.4)
- **O nó tirado da cadeia que não sabe disso** (o erro da aula): isolar a cauda do gerente e do antecessor, mas não dos clientes. Os clientes com a configuração velha continuam lendo dela. Medir as leituras velhas na cadeia simples (só a cauda responde) e no CRAQ (qualquer nó responde).
- **O lease de leitura:** o gerente concede leases de L segundos, e o nó só responde leituras enquanto o lease vale pelo seu relógio monotônico. O gerente só tira o nó da cadeia depois de L × (1 + drift máximo) + folga desde a última renovação. Com drift injetado acima da margem, o verificador acusa: a segurança passou a depender do relógio (tese, §6.4.1; EC-20).
- **A partição parcial** (01:17:02 – 01:18:19): cabeça e meio falam com o gerente, mas não entre si. A cabeça tenta para sempre (01:11:54), e a cadeia trava. Saída: o nó avisa o gerente de que não alcança o vizinho, e o gerente refaz a cadeia sem um dos dois.
- **O nó lento** (01:15:07 – 01:15:56): um nó com 50 ms de atraso extra. Latência de escrita p99 na cadeia, no primário que espera todas as réplicas e no que espera a maioria. Na cadeia, o lento atrasa todas as escritas. O heartbeat não o vê como morto. Tirá-lo da cadeia, como o ISR do Kafka faz (EC-22), troca latência por uma réplica a menos.
- **Opcional, a entrada no meio** (CRAQ, §5.3): o nó novo entra entre dois. Ele recebe a propagação do antecessor e a propagação para trás do sucessor, e só responde leituras de uma chave depois de concordar com o sucessor. Testar uma queda no meio da entrada.
- **Mostrar:** leituras velhas sem e com lease; violações com drift dentro e acima da margem; tempo travado na partição parcial, sem e com o aviso do nó; p99 da escrita com um nó lento nas três formas.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa, com o verificador de linearizabilidade como juiz.
- [ ] Etapa 1: zero violações sem falhas. O `NOTES.md` traz os bytes enviados pela cabeça, pelo primário e pelo líder de maioria, e a latência de escrita por tamanho de cadeia.
- [ ] Etapa 2: com quedas da cabeça, da cauda e do meio sob carga, zero escritas confirmadas perdidas e zero violações. Sem a lista `Sent`, o teste acha a escrita confirmada que a cauda não tem.
- [ ] Etapa 3: o split brain aparece com os nós decidindo e some com o gerente; a mensagem com epoch velho é recusada; o gerente antigo não sobrescreve a configuração.
- [ ] Etapa 4: com 3 nós e só leituras, a vazão de leitura cumpre o RNF-03; zero violações no modo forte; o modo com limite respeita o limite.
- [ ] Etapa 5: o contador termina com o valor certo em todas as formas; no lock sem manada, os pedidos por liberação não crescem com o número de quem espera; com fencing, zero escritas do dono antigo.
- [ ] Etapa 6: o teste acha leituras velhas na cauda isolada sem lease, e nenhuma com lease e drift dentro da margem. O `NOTES.md` traz o p99 da escrita com um nó lento nas três formas.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Carga do líder:** bytes por segundo da cabeça, do primário e do líder de maioria, com 3, 5 e 7 réplicas e objetos de 500 B e 5 KB.
2. **Escrita:** latência e vazão por tamanho de cadeia (3 a 7), sem carga e com carga.
3. **Quedas:** tempo sem escrita e escritas confirmadas perdidas por tipo de queda (cabeça, cauda, meio), sem e com a lista `Sent` e a deduplicação.
4. **Detecção:** tempo sem escrita e falsos positivos por timeout de sessão (2, 4 e 10 s), com pausas de 1, 3 e 6 s.
5. **Muitas cadeias:** cadeias afetadas e tempo até voltar a 3 réplicas por queda, com hash consistente e com sorteio.
6. **CRAQ:** vazão de leitura por tamanho de cadeia só com leituras; vazão com escritas crescentes e a divisão entre limpas e sujas; latência limpa e suja.
7. **Modos de leitura:** violações e idade das leituras nos modos forte, eventual e com limite.
8. **Contador:** vazão e tentativas perdidas com 1, 10 e 100 clientes, nas quatro formas.
9. **Locks:** pedidos, notificações e bytes por liberação com 10, 100 e 1.000 clientes esperando, no lock simples e no sem manada.
10. **Fail-stop:** leituras velhas sem e com lease; violações com drift acima da margem; tempo travado na partição parcial; p99 da escrita com um nó lento.

## Perguntas para reflexão
- Por que uma cadeia de 3 aguenta 2 quedas e um grupo Raft de 3 só aguenta 1? Para onde foi a maioria?
- A cadeia escreve mais devagar que o primário/backup e pesa menos na cabeça. Em que carga cada um ganha?
- Por que o nó do meio do CRAQ pode responder sem perguntar nada quando a versão é limpa, e um seguidor do Raft não pode?
- O ZooKeeper lê em qualquer réplica e perde a linearizabilidade das leituras. O CRAQ lê em qualquer réplica e não perde. O que o CRAQ tem que o ZooKeeper não tem?
- O gerente tirou a cauda da cadeia, mas ela está viva. Quem ainda fala com ela, e o que ela responde?
- O lease faz a segurança depender do relógio. Dá para evitar? Quanto custa?
- Um lock do ZooKeeper não dá atomicidade. Para que ele serve, então (00:51:13)?
- Por que o lock sem manada precisa listar os filhos de novo depois de ser avisado?
- Um nó lento: tirá-lo da cadeia, como o ISR do Kafka, ou esperar? Quem decide, e com que critério?
- Por que o mesmo gerente serve para dividir as chaves entre cadeias e para decidir quem está vivo?

## Fora de escopo
- Cadeias entre datacenters e o ZooKeeper entre regiões (CRAQ, §3.3 e §3.4): só discutir, junto com o EC-35, de multirregião.
- Multicast para escritas grandes (CRAQ, §4.2).
- Mini-transações em várias cadeias (CRAQ, §4.1.3; só discutir).
- Disco: os nós guardam tudo em memória, como no artigo. A queda de todos os nós de uma cadeia perde os dados dela.
- Implementar o ZooKeeper ou o consenso do gerente (EC-20 e EC-26).
- Reconciliação de conjuntos para pôr em dia um nó que volta (CRAQ, §5.3; o filtro de Bloom do EC-28).
- Falhas bizantinas (EC-27).
