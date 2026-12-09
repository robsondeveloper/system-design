# EC-11 — Reserva de hotel (tipo Booking.com)

- **Fonte:** [vídeo 3](https://www.youtube.com/watch?v=soTfFFIQQ8U&t=3074s) 00:51:14 – 01:53:10 (requisitos em 00:53:24, estimativas em 00:58:38, arquitetura em 01:04:23, API em 01:11:28, modelo de dados em 01:22:56, concorrência em 01:33:27, sharding em 01:37:19, cache em 01:40:28, busca e CDC em 01:43:06, réplicas em 01:49:42)
- **Dificuldade:** intermediário/avançado
- **Conceitos de system design:** funil de tráfego, leitura vs escrita (60:1), double booking, condição de corrida check-then-act, níveis de isolamento (read committed, serializable), `SELECT ... FOR UPDATE`, update condicional atômico, ordem de locks e deadlock, chave de idempotência, inventário por tipo de quarto e dia, overbooking, reserva pendente com expiração, pagamento fora da transação, reconciliação, cache-aside com invalidação, banco de busca separado (Elasticsearch), change data capture (CDC), consistência eventual na busca e forte na reserva, sharding por `hotel_id`, modulo vs consistent hashing, monolito vs microsserviços pragmáticos

## Objetivo de aprendizado
Reproduzir o double booking que o vídeo descreve (00:51:43) e corrigi-lo de três formas, medindo o custo de cada uma sob disputa. Depois, separar o caminho que precisa de consistência forte (reservar) dos que aceitam consistência eventual (buscar e exibir disponibilidade), e ver o que muda quando o pagamento, que é lento e pode falhar, entra no fluxo.

## Contexto
Um site de reservas de hotel, web e app (vídeo 00:53:24). Usuários buscam por local, datas, número de hóspedes, faixa de preço e outros filtros; reservam um **tipo** de quarto (o quarto físico é atribuído no check-in, 01:23:04); veem, alteram e cancelam reservas; pagam na plataforma. Administradores cadastram hotéis e tipos de quarto.
Premissas combinadas no vídeo: pagamento na plataforma, cancelamento permitido até um prazo, overbooking de até 10% (hotéis contam com cancelamentos), preço que varia por data. Reserva com consistência forte ("não negociável", 00:57:44); busca com consistência eventual. Busca em < 500 ms, confirmação de reserva em 2 a 3 s, 99,9% de disponibilidade.
Pagamento é um mock local com latência, falhas e timeouts configuráveis. Autenticação simplificada (`X-User-Id`); notificações por e-mail e push ficam com o EC-03.

## Requisitos funcionais
- [ ] RF-01 — Admin: criar, alterar e remover hotéis e tipos de quarto; definir inventário e preço por tipo de quarto e data.
- [ ] RF-02 — Buscar hotéis por local (cidade ou raio em km), datas, hóspedes, faixa de preço e texto livre.
- [ ] RF-03 — Ver um hotel e a disponibilidade de cada tipo de quarto para um intervalo de datas.
- [ ] RF-04 — Reservar `n` quartos de um tipo para `[check_in, check_out)`. A noite do check-out não conta.
- [ ] RF-05 — Nunca vender mais que `floor(total_inventory × (1 + overbooking))` em nenhuma data, com qualquer número de pedidos simultâneos.
- [ ] RF-06 — Repetir o mesmo pedido de reserva (duplo clique, retry de rede) não cria uma segunda reserva e devolve a original.
- [ ] RF-07 — Listar as próprias reservas e ver uma reserva com as transações (cobranças e reembolsos).
- [ ] RF-08 (Etapa 3) — Reserva só é confirmada com pagamento aprovado; reserva pendente expira e devolve o inventário.
- [ ] RF-09 (Etapa 3) — Cancelar dentro do prazo (devolve inventário e reembolsa) e alterar datas (cobra ou reembolsa a diferença).

## Requisitos não funcionais
- RNF-01 — Corretude: o invariante "`total_reserved` de cada data = soma dos quartos das reservas pendentes e confirmadas que cobrem essa data" vale depois de qualquer teste, inclusive com falhas injetadas.
- RNF-02 — Busca: p99 < 500 ms; pode mostrar disponibilidade com alguns segundos de atraso. A reserva sempre decide pelo Postgres.
- RNF-03 — Reserva: p99 < 3 s com o pagamento incluído.
- RNF-04 — Nenhuma cobrança sem reserva confirmada ou reembolsada; nenhuma reserva confirmada sem cobrança.

## Estimativas de capacidade
Os números do vídeo (00:58:38 – 01:04:00), com as contas refeitas:
- **Escritas:** 1,1 bilhão de diárias por ano ÷ 2 noites por reserva = 550 M reservas/ano ÷ 365 ≈ 1,5 M/dia ÷ 86.400 ≈ **17 reservas/s**. Com pico de 3 a 5×, 50 a 90/s.
- **Leituras:** 500 M visitas/mês ÷ 30 ≈ 17 M/dia ≈ 200 visitas/s × 5 leituras no backend ≈ **1.000 leituras/s** (pico de 3.000 a 5.000).
- **Proporção:** ~60 leituras por escrita. Otimizar leitura, sem abrir mão da consistência na escrita.
- **O que o número médio esconde:** 17/s é pouco para um Postgres. O problema real é a disputa, centenas de pessoas tentando o mesmo hotel nas mesmas datas (réveillon, um show na cidade). É isso que os testes de concorrência simulam.
- **Postgres e 1.000 leituras/s:** o vídeo diz que o Postgres não aguentaria (01:07:10). Leitura por chave a 1.000/s é pouco para ele. O que ele faz mal é `ILIKE '%paris%'`, distância geográfica e ordenação por relevância (01:44:28). Meça na Etapa 1 antes de aceitar a justificativa.
- **Tamanho do inventário:** uma linha por hotel × tipo de quarto × dia, pré-populada para 2 anos (01:29:56). 1 milhão de hotéis × 4 tipos × 730 dias ≈ 2,9 bilhões de linhas. Esse número justifica o sharding mais do que as 17 escritas/s.
- **Laboratório:** 1.000 hotéis em 20 cidades, 3 tipos de quarto cada, inventário para 365 dias (~1,1 M linhas), via script de seed com parâmetros.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST/PATCH/DELETE | `/hotels`, `/hotels/{id}` | Admin |
| POST | `/hotels/{id}/room-types` | Admin: tipo de quarto |
| PUT | `/hotels/{id}/room-types/{rt}/inventory` | Admin: inventário e preço por data |
| GET | `/search?city=&lat=&lon=&radius_km=&check_in=&check_out=&guests=&price_min=&price_max=&q=` | Busca (Postgres na Etapa 1, Elasticsearch na Etapa 5) |
| GET | `/hotels/{id}` | Detalhes do hotel |
| GET | `/hotels/{id}/availability?check_in=&check_out=` | Disponibilidade e preço por tipo de quarto (cache na Etapa 4) |
| POST | `/reservations` | Header `Idempotency-Key: <uuid>`; body `{ hotel_id, room_type_id, check_in, check_out, rooms }` → `201`; repetição → `200` com a mesma reserva; esgotado → `409`; mesma chave com outro body → `422` |
| GET | `/reservations`, `/reservations/{id}` | Reservas do usuário; detalhe com transações |
| PUT | `/reservations/{id}` | (Etapa 3) Alterar datas |
| DELETE | `/reservations/{id}` | (Etapa 3) Cancelar; fora do prazo → `409` |
| GET | `/metrics` | Reservas por resultado, retries por erro de serialização, deadlocks, tempo esperando lock, hits/misses do cache, atraso do CDC |

Mock de pagamento: `POST /charges { idempotency_key, amount_cents }`, `GET /charges?idempotency_key=`, `POST /refunds { charge_id, amount_cents, idempotency_key }`, `POST /admin/fault { latency_ms, error_rate, timeout_rate }`. Em `timeout_rate` a cobrança acontece mas a resposta não chega a tempo, o caso ambíguo.

## Modelo de dados
Postgres, pelos motivos do vídeo (01:32:10): ACID para impedir double booking, relações claras e consultas com junções e agregações. Hotel e reserva ficam no mesmo banco (microsserviços "pragmáticos", 01:10:55): transação local em vez de distribuída.
- `hotels(id, name, city, address, lat, lon, stars, amenities TEXT[], description)`
- `room_types(id, hotel_id, name, description, max_guests)`
- `room_type_inventory(hotel_id, room_type_id, date, total_inventory, total_reserved, price_cents, PRIMARY KEY (hotel_id, room_type_id, date))`. O inventário é por tipo e dia, não por quarto físico (01:26:34): disponibilidade vira uma consulta por intervalo, e overbooking vira uma conta.
- `guests(id, first_name, last_name, email)`
- `reservations(id UUID, idempotency_key UUID UNIQUE, request_hash, guest_id, hotel_id, room_type_id, check_in, check_out, rooms, status pending|confirmed|cancelled|expired, total_cents, expires_at, created_at)`. `total_cents` grava o preço do momento: o preço da data pode mudar depois.
- `transactions(id, reservation_id, type charge|change|refund, amount_cents, provider_ref, created_at)`. Valor negativo para reembolso; uma reserva tem várias transações ao longo da vida (01:28:24).
- Disponibilidade de um intervalo (01:30:37): `SELECT date, total_inventory, total_reserved FROM room_type_inventory WHERE hotel_id = $1 AND room_type_id = $2 AND date >= $check_in AND date < $check_out`. Cabe `n` quartos se, em todas as datas, `total_reserved + n <= floor(total_inventory × 1.1)`. O vídeo usa `BETWEEN` inclusivo, que conta a noite do check-out.
- A tabela `rooms` (quarto físico, andar, número) do vídeo só importa no check-in e fica fora deste EC.

## Arquitetura alvo
```mermaid
flowchart LR
  C[Web / app / k6] --> GW[Gateway<br/>nginx]
  GW --> HS[Serviço de hotéis e reservas]
  GW --> SS[Serviço de busca]
  HS --> PG[(Postgres<br/>hotéis + inventário + reservas)]
  HS --> R[(Redis<br/>cache de disponibilidade)]
  HS --> PAY[Mock de pagamento]
  SS --> ES[(Elasticsearch)]
  PG -- WAL --> DBZ[Debezium] --> K[[Kafka]] --> IDX[Indexador] --> ES
```

## Plano de implementação incremental

**Etapa 1 — MVP ingênuo**
- Schema, seed e RFs 01 a 04 e 07, com a busca em SQL (`ILIKE`, distância calculada na consulta, junção com o inventário).
- Reserva ingênua, como a do vídeo: `SELECT` do inventário, confere na aplicação, `UPDATE total_reserved` e `INSERT` da reserva, em `READ COMMITTED`.
- Mostrar os dois problemas com testes que falham de propósito (documentam o bug):
  - **duplo clique:** o mesmo pedido enviado duas vezes cria duas reservas;
  - **último quarto:** 100 pedidos simultâneos pelo último quarto do mesmo hotel e datas → várias reservas confirmadas.
- Script de invariante (RNF-01) que compara `total_reserved` com a soma das reservas.
- Medir a busca: p99 com 1 mil e 100 mil hotéis, e o resultado de uma busca com erro de digitação ("Pars").

**Etapa 2 — Idempotência e concorrência**
- **Idempotência** (vídeo 01:17:53): a chave vem do cliente (`Idempotency-Key`, gerada uma vez por formulário). `UNIQUE` no banco: o segundo pedido cai no conflito e recebe a reserva original. Guardar um hash do body: mesma chave com outro conteúdo → `422`. Pedidos simultâneos com a mesma chave também precisam funcionar (`INSERT ... ON CONFLICT`).
- **Concorrência**, três estratégias selecionáveis por config, todas com testes:
  1. `SERIALIZABLE` (vídeo 01:35:13). No Postgres ele não bloqueia: aborta uma das transações com erro `40001`, e a aplicação precisa repetir (com limite de tentativas). O vídeo diz que as transações "bloqueiam umas às outras" (01:35:36): verificar.
  2. `READ COMMITTED` + `SELECT ... FOR UPDATE` nas linhas de inventário do intervalo (01:36:09), sempre em ordem de data. Ordem diferente entre transações causa deadlock.
  3. Update condicional atômico, que o vídeo não cita: `UPDATE room_type_inventory SET total_reserved = total_reserved + $n WHERE ... AND date >= $ci AND date < $co AND total_reserved + $n <= floor(total_inventory * $fator)`. Se o número de linhas afetadas for menor que o de noites, desfaz.
- Overbooking configurável (padrão 10%).
- Medir as três sob disputa (todos no mesmo hotel e datas) e sem disputa (espalhados): reservas/s, p99, retries, deadlocks, tempo esperando lock.

**Etapa 3 — Pagamento, reserva pendente e expiração**
- Mostrar o problema: chamar o pagamento dentro da transação que segura o lock (mock com 500 ms de latência) faz o throughput no hotel disputado cair para ~2 reservas/s. E, se o pagamento falha depois do `UPDATE`, o inventário precisa ser devolvido.
- Duas fases:
  1. transação curta: reserva o inventário e cria a reserva `pending` com `expires_at` (ex.: 10 min);
  2. cobrança fora da transação, com a chave de idempotência da reserva (repetir a cobrança não cobra duas vezes);
  3. transação curta: `confirmed` + transação `charge`. Se o pagamento for recusado: `cancelled` + devolução do inventário.
- Caso ambíguo (timeout): a reserva continua `pending`. Um job de reconciliação consulta `GET /charges?idempotency_key=` e confirma ou cancela. Um job de expiração cancela pendentes vencidas e devolve o inventário. Se a cobrança aparecer depois da expiração, reembolsa.
- Cancelamento dentro do prazo (01:21:02): devolve inventário + transação de reembolso negativa. Fora do prazo: `409`.
- Alteração de datas: numa transação, trava datas antigas e novas em ordem, devolve as antigas, reserva as novas e registra a diferença como `change` (cobrança ou reembolso).
- Teste de caos: 1.000 reservas com 30% de recusas e 10% de timeouts no mock, depois o script de invariante e a conciliação entre `transactions` e as cobranças do mock.

**Etapa 4 — Cache da disponibilidade**
- Mostrar o problema: cada visualização da página do hotel (`/availability`) consulta o inventário, e há ~60 leituras por reserva. Medir queries/s no banco sob carga de leitura com popularidade Zipf.
- Cache-aside no Redis (vídeo 01:40:28): chave `inv:{hotel_id}:{room_type_id}:{date}` → `{ total_inventory, total_reserved, price_cents }`, TTL de 5 min, `MGET` para o intervalo. No miss, lê do banco e preenche.
- Invalidação depois do commit de reserva, cancelamento, expiração e alteração: apagar as chaves das datas afetadas.
- Regra: o cache só serve para exibir. A reserva sempre decide pelo Postgres (Etapa 2).
- Reproduzir a corrida clássica do cache-aside: uma leitura busca o valor antigo, a reserva invalida, e a leitura grava o valor antigo depois da invalidação. Medir quanto tempo o dado fica errado só com TTL e com invalidação.

**Etapa 5 — Busca no Elasticsearch, sincronizada por CDC**
- Mostrar o problema (medido na Etapa 1): `ILIKE` percorre a tabela inteira, não ordena por relevância, não tolera erro de digitação e calcula distância linha a linha (01:44:28).
- Índice `hotels` no Elasticsearch: um documento por hotel, desnormalizado, sem junções (01:47:00): nome, descrição, cidade, `location` (geo_point), estrelas, comodidades e tipos de quarto aninhados com capacidade, preço mínimo e datas esgotadas.
- Busca: texto com tolerância a erro (`fuzziness`), raio geográfico, faixa de preço, capacidade, e "nenhuma data esgotada no intervalo".
- CDC (vídeo 01:48:17): Debezium lê o WAL do Postgres e publica as mudanças no Kafka, um tópico por tabela. Debezium e Kafka são importados; o indexador é implementado. Sugestão: o evento só diz qual hotel mudou, e o indexador relê o hotel no Postgres e regrava o documento inteiro. Fica idempotente e imune a eventos fora de ordem. Registrar o custo dessa releitura no `NOTES.md`.
- Script de reindexação completa: o índice é descartável e se reconstrói a partir do Postgres, que continua sendo a fonte da verdade (01:48:03).
- Medir o atraso do CDC (commit → visível na busca) e a fração de "a busca mostrou disponível, a reserva respondeu `409`" sob carga, como o vídeo antecipa (01:09:35).

**Etapa 6 (opcional) — Sharding por hotel**
- 4 instâncias de Postgres; roteador na aplicação: `shard = hash(hotel_id) mod N` (vídeo 01:38:20). Hotel, tipos, inventário e reservas do hotel ficam no mesmo shard: a reserva continua sendo uma transação local.
- Mostrar o problema novo: "minhas reservas" (por hóspede) passa a consultar todos os shards. Corrigir com um índice global `guest_reservations(guest_id, reservation_id, hotel_id)` e medir as duas versões.
- Resharding de 4 para 5: contar quantos hotéis mudam de shard com `mod N` e com consistent hashing (o anel do EC-05, vídeo 01:39:38).
- Mostrar que o hotel disputado continua disputado: sharding divide volume, não resolve hotspot.

## Critérios de aceite
- [ ] Testes cobrem os RFs; testes de concorrência rodam contra o Postgres real, nunca contra mocks.
- [ ] Etapa 1: os testes de duplo clique e último quarto reproduzem o double booking.
- [ ] Etapa 2: 200 pedidos simultâneos pelo último quarto (overbooking 0%) → exatamente 1 `201` e 199 `409`, nas três estratégias.
- [ ] Etapa 2: inventário 100 com overbooking 10% e 300 pedidos simultâneos → exatamente 110 reservas.
- [ ] Etapa 2: a mesma `Idempotency-Key` enviada 10 vezes em paralelo → 1 reserva e 10 respostas iguais; mesma chave com outro body → `422`.
- [ ] Etapa 2: reserva de 23 a 27 ocupa as noites 23, 24, 25 e 26, e não a 27.
- [ ] Etapa 3: depois do teste de caos, o invariante vale, toda reserva confirmada tem cobrança, e toda cobrança tem reserva confirmada ou reembolso.
- [ ] Etapa 3: reserva pendente vencida devolve o inventário em até `expiração + intervalo do job`.
- [ ] Etapa 4: 200 visualizações da mesma página → no máximo 1 consulta ao banco por chave por TTL; depois de uma reserva, a próxima visualização já reflete a mudança.
- [ ] Etapa 4: com o cache envenenado (valores errados gravados à mão), a reserva continua correta.
- [ ] Etapa 5: "Pars" encontra Paris; o filtro por raio devolve só hotéis dentro dele; apagar e reconstruir o índice dá os mesmos resultados.
- [ ] Etapa 6: de 4 para 5 shards, `mod N` move ~80% dos hotéis e consistent hashing ~20%.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Double booking:** 100 pedidos simultâneos pelo último quarto. Reservas criadas na Etapa 1 e em cada estratégia da Etapa 2.
2. **Custo da corretude:** reservas/s e p99 das três estratégias, com disputa e sem disputa. Quantos retries o `SERIALIZABLE` faz? Quanto tempo se espera por lock no `FOR UPDATE`?
3. **Deadlock:** trave as datas em ordem decrescente numa transação e crescente na outra. Quanto tempo o Postgres leva para detectar? O que a aplicação faz com o erro `40P01`?
4. **Pagamento dentro vs fora da transação:** reservas/s no hotel disputado com o mock a 100, 500 e 2.000 ms.
5. **Falhas de pagamento:** 30% de recusas e 10% de timeouts. Quantas reservas ficam pendentes, por quanto tempo, e quantas a reconciliação resolve?
6. **Cache:** queries/s no banco e p99 da página do hotel, sem e com cache; janela de dado errado só com TTL e com invalidação.
7. **Busca:** p99 e qualidade (erro de digitação, raio) com `ILIKE` e com Elasticsearch, para 1 mil e 100 mil hotéis.
8. **Atraso do CDC:** p50 e p99 de commit → visível na busca; % de `409` depois de a busca mostrar disponível.
9. **(Etapa 6) Shards:** hotéis movidos no resharding; p99 de "minhas reservas" consultando todos os shards vs com índice global.

## Perguntas para reflexão
- Onde passa a linha entre consistência forte e eventual neste sistema? Por que a busca pode mentir e a reserva não?
- A chave de idempotência gerada no cliente protege contra o quê? Contra o quê ela não protege (dois usuários diferentes)?
- `FOR UPDATE` vs update condicional: qual segura o lock por menos tempo? Quando você precisaria do `FOR UPDATE` mesmo assim?
- Por que não chamar o pagamento dentro da transação? Se o provedor cobrou e a resposta se perdeu, quem descobre e como?
- A reserva pendente segura o inventário por 10 minutos. Qual o custo disso num hotel disputado? Como o prazo se relaciona com a taxa de abandono do checkout?
- O vídeo combina hash da reserva no backend ou UUID no front (01:18:58). E se o usuário quiser mesmo reservar o mesmo quarto duas vezes, para datas diferentes?
- Cache de inventário com TTL de 5 min: por que ele nunca pode decidir uma reserva?
- O vídeo recomenda sharding com 17 escritas/s. O que de fato justificaria sharding aqui: volume de escrita, tamanho do inventário ou outra coisa?
- O Postgres tem `pg_trgm`, busca textual e PostGIS. Em que ponto eles bastariam e o Elasticsearch seria peso extra?
- CDC (este EC) vs outbox (EC-03 e EC-04): o que cada um garante e o que cada um exige da aplicação?
- Monolito, microsserviços completos ou o meio-termo do vídeo (01:09:59)? O que decide é o código ou o tamanho do time?

## Fora de escopo
Notificações de confirmação (EC-03), autenticação real (EC-08), rate limiting no gateway (EC-02), regras de precificação dinâmica (o preço por data é cadastrado pelo admin), atribuição do quarto físico no check-in, GraphQL na frente dos serviços (vídeo 01:12:08; está no EC-06), réplicas de leitura (EC-10), balanceamento por latência geográfica e caches regionais (vídeo 01:51:27; só discutir no `NOTES.md`).
