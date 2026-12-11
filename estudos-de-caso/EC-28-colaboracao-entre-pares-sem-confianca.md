# EC-28 — Documento compartilhado entre pares que não confiam uns nos outros (tipo Automerge)

- **Fonte:**
  - [vídeo 17](https://www.youtube.com/watch?v=VKHBRU3cKXw&t=10s) 00:00:10 – 00:45:56, Martin Kleppmann (TUM), "Byzantine Fault Tolerance for Peer-to-Peer Collaboration Software", KASTEL Distinguished Lecture Series (2023). Trechos usados:
    - nunca confiar no que vem do cliente em 00:01:54, sair do servidor central em 00:03:28, servidores ainda úteis para quem não está online ao mesmo tempo em 00:04:31, servidores que só veem texto cifrado em 00:04:47, a fronteira de segurança que some em 00:05:12, pesquisa que supõe pares honestos em 00:05:35, o corretor mal-intencionado e o contrato com dois preços em 00:05:53;
    - blockchain como "exatamente o modelo errado" em 00:07:21, ordem total contra gasto duplo em 00:07:28, colaboração quer juntar e não descartar em 00:08:13, grupos que trabalham separados e se juntam depois em 00:09:07;
    - consistência eventual bizantina em 00:10:18: entrega eventual em 00:10:51, convergência em 00:11:32, invariantes em 00:11:47, alguns que exigem consenso em 00:11:56, deixados de fora em 00:12:20;
    - vetores de versão em 00:12:52, trocar resumos em 00:13:22, equivocação em 00:13:38, o exemplo (C, 1) em 00:13:54, "estamos iguais" em 00:14:28, a entrega eventual quebrada em 00:14:45;
    - sincronizar em pares em 00:15:07, mandar o conjunto inteiro em 00:15:40, o grafo de hashes como no git em 00:16:20, o hash do anterior em 00:16:46, trocar as cabeças em 00:16:54, idas e voltas em 00:17:31, 100 mil operações em sequência em 00:17:46, lembrar a última sincronização em 00:18:09, filtro de Bloom em 00:18:49, falsos positivos em 00:19:12, o que um par bizantino consegue fazer em 00:19:35, em produção no Automerge em 00:19:51;
    - a convergência é mais difícil em 00:20:07, a lista de acesso em 00:20:31, como CRDT em 00:21:13, adicionados e não removidos em 00:21:43, trabalho não publicado em 00:21:52, o token secreto em 00:22:45, cada par confere cada escrita em 00:23:33, os requisitos em 00:24:07 e 00:24:56, só administradores em 00:24:23, chaves e uma PKI suposta em 00:25:43, criar, adicionar e remover em 00:26:00, assinatura em 00:26:16, membros como função das operações em 00:26:37;
    - Alice, Bob, Carol e Dave em 00:26:53, o hash do predecessor em 00:27:41, adições concorrentes em 00:28:38, ramos como no git em 00:28:46, a remoção com dois predecessores em 00:29:32, Dave fica em 00:30:20, o telefone comprometido em 00:31:34, o adversário adiciona C em 00:32:32, a data retroativa em 00:33:04, a regra da concorrência com a remoção em 00:33:53, a remoção mútua em 00:34:18, C e D em ordens diferentes em 00:35:03;
    - as saídas: timestamps em 00:36:37, remover os dois em 00:37:00, nenhum em 00:37:31, servidor confiável em 00:38:10, quem chega primeiro em 00:38:27, contrato inteligente em 00:39:00, senioridade em 00:40:02, desempate pelo hash em 00:40:41, o mais antigo que não sai em 00:41:11, votação em 00:41:42, ataque Sybil em 00:41:57, a dependência circular em 00:42:14, engenharia social em 00:43:03, o híbrido com k de n em 00:43:27, o segredo compartilhado que também muda em 00:44:01, problema aberto em 00:44:26, outros tipos de dado como outra linha de pesquisa em 00:45:15.
  - Onde a palestra para: o [artigo da consistência eventual bizantina](https://arxiv.org/abs/2012.00472) (Kleppmann e Howard, 2020). Os trechos usados são as sete propriedades (seção 3.1), o teorema sobre invariantes (seção 3.2), a reconciliação (seções 4 e 5) e as medições (seção 6). A lista de acesso era trabalho não publicado na época da palestra (00:21:52), e este EC implementa as regras que ela discute.
  - O que a palestra omite: o resultado central do artigo. Sem consenso, não há limite para o número de pares bizantinos, desde que os pares corretos formem um grafo conexo (artigo, resumo e seção 2.3). Isso torna o sistema imune a ataques Sybil, ao contrário do EC-27. A palestra também apresenta três propriedades; o artigo define sete (seção 3.1).
- **Dificuldade:** avançado
- **Relação com outros ECs:**
  - Continua o EC-21: os mesmos CRDTs (mapa LWW e texto) e a mesma entrega causal, agora sem servidor confiável e com pares que podem mentir. O vetor de dependências do EC-21 é o que a Etapa 1 quebra.
  - O EC-27 tolera f mentirosos em 3f + 1 réplicas, com consenso e membros conhecidos. Este EC tolera qualquer número de mentirosos, sem consenso, mas só para operações que comutam sem quebrar invariantes. A Etapa 5 manda para o EC-27 o resto.
  - A anti-entropia do EC-19 compara resumos (XOR por bucket) entre réplicas que não mentem. A reconciliação daqui funciona com um dos lados mentindo.
  - A lista de acesso substitui o controle de acesso no servidor do EC-08 por regras que cada par aplica sozinho.
  - O diretório do EC-27 é a PKI que a palestra supõe (00:25:52).
- **Conceitos de system design:** fronteira de confiança, par bizantino, equivocação, consistência eventual bizantina (entrega eventual, convergência, autenticidade, causalidade, invariantes), imunidade a Sybil, grafo conexo de pares corretos e ataque de eclipse, operação assinada, id pelo hash do conteúdo, grafo de hashes (DAG de predecessores), cabeças, reconciliação por idas e voltas, reconciliação que um mentiroso prende sem estragar nada, memória da última sincronização, filtro de Bloom e falsos positivos, servidor de retransmissão sem confiança, lista de acesso como CRDT, autoridade causal, data retroativa, remoção mútua, desempate (timestamp, remover os dois, nenhum, senioridade, votação), I-confluência, operações que precisam de consenso, checagem de segurança ao entregar

## Objetivo de aprendizado
Fazer pares que editam o mesmo documento, cada um offline quando quiser, convergirem mesmo com alguns mentindo: sem servidor de confiança, sem blockchain e sem consenso. Três lições:
- Num sistema sem fronteira, todo par é cliente de todos os outros, e vale a regra do servidor web: não confiar em nada que chega (00:01:54). Um vetor de versão é um resumo que só funciona entre quem não mente (00:13:38). Dar a cada operação o hash do seu conteúdo como nome, como faz o git, tira do mentiroso o poder de dar o mesmo nome a duas coisas (00:16:20).
- Sem consenso, não há limite de mentirosos: basta os corretos estarem conectados entre si (artigo, seção 2.3). O preço é que só se preservam os invariantes que sobrevivem a duas operações concorrentes válidas (artigo, seção 3.2). Um saldo que não pode ficar negativo, como na criptomoeda, não é um deles (00:07:28).
- Convergir é a parte fácil; o difícil é convergir para o resultado certo quando alguém tem motivo para trapacear. Na lista de acesso, a remoção mútua não tem regra boa conhecida, e a palestra termina com o problema aberto (00:44:26).

## Contexto
O editor do EC-21 sem o servidor de sincronização confiável. O documento é o contrato de compra de uma casa da palestra (00:05:53): comprador, vendedor e um corretor editam o mesmo texto e os mesmos campos (preço, data de entrega, orçamento da reforma). O corretor mal-intencionado quer que o comprador veja um preço e o vendedor outro. Um grupo pode trabalhar numa rede local, sem internet, e se juntar ao outro depois (00:09:07).

Servidores continuam existindo para juntar quem não está online ao mesmo tempo (00:04:31), mas só repassam operações assinadas e não são confiáveis: podem descartar, atrasar e mentir sobre o que têm (00:04:47).

Premissas:
- de 4 a 30 pares simulados, mais 1 ou 2 servidores de retransmissão;
- cada par tem um par de chaves Ed25519 e conhece as chaves públicas dos outros. É a PKI que a palestra supõe (00:25:52); se o EC-27 foi feito, as chaves vêm dele;
- um controlador escolhe pares e servidores bizantinos e uma estratégia para cada um: equivocar, forjar, mandar hashes que não existem, mandar um filtro de Bloom corrompido, assinar operações com data retroativa, fazer remoção mútua ou inundar o grafo;
- rede injetável, com partições longas entre grupos;
- o documento usa os CRDTs do EC-21: mapa LWW para os campos e um CRDT de texto. Este EC muda quem pode entregar operações e o que se aceita; o CRDT só muda onde um par bizantino conseguiria quebrá-lo (Etapa 2).

## Requisitos funcionais
- [ ] RF-01 — Editar offline e sincronizar com qualquer par ou servidor alcançável, sem ordem fixa.
- [ ] RF-02 — Entrega eventual: toda operação aplicada por um par correto chega a todos os pares corretos, desde que eles formem um grafo conexo (artigo, seção 2.3).
- [ ] RF-03 — Convergência: pares corretos com as mesmas operações mostram o mesmo documento e a mesma lista de membros, qualquer que tenha sido a ordem de chegada.
- [ ] RF-04 — Autenticidade: uma operação atribuída a um par foi assinada por ele. Ninguém forja a de outro.
- [ ] RF-05 — Um par bizantino não consegue fazer dois pares corretos acreditarem que estão em dia quando não estão (a equivocação da palestra, 00:13:54).
- [ ] RF-06 — Lista de acesso: criar o grupo, adicionar e remover administradores. Só valem operações de quem era membro quando as fez (Etapa 4).
- [ ] RF-07 — Um dispositivo removido, ainda com as chaves, não volta ao grupo nem põe outro no lugar (00:32:32).
- [ ] RF-08 — (Etapa 5) Operações que podem quebrar um invariante quando concorrentes são recusadas por todos os pares corretos ou passam por um serviço de consenso.

## Requisitos não funcionais
- RNF-01 — Sincronização em uma ida e volta: em média até 1,1 ida e volta por sincronização na Etapa 3. O artigo mede 1,03 (seção 6).
- RNF-02 — Sobrecarga pequena: até ~1 KB de metadados por sincronização além das próprias operações, como no artigo (seção 6), com filtros de 10 bits por elemento.
- RNF-03 — Um par bizantino nunca muda o estado de um par correto, a não ser entregando operações assinadas e válidas. Uma reconciliação com ele pode nunca terminar, mas não trava as reconciliações com os outros (artigo, seção 5.4).
- RNF-04 — Convergência medida: hash do documento e da lista de membros comparado entre os pares corretos depois de cada rodada de caos.
- RNF-05 — Tudo mensurável:
  - idas e voltas e bytes por sincronização;
  - falsos positivos do filtro;
  - operações recusadas por motivo: assinatura, predecessor desconhecido, autor sem permissão ou invariante;
  - tamanho do grafo;
  - divergências detectadas.

## Estimativas de capacidade
- **Mandar tudo** (00:15:40): 100 mil operações de 200 bytes, o tamanho que o artigo usa (seção 6), são 20 MB a cada sincronização, mesmo que só 10 sejam novas. Mandar só os hashes de tudo ainda são 3,2 MB, a 32 bytes cada (artigo, seção 4.2).
- **Idas e voltas sem memória** (00:17:31; artigo, seção 5.3): andar para trás no grafo custa uma ida e volta por nível, até o caminho mais longo entre as cabeças e o que os dois já têm.
  - A 5 caracteres por segundo, uma operação por tecla como no EC-21, uma hora offline são 18 mil operações em sequência. Com 50 ms por ida e volta, a sincronização leva 15 minutos.
  - As 100 mil da palestra (00:17:46) levariam 83 minutos.
- **Filtro de Bloom** (artigo, seções 5.3 e 6):
  - **tamanho:** 10 bits por operação nova desde a última sincronização com aquele par. Com 1.000 operações novas, o filtro tem 1,25 KB;
  - **falso positivo:** com 7 funções de hash, a chance por operação é (1 − e^(−7/10))⁷ ≈ 0,8%;
  - **custo do falso positivo:** uma operação que falta do outro lado mas dá positivo no filtro não vai na primeira resposta e custa mais uma ida e volta. A exceção é quando ela vem depois de uma operação que deu negativo: as sucessoras de uma negativa vão junto;
  - **medido no artigo:** 1,03 ida e volta em média, com 96,7% das sincronizações numa ida e volta, 3,2% em duas e 0,04% em três ou mais. A sobrecarga fica em ~1 KB por sincronização, contra mais que o dobro do ideal sem o filtro.
- **Quantos mentirosos:** para tolerar 10 réplicas mentindo, o EC-27 precisaria de 31 réplicas e de ~1.900 mensagens por operação. Aqui, 30 pares convergem mesmo com 25 deles bizantinos, desde que os 5 corretos estejam conectados entre si. Por isso um ataque Sybil (00:41:57) não quebra a entrega nem a convergência; quebraria qualquer votação.
- **Custo por operação:** uma assinatura Ed25519 tem 64 bytes, e cada predecessor, 32. Uma tecla com um predecessor leva ~100 bytes de metadados de segurança, além dos metadados do CRDT. É o argumento para agrupar teclas em operações maiores.
- **O que precisa de coordenação** (artigo, tabela 1):
  - **seguro:** somar a um valor que não pode ficar negativo, e escolher um valor único derivado do hash da operação;
  - **inseguro:** subtrair desse mesmo valor, apagar algo que outra coisa referencia, e escolher um valor único digitado pelo usuário.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| WS | `/sync` | Entre pares e com o servidor de retransmissão. Mensagens: `heads` (as cabeças e, na Etapa 3, o filtro de Bloom), `needs` (hashes pedidos) e `msgs` (operações assinadas) |
| POST | `/ops` | Operação local, assinada pelo par: edição do documento, `create`, `add` ou `remove` |
| GET | `/doc`, `/members` | O documento e a lista de membros que este par calcula |
| POST | `/admin/adversary` | Estratégia de um par ou servidor bizantino |
| POST | `/admin/net` | Partições, perda e topologia (quem fala com quem) |
| GET | `/metrics` | Os contadores do RNF-05 |

## Modelo de dados
- **Operação:** `{ autor, predecessores, corpo, assinatura }`. O autor é a chave pública, e os predecessores são os hashes das cabeças que o autor tinha ao criar a operação. O corpo é uma edição do EC-21 ou `create`, `add(chave)` e `remove(chave)`. O id é o SHA-256 da operação inteira.
- **Em cada par:**
  - M, o conjunto de operações entregues. Só entra quem tem todos os predecessores em M, o que dá ordem causal sem vetor (artigo, seção 5.2);
  - as cabeças: as operações de M que nenhuma outra tem como predecessor;
  - as operações recebidas sem todos os predecessores, numa área pendente com limite de tamanho;
  - as cabeças da última sincronização com cada par (Etapa 3);
  - o documento e a lista de membros, calculados a partir de M.
- **Grafo, não log:** não há ordem total. Duas operações concorrentes são dois ramos, como dois commits no git que só se juntam num merge (00:28:46).

## Arquitetura alvo
```mermaid
flowchart LR
  A[Par A<br/>grafo, documento<br/>e membros] <-->|cabeças, filtro,<br/>operações assinadas| B[Par B]
  A <-->|rede local| A2[Par A2]
  B <-->|internet| R[Servidor de retransmissão<br/>sem confiança]
  C[Par C<br/>talvez bizantino] <--> R
  D[Par D] <--> R
  A -.->|operações que não comutam,<br/>Etapa 5| K[Serviço de consenso<br/>do EC-27]
```

## Plano de implementação incremental

**Etapa 1 — O EC-21 com um par que mente** (00:05:12 – 00:07:04; 00:12:35 – 00:14:59)
- Sincronização entre pares, como no EC-21: cada operação é `(origem, seq)` com o vetor de dependências. Dois pares trocam vetores e mandam o que falta (00:13:22). Sem servidor confiável: os pares conversam direto ou por um servidor que só repassa.
- **Mostrar:**
  - **equivocação** (00:13:54): C manda a A a operação (C, 1) "preço: 300 mil" e a B a operação (C, 1) "preço: 350 mil". A e B sincronizam, veem o mesmo vetor e concluem que estão iguais (00:14:28). O contrato fica com dois preços para sempre (00:06:10);
  - **forja:** sem assinatura, C manda uma operação com origem A, e todos aceitam;
  - **servidor que mente:** o servidor de retransmissão entrega uma versão a cada grupo;
  - **mais pares não resolvem:** com 10 pares honestos e um mentiroso, a equivocação passa do mesmo jeito. O problema é o resumo.
- Verificador: depois de cada cenário, comparar o hash do documento entre os pares corretos.

**Etapa 2 — Operações assinadas e grafo de hashes** (00:15:07 – 00:17:59; artigo, seções 4 e 5.2)
- Cada operação é assinada pelo autor (00:26:16) e leva os hashes das cabeças que ele tinha (00:16:46). O id é o hash. Um par só entrega uma operação depois de entregar todos os predecessores. Assinatura inválida, ou predecessor que nunca chega, e a operação não entra.
- **Reconciliação** (00:16:54): os pares trocam as cabeças. Quem não conhece uma cabeça pede o conteúdo (`needs`). A resposta traz a operação, e o pedido anda para trás pelos predecessores até achar o que os dois têm.
- **Ids do CRDT:** no EC-21, um caractere é identificado por (contador, par). Um par bizantino pode dar esse mesmo id a dois caracteres diferentes, um para cada par, e o texto diverge. Aqui o id passa a derivar do hash da operação. A palestra trata a análise de cada tipo de dado como outra linha de pesquisa (00:45:15).
- **Mostrar:**
  - **a equivocação vira duas operações** com hashes diferentes. Os dois pares ficam com as duas, o conflito aparece, e o CRDT o resolve como duas edições concorrentes;
  - **a forja é recusada;**
  - **o que ainda passa:** um par bizantino com timestamp de Lamport máximo vence para sempre toda disputa de um campo do mapa LWW. Todos convergem, mas para o valor dele. Convergir não é ser justo;
  - **o custo** (00:17:31): idas e voltas por sincronização com 10, 1.000 e 18 mil operações em sequência desde a última vez, e os bytes contra mandar o conjunto inteiro (00:15:40);
  - **o que o par bizantino ainda faz** (artigo, seção 5.4): mandar hashes que não existem prende para sempre a reconciliação com ele, sem mudar nada no par correto. As reconciliações com os outros seguem em paralelo;
  - **eclipse** (artigo, figura 1): dois pares corretos que só se falam através de um bizantino nunca convergem. Com os corretos conectados entre si, convergem com qualquer número de bizantinos: 30 pares, 20 deles bizantinos.

**Etapa 3 — Uma ida e volta: memória da última sincronização e filtro de Bloom** (00:18:02 – 00:19:59; artigo, seções 5.3 e 6)
- Cada par guarda, para cada par com quem sincronizou, as cabeças da última vez (00:18:09). Na próxima, monta um filtro de Bloom só com o que entrou depois disso (00:18:49), com 10 bits por elemento e 7 funções de hash (artigo, seção 6), e o manda junto com as cabeças.
- Quem recebe manda tudo o que entrou do seu lado desde a última vez e não aparece no filtro, mais as sucessoras dessas operações. Se uma operação falta do outro lado, as que dependem dela também faltam. Os falsos positivos que sobram voltam ao protocolo da Etapa 2 (00:19:12).
- Implementar o filtro de Bloom, não importar.
- **Mostrar:**
  - idas e voltas e bytes por sincronização contra a Etapa 2, com intervalos crescentes entre sincronizações, como no experimento do artigo (seção 6);
  - a distribuição das idas e voltas. O artigo mede 96,7% em uma;
  - um filtro corrompido por um par bizantino só muda o que o par correto manda de volta, nunca o que ele guarda (artigo, seção 5.3).
- **O problema que fica:** qualquer chave conhecida escreve no documento. Um telefone roubado continua editando, e não há como tirar ninguém (00:22:45).

**Etapa 4 — Lista de acesso sem servidor** (00:20:07 – 00:36:21)
- Três operações assinadas (00:26:00), no mesmo grafo e com predecessores (00:27:41):
  - `create`: o criador vira administrador;
  - `add(chave)` e `remove(chave)`: só um administrador faz (00:24:23).

  Edições do documento passam a valer só se o autor era membro.
- **Membros como função do grafo** (00:26:37): cada par calcula a lista sozinho, a partir das operações que tem. A regra da palestra, "adicionados e não removidos" (00:21:43), refinada pela causalidade:
  - uma operação vale se o autor era membro no ponto do grafo em que ela foi feita, isto é, segundo os predecessores dela;
  - quem foi adicionado por alguém que depois saiu continua, porque a adição veio antes da remoção (Dave, 00:30:20);
  - uma operação do removido que seja concorrente com a própria remoção não vale (00:33:53). O adversário pode escolher predecessores antigos e fingir que agiu antes (00:33:04), e o grafo não tem como distinguir.
- Testes dirigidos com os cenários da palestra: as adições concorrentes de Carol e Dave (00:28:38), a remoção de Bob com dois predecessores (00:29:32) e o telefone comprometido de Bob adicionando C (00:32:32).
- **Mostrar a remoção mútua** (00:34:18): A remove B e B remove A, concorrentes, num grupo com C e D. Aplicando na ordem de chegada, C e D terminam com listas diferentes (00:35:03). Rodar 1.000 históricos aleatórios, entregues em ordens diferentes, e contar as divergências.
- **Implementar as saídas da palestra, cada uma com o teste que a derruba:**
  - **maior timestamp vence** (00:36:37): o adversário usa o maior inteiro e ganha sempre;
  - **remover os dois** (00:37:00): converge, mas um adversário com uma chave tira todo mundo, um por um;
  - **não remover nenhum** (00:37:31): converge, mas o telefone roubado anula a própria remoção para sempre;
  - **senioridade** (00:40:02): o criador tem senioridade 1, e quem um membro de senioridade i adiciona tem i + 1. Na remoção mútua, vence o mais antigo. Os empates se resolvem pelo hash da operação que adicionou cada um, que o adicionado não controla, porque ela existe antes dele (00:40:41). Converge e resiste ao adversário comum, mas o mais antigo não pode ser removido contra a vontade (00:41:11). O teste rouba a chave do criador.
- Verificador: em todo histórico aleatório, pares com as mesmas operações têm a mesma lista. Para cada regra, uma tabela no `NOTES.md` com os ataques que ela aguenta.

**Etapa 5 — O que dá para garantir sem consenso** (artigo, seções 2.2, 3 e 5.5; 00:07:28, 00:11:47, 00:38:10 – 00:44:26)
- **I-confluência** (artigo, seção 2.2): um conjunto de operações preserva um invariante sem coordenação se duas delas, concorrentes e cada uma válida sozinha, continuam válidas juntas. O teorema (seção 3.2): com qualquer número de pares bizantinos, dá para garantir convergência e invariantes se e só se as operações forem I-confluentes.
- **Mostrar** três invariantes no contrato (artigo, tabela 1):
  - **orçamento da reforma, que não pode ficar negativo:** dois pares, offline, gastam cada um o que resta. Cada gasto é válido sozinho, e juntos deixam o saldo negativo. É o gasto duplo da criptomoeda (00:07:28), e nenhum algoritmo sem coordenação evita (seção 3.3);
  - **nome de seção único:** dois pares criam a seção "Preço" ao mesmo tempo. Fica seguro se o identificador vier do hash da operação, e não do texto digitado;
  - **apagar uma cláusula que outra referencia:** inseguro se a referência pode chegar concorrente.
- **Checar ao entregar** (artigo, seção 5.5): um par correto pode nunca gerar operações inseguras, mas um bizantino gera. Cada par recusa, ao entregar, as operações inseguras para algum invariante. A decisão depende só da operação e dos invariantes, nunca do estado local, e por isso todos os pares corretos decidem igual.
- **O híbrido** (seção 3.3): o que não é I-confluente vai a um serviço de consenso, e o resto continua sem coordenação. Aqui, o gasto do orçamento vai ao diretório do EC-27, ou a um serviço de consenso simples se o EC-27 não foi feito.
  - **medir:** a fração das operações que precisa do consenso;
  - **mostrar:** o que acontece com quem está offline. As edições continuam e os gastos esperam.
- **A remoção mútua pelo mesmo caminho:** o serviço de consenso decide qual das duas remoções vale. Converge e permite remover qualquer um, mas é o servidor confiável que a palestra rejeita (00:38:10), só que tolerando f mentirosos. Discutir no `NOTES.md`: quem está offline não remove ninguém, e decidir por ordem de chegada não favorece o honesto (00:38:27).
- **Só discutir:**
  - **votação** (00:41:42): o ataque Sybil (00:41:57) e a dependência circular (00:42:14), já que quem vota são os membros, e a votação decide quem é membro;
  - **o híbrido com k de n administradores** (00:43:27): a palestra diz que manter o segredo compartilhado em dia com a lista é o mesmo problema (00:44:01).

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa. Os cenários da palestra são testes dirigidos.
- [ ] Etapa 1: o teste da equivocação deixa dois pares com documentos diferentes e vetores iguais, e a forja é aceita.
- [ ] Etapa 2: o mesmo teste termina com os dois pares iguais, e a forja é recusada. 30 pares com 20 bizantinos convergem quando os corretos estão conectados, e o teste de eclipse mostra o contrário. O `NOTES.md` traz as idas e voltas por tamanho do atraso.
- [ ] Etapa 3: a média de idas e voltas cumpre o RNF-01 e a sobrecarga cumpre o RNF-02. Um filtro corrompido não muda o estado.
- [ ] Etapa 4: os cenários da palestra dão as listas que ela descreve. Os 1.000 históricos com remoção mútua divergem com a ordem de chegada e convergem com senioridade. O `NOTES.md` traz a tabela de ataques por regra.
- [ ] Etapa 5: o gasto duplo do orçamento acontece sem consenso e não acontece com o híbrido. Operações inseguras de um par bizantino são recusadas por todos os pares corretos.
- [ ] Caos: 30 minutos de partições, pares bizantinos com estratégias variadas e edições contínuas terminam com todos os pares corretos iguais.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Equivocação:** divergências em 1.000 cenários, com vetor de versão e com grafo de hashes.
2. **Custo da reconciliação:** idas e voltas e bytes por sincronização mandando tudo, com o grafo puro e com o filtro, para sincronizações a cada 1 s, 1 min e 1 h.
3. **Tamanho do filtro:** falsos positivos, idas e voltas e bytes com 5, 10 e 20 bits por elemento.
4. **Quantos bizantinos:** convergência com 1, 10 e 20 de 30 pares bizantinos, e o eclipse com topologias aleatórias em que cada par fala com 2, 3 ou 5 outros.
5. **Remoção mútua:** divergência e ataques que cada regra aguenta.
6. **Custo por operação:** bytes de assinatura e predecessores contra os bytes de texto, digitando uma operação por tecla e agrupando por palavra.
7. **Híbrido:** fração das operações que vão ao consenso e latência delas, com os pares online e offline.

## Perguntas para reflexão
- Por que um vetor de versão é um resumo seguro entre honestos e inútil com um mentiroso? O que o hash garante que o contador não garante?
- O EC-27 precisa de 3f + 1 réplicas. Por que aqui não há limite? Do que este EC abre mão para ter isso?
- Um adversário cria 10 mil identidades (00:41:57). O que isso quebra aqui? O que quebraria no EC-27 se qualquer um pudesse entrar no grupo?
- Um par bizantino pode prender uma reconciliação para sempre. Por que isso não é um problema de segurança? Quando vira um problema de disponibilidade?
- O mapa LWW converge mesmo com um par que usa o timestamp máximo. Isso é aceitável num contrato?
- Por que "adicionados e não removidos" não basta, e por que a causalidade precisa entrar na regra?
- O adversário finge que agiu antes (00:33:04). Que informação faltaria para distinguir uma data retroativa de uma concorrência de verdade, e quem poderia fornecê-la?
- Qual regra de remoção mútua você usaria num time de 10 pessoas? E numa empresa de 10 mil?
- A palestra chama a blockchain de exatamente o modelo errado para colaboração (00:07:21). Em que parte deste EC um serviço com ordem total é o modelo certo?
- O artigo diz que a maioria das transações e dos invariantes do benchmark TPC-C é I-confluente (seção 3.3). Num sistema que você conhece, quais operações não seriam?

## Fora de escopo
Criptografia ponta a ponta e acordo de chaves em grupo (00:04:47, 00:23:10; só discutir), papéis além de administrador (00:24:39), descoberta de pares e travessia de NAT, proof-of-work e blockchains, poda do grafo quando todos já têm uma operação (artigo, seção 5.4; só discutir), votação e segredo compartilhado k de n (só discutir), a análise de cada CRDT do EC-21 sob ataque além dos ids (00:45:15) e a própria PKI (EC-27).
