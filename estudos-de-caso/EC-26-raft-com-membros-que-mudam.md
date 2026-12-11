# EC-26 — Grupo Raft que muda de membros (tipo etcd)

- **Fonte:**
  - [vídeo 13](https://www.youtube.com/watch?v=YbZ3zDzDnrw&t=2879s) 00:47:59 – 00:58:17, aula de Raft do John Ousterhout gravada para o estudo com usuários do artigo do Raft. O começo da aula (00:00:00 – 00:47:59) cobre o que o EC-20 já implementa e serve de revisão. Confere, inclusive, com a correção da regra de commit que o EC-20 fez sobre a aula do Kleppmann: só conta a maioria para uma entrada do termo atual (00:35:43). Trechos usados aqui:
    - deduplicação procurando o id no log em 00:47:19;
    - a configuração define a maioria em 00:48:16, por que mudar em 00:48:33, de 3 para 5 em 00:49:04, duas maiorias em 00:49:29, "desconfie de uma fase só" em 00:50:00;
    - joint consensus em 00:50:24, maiorias separadas em 00:50:40, o pedido vai ao líder em 00:51:05, a configuração vale ao entrar no log em 00:51:28, commit nas duas maiorias em 00:52:09, líder eleito por C_old em 00:52:25, C_old,new confirmada em 00:52:47, C_new em 00:53:50, nenhum momento com duas decisões independentes em 00:54:23, "duas fases são fundamentais" em 00:54:46;
    - líder de qualquer das duas em 00:55:22, líder fora da nova configuração em 00:55:31, ele sai depois de confirmar C_new em 00:55:40, liderando sem fazer parte em 00:56:11, nunca há informação completa em 00:57:52.
  - [vídeo 14](https://www.youtube.com/watch?v=4r8Mz3MMivY&t=2017s), MIT 6.824 (primavera de 2020), aula 7, Raft (2). A aula não fala de troca de membros, mas cobre o que um nó novo precisa receber:
    - trocar um servidor por um vazio em 00:33:37, queda de energia no cluster inteiro em 00:34:28, o log como único registro do estado em 00:36:24;
    - replay do log inteiro depois do restart em 00:48:45, horas de replay em 00:50:39, compactação e snapshot em 00:49:56, o estado menor que o log em 00:52:19, snapshot num ponto do log em 00:53:08, snapshot mais o resto do log em 00:54:23, restart com snapshot em 00:56:39;
    - o seguidor que ficou antes do começo do log em 00:57:45, não descartar até o mais lento em 00:58:41, InstallSnapshot em 00:59:51, a quebra de modularidade em 01:00:55, snapshot velho fora de ordem em 01:02:39.
  - Onde as aulas param: o [artigo do Raft](https://raft.github.io/raft.pdf) (seções 6 e 7), a [tese do Ongaro](https://web.stanford.edu/~ouster/cgi-bin/papers/OngaroPhD.pdf) (seções 3.10, 4.1 a 4.4 e capítulo 5) e a [mensagem de 2015 na lista raft-dev](https://groups.google.com/g/raft-dev/c/t4xj6dJTP6E) sobre o bug da troca de um servidor por vez.
- **Dificuldade:** avançado
- **Relação com outros ECs:**
  - Parte do serviço do EC-20, que assume um conjunto fixo de nós. Tudo de lá entra pronto: a eleição, o log com `fsync`, a regra de commit do termo atual, o salto do seguidor atrasado, as sessões de deduplicação, a leitura por ReadIndex e os verificadores.
  - O detector do EC-25 propõe as trocas da Etapa 5, e uma política decide. O EC-25 termina mostrando por que a visão do gossip não pode decidir sozinha quem vota.
  - O EC-13 (Etapa 5) troca o primário de um banco por um monitor. Aqui se troca quem vota, e o próprio grupo decide.
  - O snapshot da Etapa 4 é o checkpoint do EC-23 (estado e posição juntos) aplicado a uma máquina de estados replicada.
- **Conceitos de system design:** configuração como entrada do log, configuração que vale ao ser anexada e não ao ser confirmada, volta à configuração anterior quando a entrada é truncada, troca direta e duas maiorias independentes, troca de um servidor por vez, maiorias que se cruzam, uma troca de cada vez, bootstrap com um servidor, o bug de 2015 e o no-op do novo líder, número par de votantes, membro não votante (aprendiz), rodadas de alcance, abortar a entrada de quem não alcança, compactação do log, snapshot (último índice e termo incluídos, configuração e sessões), copy-on-write, quando fazer snapshot, InstallSnapshot em pedaços, snapshot velho fora de ordem, remoção do líder, transferência de liderança (`TimeoutNow`), servidor removido que atrapalha, Pre-Vote, pedido de voto ignorado enquanto há líder, troca automática com tamanho desejado, adicionar antes de remover, joint consensus (C_old,new)

## Objetivo de aprendizado
Trocar os membros de um grupo Raft sem parar o serviço e sem nunca ter dois líderes no mesmo termo. Três lições:
- A configuração define o que é maioria (00:48:16). Trocá-la é uma decisão como as outras e passa pelo log. Trocar nó a nó, cada um no seu tempo, abre uma janela com duas maiorias que não se cruzam (00:49:29).
- Há dois jeitos seguros. Um servidor por vez é seguro porque as maiorias de antes e de depois sempre se cruzam (tese, seção 4.1). A joint consensus da aula exige as duas maiorias ao mesmo tempo (00:50:40). O primeiro é mais simples, mas teve um bug achado depois da tese.
- Trocar membros é sobretudo um problema de disponibilidade. O nó novo chega vazio, o nó removido continua pedindo votos, e o líder pode ser quem sai. Um nó vazio só alcança os outros se alguém mandar o estado inteiro, e com o log compactado isso exige snapshot (aula do MIT, 00:57:45).

## Contexto
O serviço de coordenação do EC-20, meses depois, em produção. Máquinas morrem e precisam ser trocadas (00:48:33). O cluster cresce de 3 para 5 nós para tolerar duas falhas. Uma zona precisa ser esvaziada. O log não para de crescer. A aula do MIT lembra que pôr um servidor novo e vazio no lugar de um que perdeu o disco é vital (00:33:46), e que isso é um problema diferente de sobreviver a uma queda de energia no cluster inteiro (00:34:28).

Premissas:
- o código parte do EC-20: o nó Raft como função pura, o log com `fsync` e a máquina de estados com chave-valor, compare-and-swap, sessões e locks;
- de 1 a 7 nós em containers, com nomes estáveis;
- a configuração fica no log a partir da Etapa 2, e uma ferramenta de administração (`raftctl`) pede as trocas ao líder;
- falhas injetáveis como no EC-20, mais "disco perdido": o nó volta com o diretório vazio, como a máquina substituída da aula do MIT;
- a Etapa 5 usa o detector do EC-25. Se o EC-25 não foi feito, um detector por timeout serve.

## Requisitos funcionais
- [ ] RF-01 — Adicionar e remover servidores com o serviço no ar. Escritas e leituras linearizáveis continuam durante a troca.
- [ ] RF-02 — Nunca há dois líderes no mesmo termo, nem duas entradas diferentes confirmadas no mesmo índice (os verificadores do EC-20).
- [ ] RF-03 — Um servidor novo, de disco vazio, entra sem deixar o cluster sem commit por mais que um timeout de eleição.
- [ ] RF-04 — Remover o líder funciona: ele passa a liderança ou sai depois de confirmar a nova configuração.
- [ ] RF-05 — Um servidor removido e ainda ligado não derruba o líder da nova configuração.
- [ ] RF-06 — O log é compactado por snapshot. Restart e entrada de nó novo partem do snapshot em vez de reaplicar o log inteiro.
- [ ] RF-07 — (Etapa 5) Um votante morto é substituído automaticamente, mantendo um tamanho desejado de votantes e sem nunca encolher o grupo abaixo do mínimo da política.
- [ ] RF-08 — (Etapa 5) Troca arbitrária de configuração (vários servidores de uma vez) por joint consensus.

## Requisitos não funcionais
- RNF-01 — Segurança: os verificadores de logs e de linearizabilidade do EC-20 passam depois de cada rodada de caos com trocas de membros no meio.
- RNF-02 — Disponibilidade: durante uma troca com o cluster saudável, nenhum intervalo sem commit maior que um timeout de eleição. É a meta da tese (seção 4.2.1), porque os clientes já precisam tolerar intervalos desse tamanho quando um líder cai.
- RNF-03 — Restart com 1 milhão de chaves em menos de 10 s a partir do snapshot (premissa de laboratório), comparado com o tempo medido do replay do log inteiro.
- RNF-04 — O snapshot não para as escritas: o p99 de escrita durante um snapshot fica em no máximo 2 vezes o normal.
- RNF-05 — Tudo mensurável: configuração atual e se está confirmada, aprendizes e quanto falta para cada um alcançar, rodadas de alcance, trocas abortadas, pedidos de voto ignorados por haver líder, tamanho do log e do snapshot, e bytes enviados por InstallSnapshot.

## Estimativas de capacidade
- **Troca direta** (00:49:04; tese, figura 4.2): de 3 para 5 nós, S1 e S2 ainda usam C_old e formam maioria dela (2 de 3). S3, S4 e S5 já usam C_new e formam maioria dela (3 de 5). As duas maiorias não têm ninguém em comum, e cada uma elege seu líder no mesmo termo.
- **Um servidor por vez:** a maioria de n nós tem ⌊n/2⌋ + 1 membros, e a de n + 1 tem ⌊(n + 1)/2⌋ + 1. Somadas, dão n + 2, mas só existem n + 1 servidores, então pelo menos um está nas duas. Adicionando dois de uma vez, de 3 para 5: 2 + 3 = 5 nós em 5 servidores, e as maiorias podem ser disjuntas.
- **Número par** (do EC-20): 4 nós toleram uma falha, como 3. Crescer de 3 para 5 um a um passa por 4, e enquanto isso o quórum é 3: cada escrita espera o segundo seguidor mais rápido, e não o primeiro.
- **Nó novo vazio** (tese, figura 4.4): com 3 nós e S4 vazio, o quórum vira 3 de 4. Se S3 cai enquanto S4 alcança, só S1 e S2 têm o log, e nada é confirmado até S4 chegar. Com 1 GB de log a 100 MB/s, são ~10 s sem commit, bem mais que um timeout de eleição de 150 a 300 ms.
- **Rodadas de alcance** (tese, seção 4.2.1): cada rodada manda o que o líder tinha no início dela. Se o nó novo recebe a R bytes/s e o líder recebe escritas a w bytes/s, cada rodada dura w/R da anterior. Com R = 100 MB/s, w = 1 MB/s e 1 GB de atraso, as rodadas duram 10 s, 0,1 s e 1 ms: na terceira, o atraso já é menor que um timeout de eleição. Com w ≥ R, as rodadas não encolhem, e a troca precisa abortar. A tese espera um número fixo de rodadas (como 10) e só promove o nó se a última durar menos que um timeout de eleição.
- **Log contra estado** (aula do MIT, 00:52:19): 10⁸ escritas de 100 bytes sobre 1 milhão de chaves dão ~10 GB de log para ~100 MB de estado, 100 vezes menos. O estado é menor porque muitas entradas regravam as mesmas chaves. Reaplicar meses de log depois de um restart pode levar horas (00:50:39).
- **Quando fazer snapshot** (artigo, seção 7): quando o log passa de um tamanho fixo, bem maior que o snapshot. Com o limite em 4 vezes o tamanho do snapshot, cada snapshot grava S bytes a cada 4S bytes de log, um custo extra de ~25% sobre o que o log já grava.
- **Esperar o mais lento** (00:58:41): não descartar o log antes de todos os seguidores o terem evita o InstallSnapshot, mas um seguidor fora por uma semana trava a compactação. Com 1.000 escritas/s de 100 bytes, uma semana são ~6 × 10⁸ entradas, ~60 GB de log guardados por causa de um nó (00:59:20).
- **Servidor que atrapalha** (tese, seção 4.2.3): com timeout de eleição de 150 a 300 ms, um removido ainda ligado estoura o timeout várias vezes por segundo. Cada pedido de voto com termo maior derruba o líder, e o cluster passa a maior parte do tempo em eleição.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/admin/members` | `{ id, addr, voter }`. Com `voter: false`, entra como aprendiz (Etapa 3) |
| POST | `/admin/members/{id}/promote` | Aprendiz → votante. Recusa se ele não alcançou |
| DELETE | `/admin/members/{id}` | Remove um servidor |
| PUT | `/admin/config` | Etapa 5: troca arbitrária `{ voters: [...] }` por joint consensus |
| POST | `/admin/transfer-leadership` | `{ to }`, com `TimeoutNow` |
| POST | `/admin/snapshot` | Força um snapshot |
| GET | `/admin/state` | O do EC-20, mais a configuração atual, se está confirmada, os aprendizes e o progresso de cada um |
| POST | `/raft/message` | As mensagens do EC-20, mais `InstallSnapshot` e `TimeoutNow` |
| GET, PUT, DELETE, POST | `/kv/...`, `/locks/...` | As do EC-20 |
| GET | `/metrics` | Os contadores do RNF-05 |

## Modelo de dados
- **No log:** entradas de configuração `{ type: config, voters: [...], learners: [...] }`. Na Etapa 5, também `{ type: joint, old: [...], new: [...] }`. Cada nó usa a última configuração do seu log, confirmada ou não (artigo, seção 6; aula, 00:51:28). Se essa entrada for truncada, o nó volta à configuração anterior (tese, seção 4.1).
- **Snapshot no disco:** `{ last_included_index, last_included_term, config, kv, sessions, locks }`. A configuração vai junto para que um nó restaurado saiba quem vota (artigo, seção 7). As sessões vão junto para que a deduplicação do EC-20 sobreviva à compactação.
- **Em memória, no líder:** `nextIndex` e `matchIndex` de cada membro, aprendizes incluídos, e o estado das rodadas de alcance.
- **Em memória, em cada nó:** o instante (no relógio monotônico) em que ouviu o líder pela última vez, para a regra dos pedidos de voto da Etapa 5.

## Arquitetura alvo
```mermaid
flowchart LR
  ADM[raftctl ou a política<br/>da Etapa 5] -->|adicionar, promover, remover| L[Líder]
  L -->|AppendEntries| F1[Votante]
  L -->|AppendEntries| F2[Votante]
  L -->|InstallSnapshot,<br/>depois AppendEntries| N[Aprendiz<br/>de disco vazio]
  L --> LOG[(Log com entradas<br/>de configuração)]
  L --> SNAP[(Snapshot: estado,<br/>sessões e configuração)]
  R[Removido, ainda ligado] -.->|RequestVote ignorado| F1
  G[Detector do EC-25] -.->|votante morto| ADM
```

## Plano de implementação incremental

**Etapa 1 — Configuração em arquivo e troca direta** (aula, 00:47:59 – 00:50:24; artigo, começo da seção 6)
- A configuração vem de um arquivo em cada nó, como no EC-20. Dois jeitos de ir de 3 para 5 nós:
  - **parar tudo** (artigo, seção 6): parar os 3, editar os arquivos e subir os 5. Medir o tempo sem serviço;
  - **troca direta, nó a nó:** editar o arquivo e reiniciar um nó por vez, com o serviço no ar.
- **Mostrar** o caso da aula (00:49:04) num teste dirigido sobre a função pura:
  1. S1 e S2 ainda usam {S1, S2, S3}; S3, S4 e S5 já usam {S1, …, S5};
  2. S1 é eleito no termo T com os votos de S1 e S2, maioria de C_old;
  3. S3 é eleito no mesmo termo T com os votos de S3, S4 e S5, maioria de C_new;
  4. cada líder confirma uma entrada diferente no mesmo índice.

  O verificador do EC-20 acusa as duas.

**Etapa 2 — Configuração no log, um servidor por vez** (tese, seções 4.1 e 4.4; mensagem de 2015)
- A configuração vira entrada do log. O líder recebe "adicionar S4", anexa C_new = C_old + S4 e a replica como qualquer outra entrada. As regras da tese (seção 4.1):
  - cada nó usa a última configuração do seu log, mesmo antes do commit (aula, 00:51:28), e volta à anterior se ela for truncada;
  - uma troca de cada vez: a próxima só começa depois que C_new foi confirmada;
  - um nó aceita `AppendEntries` de um líder que não está na sua configuração, e vota num candidato que também não está. Sem isso, um nó novo nunca receberia o log;
  - um servidor que não está na própria configuração não conta o próprio voto.
- **Bootstrap** (tese, seção 4.4): o primeiro nó começa com uma configuração só com ele, que ele mesmo confirma. Os outros sobem vazios e entram por "adicionar". O arquivo de configuração deixa de existir.
- **Por que é seguro:** as maiorias antes e depois de adicionar ou remover um servidor sempre se cruzam (as estimativas). Então, quando muda um servidor só, trocar direto é seguro.
- **A aula diz que não dá** (00:54:46): qualquer algoritmo de consenso precisaria de duas fases para mudar a configuração. Vale para trocas arbitrárias. A tese mostra que, restringindo a um servidor por vez, a fase intermediária some. O preço apareceu depois.
- **O bug de 2015:** num cluster de 4, duas trocas pedidas a líderes de termos diferentes quebram a sobreposição. O cenário da mensagem, num teste dirigido:
  1. S1, líder no termo 1, anexa D = {S1, …, S5} (adiciona S5), replica só em S5 e sai do ar;
  2. S2 é eleito no termo 2 com S2, S3 e S4 (3 de 4 da configuração antiga), anexa E = {S2, S3, S4} (remove S1) e a confirma com S3 (2 de 3 em E);
  3. S1 volta e é eleito no termo 3 com S1, S4 e S5 (3 de 5 em D). O log dele não tem E;
  4. S1 replica D para todos e apaga E, que estava confirmada.

  A correção proposta na mensagem: o líder só anexa uma configuração nova depois de confirmar uma entrada do próprio termo, na prática um no-op logo depois de eleito. Com o no-op do termo 2 confirmado em S2, S3 e S4, nenhum deles vota mais em S1, cujo log termina no termo 1. É a mesma ideia da regra de commit do EC-20 (Etapa 3). Com a flag `NOOP_BEFORE_CONFIG` desligada, o teste perde a entrada confirmada; ligada, passa.
- **Mostrar** o custo do número par: latência de escrita com 3, 4 e 5 votantes.

**Etapa 3 — Nó novo: aprendiz e rodadas de alcance** (artigo, seção 6; tese, seção 4.2.1; aula do MIT, 00:33:37 – 00:35:31)
- A aula do Ousterhout não trata deste problema; o artigo e a tese tratam.
- **Mostrar** os dois casos da tese (figura 4.4), com 1 milhão de entradas no log:
  - adicionar S4 vazio como votante e derrubar S3 logo depois: medir o tempo sem commit até S4 alcançar;
  - adicionar S4, S5 e S6 em sequência rápida: o commit da entrada que adiciona S6 precisa de 4 dos 6 logs, e 3 deles estão vazios.
- **Aprendiz** (artigo, seção 6): o nó entra como não votante. O líder replica para ele, mas ele não conta para maioria nem vota.
- **Rodadas** (tese, seção 4.2.1): cada rodada manda o que o líder tinha no início dela. Depois de no máximo 10 rodadas, se a última durou menos que um timeout de eleição, o líder promove o aprendiz com uma troca de um servidor, como na Etapa 2. Senão, aborta com erro, e o pedido pode ser repetido.
- **Abortar é essencial** (tese, seção 4.2.1): o primeiro pedido de troca do autor da tese tinha uma porta errada, e o sistema abortou em vez de pôr no quórum um nó que não existe. Testar o mesmo caso.
- **O primeiro passo:** descobrir que o log do nó novo está vazio. Com o recuo de uma entrada, são 1 milhão de idas e voltas. Com o tamanho do log na resposta (o salto do EC-20, Etapa 3), é uma só (tese, seção 4.2.1).
- **Mostrar:** tempo sem commit ao adicionar um nó, com e sem aprendiz, e número e duração das rodadas com escrita de fundo a 10%, 50% e 120% da banda de replicação. Com 120%, a troca deve abortar.
- **O problema que fica:** o log cresce sem limite, e um restart reaplica tudo.

**Etapa 4 — Snapshot, compactação e InstallSnapshot** (aula do MIT, 00:48:45 – 01:04:07; artigo, seção 7; tese, capítulo 5)
- **Mostrar o problema** (00:48:45, 00:50:39): 10⁷ escritas sobre 10⁶ chaves. Medir o tamanho do log, o do estado e o tempo de restart reaplicando o log inteiro.
- **Snapshot** (00:53:08): quando o log passa de 4 vezes o tamanho do último snapshot, a máquina de estados grava o seu estado até um índice já aplicado. O snapshot leva o índice e o termo da última entrada incluída e a configuração naquele ponto (artigo, seção 7). Depois, o log até ali é descartado (00:54:23). No restart, o nó carrega o snapshot e reaplica só o resto do log (00:56:39).
- **O que vai no snapshot além do chave-valor:** as sessões de deduplicação do EC-20, os locks e a configuração. A aula do Ousterhout deduplica procurando o id do comando no log (00:47:19). Com o log compactado, a busca não acha mais nada, e um retry é aplicado duas vezes. Teste dirigido: um comando confirmado, um snapshot que descarta a entrada dele, e o retry do cliente.
- **Snapshot sem parar as escritas** (artigo, seção 7): copy-on-write, com `fork()` do processo ou com uma estrutura de dados imutável. Medir o p99 de escrita durante o snapshot, com e sem copy-on-write (RNF-04).
- **InstallSnapshot** (00:59:51; artigo, figura 13): quando o `nextIndex` de um seguidor cai antes do começo do log, o líder manda o snapshot em pedaços, em ordem. Cada pedaço é um sinal de vida e reinicia o timer de eleição do seguidor. No último pedaço, o seguidor:
  - guarda as entradas depois do snapshot, se tem uma entrada com o mesmo índice e termo da última incluída;
  - senão, descarta o log inteiro;
  - e recarrega a máquina de estados e a configuração a partir do snapshot.

  Um snapshot mais velho que o que o seguidor já tem, chegando fora de ordem, é ignorado (01:02:39).
- **Alternativa descartada** (00:58:41): só descartar o log quando todos os seguidores o tiverem. Medir quanto log fica preso com um seguidor fora por 1 hora sob carga.
- **Mostrar:** refazer a entrada de nó da Etapa 3 com o log compactado. O aprendiz recebe o snapshot e depois o resto do log. Comparar com a entrada pelo log inteiro.

**Etapa 5 — Saída, servidores que atrapalham, troca automática e joint consensus** (aula, 00:50:24 – 00:56:29; artigo, seção 6; tese, seções 3.10, 4.2.2, 4.2.3 e 4.4)
- **Remover o líder**, dois jeitos, medindo o tempo sem escrita em cada um:
  - o da aula (00:55:31) e do artigo: o líder continua liderando sem contar o próprio voto até confirmar C_new, e só então sai (00:55:40). Ele não pode sair antes: ao remover um líder de um cluster de 2, ele ainda é necessário até ali (tese, figura 4.6);
  - **transferência de liderança** (tese, seção 3.10): o líder para de aceitar pedidos, deixa o alvo em dia e manda `TimeoutNow`. O alvo começa uma eleição na hora. Se ela não terminar em um timeout de eleição, o líder volta a aceitar pedidos.
- **Servidor removido que atrapalha** (artigo, seção 6; tese, seção 4.2.3): o removido não recebe mais heartbeat, estoura o timeout, sobe o termo e pede votos. O líder da nova configuração vê o termo maior e cai, e isso se repete a cada timeout.
  - **mostrar:** remover S1 de um cluster de 4 sem desligá-lo e medir as eleições por minuto e o tempo sem commit;
  - **o Pre-Vote não resolve** (tese, figura 4.7): antes de subir o termo, o candidato pergunta se ganharia. Mas S1 tem o log tão em dia quanto a maioria e passa na pré-votação. Implementar o Pre-Vote e reproduzir o cenário;
  - **correção** (artigo, seção 6): quem ouviu o líder há menos que o timeout mínimo de eleição ignora o pedido de voto, sem atualizar o termo. O pedido que vem de uma transferência de liderança leva uma flag que fura a regra (tese, seção 4.2.3).
- **Troca automática** (tese, seção 4.4): a política recebe do detector do EC-25 a notícia de que um votante morreu e mantém o tamanho desejado de votantes (3 ou 5) com os nós de reserva disponíveis. Ela põe o substituto como aprendiz, promove quando ele alcança, e só então remove o morto. Na troca planejada, com todos vivos, a tese recomenda a mesma ordem: adicionar antes de remover mantém a tolerância a uma falha durante toda a troca, e remover antes deixa um grupo de 2, que não tolera nenhuma.
  - **mostrar o risco** que a tese aponta: sem tamanho mínimo, a remoção automática encolhe o grupo. Com o nó lento do EC-25 gerando falsos positivos, um grupo de 3 vai a 2 e depois a 1, todos os nós ainda vivos;
  - medir as substituições desnecessárias por hora com o nó lento, com e sem o Lifeguard no detector, e quantos bytes de snapshot cada uma custa.
- **Joint consensus** (aula, 00:50:24 – 00:54:38; artigo, seção 6): para quando um servidor por vez não serve. Caso: 3 votantes em 3 zonas, {a1, b1, c1}, e b1 precisa ser trocado por b2, na mesma zona.
  - adicionar antes: {a1, b1, c1, b2}, quórum 3. Se a zona b cai, sobram 2 de 4, e não há quórum;
  - remover antes: {a1, c1}, quórum 2. Qualquer falha para tudo;
  - joint: {a1, b1, c1} e {a1, b2, c1}, com maioria em cada uma. Se a zona b cai, a1 e c1 são maioria das duas.

  Implementar como na aula: o líder anexa C_old,new, que vale ao entrar no log (00:51:28). O commit exige maioria de C_old e de C_new (00:52:09). Confirmada C_old,new, o líder anexa C_new (00:53:50), e o líder que não está em C_new sai depois de confirmá-la (00:55:40). Testes dirigidos: o líder cai logo depois de anexar C_old,new, e outro é eleito por C_old (00:52:25); e a zona b cai no meio da troca.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa. Os cenários da aula, da tese e da mensagem de 2015 são testes dirigidos sobre a função pura.
- [ ] Etapa 1: o teste da troca direta produz dois líderes no mesmo termo, e o `NOTES.md` traz o tempo sem serviço de parar tudo.
- [ ] Etapa 2: 3 → 4 → 5 → 4 → 3 com carga contínua, sem erro nos verificadores. O teste do bug de 2015 perde a entrada confirmada com `NOOP_BEFORE_CONFIG` desligada e passa com ela ligada.
- [ ] Etapa 3: com aprendiz, a entrada de um nó vazio num log de 1 milhão de entradas não deixa o cluster sem commit por mais que um timeout de eleição. Sem aprendiz, o `NOTES.md` mostra o buraco. Um endereço errado aborta a troca.
- [ ] Etapa 4: o restart a partir do snapshot cumpre o RNF-03 e é comparado com o replay. O retry depois da compactação não é aplicado duas vezes. Um nó vazio entra por InstallSnapshot.
- [ ] Etapa 5: com a regra do timeout mínimo, o removido ainda ligado não causa nenhuma eleição. Sem ela, o `NOTES.md` mostra as eleições por minuto, e o Pre-Vote sozinho não resolve o cenário da figura 4.7.
- [ ] Etapa 5: a troca de b1 por b2 com joint consensus continua disponível com a zona b fora, e a política automática nunca deixa o grupo abaixo do tamanho mínimo.
- [ ] Caos: 30 minutos de `kill -9`, partições e trocas de membros aleatórias, uma de cada vez, com carga, terminam sem violação nos verificadores.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Parar tudo vs trocar pelo log:** tempo sem serviço.
2. **Troca direta:** em quantas de 1.000 trocas aleatórias de 3 para 5, nó a nó e com partições, surgem dois líderes no mesmo termo.
3. **3, 4 e 5 votantes:** latência de escrita e falhas toleradas.
4. **Aprendiz e rodadas:** tempo sem commit e número de rodadas, com escrita de fundo a 10%, 50% e 120% da banda de replicação.
5. **Snapshot:** tamanho do log contra o do estado e tempo de restart, com replay e com snapshot, para 10⁵, 10⁶ e 10⁷ escritas.
6. **Limite do snapshot:** bytes gravados por segundo e tempo de restart, com o limite em 2, 4 e 10 vezes o tamanho do snapshot.
7. **Copy-on-write:** p99 de escrita durante o snapshot, com e sem.
8. **Remover o líder:** tempo sem escrita saindo depois do commit e com transferência de liderança.
9. **Servidor que atrapalha:** eleições por minuto sem correção, com Pre-Vote e com a regra do timeout mínimo.
10. **Troca automática:** substituições desnecessárias por hora com um nó lento, com e sem o Lifeguard no detector do EC-25, e os bytes de snapshot de cada uma.
11. **Joint consensus vs um por vez:** a troca dentro da mesma zona, com a zona caindo no meio.

## Perguntas para reflexão
- Por que a configuração vale quando entra no log, e não quando é confirmada? O que daria errado do outro jeito (tese, seção 4.1)?
- Um servidor por vez é seguro sem fase intermediária. A aula erra ao dizer que duas fases são fundamentais (00:54:46)? Onde ficaram as duas fases nessa versão?
- O bug de 2015 só aparece com trocas pedidas a líderes diferentes. Por que o no-op do novo líder o impede, e que outra regra do EC-20 tem a mesma forma?
- Por que o aprendiz não pode votar enquanto alcança, mesmo quando já tem quase tudo?
- O Pre-Vote compara logs. Por que nenhuma regra que só compara logs resolve o servidor que atrapalha (tese, seção 4.2.3)?
- A regra do timeout mínimo usa o relógio. Ela pode quebrar a segurança, ou só a vivacidade?
- O líder removido lidera um grupo do qual não faz parte (00:56:11). Por que ele não pode sair assim que anexa C_new?
- O que precisa ir no snapshot além do estado? O que acontece se a configuração ficar de fora?
- A palestra do EC-25 propõe monitorar o líder do Raft com o SWIM (00:34:48). Que trabalhos o heartbeat do Raft faz além de dizer que o líder está vivo?
- Quem deveria decidir trocar um servidor: o detector, uma política ou uma pessoa? Quanto custa cada um quando erra?

## Fora de escopo
Reconfiguração no Paxos (só comparar), réplicas não votantes servindo leitura com consistência relaxada (a tese cita o uso; só discutir), grupos espalhados por regiões, compactação incremental por log cleaning ou LSM (tese, seção 5.3; só discutir), descoberta do cluster pelo cliente quando os endereços mudam (tese, capítulo 6), troca de membros em muitos grupos Raft ao mesmo tempo (rebalanceamento de shards, como o Multi-Raft) e consenso bizantino (EC-27).
