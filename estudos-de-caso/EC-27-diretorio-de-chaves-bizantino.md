# EC-27 — Diretório de chaves que tolera réplicas que mentem (tipo PBFT)

- **Fonte:**
  - [vídeo 15](https://www.youtube.com/watch?v=_e4wNoTV3Gw&t=18s) 00:00:18 – 00:26:31, "L6: Byzantine Fault Tolerance", aula introdutória de um curso de sistemas distribuídos (2016). Trechos usados:
    - falha por parada vs bizantina em 00:00:18, o traidor que diz coisas diferentes a cada um em 00:01:03, por que estudar em 00:02:04, as suposições sobre o adversário em 00:03:44, tempo de comunicação limitado ou não em 00:04:49;
    - os dois generais em 00:05:51, impossível em 00:09:35, a rede como oponente em 00:09:50, cem mensageiros em 00:10:22;
    - os generais bizantinos em 00:11:01, uma decisão de cada vez em 00:14:21, três generais em 00:16:01, os dois casos que não dá para distinguir em 00:17:40, o lema dos 3m + 1 em 00:18:21, a prova por simulação em 00:19:35;
    - só mensagens orais, sem criptografia, em 00:21:14, o algoritmo OM(m) em 00:21:30, o comandante traidor em 00:22:59, o tenente traidor em 00:23:38, sete generais para dois traidores em 00:24:35, o custo em mensagens em 00:24:50, "pense de novo" em 00:25:28, o que fica para outros artigos em 00:26:10.
  - [vídeo 16](https://www.youtube.com/watch?v=Uj638eFIWg8&t=63s) 00:01:03 – 00:55:31, Barbara Liskov no colóquio de EECS do MIT de 2001, "Practical Byzantine Fault Tolerance". Trechos usados:
    - as três causas de falha em 00:01:49, o serviço de distribuição de chaves e o DNS como exemplos em 00:02:26, integridade e não privacidade em 00:03:37;
    - 2f + 1 réplicas contra paradas em 00:06:24, não dá para distinguir falha de silêncio em 00:10:28, falhas bizantinas em 00:11:35, 3f + 1 réplicas e três fases em 00:12:46, sem prova de que três fases são o mínimo em 00:13:21;
    - replicação de máquina de estados em 00:13:29, clientes com falha em 00:14:22, determinismo em 00:15:25, a hora do último acesso em 00:16:32, o cliente espera f + 1 respostas iguais em 00:17:21;
    - visão e primário em 00:19:40, a escolha do primário em 00:20:00, o primário que mente em 00:20:32, o cliente que grava lixo e o controle de acesso em 00:21:41, quóruns de 2f + 1 em 00:23:04 que se cruzam em f + 1 em 00:23:43, a réplica mentirosa e a lenta em 00:24:26, certificado de quórum em 00:25:06;
    - o número de sequência em 00:25:42, "criptografado" em 00:26:02, autenticador em 00:26:29, chave secreta em vez de pública em 00:26:38, nunca aceitar dois pedidos com o mesmo número em 00:27:12, números globais entre visões em 00:27:36, o aceite que cada réplica manda a todas em 00:28:01, preparado em 00:29:22, o primário que diz uma coisa a cada réplica em 00:29:40, ainda não executar em 00:30:22, commit em 00:30:57, executar em ordem em 00:31:21, o cliente reenvia a todas em 00:33:39, o primário não altera o pedido do cliente em 00:34:01;
    - troca de visão em 00:36:07, a réplica que força trocas sem fim em 00:36:40, coleta de lixo do log em 00:37:09, transferência de estado por uma árvore de digests em 00:37:40, otimizações em 00:38:44, execução otimista em 00:39:44;
    - f falhas na vida inteira do sistema em 00:41:07, recuperação proativa em 00:42:12, a janela pequena em 00:42:45, coprocessador seguro, watchdog e memória somente leitura em 00:43:17, os passos da recuperação em 00:44:22, desempenho em 00:47:48, diversidade de implementações em 00:50:14, reconfiguração como trabalho futuro em 00:51:51, as chaves de sessão em 00:54:21.
  - Onde os vídeos param: o [artigo dos generais bizantinos](https://www.microsoft.com/en-us/research/uploads/prod/2016/12/The-Byzantine-Generals-Problem.pdf) (Lamport, Shostak e Pease, 1982; seções 1 a 4 e 6) e o [artigo do PBFT com recuperação proativa](https://www.microsoft.com/en-us/research/wp-content/uploads/2017/01/p398-castro-bft-tocs.pdf) (Castro e Liskov, ACM TOCS, 2002). A palestra é de 2001; os números abaixo são os do artigo de 2002.
  - Os vídeos erram ou omitem cinco pontos:
    - **o primário** (00:20:00): a palestra diz que é a réplica cujo id módulo o número da visão dá 1. No artigo (seção 4.1), é a réplica p = v mod n. É essa regra que impede mais de f visões seguidas com primário defeituoso (seção 4.5.1);
    - **"criptografado"** (00:26:02, 00:34:01): as mensagens são autenticadas com MACs, não cifradas. O PBFT não dá privacidade: uma réplica comprometida pode vazar os dados (artigo, seção 3). A própria palestra deixa a privacidade de fora (00:03:49);
    - **a execução otimista** (00:40:04): quem junta 2f + 1 respostas iguais é o cliente, não o primário (artigo, seção 6.1);
    - **as assinaturas** (vídeo 15, 00:26:10): o vídeo as deixa para "artigos seguintes", mas o próprio artigo de 1982 resolve o problema com mensagens assinadas, para qualquer número de traidores (resumo e seção 4);
    - **a sincronia** (vídeo 15): o vídeo lista o tempo de comunicação limitado entre as suposições (00:04:49), mas não diz que o OM(m) depende dele. O algoritmo precisa detectar a mensagem que não veio (suposição A3), e isso exige timeout e relógios sincronizados (seção 6). O PBFT só depende do tempo para a vivacidade, nunca para a segurança (artigo de 2002, seção 3).
- **Dificuldade:** avançado
- **Relação com outros ECs:**
  - Parte do Raft do EC-20, que tolera nós que param, não nós que mentem. A Etapa 1 mostra o Raft quebrando. Os verificadores de logs e de linearizabilidade de lá continuam valendo.
  - O checkpoint estável e a transferência de estado da Etapa 5 são o snapshot e o InstallSnapshot do EC-26, com uma diferença: a réplica atrasada não acredita em quem manda o estado e confere cada pedaço contra um digest que 2f + 1 réplicas atestaram.
  - O servidor de chaves do EC-12 (Etapa 7) fica num lugar só: quem o controla entrega a chave do atacante. Aqui o diretório aguenta f réplicas comprometidas.
  - O EC-28 supõe que cada par conhece a chave pública dos outros (vídeo 17, 00:25:52): é este diretório. A Etapa 5 do EC-28 também manda para cá as operações que precisam de consenso.
  - MAC contra assinatura é o HMAC contra RSA do JWT do EC-08, agora pago em cada mensagem do protocolo.
- **Conceitos de system design:** falha por parada vs falha bizantina, traidor e equivocação, dois generais, generais bizantinos (IC1 e IC2), impossibilidade com três generais e um traidor, 3f + 1, OM(m) e rodadas síncronas, SM(m) com assinaturas, custo exponencial em mensagens, replicação de máquina de estados, determinismo e entrada não determinística proposta pelo primário, visão e primário (v mod n), pre-prepare, prepare e commit, certificado de quórum (2f + 1) e certificado fraco (f + 1), interseção de quóruns, votação do cliente, exatamente uma vez por timestamp do cliente, MAC e autenticador vs assinatura, chaves de sessão, invariantes na máquina de estados contra clientes com falha, lote, respostas com digest, leitura otimizada, watermarks, checkpoint estável, troca de visão (conjuntos P e Q, pedido nulo), timeout que dobra, regra das f + 1 trocas de visão, justiça FIFO, execução provisória e rollback, transferência de estado por árvore de partições, recuperação proativa, watchdog e memória somente leitura, troca de chaves, janela de vulnerabilidade, falhas correlacionadas e diversidade

## Objetivo de aprendizado
Manter um serviço correto com até f réplicas mentindo de qualquer jeito, inclusive a que ordena os pedidos. Três lições:
- Contra quem para, basta ouvir uma maioria: duas maiorias se cruzam em alguém que sabe a verdade. Contra quem mente, o cruzamento precisa ter mais réplicas do que mentirosos. Daí 3f + 1 réplicas e quóruns de 2f + 1, que se cruzam em f + 1 réplicas (00:23:43), das quais pelo menos uma é correta.
- O algoritmo clássico, OM(m), supõe rodadas síncronas, e suas mensagens crescem exponencialmente com o número de traidores (vídeo 15, 00:24:50). O PBFT fica prático com três ideias. Um primário propõe a ordem, e as outras réplicas o vigiam (00:20:41). MACs substituem assinaturas (artigo, seção 6.1). E a segurança não depende do tempo.
- O limite de f falhas vale para uma janela de tempo, não para a vida inteira do sistema (00:41:07). Uma réplica comprometida pode parecer correta, então a recuperação é proativa: todas são reiniciadas periodicamente, com código limpo e chaves novas (00:42:12).

## Contexto
Um diretório de chaves públicas: cada nome (pessoa, dispositivo ou serviço) aponta para uma chave. É o serviço de distribuição de chaves da palestra (00:02:26). Quem consulta usa a chave devolvida para falar com o dono, então uma resposta errada entrega a conversa a um atacante. O que importa é a integridade e a disponibilidade, não a privacidade: as chaves são públicas (00:03:37).

Segundo a palestra, o que faz um sistema falhar é hardware, bug ou ataque (00:01:49). Os dois últimos produzem réplicas que continuam rodando e respondendo errado (00:11:02).

Premissas:
- 4 réplicas em containers (f = 1), e 7 (f = 2) nos experimentos;
- um controlador de adversário escolhe até f réplicas e uma estratégia para cada uma: mentir na resposta, mandar coisas diferentes a cada réplica, ficar em silêncio, propor um número de sequência gigante, ignorar um cliente e, no Raft da Etapa 1, votar duas vezes. Ele também pode roubar as chaves de uma réplica;
- rede injetável: perda, atraso, duplicação, reordenação e partição;
- clientes simulados, cada um com um par de chaves Ed25519 para assinar as próprias operações (registro, rotação e revogação);
- a máquina de estados é determinística (00:15:25). A única entrada não determinística, a data do registro, vem do primário (Etapa 3);
- o coprocessador seguro, o watchdog e a memória somente leitura da Etapa 5 são simulados, como no próprio artigo (seção 8.2.3).

## Requisitos funcionais
- [ ] RF-01 — Registrar um nome com uma chave pública. O primeiro registro vence; um nome já registrado é recusado.
- [ ] RF-02 — Consultar a chave atual de um nome e o histórico de versões, com a data de cada uma.
- [ ] RF-03 — Trocar a chave (rotação) e revogar o nome, com o pedido assinado pela chave atual. Um cliente sem essa chave não consegue, mesmo seguindo o protocolo à risca (00:21:41).
- [ ] RF-04 — Com até f réplicas mentindo de qualquer forma, inclusive o primário, todo cliente recebe as respostas que um diretório num servidor só daria, executando os pedidos um de cada vez em alguma ordem (linearizabilidade; artigo, seção 3).
- [ ] RF-05 — Um primário que para, mente ou segura os pedidos é trocado, e nenhuma operação confirmada se perde na troca (Etapa 4).
- [ ] RF-06 — Uma réplica que ficou para trás, ou que volta de uma recuperação, se põe em dia sem copiar o estado inteiro e sem confiar em quem manda (Etapa 5).
- [ ] RF-07 — (Etapa 5) Numa execução longa, mais de f réplicas são comprometidas, nunca mais de f na mesma janela de vulnerabilidade, e o RF-04 continua valendo.

## Requisitos não funcionais
- RNF-01 — Segurança sem relógio: nenhum verificador acusa erro com atrasos e reordenação arbitrários. O tempo só entra na vivacidade (artigo, seção 3).
- RNF-02 — Custo medido: latência e vazão com 4 e 7 réplicas, comparadas com um diretório sem réplica e com o Raft do EC-20. Com lotes, a vazão fica em pelo menos metade da do diretório sem réplica.
- RNF-03 — Troca de visão em menos de 1 s com o primário fora. O artigo mede de 0,6 a 7 ms para a troca em si e sugere um timeout abaixo de 1 s (seção 8.1.6).
- RNF-04 — Log limitado: no máximo L = 2K números de sequência entre h e H, com K = 128 (artigo, seção 4.4).
- RNF-05 — Janela de vulnerabilidade configurável e medida: Tv = 2Tk + Tr (Etapa 5).
- RNF-06 — Tudo mensurável:
  - mensagens e bytes por pedido e por tipo;
  - MACs e assinaturas calculados, e pedidos por lote;
  - trocas de visão e o motivo de cada uma;
  - checkpoints estáveis, e h e H de cada réplica;
  - páginas buscadas na transferência de estado;
  - recuperações e a duração de cada passo;
  - respostas divergentes vistas pelos clientes.

## Estimativas de capacidade
- **Por que 3f + 1** (artigo, seção 3): para não travar, o serviço responde depois de ouvir n − f réplicas, porque f podem não responder. Uma escrita fica em n − f réplicas, e uma leitura ouve outras n − f. As duas têm pelo menos n − 2f em comum. Mas as f que não responderam podem ser honestas e lentas, e então f das que responderam são mentirosas. Sobram n − 3f réplicas corretas na interseção, e é preciso pelo menos uma: n > 3f.
- **Quóruns:** com n = 3f + 1 e quórum de 2f + 1, dois quóruns se cruzam em 2(2f + 1) − (3f + 1) = f + 1 réplicas, uma delas correta (00:23:43). Com f = 1: 4 réplicas, quórum de 3, interseção de 2. Com 3 réplicas e quórum de 2, a interseção tem 1, que pode ser a mentirosa.
- **Mensagens por pedido no PBFT:**

  | Réplicas (f) | pre-prepare | prepare | commit | respostas | Total |
  |--------------|-------------|---------|--------|-----------|-------|
  | 4 (1) | n − 1 = 3 | (n − 1)² = 9 | n(n − 1) = 12 | n = 4 | 28 |
  | 7 (2) | 6 | 36 | 42 | 7 | 91 |
  | 100 (33) | 99 | 9.801 | 9.900 | 100 | 19.900 |

  O total cresce com n². O Raft do EC-20 com 3 nós troca 2(n − 1) = 4 mensagens por escrita e tolera uma falha por parada. O lote divide o custo do protocolo entre todos os pedidos da rodada.
- **OM(m)** (artigo de 1982, seção 3): o OM(m − k) é chamado (n − 1)(n − 2)…(n − k) vezes. O vídeo fala em n, n², n³ e n⁴ mensagens (00:24:50), e a ordem de grandeza confere:

  | Generais (traidores) | Mensagens | n^(m+1) |
  |----------------------|-----------|---------|
  | 4 (1) | 9 | 16 |
  | 7 (2) | 156 | 343 |
  | 10 (3) | 3.609 | 10.000 |
  | 13 (4) | 108.384 | 371.293 |

  São m + 1 rodadas, cada uma com prazo fixo, e tudo isso decide um único valor (00:14:21). Um serviço decide um valor por pedido.
- **MAC contra assinatura** (artigo, seção 6.1): um MAC custa cerca de mil vezes menos que uma assinatura de chave pública. O preço: um MAC só convence quem tem a chave. Uma mensagem para todas leva um autenticador com n − 1 MACs, um por destino, e uma réplica não consegue provar a uma terceira o que a outra disse. Por isso a troca de visão com MACs precisa de mensagens extras (seção 4.5).
- **Watermarks** (artigo, seção 4.4): com K = 128 e L = 2K, uma réplica só aceita números de sequência entre h e h + 256. Um primário que propõe n = h + 10⁹ é recusado, em vez de esgotar o espaço de números.
- **Transferência de estado** (artigo, seção 6.2): estado de 256 MB em páginas de 4 KB são 65.536 páginas. Numa árvore com 256 filhos por nó e digests de 16 bytes, cada nó interno custa 4 KB.
  - Pôr em dia uma réplica com 1 página diferente custa ~12 KB: a raiz, um nó interno e a página.
  - Com 10 mil páginas diferentes, ~40 MB, contra os 256 MB do estado inteiro.
- **Janela de vulnerabilidade** (artigo, seção 5.2.4): Tv = 2Tk + Tr, onde Tk é o intervalo entre trocas de chave e Tr o tempo entre uma réplica falhar e terminar de se recuperar.
  - O artigo reinicia as réplicas a cada Tw = 4 × s × Rn: o fator 4 cobre as 3f + 1 réplicas recuperadas de f em f, Rn é o tempo de recuperar uma réplica sem falha e s é uma folga.
  - Com reboot de 30 s, a recuperação leva até 43 s e 144 s nos dois benchmarks, e as janelas ficam em 4 e 10,5 minutos.
  - Com reboot de 1 s, a recuperação leva 13 s, e a janela cai para 1,5 minuto, ao custo de 27% de desempenho (seção 8.2.3).
  - A palestra fala em 10 a 20 minutos (00:42:53).
- **Desempenho real** (artigo, seção 8.2): o sistema de arquivos replicado levou 15% e 24% mais tempo que o NFS sem réplica nos dois benchmarks. A palestra diz de 2% mais rápido a 20% mais lento (00:49:31). Passar de 4 para 7 réplicas custou 3%.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| — | biblioteca do cliente: `register`, `lookup`, `history`, `rotate`, `revoke` | Manda o pedido, espera f + 1 respostas iguais e reenvia a todas as réplicas se demorar. Na leitura otimizada e na execução provisória, espera 2f + 1 |
| POST | `/bft/message` | Entre réplicas e clientes: `REQUEST`, `PRE-PREPARE`, `PREPARE`, `COMMIT`, `REPLY` e, a partir da Etapa 4, `CHECKPOINT`, `VIEW-CHANGE`, `NEW-VIEW`. Na Etapa 5, `NEW-KEY`, `QUERY-STABLE`, `REPLY-STABLE`, `FETCH` e `DATA` |
| POST | `/admin/adversary` | `{ replica, strategy }` |
| POST | `/admin/compromise` | Marca uma réplica como comprometida e entrega as chaves dela ao adversário |
| POST | `/admin/net` | Perda, atraso, duplicação e partição |
| GET | `/admin/state` | Visão, primário, h, H, último pedido executado, checkpoints e recuperação em curso |
| GET | `/metrics` | Os contadores do RNF-06 |

Não há gateway HTTP na frente das réplicas. Um gateway que juntasse as respostas e devolvesse uma só seria um novo ponto de confiança, e bastaria comprometê-lo. A votação fica no cliente (00:17:21).

## Modelo de dados
- **Estado do serviço:**
  - `names`: nome → `{ chave, versão, registrado_em, revogado }`, e o histórico de versões;
  - por cliente, o timestamp do último pedido executado e a última resposta. É o exatamente uma vez do artigo (seção 4.2): pedido com timestamp menor é descartado, e o repetido recebe a resposta guardada.

  O estado fica em páginas de 4 KB a partir da Etapa 5.
- **Log do protocolo:**
  - mensagens por visão e número de sequência, com h < n ≤ H;
  - os conjuntos P e Q da troca de visão (Etapa 4);
  - os checkpoints, cada um com número e digest e a sua cópia da árvore de partições, em copy-on-write (Etapa 5).
- **Chaves** (artigo, seção 2):
  - um par de chaves de sessão por dupla de réplicas, k_ij para mensagens de i para j;
  - uma chave de sessão por cliente;
  - um par de chaves pública e privada por réplica, guardado no coprocessador simulado e usado para assinar `NEW-KEY` e, se for a versão com assinaturas, `VIEW-CHANGE` e `NEW-VIEW`.

  A chave pública de cada cliente fica no próprio diretório.
- **Em memória, não em disco:** o artigo guarda o log em memória volátil (seção 4.3). A durabilidade vem da replicação, como no NFS da palestra, que nem grava em disco antes de responder (00:48:51). Uma queda de energia que derruba todas as réplicas fica de fora; o artigo sugere nobreak (seção 7.3).

## Arquitetura alvo
```mermaid
flowchart LR
  C[Cliente<br/>vota com f + 1] -->|REQUEST| P[Primário<br/>v mod n]
  C -.->|reenvia a todas| R1
  P -->|PRE-PREPARE| R1[Réplica 1]
  P -->|PRE-PREPARE| R2[Réplica 2]
  P -->|PRE-PREPARE| R3[Réplica 3<br/>talvez mentirosa]
  R1 <-->|PREPARE, COMMIT| R2
  R2 <-->|PREPARE, COMMIT| R3
  R1 <-->|PREPARE, COMMIT| R3
  R1 -->|REPLY| C
  R2 -->|REPLY| C
  ADV[Adversário<br/>até f réplicas] -.-> R3
  WD[Watchdog e imagem<br/>somente leitura] -.->|reinicia uma por vez| R2
```

## Plano de implementação incremental

**Etapa 1 — O Raft do EC-20 com um nó que mente** (vídeo 16, 00:04:58 – 00:12:13; vídeo 15, 00:00:18 – 00:02:04)
- O diretório roda sobre o Raft do EC-20 com 3 nós: registro, consulta, rotação e revogação como comandos da máquina de estados. O cliente fala com o líder e acredita na resposta.
- **Mostrar**, com o adversário controlando um nó só, em testes dirigidos sobre a função pura do Raft e com o verificador do EC-20:
  - **o líder que mente na consulta:** devolve a chave do atacante. O cliente não tem como saber;
  - **o líder que equivoca** (vídeo 15, 00:01:03): manda "alice → K1" a S2 e "alice → K2" a S3 no mesmo índice. Cada seguidor confirma, cada um forma maioria com o líder, e os dois logs divergem para sempre. A checagem de consistência do `AppendEntries` passa, porque o índice e o termo anteriores batem;
  - **o seguidor que vota duas vezes:** no mesmo termo, vota em S2 e em S3, e os dois são eleitos;
  - **o candidato que mente sobre o log:** diz que tem a última entrada num termo enorme, ganha a eleição e apaga entradas confirmadas dos outros;
  - **o termo gigante:** um nó manda termo 2⁶³ − 1, e todos os outros saltam para ele.
- **Mostrar** que mais nós não resolvem: com 5 nós e um mentiroso, os mesmos cenários quebram. O problema não é quantos nós há, é em quem cada um acredita. O Raft tolera nós que param porque supõe que todo nó que responde diz a verdade (00:05:48).

**Etapa 2 — Generais bizantinos em rodadas síncronas** (vídeo 15, 00:05:51 – 00:26:31; artigo de 1982, seções 1 a 4)
- Um simulador de rodadas, num container, com um verificador das duas condições do artigo (seção 1):
  - IC1: todos os tenentes leais obedecem à mesma ordem;
  - IC2: se o comandante é leal, todo tenente leal obedece à ordem dele.
- **Os dois generais**, de passagem (00:05:51): o EC-19 já mostra que sem entrega garantida não há acordo. O vídeo chama a rede de oponente bizantino (00:09:50), mas ali ela só perde mensagens, e isso já basta para a impossibilidade.
- **Três generais e um traidor** (00:16:01): enumerar as estratégias do traidor e mostrar que o tenente leal recebe exatamente as mesmas mensagens quando o comandante é o traidor e quando o outro tenente é (00:17:40). Qualquer regra de decisão viola IC1 ou IC2 num dos dois casos. O teste acha o contraexemplo sozinho.
- **OM(m)** (00:21:30; seção 3): o comandante manda a todos. Cada tenente repassa o que ouviu usando OM(m − 1), e decide pela maioria, com RETIRADA quando não há maioria ou a mensagem não vem. As mensagens levam o caminho de tenentes como prefixo, para que as recursões não se confundam.
  - **Verificar** com 4 generais e 1 traidor, e com 7 e 2 (00:24:35): nenhum contraexemplo em todas as estratégias de traidor de um conjunto fixo (inverter, dividir os tenentes ao meio, calar, combinar entre traidores).
  - **Contar** as mensagens da tabela das estimativas.
- **SM(m)** (seção 4): o comandante assina a ordem. Cada tenente que recebe uma ordem nova a assina por cima e a repassa. No fim, cada um obedece a uma função determinística do conjunto de ordens que viu. Com assinatura, o traidor não consegue mentir sobre o que outro disse.
  - **Mostrar:** os mesmos três generais com um traidor agora concordam. O vídeo deixa as assinaturas para outros artigos (00:26:10), mas este já resolve para qualquer número de traidores.
- **Sincronia** (seção 6): a suposição A3 diz que o tenente detecta a mensagem que não veio, e isso só se faz com timeout. Com 4 generais, um traidor e um tenente leal mas lento, a mensagem do lento passa do prazo e vira RETIRADA. O tenente leal restante fica com ATAQUE do comandante, RETIRADA do lento e RETIRADA do traidor, e a maioria é RETIRADA: IC2 quebrado.
  - **Mostrar** esse cenário: numa rede assíncrona, um nó lento conta como mais um traidor.
- **O problema que fica:** rodadas com prazo, mensagens que explodem, e uma decisão só. Um serviço precisa de uma sequência de decisões, numa rede em que o atraso não tem limite.

**Etapa 3 — PBFT no caso normal** (vídeo 16, 00:13:29 – 00:35:49 e 00:38:44 – 00:40:09; artigo de 2002, seções 2 a 4.3 e 6.1)
- O diretório vira máquina de estados replicada em 4 réplicas. Na visão v, o primário é a réplica v mod n (artigo, seção 4.1). A palestra diz outra coisa (00:20:00).
- **Cliente** (00:17:21; seção 4.2): manda `REQUEST(o, t, c)` com um timestamp t crescente. Aceita o resultado quando tem f + 1 respostas iguais, com o mesmo t e o mesmo resultado, de réplicas diferentes. Se demorar, reenvia a todas (00:33:39).
- **Três fases** (seção 4.3):
  - **pre-prepare:** o primário dá o número n ao pedido e manda `PRE-PREPARE(v, n, D(m))` às outras;
  - **prepare:** a réplica aceita se está na visão v, se o MAC confere, se h < n ≤ H, e se não aceitou outro digest para o mesmo v e n (00:27:12). Então manda `PREPARE` a todas. Com o pre-prepare e 2f `PREPARE` iguais, o pedido está **preparado** (00:29:22). Dois pedidos diferentes nunca ficam preparados com o mesmo v e n: os dois quóruns teriam uma réplica correta em comum, que teria aceitado os dois;
  - **commit:** a réplica manda `COMMIT` a todas e, com 2f + 1, o pedido está confirmado. Ela executa quando todos os números menores já foram executados (00:31:21) e responde ao cliente.
- **Autenticação** (seção 2): MAC por par de réplicas e autenticador nas mensagens para todas (00:26:29). As mensagens viajam em claro; a palestra diz "criptografado" (00:26:02), mas é só autenticação. Implementar também a versão com assinaturas Ed25519, para medir.
- **Entrada não determinística** (00:16:32; seção 7.3): a data do registro é proposta pelo primário junto com o pedido. As réplicas usam o maior valor entre a proposta e o último valor mais um, e todas gravam o mesmo.
- **Cliente com falha** (00:21:41; seção 3): as regras ficam na máquina de estados. Um nome já registrado é recusado, e a rotação exige a assinatura da chave atual. O cliente com falha consegue gravar a própria chave errada, mas não quebra os invariantes nem engana as réplicas (00:22:10).
- **Mostrar**, com o primário mentindo:
  - equivocação (00:29:40): digests diferentes para cada réplica. Nenhum pedido fica preparado, e o verificador confirma que nenhum n tem dois pedidos;
  - número fora das watermarks: recusado;
  - resposta errada de uma réplica: o cliente descarta, porque não tem f + 1 iguais.
- **Mostrar**, com uma réplica comum mentindo: prepares com digest errado, silêncio e repetição de mensagens velhas. O sistema continua respondendo.
- **Otimizações** (00:38:44; seção 6.1), cada uma medida:
  - **lote:** um número de sequência para vários pedidos;
  - **resposta com digest:** só uma réplica manda o resultado, as outras mandam o hash dele;
  - **leitura otimizada:** a consulta vai a todas, que respondem sem ordenar. O cliente espera 2f + 1 respostas iguais e, se não vierem por causa de escritas concorrentes, refaz como pedido normal.
- **Medir:** latência e vazão com e sem lote, comparadas com o diretório sem réplica e com o Raft (RNF-02); mensagens por pedido (28 com 4 réplicas); CPU com MAC e com assinatura.
- **O problema que fica:** um primário que para ou ignora pedidos trava tudo. E o log cresce sem limite.

**Etapa 4 — Checkpoints e troca de visão** (vídeo 16, 00:36:07 – 00:37:40; artigo de 2002, seções 4.4, 4.5 e 6.1)
- **Checkpoint** (seção 4.4): a cada K = 128 pedidos, cada réplica manda `CHECKPOINT(n, digest do estado)`. Com 2f + 1 iguais, o checkpoint fica estável, e o log até ali é descartado. h passa a ser o número do checkpoint estável, e H = h + L, com L = 256 (RNF-04). A palestra lembra que descartar exige um acordo entre as réplicas (00:37:30). Uma réplica não pode jogar fora sozinha um certificado de que a troca de visão ainda vai precisar.
- **Troca de visão** (seção 4.5):
  - quem espera um pedido por mais que o timeout manda `VIEW-CHANGE(v + 1, h, checkpoints, P, Q)`. P traz os pedidos preparados em visões anteriores; Q, os pré-preparados;
  - o primário da visão v + 1 junta 2f + 1 mensagens. Para cada número entre h e h + L, ele escolhe o pedido que um quórum diz ter preparado na visão mais recente, ou um pedido nulo se ninguém preparou nada ali. Então manda `NEW-VIEW` com a escolha e as provas;
  - as réplicas refazem a escolha a partir das provas. Se não bater, partem para v + 2.

  Na versão com MACs, as `VIEW-CHANGE` precisam de confirmações das outras réplicas (`VIEW-CHANGE-ACK`), porque o primário novo não consegue provar sozinho o que recebeu. Com `VIEW-CHANGE` e `NEW-VIEW` assinadas, as confirmações somem. A versão que o artigo provou correta usa assinaturas (seção 3). Comece por ela.
- **Vivacidade** (seção 4.5.1):
  - uma réplica só liga o timer da nova visão depois de ver 2f + 1 `VIEW-CHANGE` para ela;
  - se a visão v + 1 não andar, a réplica vai para v + 2 e espera o dobro, depois o quádruplo;
  - com f + 1 `VIEW-CHANGE` para visões maiores, a réplica entra na troca mesmo sem o timer estourar;
  - uma réplica sozinha não força troca nenhuma (00:36:40). Como o primário é v mod n, no máximo f visões seguidas têm primário defeituoso.
- **Justiça** (seção 4.5.1): as réplicas guardam os pedidos numa fila FIFO e só param o timer quando o primeiro da fila é executado. Um primário que atende todo mundo menos um cliente acaba trocado.
- **Execução provisória** (seção 6.1): a réplica executa assim que o pedido fica preparado e responde. O cliente espera 2f + 1 respostas iguais, não f + 1. Na troca de visão, o pedido executado provisoriamente pode ser desfeito, e a réplica volta ao checkpoint. A palestra atribui essa contagem ao primário (00:40:04).
- **Mostrar:**
  - um pedido confirmado logo antes de o primário cair sobrevive na visão nova (RF-05);
  - cada estratégia do primário mentiroso (silêncio, equivocação, buracos na sequência, ignorar um cliente) acaba em troca de visão, sem pedido confirmado perdido;
  - uma réplica comum mandando `VIEW-CHANGE` sem parar não troca a visão.
- **Verificador:** o de linearizabilidade do EC-20 sobre o histórico dos clientes. Mais um verificador de logs: nenhuma réplica correta executa dois pedidos diferentes com o mesmo número.
- **O problema que fica:** uma réplica que ficou fora além de H não consegue se pôr em dia pelo log, que já foi descartado. E, numa execução longa, mais de f réplicas acabam comprometidas.

**Etapa 5 — Transferência de estado e recuperação proativa** (vídeo 16, 00:37:40 – 00:38:37 e 00:41:07 – 00:47:33; artigo de 2002, seções 5 e 6.2)
- **Árvore de partições** (00:38:16; seção 6.2):
  - o estado fica em páginas de 4 KB, numa árvore com 256 filhos por nó;
  - cada nó guarda o digest do conteúdo e o número do último checkpoint em que mudou;
  - o digest de um nó interno é o hash da soma dos digests dos filhos (AdHash). Assim ele se atualiza incrementalmente quando uma página muda, sem reler as outras;
  - cada checkpoint tem uma cópia lógica da árvore, em copy-on-write.
- **Transferência de estado** (seção 6.2.2): a réplica que vê um checkpoint estável além do seu H desce a árvore pedindo só os nós que mudaram depois do último checkpoint que ela tem. Ela confere cada nó e cada página contra o digest do checkpoint estável, que 2f + 1 réplicas atestaram. Uma réplica mentirosa que manda página errada é descartada, e a busca continua em outra.
  - **Mostrar:** bytes para pôr em dia uma réplica com 1, 100 e 10 mil páginas diferentes, contra mandar o estado inteiro (as estimativas).
- **Mostrar o problema da vida inteira** (00:41:07): sem recuperação, o adversário compromete uma réplica e, horas depois, outra. Com duas réplicas mentindo a mesma chave errada, o cliente recebe f + 1 = 2 respostas iguais e aceita a mentira.
- **Recuperação proativa** (00:42:12; seção 5):
  - **reboot:** o watchdog simulado dispara a cada Tw. A réplica salva o estado e reinicia o container a partir da imagem, a memória somente leitura (00:43:52). As chaves públicas das outras réplicas ficam na mesma imagem;
  - **chaves novas** (00:45:15): a réplica troca as chaves com que as outras falam com ela (`NEW-KEY`, assinada pelo coprocessador simulado, com um contador que nunca volta). Quem roubou as chaves antigas não se passa mais por ela;
  - **estimativa** (seção 5.2.3): a réplica pergunta às outras o último checkpoint e o último pedido preparado de cada uma. Com isso, calcula um limite para o seu H e descarta o que passar dele;
  - **pedido de recuperação:** a réplica manda um pedido de recuperação, ordenado como qualquer outro. Ao executá-lo, cada réplica troca as suas chaves também. A réplica espera 2f + 1 respostas e calcula o ponto de recuperação;
  - **conferir e buscar:** a réplica confere as páginas contra os digests e busca as que estiverem erradas ou velhas (00:47:06). Ela termina a recuperação quando tem um checkpoint estável no ponto de recuperação. Enquanto isso, continua no protocolo: uma réplica que não estava comprometida não pode virar mais uma falha (00:46:55);
  - **uma de cada vez:** no máximo f réplicas se recuperam ao mesmo tempo.
- **Troca periódica de chaves** (seção 5.2.2): a cada Tk (15 s, como no artigo), cada réplica manda `NEW-KEY` e descarta as mensagens de certificados ainda incompletos. A palestra fala em 30 s (00:54:49).
- **Mostrar:**
  - o mesmo ataque de antes, com recuperação: a primeira réplica é limpa antes de a segunda cair, e o cliente nunca vê f + 1 mentiras iguais (RF-07);
  - com as duas comprometidas dentro da mesma janela, a garantia acaba, como o artigo diz;
  - sem trocar as chaves na recuperação, o adversário volta a se passar pela réplica limpa.
- **Medir:**
  - o tempo de cada passo da recuperação, como na tabela II do artigo;
  - a janela de vulnerabilidade alcançada;
  - o custo em vazão com Tw de 1, 5 e 15 minutos.
- **Falhas correlacionadas** (artigo, seção 2): as 4 réplicas rodam o mesmo binário, e um bug que as quatro executam juntas derruba as quatro. A palestra cita a diversidade de implementações como saída (00:50:14). Discutir no `NOTES.md`; não implementar.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa. Os cenários dos vídeos e dos artigos são testes dirigidos.
- [ ] Etapa 1: os cinco cenários quebram o Raft, com o verificador do EC-20 acusando cada um, e o `NOTES.md` explica qual suposição do Raft cada um viola.
- [ ] Etapa 2: o simulador acha sozinho o contraexemplo de 3 generais com 1 traidor. OM(1) com 4 e OM(2) com 7 passam em todas as estratégias, SM(1) passa com 3, e o tenente lento quebra IC2. As contagens de mensagens batem com a tabela das estimativas.
- [ ] Etapa 3: com qualquer estratégia numa réplica, inclusive o primário, o verificador de linearizabilidade passa. O `NOTES.md` traz latência, vazão e mensagens por pedido contra o diretório sem réplica e o Raft, e a vazão com lote cumpre o RNF-02.
- [ ] Etapa 4: com o primário em cada estratégia, a visão troca em menos de 1 s (RNF-03), nenhum pedido confirmado se perde, e o log nunca passa de L números (RNF-04). Uma réplica comum sozinha não provoca troca.
- [ ] Etapa 5: uma réplica atrasada se põe em dia buscando só as páginas diferentes. Com recuperação proativa, dois comprometimentos em janelas diferentes não quebram nada; os mesmos dois sem recuperação, sim.
- [ ] Caos: 30 minutos com até f réplicas bizantinas trocando de estratégia, perda, atraso e reordenação na rede, e carga contínua, terminam sem violação nos verificadores.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Raft com um mentiroso:** em quantos de 1.000 cenários aleatórios cada estratégia quebra o verificador.
2. **OM e SM:** mensagens e rodadas por número de generais e de traidores, e a fração de execuções que violam IC1 ou IC2 com um tenente lento, variando o atraso.
3. **Custo da tolerância:** latência p50 e p99 e vazão de um diretório sem réplica, do Raft com 3 nós e do PBFT com 4 e 7 réplicas, com e sem lote.
4. **MAC vs assinatura:** CPU por pedido e vazão máxima com cada um.
5. **Primário mentiroso:** para cada estratégia, o tempo até a troca de visão e os pedidos atrasados.
6. **Troca de visão sob carga:** tempo de troca com 0%, 10% e 50% de escritas, como na tabela I do artigo.
7. **Período de checkpoint:** memória do log e custo do checkpoint com K = 32, 128 e 512.
8. **Transferência de estado:** bytes e tempo para 1, 100 e 10 mil páginas diferentes.
9. **Recuperação proativa:** janela de vulnerabilidade e queda de vazão com Tw de 1, 5 e 15 minutos.
10. **Leitura otimizada:** latência da consulta otimizada contra a normal, e a fração que cai para o caminho normal com escritas concorrentes no mesmo nome.

## Perguntas para reflexão
- Por que 2f + 1 réplicas bastam contra paradas e não contra mentiras? Onde exatamente a conta muda?
- O cliente espera f + 1 respostas iguais. Na leitura otimizada e na execução provisória, espera 2f + 1. O que a resposta provisória não prova que a confirmada prova?
- Por que três fases? O que dá errado se a réplica executar assim que o pedido fica preparado e não houver troca de visão para desfazer (00:30:22)?
- A palestra diz que não conhece prova de que três fases são o mínimo (00:13:21). O que a fase de commit protege que as duas primeiras não protegem?
- Por que o OM(m) precisa de rodadas com prazo e o PBFT não precisa de relógio para a segurança? Onde o PBFT usa o tempo?
- O que o primário v mod n garante que um primário escolhido por eleição, como no Raft, não garantiria?
- O diretório garante que a chave registrada pertence de fato à pessoa do nome? O que ele garante, e o que fica para o processo de registro?
- O PBFT não dá privacidade. Que parte de um diretório de chaves seria um problema se vazasse, e como o cliente se protegeria (artigo, seção 3)?
- 3f + 1 cópias do mesmo binário caem juntas com o mesmo bug. Quando vale pagar 4 réplicas, e quando diversificar importa mais que replicar?
- O vídeo 15 manda pensar de novo antes de construir isto (00:25:28). Que sinal justificaria o custo num sistema que você conhece?

## Fora de escopo
Mudança de membros do grupo (a palestra a deixa como trabalho futuro, 00:51:51; o EC-26 faz no Raft), diversidade de implementações e o BASE (00:50:14; só discutir), privacidade tolerante a falhas, proof-of-work e blockchains (o EC-28 discute o porquê), protocolos bizantinos que reduzem o custo quadrático ou escalam para centenas de réplicas (só discutir), coprocessador seguro e watchdog de verdade (simulados), sincronização de relógios tolerante a falhas bizantinas (artigo de 1982, seção 6) e o acordo aproximado (seção 2).
