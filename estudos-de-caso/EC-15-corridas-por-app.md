# EC-15 — Corridas por app (tipo Uber)

- **Fonte:** [vídeo 6](https://www.youtube.com/watch?v=lsKU38RKQSo&t=186s) 00:03:06 – 01:01:25 (requisitos em 00:03:06, entidades e API em 00:11:58, design de alto nível em 00:20:51, deep dives em 00:32:48: carga de posições em 00:35:11, índice geográfico em 00:36:14, geohash em 00:42:15, atualizações adaptativas em 00:46:34, consistência do matching em 00:47:58, lock distribuído em 00:53:51, picos em 00:57:40, regiões em 01:00:24)
- **Dificuldade:** intermediário/avançado
- **Relação com outros ECs:**
  - A garantia de um motorista por corrida usa a mesma ideia da reserva com TTL do EC-14 (o vídeo faz a comparação em 00:51:24): o lock com TTL coordena, e o update condicional no banco garante.
  - As ofertas ao motorista vão por WebSocket, como no EC-07. O push é o mock do EC-03.
  - A fila particionada lembra o Kafka do EC-12.
- **Conceitos de system design:** estimativa com serviço de mapas externo, estado efêmero (soft state), escrita de alta frequência, B-tree vs índice espacial, R-tree (GiST do PostGIS), quad tree, geohash (codificação, prefixo, vizinhos), Redis GEO, H3, atualizações adaptativas, HOT update e inchaço de índice, matching sequencial com janela de oferta, lock com TTL, update condicional e índice único parcial como garantia, fila particionada por região, tempo de invisibilidade da mensagem (visibility timeout), bloqueio pelo primeiro da fila (head-of-line blocking), oferta vs demanda num pico, implantação por região

## Objetivo de aprendizado
Achar motoristas próximos entre milhões de posições que mudam a cada 5 segundos, e garantir, com vários servidores de matching, que um motorista nunca receba duas corridas e que uma corrida nunca tenha dois motoristas.
Três lições:
- A posição é estado efêmero: perder o Redis custa 5 segundos, não dados.
- O índice geográfico certo depende de quanto se escreve.
- O lock com TTL coordena as ofertas, mas quem garante "um motorista, uma corrida" é o banco.

## Contexto
O passageiro informa origem e destino e recebe preço e tempo estimados (vídeo 00:03:48). Depois pede a corrida e é casado com um motorista próximo em menos de 1 minuto (00:07:22). O motorista aceita ou recusa em 5 s (00:51:53), vai até a origem e depois até o destino (00:04:29).
Só um tipo de carro (00:04:08). Avaliações e agendamento ficam de fora (00:05:51).

Premissas:
- o serviço de mapas é um mock: calcula a distância em linha reta (haversine) e a divide por uma velocidade média, com latência e falhas configuráveis;
- um simulador move motoristas numa cidade com densidade desigual (centro denso, periferia vazia) e simula passageiros;
- motoristas online recebem ofertas por WebSocket (EC-07). O push (mock do EC-03) é só para quem está sem conexão;
- o usuário vem do token no header, nunca do body (00:19:31).

## Requisitos funcionais
- [ ] RF-01 — Estimativa: origem e destino → `ride_id`, preço e tempo estimado. A corrida fica gravada (00:13:41).
- [ ] RF-02 — Pedir a corrida a partir da estimativa. O matching é assíncrono (00:15:46), e o passageiro recebe o motorista, ou "sem motoristas", em até 1 minuto.
- [ ] RF-03 — Motorista envia a posição a cada 5 s (00:28:49) e muda o próprio status (disponível, offline).
- [ ] RF-04 — Oferta ao motorista disponível mais próximo. Ele aceita ou recusa em até 5 s; sem resposta, a oferta vai ao próximo (00:52:02).
- [ ] RF-05 — Motorista informa embarque e desembarque e recebe o próximo destino (00:17:48).
- [ ] RF-06 — Passageiro acompanha o status da corrida e a posição do motorista.

## Requisitos não funcionais
- RNF-01 — Matching em menos de 1 minuto, ou falha explícita (00:07:22).
- RNF-02 — Consistência do matching (00:07:53, 00:48:20):
  - um motorista tem no máximo uma oferta pendente e uma corrida ativa;
  - uma corrida tem no máximo um motorista e uma oferta por vez.
- RNF-03 — Alta disponibilidade fora do matching (00:08:13).
- RNF-04 — Picos de centenas de milhares de pedidos numa região, como na saída de um estádio (00:08:57).
- RNF-05 — Posições (premissa deste EC): a busca usa posições com no máximo ~5 s de atraso; um motorista que para de mandar posição sai das buscas em até 30 s.

## Estimativas de capacidade
O vídeo só faz a conta quando ela decide algo (00:10:27). As que decidem:
- **Posições** (00:35:25): 6 milhões de motoristas, 3 milhões online (o próprio vídeo diz que é exagero), uma posição a cada 5 s → **600 mil escritas por segundo**. A conta fecha.
- **Volume:** ~100 bytes por posição dão 60 MB/s de entrada e ~300 MB para guardar 3 milhões de posições. Cabe num Redis com folga. O problema é a taxa de escrita, não o tamanho.
- **Postgres:** o vídeo diz que ele aguenta "2 a 4 mil TPS" (00:37:21). Isso subestima um Postgres comum para escritas simples de uma linha. Meça. O que pesa aqui é outra coisa: cada posição muda uma coluna indexada, e esse update não pode ser HOT (heap-only tuple). Cada update gera uma entrada nova em cada índice e uma versão morta da linha. O índice incha, e o autovacuum corre atrás.
- **Atualizações adaptativas** (00:46:34): se metade dos motoristas online estiver parada ou indisponível e mandar posição a cada 60 s, a carga cai de 600 mil para ~325 mil escritas por segundo (1,5 M ÷ 5 + 1,5 M ÷ 60).
- **Janela de matching:** com menos de 1 minuto e ofertas de 5 s, dá para tentar ~10 motoristas em sequência. O vídeo também usa 10 s por oferta (00:48:56, 00:57:08), o que dá só 6.
- **Estádio** (00:08:57): com 2 mil motoristas por perto e corridas de 20 minutos, a região atende ~6 mil corridas por hora. 100 mil pedidos levariam mais de 16 horas. A fila protege os servidores, mas não cria motoristas.
- **Laboratório:**
  - de 10 mil a 100 mil motoristas simulados numa cidade (área configurável, centro denso), o que dá de 2 mil a 20 mil posições por segundo;
  - pedidos por segundo configuráveis;
  - cenário estádio: 5 mil pedidos num raio de 1 km em 1 minuto, com poucas centenas de motoristas por perto.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/rides/fare-estimate` | `{ source, destination }` → `{ ride_id, fare, eta }` |
| PATCH | `/rides/{id}/request` | Pede a corrida estimada → `202` (matching assíncrono) |
| POST | `/drivers/location` | `{ lat, lng }`, a cada 5 s (ou no ritmo adaptativo da Etapa 3) |
| PATCH | `/drivers/me/status` | `available` / `offline` |
| PATCH | `/rides/{id}/driver-accept` | `{ accept: true \| false }` → `200` ou `409` (oferta vencida ou corrida já tomada) |
| PATCH | `/rides/{id}/driver-update` | `{ status: picked_up \| dropped_off }` → próximo destino ou nada |
| GET | `/rides/{id}` | Status da corrida e motorista |
| WS | `/ws` | Motorista: ofertas. Passageiro: status e posição do motorista |
| GET | `/metrics` | Posições/s, latência da busca por raio, candidatos por busca, ofertas por motorista, tempo de matching (p50/p99), corridas sem motorista, tamanho da fila por região |

## Modelo de dados
Postgres para o que precisa durar (corridas, motoristas). A posição, a partir da Etapa 3, fica só em memória.
- `riders(id, name, ...)`, `drivers(id, name, car, plate, status offline|available|in_ride, updated_at)`
- `rides(id, rider_id, driver_id, src_lat, src_lng, dst_lat, dst_lng, fare_cents, eta_s, status fare_estimated|requested|matching|accepted|picked_up|completed|no_driver, offered_driver_id, offer_expires_at, created_at, updated_at)`
- `CREATE UNIQUE INDEX ON rides(driver_id) WHERE status IN ('accepted', 'picked_up')`. Este índice único parcial é a última linha de defesa: o banco recusa um motorista com duas corridas ativas, qualquer que seja o bug acima dele.
- Posições:
  - Etapa 1: `driver_locations(driver_id PRIMARY KEY, lat, lng, updated_at)` + índice B-tree em `(lat, lng)`.
  - Etapa 2: coluna `geography(Point)` com índice GiST (PostGIS) e coluna `geohash` com B-tree, para comparar.
  - Etapa 3: Redis, com `pos:{driver_id}` (lat, lng, célula, horário) com TTL de 30 s e `cell:{geohash}` (conjunto de motoristas disponíveis em cada célula).
- Lock de oferta (Etapa 4): `offer:driver:{id}` → `ride_id`, com TTL.

## Arquitetura alvo
```mermaid
flowchart LR
  P[App do passageiro] --> GW[API gateway]
  M[App do motorista] -- posições --> GW
  M <-- ofertas --> WS[Gateway WebSocket]
  GW --> RS[Serviço de corridas] --> MAP[Mock de mapas]
  RS --> PG[(Postgres: corridas e motoristas)]
  RS -- pedido --> Q[[Fila por região]]
  GW --> LS[Serviço de posições] --> RG[(Redis: posições por célula)]
  Q --> MS1[Matcher 1] & MS2[Matcher 2]
  MS1 & MS2 -- busca por raio --> RG
  MS1 & MS2 <-->|lock de oferta| RL[(Redis: locks)]
  MS1 & MS2 -- oferta --> WS
  MS1 & MS2 -- aceite condicional --> PG
```

## Plano de implementação incremental

**Etapa 1 — MVP: tudo no Postgres**
- Um app com três módulos: corridas, posições e matching. O vídeo separa o matching num serviço próprio para escalá-lo sozinho (00:27:02); aqui a separação só acontece quando uma medida pedir.
- **Estimativa:** o mock de mapas dá o tempo, e o preço é uma conta simples sobre distância e tempo (00:24:18).
- **Posições:** ficam em `driver_locations`, com B-tree em `(lat, lng)`. A busca é por um retângulo em volta do passageiro, ordenada pela distância real; ficam os 10 mais próximos (00:36:14).
- **Matching:** um laço que oferece a corrida a um motorista por vez, com janela de 5 s (00:48:51). Uma instância só; um conjunto em memória guarda quem está com oferta pendente.
- **Aceite**, numa transação:
  - a corrida passa de `matching` para `accepted` só se `driver_id` estiver vazio e a oferta for deste motorista e não tiver vencido;
  - o motorista passa de `available` para `in_ride` só se estiver `available`.
  - Se uma das duas condições falha, `409`. O índice único parcial pega o que escapar.
- **Simulador:** motoristas andam pela cidade e mandam posição a cada 5 s. Aceitam com probabilidade p, depois de um atraso aleatório entre 0 e 7 s, para que alguns respondam depois da janela.
- **Mostrar o problema:** subir de 10 mil para 100 mil motoristas e medir:
  - escritas por segundo e p99 da busca;
  - a fração de updates HOT (`n_tup_hot_upd` vs `n_tup_upd` em `pg_stat_user_tables`);
  - o tamanho do índice ao longo de uma hora e o trabalho do autovacuum.

  Achar o máximo de posições por segundo e comparar com os "2 a 4 mil" do vídeo.

**Etapa 2 — Índice geográfico** (vídeo 00:36:14 – 00:46:22)
- **Mostrar o problema:** a B-tree em `(lat, lng)` só restringe pela latitude e depois filtra a longitude linha a linha (00:36:54). Mostrar com `EXPLAIN`.
- Quatro índices, comparados com o mesmo conjunto de motoristas:
  1. **PostGIS** (`geography` + GiST). O vídeo diz que o PostGIS usa quad tree (00:38:24). O índice padrão dele é GiST, que funciona como uma R-tree. Estruturas parecidas com quad tree existem no SP-GiST.
  2. **Geohash, implementado:**
     - codificar intercalando os bits de longitude e latitude e agrupando de 5 em 5 em base32;
     - escolher a precisão pelo raio da busca;
     - consultar a célula do passageiro e as 8 vizinhas.

     O vídeo explica o geohash dividindo o mapa em quatro a cada passo, com dígitos de 0 a 3 (00:42:30 – 00:43:10). Isso é uma quadkey. No geohash cada bit divide a célula ao meio, alternando longitude e latitude, e cada caractere em base32 representa 32 subcélulas.
  3. **Quad tree em memória, implementada**, com divisão quando a célula passa de K motoristas (00:39:03). Medir o custo de mover motoristas entre nós. O vídeo diz que cada escrita obriga a "reindexar a árvore inteira" (00:41:06); na verdade, mover um ponto é remover e inserir, com custo proporcional à altura da árvore.
  4. **Redis GEO** (`GEOADD`, `GEOSEARCH`), como referência. Ele guarda um geohash de 52 bits como score de um sorted set.
- **Teste de borda:** um motorista a 30 m do passageiro, do outro lado da fronteira entre duas células, precisa aparecer. Sem as vizinhas, ele some.
- **Conferência:** para 1.000 buscas aleatórias, o geohash implementado devolve o mesmo conjunto de motoristas dentro do raio que o PostGIS.
- **Medir**, com 10 mil e 100 mil motoristas e densidade desigual:
  - latência da busca por raio de 1, 3 e 5 km;
  - custo de cada atualização de posição;
  - candidatos descartados pela distância real em cada índice.
- **H3** (00:45:42): o vídeo hesita entre hexágonos e octógonos e acha que o sistema é interno da Uber. É hexagonal, e a Uber o publicou como open source. A vantagem: os seis vizinhos de um hexágono ficam à mesma distância do centro, enquanto um quadrado tem 4 vizinhos pelos lados e 4 pelas diagonais, mais longe. Só discutir.

**Etapa 3 — Posições no Redis, como estado efêmero** (vídeo 00:40:26 – 00:47:38)
- **Mostrar o problema:** o limite de escrita medido no Postgres (Etapas 1 e 2) contra a carga alvo.
- A alternativa intermediária do vídeo é uma fila com gravação em lotes no Postgres (00:40:26). Medir o atraso que ela acrescenta às posições.
- **Redis:** o índice de geohash da Etapa 2 vai para conjuntos no Redis. A troca de célula (sai de uma, entra em outra) é atômica, num script Lua.
  - `pos:{driver_id}` tem TTL de 30 s: o motorista que para de mandar posição some sozinho.
  - Membros de um conjunto do Redis (inclusive do GEO) não têm TTL próprio. Por isso a busca descarta quem não tem mais `pos:`, e uma limpeza periódica tira esses membros.
  - Só motoristas disponíveis ficam no índice. Ao aceitar uma corrida, o motorista sai.
- **Estado efêmero:** a posição não precisa de persistência. Desligar RDB e AOF e justificar no `NOTES.md`. Matar o Redis e medir quanto tempo leva até as buscas voltarem, com os motoristas regravando as posições sozinhos, e quantas corridas ficaram sem motorista nesse intervalo.
- **Atualizações adaptativas** (00:46:34): o simulador ajusta o ritmo pelo estado do motorista:
  - offline: nenhuma posição;
  - parado há N minutos: a cada 60 s;
  - disponível e em movimento: a cada 5 s.

  Medir a queda nas escritas e o erro de distância que isso causa no matching.

**Etapa 4 — Matching com vários servidores** (vídeo 00:47:58 – 00:57:20)
- **Mostrar o problema** (00:49:41): três instâncias do matcher no cenário estádio. O motorista mais próximo é o mesmo para muitos pedidos, e cada instância manda a oferta para ele: o motorista recebe dezenas de ofertas ao mesmo tempo (00:50:21). Contar ofertas por motorista por janela.
- Duas opções do vídeo, as duas implementadas e medidas:
  1. status `request sent` no banco, com um cron que libera as ofertas vencidas (00:51:00, 00:52:38). Medir quanto tempo o motorista fica preso depois de a oferta vencer;
  2. lock com TTL no Redis (00:53:51): `SET offer:driver:{id} {ride_id} NX PX`. O valor é o `ride_id`, para conferir de quem é o lock.
- **Inconsistência do vídeo:** o lock dura 5 s (00:54:30), mas o laço espera 10 s pela resposta (00:57:08). Entre 5 e 10 s, o motorista já pode receber outra oferta enquanto ainda pode aceitar a primeira. O TTL do lock precisa cobrir a janela de oferta mais uma margem para a rede. Aceite depois da janela → `409`. Reproduzir com a configuração do vídeo e mostrar a correção.
- **Garantia:** o aceite condicional da Etapa 1 e o índice único parcial continuam valendo. Se o Redis cair, um motorista pode receber duas ofertas, mas nunca fica com duas corridas.
- **Uma oferta por vez para cada corrida** (00:48:20): o vídeo garante isso com um único matcher por corrida. Com a fila da Etapa 5, a mesma corrida pode chegar a dois matchers. A passagem de `requested` para `matching` precisa ser condicional e registrar qual matcher está com a corrida.
- **DynamoDB** (00:56:20): o vídeo sugere guardar o lock numa tabela com TTL. O TTL do DynamoDB apaga itens vencidos com atraso (a documentação da AWS fala em até alguns dias), então a condição de escrita precisa comparar o horário de vencimento, não confiar na remoção. Só discutir.
- Script de invariantes, rodado depois de cada teste:
  - nenhum motorista com duas corridas ativas;
  - nenhuma corrida com dois motoristas;
  - nenhum motorista com duas ofertas pendentes ao mesmo tempo.
- Medir ofertas por motorista, tempo de matching (p50/p99) e fração de corridas sem motorista em 1 minuto, em carga normal e no estádio.

**Etapa 5 — Picos: fila de pedidos por região** (vídeo 00:57:40 – 01:01:25)
- **Mostrar o problema:** no estádio, os matchers saturam, porque cada corrida ocupa um matcher por até 1 minuto. E se uma instância morre no meio do matching, as corridas que ela tinha em memória se perdem.
- **Fila de pedidos** (00:58:24), particionada por região (00:59:24): a região é um prefixo de geohash (ex.: 4 ou 5 caracteres). Redis Streams com consumer groups ou Kafka (EC-12). A mensagem só é confirmada depois que o matching termina (00:59:44).
- **Tempo de invisibilidade:** se o tempo para outra instância pegar uma mensagem sem confirmação for menor que o matching mais longo (1 minuto), a mesma corrida vai para dois matchers. Reproduzir com o tempo curto e mostrar que a transição condicional da Etapa 4 segura.
- **Bloqueio pelo primeiro da fila** (00:59:03): numa fila única para a cidade, um pedido difícil na periferia atrasa os do centro. Medir o p99 do matching no centro com fila única e com fila por região.
- O matcher não precisa ficar parado 5 s por oferta. Uma alternativa a medir é tratar cada corrida como uma máquina de estados com timers, o que permite muitas corridas em andamento por instância.
- **Oferta vs demanda:** no estádio, com 5 mil pedidos e 300 motoristas, medir a fração de corridas sem motorista em 1 minuto com 1, 3 e 6 matchers. Mais matchers não mudam esse número: o gargalo é o número de motoristas. O preço dinâmico, que a Uber usa para isso, fica fora de escopo; só discutir.
- **Regiões** (01:00:24): o vídeo copia a pilha inteira por região. Só discutir.

## Critérios de aceite
- [ ] Testes cobrem os RFs com o simulador de motoristas e passageiros.
- [ ] Etapa 1: o `NOTES.md` traz o máximo de posições por segundo do Postgres, a fração de updates HOT e o crescimento do índice em uma hora.
- [ ] Etapa 2: o motorista do outro lado da borda da célula é encontrado. O geohash implementado devolve os mesmos motoristas que o PostGIS em 1.000 buscas aleatórias. O `EXPLAIN` da busca no PostGIS usa o índice GiST.
- [ ] Etapa 3: um motorista que para de mandar posição sai das buscas em até 30 s. Depois de matar o Redis, as buscas voltam em até 10 s, sem intervenção manual.
- [ ] Etapa 4: com 3 matchers no cenário estádio, o script de invariantes passa (zero motoristas com duas ofertas ou duas corridas, zero corridas com dois motoristas). Aceite depois da janela → `409`.
- [ ] Etapa 5: matar um matcher no meio do matching → outra instância termina a corrida, sem oferta dupla. Com fila por região, pedidos da periferia não alteram o p99 do centro.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Contas do vídeo:** posições por segundo, memória, ofertas por minuto, capacidade do estádio.
2. **Postgres sob posições:** escritas por segundo máximas, fração HOT, tamanho do índice depois de 1 hora.
3. **Índices:** busca por raio e custo de atualização com B-tree, GiST, geohash, quad tree e Redis GEO, com 10 mil e 100 mil motoristas.
4. **Precisão do geohash:** tamanho do prefixo × raio × candidatos descartados, com e sem as 8 vizinhas (quantos motoristas próximos se perdem).
5. **Atualizações adaptativas:** escritas por segundo e erro de distância no matching.
6. **Redis fora:** tempo até as buscas voltarem e corridas sem motorista no intervalo.
7. **Matching:** ofertas por motorista com status + cron, com o lock de 5 s e espera de 10 s do vídeo, e com o lock cobrindo a janela.
8. **Fila:** p99 do centro com fila única vs por região; corridas processadas duas vezes com tempo de invisibilidade menor que o matching.
9. **Estádio:** fração de corridas sem motorista em 1 minuto com 1, 3 e 6 matchers.

## Perguntas para reflexão
- Por que a posição pode morar só em memória e a corrida não? O que mais neste repositório é estado efêmero (pense no registro de conexões do EC-12)?
- O vídeo descarta o Postgres por aguentar "2 a 4 mil TPS" (00:37:21). Depois de medir, o que de fato limita?
- Quad tree para densidade desigual com pouca escrita, geohash para muita escrita (00:44:34). Onde fica a R-tree do PostGIS nessa troca?
- Com o raio que você escolheu, de quantas células vizinhas a busca precisa? E se o raio for maior que uma célula?
- Lock de 5 s com espera de 10 s: o que dá errado? Quem garante "um motorista, uma corrida" se o Redis cair?
- A fila absorve o pico do estádio (00:58:01), mas não cria motoristas. O preço dinâmico é uma decisão de produto ou de sistema?
- O vídeo manda as ofertas por push (00:30:06), com janela de 5 s. O push garante entrega nesse prazo?
- Com a pilha copiada por região (01:00:44), o que acontece com uma corrida que cruza a fronteira entre duas regiões?
- O EC-14 segura um assento por 10 minutos; este EC segura um motorista por 5 segundos. O que é igual e o que muda?

## Fora de escopo
Vários tipos de carro (00:04:08), avaliações e agendamento (00:05:51), rotas e navegação reais (o mock de mapas basta), preço dinâmico (só discutir), corridas compartilhadas, pagamento (EC-11 e EC-14), monitoramento (00:09:34), multirregião (só discutir, 01:00:24).
