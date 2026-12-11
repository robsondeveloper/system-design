# EC-25 — Membership por gossip num cluster grande (tipo memberlist, SWIM)

- **Fonte:** [vídeo 12](https://www.youtube.com/watch?v=0bAJ4iNnf5M&t=82s) 00:01:22 – 00:38:07, palestra do Vladislav Shpilevoy (Tarantool) no FOSDEM 2020. Trechos: detecção de falhas em 00:01:22, custo quadrático em 00:02:20, gossip em 00:02:36, infecção em 00:03:07, ping indireto em 00:04:18, vivo, suspeito e morto em 00:05:20, estado contínuo em 00:05:27, push e pull em 00:05:59, as estimativas em 00:06:42, quem usa em 00:07:47, o nome em 00:08:40, fracamente consistente em 00:09:11, tabela de membros em 00:09:58, dois componentes independentes em 00:10:16, detector em 00:10:41, suspeita em 00:11:05, disseminação em 00:12:01, "não é 100%" em 00:12:58, o caso de três nós em 00:13:37, encarnação em 00:14:18, a regra em 00:15:30, identidade por UUID em 00:22:22, coleta dos mortos em 00:23:07, entrada por sonda em 00:23:56, eventos em 00:24:57, saída voluntária em 00:25:06, anti-entropia em 00:26:28, metadados em 00:27:59, criptografia em 00:29:46, detector de restart em 00:30:44, montar o cluster em 00:32:43, SWIM no lugar do monitoramento do Raft em 00:34:48, medição em 00:35:01, falsos positivos em 00:37:58, perguntas em 00:40:16.
  - A legenda automática do original sai em russo e é ilegível. A transcrição foi lida numa [recópia](https://www.youtube.com/watch?v=7bOLqWtG-7w) com legenda em inglês e os mesmos tempos (os aplausos caem em 00:38:13 nos dois).
  - Onde a palestra simplifica ou só cita, entram o [artigo do SWIM](https://www.cs.cornell.edu/projects/Quicksilver/public_pdfs/SWIM.pdf) (Das, Gupta e Motivala, 2002) e o do [Lifeguard](https://arxiv.org/abs/1707.00788) (HashiCorp, 2017).
- **Dificuldade:** intermediário/avançado
- **Relação com outros ECs:**
  - O EC-19 (Etapa 1) tem um detector por timeout com 3 a 5 nós e mede os falsos positivos de uma pausa. Aqui o detector precisa servir a centenas de nós sem que a carga cresça com eles. A anti-entropia do EC-19 compara dados; a daqui compara a tabela de membros.
  - O EC-21 usa gossip para espalhar edições (aula 4.3). Aqui o gossip espalha notícias sobre os membros, de carona nas mensagens do próprio detector.
  - O EC-05 faz health check a partir do balanceador, um ponto central. Aqui não há centro, e o anel do EC-05 passa a ser montado a partir da visão de cada nó (Etapa 4).
  - O EC-12 descobre serviços por um registro central. Os metadados da Etapa 4 fazem o mesmo sem registro.
  - O EC-26 usa este detector para propor a troca de um membro do Raft. A Etapa 4 mostra por que a visão do gossip não pode decidir isso sozinha.
- **Conceitos de system design:** detector de falhas, completude e precisão, heartbeat de todos para todos, custo quadrático, período de protocolo, ping, ping indireto (`ping-req`), escolha de alvo em round-robin sobre permutação aleatória, tempo até a primeira detecção (e/(e − 1) períodos), pior caso limitado, disseminação por infecção, carona (piggyback), λ · log N retransmissões, push vs pull, fila de eventos com o mais novo por membro, suspeita com timeout, número de encarnação, regras de precedência (alive, suspect, confirm), consistência fraca da visão, entrada por semente, anti-entropia (push-pull da tabela), detecção de restart (geração), identidade estável vs endereço, saída voluntária, coleta dos mortos, metadados e descoberta de serviço, gossip cifrado, falso positivo por nó lento, saúde local (Lifeguard), timeout de suspeita dinâmico, visão divergente e dono de chave

## Objetivo de aprendizado
Construir o serviço que diz a cada nó de um cluster de centenas de nós quem está dentro, quem caiu e quem entrou, sem coordenador e com carga constante por nó. Três lições:
- Detectar e espalhar são problemas separados (00:10:16). Basta que algum nó perceba a falha rápido. O gossip espalha a notícia, de carona nas mensagens que o detector já manda.
- "Morto" é uma opinião, e as opiniões chegam fora de ordem. A suspeita dá ao acusado a chance de se defender, e a encarnação diz qual notícia é mais nova (00:15:30).
- A visão é fracamente consistente (00:09:11): por alguns segundos, dois nós discordam sobre quem está vivo. Isso basta para monitorar, rotear e descobrir. Não basta para decidir sozinho o que precisa ser único, como o dono de uma chave ou quem vota num quórum (EC-26).

## Contexto
Um cluster de 20 a 1.000 nós (cache, workers, ou um banco sem líder como o do EC-19). Cada nó precisa saber quem são os outros e em que endereço estão, para rotear pedidos e tirar do caminho quem caiu. Os nós entram e saem o tempo todo: deploy, autoscaling, máquina que morre. É o papel da memberlist, a biblioteca de gossip do Consul, do Serf e do Nomad, e do SWIM do Tarantool, o da palestra. O Consul junta os dois mundos desta trilha: o gossip diz quem está vivo, e o Raft (EC-26) diz quem vota.

Na sessão de perguntas, a palestra põe o Cassandra e o ScyllaDB entre os que usam SWIM (00:40:16), mas antes tinha dito que o Cassandra tem um gossip próprio (00:07:47). Para o Cassandra, a segunda versão é a certa: ele usa um gossip próprio com o detector phi accrual, que dá a cada nó uma nota contínua de suspeita (o "estado contínuo" de 00:05:27). Os exemplos seguros de SWIM são a memberlist e o próprio Tarantool.

Premissas:
- o nó SWIM é uma função pura, como o nó Raft do EC-20: recebe um evento (mensagem, início de período, timeout) e devolve as mensagens a enviar. A mesma lógica roda em dois ambientes:
  - **simulador** em processo, com tempo virtual, perda e atraso configuráveis, de 10 a 1.000 nós. A palestra mediu assim (00:35:01);
  - **containers** reais com UDP, de 5 a 20 nós, para ver o protocolo com rede, `kill -9`, pausa e partição de verdade;
- período de protocolo de 1 s e timeout de ping de 200 ms (premissas de laboratório, configuráveis como na palestra, 00:21:42);
- falhas injetáveis: crash, pausa (`SIGSTOP`), perda por nó e por link, partição e nó lento (Etapa 5).

## Requisitos funcionais
- [ ] RF-01 — Cada nó mantém uma tabela de membros: id, endereço, estado (vivo, suspeito, morto ou saiu), encarnação e metadados (00:09:58).
- [ ] RF-02 — Um nó novo entra conhecendo um único endereço do cluster (semente) e logo aparece na tabela de todos (00:23:56).
- [ ] RF-03 — Um nó que cai é marcado como morto na tabela de todos os nós vivos, sem coordenador.
- [ ] RF-04 — Um nó vivo acusado por engano se defende e volta a vivo sem sair do grupo.
- [ ] RF-05 — Saída voluntária: o nó avisa que está saindo, e os outros o marcam como "saiu", não como morto (00:25:06).
- [ ] RF-06 — Metadados por nó (papel, porta do serviço, zona), espalhados com o resto (00:27:59). Uma rota de descoberta lista os nós vivos com um papel.
- [ ] RF-07 — A aplicação assina eventos: entrou, suspeito, morreu, saiu, reiniciou e mudou metadados (00:24:57).
- [ ] RF-08 — (Etapa 4) Um nó que reinicia com outro endereço ou outros metadados continua sendo o mesmo nó, com os dados novos.

## Requisitos não funcionais
- RNF-01 — Carga por nó constante: as mensagens enviadas por nó por período não crescem com N. No artigo, com 28 membros, ficam abaixo de 5 por período com probabilidade 0,99 (seção 5.1).
- RNF-02 — Detecção: a primeira detecção de uma falha leva em média ~e/(e − 1) ≈ 1,6 período, qualquer que seja N (Etapa 2).
- RNF-03 — Disseminação: todos os nós sabem de uma mudança em O(log N) períodos. Meta de laboratório: até 12 períodos com 1.000 nós e sem perda (Etapa 3).
- RNF-04 — Precisão: com 10% de perda de pacotes, os nós saudáveis declarados mortos por hora caem pelo menos 100 vezes da Etapa 2 para a Etapa 3. Com nós lentos, os falsos positivos são medidos e reduzidos na Etapa 5.
- RNF-05 — Convergência: sem mudanças novas e sem partição, todas as tabelas ficam iguais (estado e encarnação de cada membro) em até 30 s.
- RNF-06 — Tudo mensurável: mensagens e bytes por nó por período, falsos positivos, tempo até a primeira detecção, tempo até o último nó saber, tamanho da fila de eventos e número de nós em desacordo a cada instante.

## Estimativas de capacidade
- **Todos vigiando todos** (00:02:20): N nós mandando heartbeat a todos a cada período são N(N − 1) mensagens por período. Com 1.000 nós e período de 1 s, ~10⁶ mensagens/s no cluster e ~1.000 enviadas e recebidas por nó a cada segundo. Com 100 bytes cada, ~100 MB/s só para dizer "estou vivo".
- **SWIM:** a cada período, cada nó manda um ping e, em média, responde a um ping de outro nó. São ~2 mensagens enviadas e ~2 recebidas por nó, ~2N no cluster. Com 1.000 nós, ~2.000 mensagens/s, 500 vezes menos. Os pings indiretos só aparecem quando um ping falha.
- **Primeira detecção** (artigo, seção 3.1): num período, um nó morto é o alvo de pelo menos um dos N − 1 outros com probabilidade 1 − (1 − 1/(N − 1))^(N − 1). O valor tende a 1 − 1/e ≈ 0,63, e o número esperado de períodos até a primeira detecção é 1/(1 − 1/e) = e/(e − 1) ≈ 1,58, seja qual for N. A palestra chama isso de "tempo constante" (00:06:52). Com período de 1 s, a falha é notada em ~1,6 s em média.
- **Pior caso:** com alvo aleatório, um detector específico pode passar muito tempo sem escolher o nó morto. Com round-robin sobre uma permutação aleatória (artigo, seção 4.3), cada membro é sondado uma vez por volta, e o detector nota a falha em no máximo ~2N períodos. Com 1.000 nós, são ~33 minutos para o pior detector, enquanto a primeira detecção, em algum nó, continua em ~1,6 s. A notícia precisa ser espalhada, e não descoberta por cada um.
- **Disseminação** (00:35:22): numa simulação com uma mensagem por segundo, a palestra mede 4 s com 25 nós, 6 s com 100, 7 s com 300 e 8 s com 800, e diz que o resultado fica "muito perto" de log₂ N (00:36:00). A forma confere: multiplicar o cluster por 32 dobrou o tempo. Mas log₂ N dá 4,6, 6,6, 8,2 e 9,6, e os números medidos ficam abaixo, cada vez mais. É que a notícia anda nos pings e também nos acks.
- **Quantas vezes repetir cada notícia** (00:12:44): cada evento vai de carona λ · log N vezes e depois sai da fila (artigo, seção 4.1). O experimento do artigo usa 3⌈log(N + 1)⌉ e cabe até 6 eventos numa mensagem de 135 bytes. Quando muda mais coisa do que cabe, a fila manda primeiro os eventos menos enviados. A garantia é probabilística, como a palestra avisa (00:12:58): é o motivo da anti-entropia da Etapa 4.
- **Falsos positivos com perda:** com 10% de perda, o ping direto falha (ping ou ack perdido) com probabilidade 1 − 0,9² ≈ 0,19, e cada caminho indireto (4 mensagens) com 1 − 0,9⁴ ≈ 0,34. Com k = 3 caminhos indiretos, um nó saudável fica sem nenhum ack com probabilidade 0,19 × 0,34³ ≈ 0,0077 por sondagem. Com 100 nós sondados uma vez por período, são ~2.800 acusações falsas por hora. Sem suspeita (Etapa 2), cada uma expulsa um nó saudável.
- **Precisão com e sem suspeita** (artigo, seção 5.3): com 10% de perda artificial, 17 processos entram em sequência. Com suspeita, o grupo estabiliza em 12 membros. Sem suspeita, estabiliza em 4 com infecção e em 2 no protocolo básico. Os outros foram expulsos por engano. É o experimento da Etapa 3.
- **Nó lento** (Lifeguard, seção V): com as três extensões, os falsos positivos caem mais de 50 vezes (98%). A mediana do tempo de detecção de falhas reais quase não muda (de 12,44 s para 12,45 s), e o p99 sobe de 16,96 s para 17,90 s, com ~11% mais mensagens. O teste usou 128 agentes do Consul numa VM, e a lentidão foi simulada com pausas no envio e na recepção.
- **Laboratório:** o simulador precisa rodar 1.000 nós por 10 minutos de tempo virtual em menos de um minuto real (premissa). Os containers ficam em até 20 nós num notebook.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| GET | `/members` | Tabela local: id, endereço, estado, encarnação, geração e metadados |
| GET | `/members?role=cache&state=alive` | Descoberta (RF-06) |
| POST | `/join` | Body `{ seed: "host:porta" }` (RF-02) |
| POST | `/leave` | Saída voluntária (RF-05) |
| PUT | `/meta` | Metadados do nó, até ~1,2 KB para caber num pacote UDP (o limite citado em 00:28:29) |
| GET | `/events` | SSE com os eventos da tabela (RF-07) |
| POST | `/admin/faults` | `{ loss, delay_ms, partition: [...], slow_ms }` |
| GET | `/metrics` | Os contadores do RNF-06 |

Entre os nós, por UDP: `ping`, `ack`, `ping-req` e `nack` (Etapa 5). Cada mensagem leva o número de sequência do período e até 6 eventos de carona. Na Etapa 4, a troca da tabela inteira (`push-pull`) vai por TCP.

## Modelo de dados
- **Tabela de membros:** `id (UUID) → { addr, state, incarnation, generation, meta, state_changed_at }`. O id é um UUID, e não o `ip:porta` (00:22:22): um nó que muda de endereço continua o mesmo.
- **Fila de disseminação:** `id do membro → { evento mais novo sobre ele, vezes enviado }`. Só o evento mais novo de cada membro fica (00:12:09), então a fila tem no máximo N itens. Vai primeiro o que foi menos enviado.
- **Lista de alvos:** uma permutação aleatória da tabela, percorrida em round-robin e embaralhada de novo a cada volta. Um membro novo entra numa posição aleatória (artigo, seção 4.3).
- **Suspeitas:** `id → { incarnation, expira_em, suspeitas independentes recebidas }`. O último campo só é usado na Etapa 5.
- **Simulador:** o histórico de eventos com o tempo virtual, para medir detecção, disseminação e desacordo sem instrumentar cada nó.

## Arquitetura alvo
```mermaid
flowchart LR
  A[Nó A] -->|ping + eventos de carona| B[Nó B]
  B -->|ack + eventos| A
  A -->|ping-req C| D[Nó D]
  D -->|ping| C[Nó C<br/>suspeito]
  C -.->|ack| D
  D -.->|ack| A
  N[Nó novo] -->|entrada pela semente| B
  B <-->|push-pull<br/>anti-entropia| D
  APP[Aplicação<br/>anel, roteamento, EC-26] -->|assina eventos| A
  FI[Injetor de falhas<br/>perda, pausa, nó lento] -.-> C
```

## Plano de implementação incremental

**Etapa 1 — Heartbeat de todos para todos** (00:01:22 – 00:02:36)
- Cada nó manda "estou vivo" a todos os outros a cada período e marca como morto quem passa 3 períodos sem mandar. A lista de nós vem de um arquivo de configuração.
- **Mostrar:**
  - mensagens por nó e no cluster por período com N = 10, 50, 200 e 1.000 no simulador. A curva deve seguir N(N − 1);
  - falsos positivos com 1%, 5% e 10% de perda. Cada par perde 3 heartbeats seguidos com probabilidade p³, e há N(N − 1) pares: com 10% de perda e 1.000 nós, ~1.000 acusações falsas por período no cluster. Conferir a conta;
  - a lista fixa: um nó novo só entra editando o arquivo em todos os outros.
- Esta etapa é a linha de base das medições.

**Etapa 2 — O detector do SWIM: ping, ping indireto e round-robin** (00:04:11 – 00:04:42; 00:10:41 – 00:11:47; artigo, seções 3 e 4.3)
- A cada período, o nó escolhe um alvo e manda `ping`. Sem `ack` no timeout, pede a k = 3 outros nós que pinguem o alvo por ele (`ping-req`). Se nenhum ack chega até o fim do período, direto ou indireto, o alvo é declarado morto, e a notícia vai a todos por um envio para cada um. É o SWIM básico do artigo (seção 3), sem gossip ainda.
- **Por que o ping indireto** (00:04:26): o ack que não chegou pode ter se perdido no link entre os dois, e não no nó. Pedir por outro caminho separa "o link falhou" de "o nó caiu", e a carga extra só aparece quando há falha.
- **Escolha do alvo**, as duas formas, para comparar:
  - aleatória;
  - round-robin sobre uma permutação aleatória, embaralhada a cada volta, com o membro novo numa posição aleatória (artigo, seção 4.3). A palestra descreve o mesmo efeito: o alvo é quem não é escolhido há mais tempo (00:10:48).
- **Mostrar:**
  - mensagens por nó por período com N de 10 a 1.000: devem ficar constantes (RNF-01);
  - tempo até a primeira detecção de um `kill -9`, contado em períodos a partir do primeiro período depois do crash: média perto de 1,58, sem tendência com N;
  - para cada forma de escolha, o maior tempo até um nó específico notar a falha;
  - com 10% de perda e um link quebrado só entre A e C: falsos positivos com k = 0 (só ping direto) e com k = 1, 3 e 5;
  - **o problema que fica:** com 10% de perda, um nó saudável que perde o ping e os pings indiretos é expulso na hora e precisa entrar de novo. Contar as expulsões por hora com 100 nós e comparar com a conta das estimativas.

**Etapa 3 — Infecção, suspeita e encarnação** (00:02:36 – 00:03:32; 00:05:04 – 00:05:27; 00:12:01 – 00:16:15; artigo, seções 4.1 e 4.2)
- **Disseminação por infecção:** o envio a todos da Etapa 2 sai. Cada evento entra na fila, que guarda só o mais novo de cada membro (00:12:09). Ele vai de carona em pings, acks e ping-reqs (00:12:27) até λ · log N vezes, e então sai da fila (00:12:44).
- **Suspeita:** quem fica sem nenhum ack, direto ou indireto, vira suspeito, e não morto. A suspeita se espalha como qualquer evento. Se o timeout de suspeita vence sem notícia de que o nó está vivo, quem suspeitou o declara morto (`confirm`).
- **Encarnação** (00:14:18): um contador que só o próprio nó incrementa. O nó que recebe uma suspeita sobre si mesmo incrementa o seu e espalha um `alive` (00:15:14). As regras de precedência do artigo (seção 4.2), para um membro M:
  - `alive(M, i)` vence `suspect(M, j)` e `alive(M, j)` quando i > j;
  - `suspect(M, i)` vence `suspect(M, j)` quando i > j, e vence `alive(M, j)` quando i ≥ j;
  - `confirm(M, i)` vence `alive` e `suspect` de qualquer encarnação.

  Na mesma encarnação, a pior notícia vence. A palestra resume: suponha o pior, mas encarnação maior é informação mais nova (00:15:30). A encarnação também descarta o pacote UDP atrasado que traz notícia velha (00:15:51).
- **Onde a palestra simplifica:** na fala, o nó vira suspeito quando o ping direto falha e é declarado morto assim que os indiretos falham também (00:11:05 – 00:11:47). Depois, ele ainda pode se defender (00:14:02). No artigo (seção 4.2):
  - a suspeita só vem depois que o ping direto e os indiretos falharam;
  - o suspeito tem o timeout de suspeita inteiro para se defender, e é isso que reduz os falsos positivos;
  - um `confirm` é definitivo: o membro sai da tabela e precisa entrar de novo.

  Implementar como no artigo. A coleta configurável dos mortos, da palestra (00:23:07), entra na Etapa 4.
- **Mostrar:**
  - tempo até o último nó saber de uma falha com N = 25, 100, 300, 500 e 800 no simulador, repetindo a medição da palestra (00:35:22), contra log₂ N;
  - o experimento do artigo (seção 5.3): com 10% de perda, 17 nós entram em sequência. Medir o tamanho estável do grupo com o detector da Etapa 2, com infecção sem suspeita e com suspeita. O artigo mediu 2, 4 e 12;
  - pausa: `SIGSTOP` num nó por 2 s, com timeout de suspeita de 5 s. Ele volta, vê a suspeita sobre si e se defende sem sair do grupo. Com 10 s de pausa, é declarado morto;
  - o caso da palestra (00:13:37), num teste dirigido: A suspeita de B, e C acha B vivo, na mesma encarnação. Quando A e C trocam notícias, os dois ficam com a suspeita. B a recebe, incrementa a encarnação, e os dois voltam a vê-lo vivo.

**Etapa 4 — O que a produção pede: entrada, anti-entropia, restart, saída e quem usa a visão** (00:21:42 – 00:34:15)
- **Entrada pela semente** (00:23:56 – 00:24:28): o nó novo conhece um endereço e manda um `ping` com o próprio UUID. O ack traz o UUID do outro, e a notícia "C entrou" se espalha por infecção. Opcional: descoberta por broadcast na rede local (00:29:25).
- **Mostrar a notícia perdida** (00:26:35): A e B se conhecem, e C entra conhecendo só B. B espalha "C entrou", mas a notícia vai por UDP e tem vida limitada. Num cluster pequeno com perda alta, ela pode acabar antes de chegar a A, e A e C nunca se conhecem. Reproduzir num teste dirigido, perdendo exatamente as mensagens com o evento, e medir com que frequência acontece com 10% e 30% de perda.
- **Anti-entropia** (00:27:27), duas versões para comparar:
  - a da palestra: cada mensagem leva também alguns membros aleatórios da tabela;
  - a da memberlist: a cada 30 s, cada nó troca a tabela inteira com um nó aleatório por TCP (`push-pull`).

  Medir os bytes por período de cada uma e o tempo até as tabelas convergirem depois de uma partição de 1 minuto.
- **Restart** (00:30:44): a encarnação não é persistida. Um nó que reinicia volta com encarnação 0 e talvez com metadados novos, e os outros ignoram as notícias dele porque já viram encarnação maior (00:31:15). A correção da palestra (00:31:39) é uma geração persistida (ou o horário de início) comparada antes da encarnação. O evento "reiniciou" vai para a aplicação (00:32:27).
- **Identidade** (00:22:22): recriar um container com outro IP e conferir que os outros o veem como o mesmo membro, com o endereço novo.
- **Saída voluntária** (00:25:06): o nó espalha `left` sobre si com encarnação maior e só depois para. Os outros não confundem a saída com falha, e nada dispara alarme ou substituição.
- **Mortos e saídos na tabela** (00:23:07): o artigo apaga o membro confirmado morto, e a palestra deixa isso configurável, para ver o nó voltar. Manter mortos e saídos por `DEAD_GC` (1 minuto em laboratório) também impede que uma notícia atrasada traga o morto de volta. É o problema dos tombstones do EC-19.
- **Metadados e descoberta** (00:27:59 – 00:29:40): cada nó publica papel, porta do serviço e zona. O exemplo da palestra, adaptado (00:32:43): cada nó só sobe o serviço depois de achar outro nó da mesma zona (00:33:51).
- **Gossip cifrado (opcional)** (00:29:46): com credenciais nos metadados, o gossip precisa ser cifrado. Usar AES-GCM com uma chave compartilhada e medir o custo por mensagem.
- **Quem usa a visão:** montar o anel do EC-05 com os membros vivos da tabela local de cada nó. Durante uma rajada em que 10% dos nós entram e 10% caem, medir a fração de chaves cujo dono difere entre dois nós e por quanto tempo isso dura. É o preço da consistência fraca (00:09:18): dois nós mandam a mesma chave para donos diferentes. Num cache, isso custa alguns misses. Para escolher quem vota num quórum, é inaceitável (EC-26).

**Etapa 5 — O nó lento que acusa os outros (Lifeguard)** (00:37:58; artigo do Lifeguard)
- **Mostrar:** com 100 nós, deixar 1, 4 e 16 deles lentos. No simulador, atrasar de 1 a 5 s o processamento das mensagens recebidas; nos containers, limitar a CPU ou pausar o processo em ciclos. O nó lento não responde a tempo aos pings que recebe. Pior: também não processa a tempo os acks que pediu, e passa a suspeitar de nós saudáveis. O artigo aponta essa lentidão no próprio detector como a causa principal dos falsos positivos (seção IV). Contar os falsos positivos, todos e só os de nós saudáveis acusados.
- As três correções do artigo, uma de cada vez, medindo cada uma:
  - **sonda ciente da saúde local** (seção IV-A): um contador de saúde local, de 0 a um máximo (8 na memberlist). Ele sobe quando uma sonda do próprio nó falha, quando o nó precisa se defender de uma suspeita e quando um `nack` esperado não chega, e desce a cada sonda bem-sucedida. O intervalo e o timeout de sonda são multiplicados por (contador + 1). Quem recebe um `ping-req` e ainda não tem o ack responde com `nack` a 80% do timeout: o pedinte que não recebe nem o nack sabe que o problema está nele;
  - **suspeita dinâmica** (seção IV-B): o timeout de suspeita começa alto e cai a cada suspeita independente que chega sobre o mesmo nó, até o mínimo depois de K = 3. A fórmula é max(Min, Max − (Max − Min) · log(C + 1) / log(K + 1)), com Min = α · log₁₀(N) · intervalo e Max = β · Min, em que C é o número de suspeitas independentes;
  - **sistema de amigos** (seção IV-C): quem pinga um suspeito põe a suspeita na carona do ping, para que ele saiba logo e se defenda.
- Comparar com os números do artigo: mais de 50 vezes menos falsos positivos com as três correções juntas, e quase o mesmo tempo de detecção de falhas reais.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa. Os cenários dirigidos, com a ordem exata das mensagens perdidas, rodam sobre o nó como função pura.
- [ ] Etapa 1: o `NOTES.md` mostra as mensagens por período para N = 10 a 1.000, o ajuste a N(N − 1) e os falsos positivos por taxa de perda.
- [ ] Etapa 2: em média, até 5 mensagens enviadas por nó por período para todo N. O tempo médio até a primeira detecção fica entre 1,3 e 1,9 período para N = 10 a 1.000. Com round-robin, nenhum nó leva mais de 2N períodos para notar uma falha.
- [ ] Etapa 3: sem perda, o tempo até o último nó saber fica em até 12 períodos com 1.000 nós, e o `NOTES.md` compara com a medição da palestra. Com 10% de perda, o experimento dos 17 nós termina com mais membros com suspeita do que sem, comparado com o 2, 4 e 12 do artigo. As expulsões de nós saudáveis por hora caem pelo menos 100 vezes em relação à Etapa 2.
- [ ] Etapa 4: o teste dirigido da entrada perdida falha sem anti-entropia e passa com ela. Um nó que reinicia com metadados novos tem a mudança vista por todos. A saída voluntária não gera nenhum evento de falha.
- [ ] Etapa 4: o `NOTES.md` mostra a fração de chaves com donos diferentes entre nós durante a rajada e quanto tempo ela dura.
- [ ] Etapa 5: com 4 nós lentos em 100, as acusações contra nós saudáveis caem a cada correção, e o p99 do tempo de detecção de um `kill -9` real sobe menos de 20%.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Heartbeat vs SWIM:** mensagens e bytes por nó por período, com N de 10 a 1.000.
2. **Detecção e disseminação:** tempo até a primeira detecção e até o último nó saber, por N, contra e/(e − 1) e log₂ N, nos tamanhos da palestra (25, 100, 300, 500 e 800).
3. **k do ping indireto:** falsos positivos com 1%, 5%, 10% e 30% de perda, para k = 0, 1, 3 e 5.
4. **Timeout de suspeita:** falsos positivos e tempo até declarar morto, com 1, 3 e 10 vezes log N períodos. É o botão entre detectar rápido e acusar errado (artigo, seção 5.3).
5. **λ:** com λ = 1, 2 e 3, a fração de nós que nunca recebem uma notícia sem anti-entropia, com 10% e 30% de perda.
6. **Anti-entropia:** bytes por período e tempo até convergir depois de uma partição de 1 minuto, com a carona aleatória e com push-pull a cada 10, 30 e 60 s.
7. **Visão divergente:** fração de chaves com donos diferentes no anel durante a rajada de entradas e falhas, e por quanto tempo.
8. **Nó lento:** falsos positivos, todos e contra nós saudáveis, com 1, 4 e 16 nós lentos, no SWIM e com cada correção do Lifeguard.
9. **Partição ao meio:** o que cada lado acha do outro depois de 1 minuto, e quanto tempo as tabelas levam para se juntar quando a rede volta, com e sem push-pull, e com os mortos já coletados.

## Perguntas para reflexão
- Por que separar detectar de espalhar (00:10:16) deixa a carga por nó constante?
- O ack de um ping indireto prova que o alvo está vivo? A falta dele prova que está morto?
- Por que só o próprio nó pode incrementar a sua encarnação? O que daria errado se outro pudesse?
- Na mesma encarnação, a suspeita vence o `alive`. Por que supor o pior (00:13:54), e não o melhor?
- A palestra deixa um morto voltar; o artigo obriga a entrar de novo. O que cada escolha arrisca?
- Um nó lento acusa os saudáveis. Por que a correção do Lifeguard começa com o nó desconfiando de si mesmo?
- A palestra propõe trocar o monitoramento do líder do Raft pelo SWIM (00:34:48). O que o heartbeat do Raft faz além de dizer que o líder está vivo? (EC-26)
- Dois nós com visões diferentes mandam a mesma chave para donos diferentes. Quando isso é aceitável (um cache, o quórum do EC-19) e quando não é (o dono de um lock)?

## Fora de escopo
O detector phi accrual (só discutir: é o estado contínuo de 00:05:27 e o do Cassandra), gossip entre data centers (a memberlist usa outro conjunto de parâmetros para WAN), coordenadas de rede (Vivaldi, do Serf), troca e rotação de chaves de criptografia, consenso sobre quem é membro (EC-26), transferência de dados quando o dono de uma chave muda (o EC-19 também deixa de fora; aqui só se mede a divergência), multicast IP, e nós bizantinos que mentem sobre os outros.
