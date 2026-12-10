# EC-22 — Log distribuído particionado (tipo Kafka)

- **Fonte:** [vídeo 9](https://www.youtube.com/watch?v=DU8o-OTeoCc&t=112s) 00:01:52 – 00:41:54 (exemplo da Copa em 00:01:52, visão geral em 00:08:09, quando usar em 00:18:41, deep dives em 00:23:43: escala em 00:24:56, tolerância a falhas em 00:32:14, erros e retries em 00:36:13, desempenho em 00:39:08, retenção em 00:40:44)
- **Dificuldade:** avançado
- **Relação com outros ECs:**
  - O EC-03 usa uma fila que apaga a mensagem quando o consumidor confirma (RabbitMQ). Aqui a mensagem fica, e quem guarda a posição é o consumidor. É essa diferença que permite reler, ter vários grupos lendo o mesmo tópico e reprocessar dias depois.
  - O EC-12 (Etapa 4) e o EC-11 usam o Kafka pronto: grupo de consumidores, chave por conversa, offset confirmado depois do banco. Este EC abre a caixa.
  - O EC-18 depende da ordem por chave. A Etapa 2 mostra de onde ela vem e quando quebra.
  - A Etapa 4 tem o mesmo problema do log do Raft (EC-20): um seguidor que divergiu precisa truncar. Quem escolhe o líder de cada partição pode ser o serviço do EC-20.
  - O EC-23 e o EC-24 usam este log como entrada.
- **Conceitos de system design:** log só de acréscimo, segmento e índice esparso, offset, tópico vs partição, chave de partição (hash mod N), remapeamento ao mudar N, partição quente, chave composta, grupo de consumidores, atribuição e rebalanceamento, commit de offset, at-most-once vs at-least-once, lag do consumidor, retenção por tempo e por tamanho, compactação por chave, réplica líder e seguidoras, ISR (réplicas em dia), high watermark, `acks`, `min.insync.replicas`, eleição suja, leader epoch, produtor idempotente (id do produtor + número de sequência), lote e compressão, page cache e zero-copy, back pressure

## Objetivo de aprendizado
Implementar um log particionado e replicado, pequeno, para entender as garantias que o Kafka dá e as que não dá. Três lições:
- A partição é a unidade de ordem e de paralelismo. A chave escolhe a partição, e mudar o número de partições espalha as chaves de novo e quebra a ordem.
- O broker não apaga o que foi lido: o consumidor guarda a posição. Reler é barato, e a semântica (perder ou duplicar) depende de quando o offset é confirmado.
- Durabilidade é uma conta entre `acks`, réplicas em dia e `min.insync.replicas`. "O Kafka não cai" (00:34:11) não sobrevive a uma réplica atrasada.

## Contexto
O exemplo do vídeo (00:01:52): um site de placar ao vivo da Copa. Cada lance (gol, cartão, substituição) é publicado por quem está no estádio e consumido por quem atualiza o site. Depois, a Copa cresce para mil seleções jogando ao mesmo tempo (00:03:05), e entram outros esportes, cada um num tópico (00:07:07). No resto da trilha, os eventos são cliques (EC-23) e visualizações (EC-24).

Premissas:
- 3 brokers em containers. Cada partição é um diretório de arquivos de segmento;
- protocolo próprio e simples (HTTP ou TCP com mensagens de tamanho prefixado), com bibliotecas de produtor e consumidor também próprias. O Kafka ou o Redpanda entram só na comparação de throughput;
- um controlador decide quem é o líder de cada partição. Pode ser um processo com lease ou o serviço Raft do EC-20 (é o que o Kafka faz com o KRaft);
- falhas injetáveis: `kill -9` em broker e consumidor, pausa (`SIGSTOP`), atraso e perda de rede entre brokers, disco lento.

## Requisitos funcionais
- [ ] RF-01 — Criar tópicos com N partições e fator de replicação R.
- [ ] RF-02 — Produzir registros (chave, valor, timestamp, headers). A resposta diz a partição e o offset.
- [ ] RF-03 — Registros com a mesma chave vão para a mesma partição e são lidos na ordem em que foram gravados.
- [ ] RF-04 — Ler uma partição a partir de qualquer offset retido.
- [ ] RF-05 — Grupos de consumidores: cada partição tem um único dono no grupo, e as partições são redistribuídas quando um consumidor entra ou sai.
- [ ] RF-06 — Commit de offset por (grupo, partição). Um consumidor que volta continua do último commit.
- [ ] RF-07 — Retenção por tempo e por tamanho, apagando segmentos inteiros. Compactação por chave nos tópicos que pedirem.
- [ ] RF-08 — Com fator 3, a morte do líder de uma partição não perde registro confirmado com `acks=all`.
- [ ] RF-09 — Um retry do produtor não grava o registro duas vezes (produtor idempotente).

## Requisitos não funcionais
- RNF-01 — Throughput medido, não suposto: registros de 100 bytes por segundo num broker, um a um e em lotes, comparados com os "10 mil por segundo por broker" do vídeo (00:27:16).
- RNF-02 — Durabilidade: com `acks=all` e `min.insync.replicas=2`, nenhum registro confirmado se perde ao matar qualquer broker.
- RNF-03 — Disponibilidade explícita: o `NOTES.md` diz o que acontece com a escrita quando as réplicas em dia ficam abaixo do mínimo, e quanto tempo uma partição fica sem líder.
- RNF-04 — Latência de ponta a ponta (produção até consumo) com p50 e p99 por configuração de `acks` e de lote.
- RNF-05 — Tudo mensurável: lag por grupo e partição, tamanho do ISR, high watermark, segmentos e bytes por partição, rebalanceamentos e tempo parado, duplicatas e perdas contadas pelo verificador.

## Estimativas de capacidade
- **Throughput por broker** (00:27:16): o vídeo sugere ~1 TB e ~10 mil mensagens por segundo por broker, como base para contas de entrevista. Para mensagens pequenas, o número de mensagens fica muito abaixo do que um log sequencial aguenta. Num benchmark de 2014, o LinkedIn chegou a 2 milhões de escritas por segundo em três máquinas comuns (~670 mil por máquina, com registros de 100 bytes). O limite de um log é o disco e a rede: 100 MB/s de escrita sequencial são 1 milhão de registros de 100 bytes por segundo. Use 10 mil por segundo como piso, nunca como teto. A Etapa 1 mede.
- **Tamanho da mensagem** (00:25:20): o vídeo diz que não há limite além do hardware. O broker tem um limite padrão de ~1 MB (`message.max.bytes`). O conselho do vídeo continua certo: o vídeo vai para o armazenamento de objetos, e o log leva só o ponteiro (00:26:34).
- **Mudar o número de partições** (00:13:09): a partição é `hash(chave) mod N`. Passar de 8 para 10 partições muda a partição de 80% das chaves; de 6 para 12, de 50%. Durante a troca, eventos da mesma partida ficam em partições diferentes e podem ser lidos fora de ordem. O vídeo manda escalar "adicionando brokers" (00:27:56), mas um broker novo não recebe partições existentes sozinho (é preciso reatribuir), e partições novas quebram a ordem por chave. Por isso o número de partições se escolhe pelo paralelismo futuro, não pelo de hoje.
- **Consumidores úteis:** no máximo um por partição em cada grupo. Com 12 partições, o 13º consumidor fica parado.
- **Retenção** (00:41:08): o padrão é 7 dias, e o vídeo acerta. `retention.bytes` vem desligado (-1, sem limite). O "1 GB" do vídeo (00:41:16) é o tamanho padrão de um segmento (`segment.bytes`), não o limite da retenção. Conta de disco: 10 mil registros/s × 1 KB × 7 dias ≈ 6 TB por réplica, ou 18 TB com fator 3.
- **Commit periódico:** o cliente Java confirma o offset a cada 5 s por padrão. A 10 mil registros por segundo numa partição, um consumidor que cai entrega até 50 mil registros de novo ao próximo dono. O vídeo diz que ele "volta exatamente de onde parou" (00:15:51); volta do último commit.
- **Fator de replicação** (00:33:31): o vídeo diz que o padrão é 3 e que o fator conta "os seguidores". O fator conta o líder (3 = líder + 2 seguidores). No Apache Kafka, o padrão do broker para tópicos criados automaticamente é 1; 3 é a recomendação para produção e o padrão dos serviços gerenciados.
- **Laboratório:** 3 brokers, 12 partições, 20 mil registros de 100 bytes por segundo e 7 dias de retenção simulados em minutos (`segment.ms` e `retention.ms` curtos).

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/topics` | `{ name, partitions, replication_factor, cleanup: delete\|compact, retention_ms, retention_bytes }` |
| GET | `/metadata?topic=` | Líder e réplicas de cada partição, para o cliente falar direto com o líder |
| POST | `/topics/{t}/partitions/{p}/records?acks=0\|1\|all` | Lote `{ producer_id, base_sequence, records: [{ key, value, ts, headers }] }` → `{ base_offset }`. O cliente escolhe a partição pela chave |
| GET | `/topics/{t}/partitions/{p}/records?offset=&max_bytes=` | Registros a partir do offset, até o high watermark |
| POST | `/groups/{g}/join`, `/groups/{g}/heartbeat`, `/groups/{g}/leave` | Entrada no grupo, sessão e atribuição de partições |
| POST | `/groups/{g}/offsets` | Commit `{ topic, partition, offset }` |
| GET | `/groups/{g}/offsets` | Offsets confirmados e lag por partição |
| POST | `/internal/replica/fetch` | O seguidor pede ao líder os registros depois do seu fim de log; a resposta leva o high watermark |
| POST | `/producers/init` | Devolve um `producer_id` (Etapa 5) |
| GET | `/metrics` | Os contadores do RNF-05 |

## Modelo de dados
- **Partição em disco:** um diretório com segmentos `<offset base>.log`, cada um com um `.index` esparso (offset → posição no arquivo, uma entrada a cada ~4 KB). O segmento ativo recebe as escritas. Os fechados são imutáveis, e a retenção apaga arquivos inteiros.
- **Lote de registros:** `{ base_offset, count, crc, producer_id, base_sequence, leader_epoch, records }`. O lote é a unidade de escrita, de compressão e de replicação.
- **Estado do líder por partição:** `leader_epoch`, ISR, high watermark e o fim de log de cada seguidor.
- **Offsets dos grupos:** um tópico interno compactado, `__consumer_offsets`, com chave `(grupo, tópico, partição)` e valor `offset`. É o próprio log guardando o estado dos consumidores, e a Etapa 5 usa a compactação nele.
- **Estado dos produtores (Etapa 5):** `producer_id → último número de sequência por partição`, refeito a partir do log quando o broker reinicia.

## Arquitetura alvo
```mermaid
flowchart LR
  P[Produtores<br/>chave → partição] -->|lotes| L1
  subgraph B1[Broker 1]
    L1[(Partição 0<br/>líder)]
  end
  subgraph B2[Broker 2]
    F1[(Partição 0<br/>seguidora)]
  end
  subgraph B3[Broker 3]
    F2[(Partição 0<br/>seguidora)]
  end
  F1 -->|fetch| L1
  F2 -->|fetch| L1
  CT[Controlador<br/>líder de cada partição] -.-> B1 & B2 & B3
  L1 -->|até o high watermark| G1[Grupo A<br/>consumidores]
  L1 --> G2[Grupo B<br/>consumidores]
  G1 -->|commit| OF[(__consumer_offsets)]
```

## Plano de implementação incremental

**Etapa 1 — Um broker e um log em disco** (00:08:13 – 00:16:41; 00:39:08 – 00:40:44)
- Uma partição como um arquivo só de acréscimo. O offset é a posição lógica do registro, e a leitura começa num offset.
- **Mostrar os problemas do arquivo único:**
  - achar o offset 9 milhões exige ler o arquivo desde o começo;
  - a retenção precisa apagar o início, e apagar o início de um arquivo é reescrevê-lo.
- **Correção:** segmentos que fecham por tamanho ou por tempo, cada um com um índice esparso. A leitura acha o segmento pelo nome, o ponto no índice e lê para a frente. A retenção apaga segmentos inteiros, e só os que já fecharam.
- **Throughput** (00:39:24 – 00:40:19): medir registros de 100 bytes por segundo em cada configuração:
  - um registro por requisição;
  - lotes por tamanho e por tempo de espera (`batch.size` e `linger.ms`);
  - lotes comprimidos;
  - `fsync` a cada lote, contra deixar no page cache e contar com as réplicas (o padrão do Kafka).

  Comparar com os 10 mil por segundo do vídeo. Na leitura, opcional: `sendfile` (zero-copy) contra ler para a memória e escrever no socket.

**Etapa 2 — Tópicos, partições e chave** (00:01:52 – 00:07:49; 00:12:01 – 00:14:11; 00:28:14 – 00:32:14)
- Tópicos com N partições espalhadas pelos 3 brokers. O produtor calcula a partição: `hash(chave) mod N` com chave (o Kafka usa murmur2), e sem chave, uma partição por lote, trocando a cada lote.
- **Mostrar a ordem** (00:03:55): sem chave, o consumidor lê de várias partições e o gol aparece antes do início do jogo. Com a chave = partida, os lances de cada jogo saem em ordem, e jogos diferentes não têm ordem entre si (00:04:52), que é o que basta.
- **O timestamp não ordena:** o vídeo diz que o timestamp do registro "determina a ordem" (00:10:43). Na partição, quem ordena é o offset, a ordem de chegada ao líder. Um produtor com o relógio atrasado grava timestamps que voltam no tempo, e o teste mostra isso.
- **Partição quente** (00:29:28): uma partida com 30% dos lances, ou o anúncio da Nike com o LeBron James (00:30:06). Medir o tamanho e o lag dessa partição contra as outras. Três correções do vídeo, cada uma com seu custo:
  - tirar a chave (00:30:22): perde a ordem;
  - chave composta, com um sufixo aleatório de 1 a 10 (00:30:48): perde a ordem entre os sufixos, e quem consome precisa juntar as dez partes;
  - back pressure no produtor (00:31:58): o produtor espera, e o evento atrasa na origem.
- **Mudar N:** passar de 8 para 10 partições com carga e contar as chaves que mudaram de partição (~80%) e os pares de lances lidos fora de ordem durante a troca. O vídeo não trata disso.

**Etapa 3 — Grupos de consumidores e offsets** (00:05:53 – 00:06:41; 00:14:29 – 00:16:00; 00:34:27 – 00:36:13)
- Um coordenador de grupo num dos brokers: entrada, heartbeat com timeout de sessão, atribuição das partições (por faixas ou alternada) e commit no `__consumer_offsets`.
- **Mostrar:** dois consumidores fora de grupo leem o mesmo gol, e a Argentina marca duas vezes (00:06:09). No grupo, cada partição tem um único dono. O vídeo descreve o Kafka "sabendo o que os outros consumidores do grupo já leram" e entregando a próxima mensagem a quem pedir (00:15:19); não é assim: cada partição pertence a um consumidor, e o offset é por partição.
- **Quando confirmar** (00:35:16): `kill -9` no consumidor no meio de um lote, em três modos:
  - confirmar antes de processar: perde (at-most-once);
  - confirmar depois de processar: duplica (at-least-once);
  - commit periódico a cada 5 s: duplica até 5 s de registros.

  Contar perdas e duplicatas em cada modo, e o custo em throughput de confirmar a cada registro.
- **Rebalanceamento:** um consumidor entra ou sai, e o grupo inteiro para enquanto as partições são redistribuídas. Medir quanto tempo o grupo fica parado, e o efeito de um consumidor pausado com `SIGSTOP` que perde a sessão e volta. Opcional: rebalanceamento incremental, em que só as partições que mudam de dono param.
- **Lag:** a diferença entre o fim do log e o offset confirmado, por partição. É o sinal de que o grupo não acompanha, e com 12 partições um 13º consumidor não ajuda.

**Etapa 4 — Replicação: líder, réplicas em dia e `acks`** (00:16:41 – 00:17:42; 00:32:14 – 00:34:27)
- Fator 3, com as réplicas de cada partição sempre em brokers diferentes. O vídeo diz que elas podem ficar "no mesmo broker ou em outro" (00:17:18); no mesmo broker, a cópia morre junto e não protege nada.
- Os seguidores pedem ao líder o que veio depois do seu fim de log. O ISR é o conjunto das réplicas em dia: as que pediram tudo recentemente. O high watermark é o maior offset que todo o ISR já tem, e o consumidor só lê até ele.
- O controlador elege um novo líder dentro do ISR quando o líder cai, e incrementa o `leader_epoch`. Um seguidor que tinha registros além do novo líder trunca o log até o ponto em que os dois concordam, como no Raft (EC-20).
- **Mostrar, matando o líder logo depois do ack:**
  - `acks=0`: o produtor nem espera;
  - `acks=1`: espera só o líder. O vídeo diz que espera "pelo menos um seguidor" (00:33:13); não espera nenhum, e os registros que só o líder tinha somem;
  - `acks=all`: espera todo o ISR, não "todos os seguidores" como diz o vídeo (00:33:05). Medir latência e perdas de cada um.
- **O ISR encolhe:** uma seguidora fica lenta e sai do ISR.
  - com `min.insync.replicas=1`, `acks=all` passa a aceitar escrita só com o líder, e a morte dele perde dados;
  - com 2, a partição recusa escrita enquanto só o líder estiver em dia. Nada se perde, mas a partição para.

  Isso é o que falta no "o Kafka não cai" (00:34:11): o cluster continua de pé, e uma partição para de aceitar escrita.
- **Eleição suja:** com todo o ISR fora, deixar uma réplica atrasada virar líder (`unclean.leader.election.enable`). A partição volta antes, e os registros que só o ISR tinha somem. Medir as duas escolhas.

**Etapa 5 — Produtor idempotente, compactação e retenção longa** (00:36:21 – 00:37:24; 00:40:44 – 00:41:54)
- **Mostrar:** com 20% das respostas perdidas e retry no produtor (cinco tentativas, 100 ms entre elas, como no vídeo, 00:36:51), contar os registros gravados duas vezes.
- **Produtor idempotente** (00:37:08): o broker dá um `producer_id`, e cada lote leva um número de sequência por partição. O broker recusa uma sequência já gravada e não aceita buracos. Desde o Kafka 3.0, isso vem ligado por padrão. Mostrar o limite: o produtor reinicia, ganha outro `producer_id`, e o retry de um lote antigo duplica de novo. Sem um id de transação estável, a idempotência vale só durante a vida do produtor.
- **Compactação:** num tópico compactado, um processo reescreve os segmentos antigos guardando só o último valor de cada chave, e um valor nulo (tombstone) apaga a chave. O `__consumer_offsets` da Etapa 3 é o exemplo. Medir o tamanho antes e depois, e o que um consumidor novo lê.
- **Retenção longa e replay** (00:41:33): um grupo novo relê os 7 dias retidos para refazer um resultado. Medir o tempo de replay e o efeito no lag dos grupos que estão em dia (a leitura de dados antigos sai do disco, não do page cache).
- **Opcional — transações:** consumir, transformar e produzir em outro tópico, com o commit do offset de entrada na mesma transação. É o "exactly-once dentro do broker" que o EC-18 deixou de fora.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa, com os brokers reais do compose.
- [ ] Etapa 1: o `NOTES.md` traz o throughput de cada configuração e a comparação com os 10 mil por segundo do vídeo. Com retenção curta, os segmentos antigos somem, e a leitura num offset retido funciona.
- [ ] Etapa 2: com a chave = partida, zero lances fora de ordem por partida. O teste da troca de 8 para 10 partições conta as chaves remapeadas e os pares fora de ordem.
- [ ] Etapa 3: o verificador conta perdas e duplicatas por modo de commit depois de `kill -9`, e o `NOTES.md` traz o tempo parado no rebalanceamento.
- [ ] Etapa 4: com `acks=all` e `min.insync.replicas=2`, matar qualquer broker em qualquer momento não perde registro confirmado. Com `acks=1`, o teste mostra a perda.
- [ ] Etapa 4: com o ISR abaixo do mínimo, a escrita é recusada, e o `NOTES.md` mede quanto tempo a partição fica sem aceitar escrita.
- [ ] Etapa 5: com retries e respostas perdidas, zero duplicatas com o produtor idempotente. O teste de reinício do produtor reproduz a duplicata.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Throughput:** registros por segundo por tamanho de registro (100 B, 1 KB, 100 KB), um a um, em lotes e com compressão.
2. **`fsync`:** latência e throughput com `fsync` por lote e sem `fsync`, e o que se perde em cada caso ao matar o broker com `kill -9` e ao derrubar o container inteiro.
3. **Partição quente:** lag e p99 com uma chave recebendo 10%, 30% e 50% dos eventos, e o efeito de cada correção.
4. **Mudança de N:** chaves remapeadas e eventos fora de ordem de 8 para 10, de 8 para 16 e de 12 para 13 partições.
5. **Commit:** perdas, duplicatas e throughput por modo de commit.
6. **Rebalanceamento:** tempo parado com 3, 6 e 12 consumidores, e com consumidores pausados.
7. **`acks`:** p50 e p99 de produção e perdas ao matar o líder, para `0`, `1` e `all`.
8. **ISR:** disponibilidade de escrita e perdas com `min.insync.replicas` 1 e 2, com e sem eleição suja.
9. **Replay:** tempo para reler 7 dias e impacto nos grupos em dia.
10. **(Opcional) Comparação:** o mesmo throughput no Kafka ou no Redpanda, com a mesma máquina.

## Perguntas para reflexão
- Fila que apaga ao confirmar (EC-03) ou log retido: quando cada um é a escolha certa?
- Por que a ordem é garantida só dentro da partição, e por que isso basta na maioria dos casos?
- Como escolher o número de partições sabendo que mudá-lo depois quebra a ordem por chave?
- Commit antes ou depois de processar: o que custa cada erro no seu sistema?
- `acks=all` com `min.insync.replicas=1` é seguro? Em que situação ele vira `acks=1`?
- Eleição suja: quando você prefere voltar rápido perdendo dados?
- O que o produtor idempotente garante, e o que ele não garante depois de um reinício?
- Se o Kafka é "um log", por que o banco de dados não é um? (O WAL do Postgres e o CDC do EC-11 são a mesma ideia.)

## Fora de escopo
Mudança de membros do cluster e reatribuição automática de partições, réplicas por rack ou zona, armazenamento em camadas (segmentos antigos no armazenamento de objetos), leitura em seguidoras, registro de schemas, Kafka Streams e ksqlDB, ACL e TLS, retry de consumidor com tópicos de retry e DLQ (00:37:24 – 00:39:08; o EC-03 e o EC-18 já fazem, com filas), SQS como alternativa (só discutir, 00:38:05) e serviços gerenciados (00:28:46).
