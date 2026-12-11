# EC-18 — Pedido distribuído: outbox, saga e CQRS

- **Fonte:** [vídeo 7](https://www.youtube.com/watch?v=TnoW2ZrzUWI&t=2854s) 00:47:34 – 01:13:03 e 01:46:36 – 01:58:15, módulos 3 e 5:
  - módulo 3: escrita dupla em 00:49:23, os consertos que falham em 00:50:02, outbox em 00:51:46, relay em 00:53:05, at-least-once em 00:54:58, pico de vendas em 00:55:35, consumidores concorrentes em 00:59:24, ordem em 01:01:05, idempotência em 01:03:15, condição de corrida em 01:05:21, DLQ em 01:07:14;
  - módulo 5: transação distribuída em 01:46:36, saga em 01:48:09, compensação em 01:49:04, coreografia e orquestração em 01:50:37, estados intermediários em 01:53:40, CQRS em 01:54:25, projeção em 01:56:09.
- **Dificuldade:** avançado
- **Relação com outros ECs:**
  - O EC-03 já tem fila durável, backoff com filas de retry, DLQ, script de reprocessamento, idempotência no consumidor e outbox. Isso entra pronto. Ficam aqui as partes novas: ordem por chave, ID processado gravado com `UNIQUE` na mesma transação do trabalho, chave de idempotência com estado "em processamento", DLQ com alerta e a idade da linha mais antiga.
  - A reserva de estoque é o update condicional do EC-11 e do EC-14. Os dois já fazem uma saga pequena dentro de um serviço (EC-11, Etapa 3: cobrar, confirmar ou devolver; EC-14, Etapa 1: autorizar, vender, capturar ou anular). Aqui ela atravessa quatro serviços.
  - Parte do EC-16 (Etapa 5): serviços com bancos próprios, eventos e os problemas que lá ficaram abertos (evento perdido, evento duplicado e a última unidade vendida duas vezes).
  - O cache do módulo 5 (01:39:04 – 01:46:36) está no EC-13 (Etapa 4). O read-your-writes está no EC-10. A captura com chave de idempotência e a reconciliação do caso ambíguo vêm do EC-17 (Etapa 3).
- **Conceitos de system design:** escrita dupla, transactional outbox, relay por polling vs log tailing (CDC), at-least-once, chave de idempotência na API, tabela de mensagens processadas com `UNIQUE` na mesma transação, condição de corrida entre workers, exactly-once vs efeito único, nivelamento de carga por fila, consumidores concorrentes, profundidade e idade da fila, ordem por chave (partição), bloqueio pelo primeiro da fila (head-of-line blocking), mensagem venenosa, DLQ com reprocessamento, transação distribuída, two-phase commit (XA) e locks presos, saga, transação local, compensação (não é desfazer), passo mais difícil de reverter por último, compensação idempotente, estado intermediário visível, saga parada (timeout e alerta), coreografia vs orquestração, orquestrador com estado durável, CQRS, modelo de leitura, projeção, reconstrução, consistência eventual e read-your-own-writes, event sourcing (só a distinção)

## Objetivo de aprendizado
Fazer um pedido dar certo em quatro serviços, cada um com seu banco, sem transação distribuída. Se não der, ele é desfeito de forma visível, e nenhum dinheiro, estoque ou entrega fica pendurado.
Três lições:
- Uma mensagem pode chegar atrasada, duas vezes, fora de ordem ou nunca (00:41:26). Cada caso tem sua defesa:
  - o outbox resolve o "nunca";
  - a idempotência resolve o "duas vezes";
  - a chave de partição resolve a ordem;
  - a tela resolve o "atrasada", dizendo a verdade sobre o status.
- Compensar não é desfazer. A reserva aconteceu, e soltá-la é um passo novo, que fica no histórico (01:49:04). Por isso o passo mais difícil de reverter vai por último (01:49:43).
- CQRS é para a tela que dói, não para o sistema inteiro (01:57:52).

## Contexto
O pedido do EC-16. No checkout, de forma síncrona, já aconteceram o preço, a checagem de estoque (que não segura nada) e o hold no cartão (00:44:23). O resto acontece depois: reservar o estoque, reservar a entrega, capturar o dinheiro, mandar o e-mail e dar os pontos.
O cliente acompanha tudo na página "meus pedidos" (01:54:25).

Premissas:
- broker: RabbitMQ (como no EC-03) ou Kafka (como no EC-12). A ordem por chave é nativa no Kafka (partições). No RabbitMQ ela exige um exchange de hash consistente, uma fila por partição e um único consumidor ativo por fila;
- mocks: o processador de pagamento (hold, captura, anulação, reembolso, com `Idempotency-Key` e recusa de captura configurável) e a transportadora (reservar e cancelar entrega, com falhas e lentidão configuráveis);
- cada serviço tem uma flag para morrer em pontos escolhidos: depois do commit, antes do ack, entre a reserva e a resposta.

## Requisitos funcionais
- [ ] RF-01 — `POST /orders` com `Idempotency-Key`. Uma chave gera um pedido e a mesma resposta em todas as repetições. Enquanto a primeira tentativa roda, a resposta é "em processamento" (01:04:29).
- [ ] RF-02 — Saga do pedido (01:48:26): `pending` → `stock_reserved` → `shipment_booked` → `payment_captured` → `confirmed`. Caminhos de falha:
  - sem estoque: anula o hold → `canceled`. O vídeo não mostra esse caminho, mas é ele que resolve a última unidade (00:44:47);
  - a transportadora recusa: solta o estoque e anula o hold → `canceled`;
  - a captura falha: cancela a entrega e solta o estoque → `canceled` (01:49:04).
- [ ] RF-03 — O cliente cancela um pedido `pending`, mesmo segundos depois de criá-lo (01:01:05). As compensações desfazem o que já tinha sido feito.
- [ ] RF-04 — O status do pedido mostra o passo em que ele está (01:53:40). Cancelamento gera um e-mail com o motivo.
- [ ] RF-05 — Página "meus pedidos": nomes dos produtos, status do pagamento e status da entrega (01:54:25), lidos de um modelo de leitura.
- [ ] RF-06 — Ferramenta para a DLQ: listar com o erro e o número de tentativas, reprocessar, e descartar com motivo registrado (01:08:55).

## Requisitos não funcionais
- RNF-01 — Nenhum evento perdido: se o pedido foi gravado, o evento sai em algum momento (00:54:10).
- RNF-02 — Efeito único: cada evento afeta cada serviço uma vez, mesmo entregue várias vezes (01:06:44).
- RNF-03 — Invariantes, depois que tudo assenta:
  - todo pagamento capturado tem um pedido `confirmed`;
  - um pedido `canceled` não tem estoque reservado, entrega ativa nem hold ativo;
  - o estoque nunca fica negativo, e a soma de disponível, reservado e vendido não muda;
  - a última unidade nunca é vendida duas vezes.
- RNF-04 — Pico de 10 mil pedidos em 5 minutos sem erro no estoque, com a fila esvaziando depois (00:55:56).
- RNF-05 — Saga parada é detectada: alerta se um pedido fica no mesmo passo por mais de 1 minuto (premissa de laboratório, 01:53:57).
- RNF-06 — "Meus pedidos" responde sem chamar os serviços de escrita. Atraso da projeção com p99 < 2 s na carga do pico (premissa deste EC).

## Estimativas de capacidade
- **Pico** (00:55:56): 10.000 pedidos em 5 minutos são 2.000 por minuto. O estoque processa 1.000 por minuto, então a fila chega a ~5.000 (10.000 − 5 × 1.000). Depois, com ~300 pedidos por minuto, ela esvazia a ~700 por minuto: mais ~7 minutos. As contas do vídeo conferem.
- **Quem está no fim da fila** espera ~5 minutos (5.000 ÷ 1.000/min) até o estoque ser reservado (00:59:00). Por isso a tela diz "pedido recebido".
- **5 workers** dão ~5.000 por minuto (01:00:28), se o banco do estoque aguentar. O próprio vídeo avisa que 50 workers derrubariam o banco (01:00:58). A Etapa 2 mede onde a escala deixa de ser linear.
- **Chaves de idempotência** vivem cerca de um dia (01:04:48). Os IDs processados precisam viver mais que o tempo máximo de uma mensagem na DLQ (01:09:39), e a DLQ precisa guardar mais tempo que a fila principal (01:10:04).
- **O hold que "venceu"** (01:48:50): uma autorização de cartão costuma valer dias (7 no Stripe, por padrão). Se ela venceu antes da captura, a saga ficou parada esse tempo todo, e é esse o caso que o alerta de saga parada precisa pegar.
- **Laboratório:** os números do vídeo cabem num notebook. 2.000 pedidos por minuto são ~33 por segundo, e o worker do estoque leva 60 ms por mensagem para dar 1.000 por minuto.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/orders` | Header `Idempotency-Key`. → `202 { order_id, status: pending }`. Mesma chave com outro body → `422`. Primeira tentativa ainda rodando → `409` com `Retry-After: 1` |
| POST | `/orders/{id}/cancel` | `202` enquanto `pending`; `409` depois de `confirmed` |
| GET | `/orders/{id}` | Status e passo atual |
| GET | `/my-orders` | Modelo de leitura, paginado |
| GET | `/admin/dlq`, POST `/admin/dlq/{id}/replay`, POST `/admin/dlq/{id}/discard` | Ferramenta da DLQ (`discard` exige `{ reason }`) |
| GET | `/admin/sagas?stuck=true` | Pedidos parados no mesmo passo |
| GET | `/metrics` | Idade da linha mais antiga não enviada do outbox, profundidade e idade da mensagem mais antiga por fila, profundidade da DLQ, duplicatas recusadas por consumidor, sagas por passo, sagas paradas, compensações por tipo, atraso da projeção |

## Modelo de dados
Um banco por serviço. Nenhum serviço lê o banco de outro.
- **Pedidos:**
  - `orders(id, user_id, status, step, hold_id, total_cents, cancel_requested, created_at, updated_at)`, `order_items(order_id, product_id, product_name, qty, price_cents)`;
  - `idempotency_keys(key PRIMARY KEY, user_id, request_hash, status processing|done, response, created_at)`. Só o resultado final é guardado. Uma falha passageira libera a chave para o retry (01:04:33);
  - `outbox(id BIGSERIAL, aggregate_id, type, payload, created_at, published_at NULL)` com índice parcial nas linhas não publicadas;
  - `saga_instances(order_id PRIMARY KEY, step, status, step_deadline, attempts, updated_at)` (Etapa 4).
- **Estoque:** `stock(product_id PRIMARY KEY, available CHECK (available >= 0), reserved, sold)`, `reservations(order_id, product_id, qty, status reserved|released|sold)`, `processed_messages(consumer, message_id, processed_at, PRIMARY KEY (consumer, message_id))`, `outbox`.
- **Envio:** `shipments(order_id UNIQUE, carrier_ref, status booked|canceled|shipped)`, `processed_messages`, `outbox`.
- **Pagamento:** `payments(order_id UNIQUE, hold_id, status held|captured|voided|capture_unknown, updated_at)`, `payment_history(order_id, kind, amount_cents, at)`. A captura e um eventual reembolso ficam os dois no histórico (01:49:23). Também `processed_messages` e `outbox`.
- **Leitura** (Etapa 5): `my_orders(order_id PRIMARY KEY, user_id, created_at, items_summary, total_cents, order_status, payment_status, shipment_status, source_seq jsonb, updated_at)`, com índice em `(user_id, created_at DESC)`.
- **Envelope dos eventos:** `{ event_id, type, order_id, seq, occurred_at, correlation_id, payload }`. A chave de partição é o `order_id`, e `seq` cresce por pedido dentro de cada serviço.

## Arquitetura alvo
```mermaid
flowchart LR
  C[Cliente] --> OS[Serviço de pedidos]
  OS --> ODB[(Pedidos + outbox<br/>+ chaves de idempotência)]
  ODB --> RL[Relay] --> B{{Broker<br/>partição por order_id}}
  B --> INV[Estoque] --> IDB[(Estoque + processadas<br/>+ outbox)]
  B --> SH[Envio] --> CR[Mock da transportadora]
  B --> PAY[Pagamento] --> PSP[Mock do processador]
  INV & SH & PAY -- eventos pelo outbox --> B
  B --> OS
  B --> PJ[Projeção] --> RDB[(Modelo de leitura)]
  C -- meus pedidos --> RDB
  B -. falhou demais .-> DLQ[[DLQ + alerta]]
  ORQ[Orquestrador<br/>Etapa 4] -. comandos .-> B
```

## Plano de implementação incremental

**Etapa 1 — Eventos que não se perdem nem se repetem** (vídeo 00:48:21 – 01:06:54)
- **Mostrar o problema**, a partir da Etapa 5 do EC-16 ou de uma versão mínima com pedidos, estoque e broker:
  - **perda:** `CRASH_AFTER_COMMIT` em 10% dos pedidos. Contar os pedidos sem evento (00:49:23);
  - **os consertos que falham:**
    - publicar antes de gravar inverte a falha: o estoque é reservado para um pedido que não existe (00:50:02);
    - o retry em memória morre junto com o processo (00:50:33).

    Mostrar os dois com flags;
  - **duplicata no consumidor:** o worker do estoque morre depois de reservar e antes do ack. Contar as reservas em dobro;
  - **duplicata no cliente:** a resposta se perde e o app reenvia o pedido (01:03:15). Contar os pedidos em dobro.
- **Outbox** (00:51:46):
  - o pedido e a linha do outbox entram na mesma transação;
  - um relay por polling lê as linhas pendentes (`FOR UPDATE SKIP LOCKED`, em lotes, na ordem de `id`), publica, espera a confirmação do broker e marca `published_at`;
  - o relay pode publicar duas vezes se morrer antes de marcar. É at-least-once, de propósito (00:54:58);
  - métrica: idade da linha mais antiga não enviada. O alerta é por ela, não pelo processo vivo (01:33:13).
- **Log tailing (opcional)** (00:53:28): o mesmo relay lendo o WAL com Debezium, como no CDC do EC-11. Comparar atraso e carga no banco.
- **Consumidor idempotente** (01:04:50):
  - numa transação: `INSERT INTO processed_messages ... ON CONFLICT DO NOTHING` e, se a linha entrou, o trabalho;
  - se não entrou, é repetida: ack e nada mais;
  - a corrida entre dois workers com a mesma mensagem (01:05:21) é decidida pelo banco, não pela memória.

  O vídeo diz que o segundo insert falha (01:06:02). No Postgres, ele primeiro **espera** o commit da primeira transação e só então falha. Medir essa espera com dois workers e um tempo de visibilidade curto.
- **Reserva condicional:** `UPDATE stock SET available = available - $q, reserved = reserved + $q WHERE product_id = $p AND available >= $q`. Zero linhas afetadas = sem estoque. A última unidade não é mais reservada duas vezes, mas falta dizer ao pedido. É a Etapa 3.
- **Chave de idempotência na API** (01:03:51): gravada em `processing` antes do trabalho e em `done`, com a resposta, no fim. Uma repetição com `processing` recebe `409`; uma com `done` recebe a resposta guardada.
- **Escrita idempotente por natureza** (01:06:16): onde der, preferir "status = shipped" a "estoque − 2". Listar no `NOTES.md` quais operações são idempotentes por natureza e quais precisam do registro.
- **Exactly-once** (01:06:32): o banco e o e-mail estão fora do broker. O que se constrói é at-least-once com efeito único.

**Etapa 2 — Pico de vendas, ordem e mensagens venenosas** (vídeo 00:55:35 – 01:11:01)
- **Nivelamento de carga** (00:57:37): 10 mil pedidos em 5 minutos contra um worker de estoque de 1.000 por minuto.
  - Gráfico da profundidade e da idade da mensagem mais antiga.
  - Conferir com a conta: pico de ~5.000 e o tempo para esvaziar.
- **Consumidores concorrentes** (00:59:24): 1, 5, 10 e 20 workers.
  - Achar onde o banco do estoque vira o gargalo (01:00:58) e fixar um máximo de workers.
- **Ordem** (01:01:05): com 5 workers, o cliente cancela segundos depois de pedir.
  - Contar as reservas que sobram para pedidos cancelados.
  - Depois, particionar por `order_id`: as mensagens do mesmo pedido vão para um worker por vez, em ordem.
  - **A ordem precisa valer de ponta a ponta.** O vídeo resolve a ordem no broker (01:01:36). Se o relay publicar em paralelo, ele mesmo troca a ordem antes do broker. Por isso o relay publica na ordem de `id` dentro de cada pedido. O consumidor também confere o `seq`.
  - **Head-of-line** (01:01:45): uma mensagem presa segura os outros pedidos da mesma partição. Medir com uma mensagem lenta.
- **Mensagem venenosa e DLQ** (01:07:14):
  - um `product_id` quebrado vai para a DLQ na primeira falha, porque não vai se consertar (01:08:26);
  - um timeout ganha até 5 tentativas com backoff (filas de retry do EC-03);
  - a mensagem vai com o erro e o número de tentativas anexados.
- **DLQ é a caixa de entrada de uma pessoa, não uma lixeira** (01:08:55):
  - alerta assim que a profundidade sai de zero (01:10:15);
  - reprocessar com a ferramenta depois de corrigir o dado.
  - Antes de reprocessar, conferir as mensagens posteriores do mesmo pedido: a DLQ quebra a ordem (01:09:39). Exemplo: o `order_canceled` já rodou e o `order_placed` voltou da DLQ.
  - Retenção da DLQ maior que a da fila principal (01:10:04).

**Etapa 3 — Saga por coreografia** (vídeo 01:46:36 – 01:52:16)
- **Mostrar o problema:**
  - **Two-phase commit:** um coordenador pequeno, implementado, com `PREPARE TRANSACTION` do Postgres nos bancos de pedidos e de estoque (exige `max_prepared_transactions > 0`).
    - Medir a latência a mais.
    - Matar o coordenador entre o prepare e o commit. As linhas ficam travadas, e o próximo pedido do mesmo produto espera. Mostrar `pg_prepared_xacts` e o tempo de espera (01:47:43).
    - O broker e o processador de pagamento nem participam, porque não falam XA.
  - **Sem compensação:** com 10% de recusas na captura, contar estoques reservados e entregas ativas de pedidos que nunca vão ser pagos.
- **Saga por eventos**: cada serviço escuta, faz o seu passo numa transação local com outbox e anuncia o resultado (01:50:48).
  - Caminho feliz: `order_placed` → `stock_reserved` → `shipment_booked` → `payment_captured` → pedido `confirmed`.
  - Falhas: `stock_reservation_failed`, `shipment_booking_failed` e `payment_capture_failed`. Cada uma dispara as compensações: `stock_released`, `shipment_canceled` e `hold_voided` (01:51:29).
- **A ordem dos passos:** o mais difícil de reverter vai por último (01:49:43).
  - Estoque e entrega se desfazem fácil; dinheiro capturado só volta por reembolso, que é lento, pode ter taxa e aparece para o cliente.
  - O hold já existe desde o checkout, e anular um hold é barato.
- **A captura ambígua:** se a captura der timeout, o dinheiro pode ter sido capturado. Não dá para compensar a entrega e o estoque antes de saber.
  - O passo fica `capture_unknown`.
  - Consulta pela chave de idempotência, como no EC-17.
  - Só depois decide entre confirmar e compensar.
- **Compensações idempotentes e com retry** (01:49:57). A que não der certo depois de N tentativas vai para a DLQ, com alerta: uma pessoa resolve (01:50:07).
- **Cancelamento do cliente** (RF-03): `order_cancel_requested` segue pela mesma partição. Cada serviço compensa o que já fez, e um passo que chegar depois do cancelamento é compensado assim que termina.
- **Estados intermediários visíveis** (01:53:40): o status mostra o passo. O efeito colateral, que outro cliente vê o último par "reservado" e depois de volta (01:50:07), é medido, não escondido.
- **Saga parada** (01:53:57): um watchdog marca pedidos parados no mesmo passo por mais de 1 minuto e dispara o alerta. Testar com a transportadora sem responder.
- **Script de invariantes** (RNF-03) e o **caos**:
  - 1.000 pedidos com 10% de recusas na captura, 5% sem estoque e 5% de falhas na transportadora;
  - crashes aleatórios nos serviços.

  Depois que tudo assenta, nenhuma invariante pode falhar.

**Etapa 4 — Saga por orquestração** (vídeo 01:52:16 – 01:54:17)
- O mesmo fluxo com um orquestrador. Ele manda comandos (`reserve_stock`, `book_shipment`, `capture_payment`, `release_stock`, `cancel_shipment`, `void_hold`) e espera as respostas (01:52:16).
- Estado durável em `saga_instances`. O passo é gravado antes do comando sair, pelo outbox (01:52:55).
  - Matar o orquestrador no meio de 100 sagas.
  - Na volta, ele retoma do passo gravado e reenvia o comando. O comando é idempotente pela chave `order_id + passo`.
- Timeout por passo dirigido pelo `step_deadline`: reenviar ou compensar.
- O orquestrador decide a ordem dos passos; as regras de negócio continuam nos serviços (01:53:13).
- **Comparar** as duas sagas, no `NOTES.md`:
  - acrescentar um passo de antifraude entre a reserva e a captura: arquivos, serviços e tipos de evento tocados em cada versão (01:52:07);
  - responder "onde o pedido X parou?" em cada versão: quanto tempo, e consultando o quê;
  - procurar laços de eventos na coreografia (01:52:14).
- **Alternativa descartada:** motores de execução durável (Temporal, Camunda) fazem o que este orquestrador faz. Aqui ele é implementado porque é o objeto de estudo. O `NOTES.md` diz o que esses motores dariam pronto.

**Etapa 5 — Meus pedidos com CQRS** (vídeo 01:54:25 – 01:58:09)
- **Mostrar o problema** (01:54:38):
  - a página monta cada visita chamando pedidos, catálogo e envio (a agregação do EC-16);
  - com o envio em 500 ms, medir o p99 da página;
  - na carga do pico, medir as consultas por segundo que ela gera nos bancos de escrita.
- **Modelo de leitura** (01:55:23): uma linha pronta por pedido em `my_orders`, mantida por uma projeção que consome os eventos.
  - `order_placed` já carrega os nomes dos produtos (01:55:59): a projeção não precisa chamar o catálogo.
  - A projeção é idempotente: upsert pelo `order_id`, e o `seq` de cada serviço em `source_seq`.
  - Ela tolera desordem entre serviços. A partição por `order_id` ordena os eventos de um serviço, não os de serviços diferentes. Um `payment_captured` pode chegar antes do `order_placed`, e o status de cada campo só anda para a frente.
  - Pode ficar numa tabela do mesmo Postgres: CQRS não exige dois bancos (01:56:30). Aqui ela fica num banco próprio, porque junta dados de três serviços.
- **Read-your-own-writes** (01:57:33): o app guarda o pedido devolvido pelo `POST` e o mostra até ele aparecer na projeção. Medir o atraso da projeção (p50 e p99) na carga do pico.
- **Reconstrução** (01:57:41): apagar o modelo de leitura e reconstruí-lo.
  - Para reler os eventos é preciso tê-los guardados. O vídeo também manda limpar o outbox depois do envio (00:55:19), e o RabbitMQ apaga a mensagem consumida.
  - Escolher e justificar entre três opções: retenção no Kafka, uma tabela de eventos arquivados, ou refazer a partir dos bancos de escrita.
  - Medir o tempo da reconstrução. O resultado precisa ser idêntico ao modelo de antes.
- Só esta tela usa CQRS. As outras leem o modelo que escrevem (01:57:52).

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa, com os serviços reais do compose.
- [ ] Etapa 1: 1.000 pedidos com `CRASH_AFTER_COMMIT` em 10% → zero pedidos sem evento. Consumidor morrendo antes do ack em 10% → zero reservas duplicadas.
- [ ] Etapa 1: a mesma `Idempotency-Key` enviada 10 vezes em paralelo → 1 pedido; as repetições recebem `409` enquanto a primeira roda e a mesma resposta depois.
- [ ] Etapa 2: o pico de 10 mil pedidos termina sem erro no estoque, e o `NOTES.md` traz a curva da fila ao lado da conta.
- [ ] Etapa 2: pedir e cancelar em seguida, 1.000 vezes, com 5 workers → zero reservas para pedidos cancelados.
- [ ] Etapa 2: uma mensagem venenosa vai para a DLQ na primeira tentativa, com o erro anexado, e o alerta dispara. Depois da correção, o reprocessamento reserva o estoque uma vez.
- [ ] Etapa 3: 100 clientes disputando os últimos 10 pares → exatamente 10 pedidos `confirmed`; os outros 90 terminam `canceled`, com o hold anulado e o e-mail enviado.
- [ ] Etapa 3: o caos com 1.000 pedidos termina sem nenhuma invariante quebrada, e a transportadora sem responder dispara o alerta de saga parada.
- [ ] Etapa 4: o mesmo caos passa com o orquestrador sendo morto no meio. O `NOTES.md` traz a comparação com a coreografia.
- [ ] Etapa 5: uma visita a `/my-orders` não faz nenhuma consulta aos bancos de escrita. O atraso da projeção tem p99 < 2 s no pico. A reconstrução gera um modelo idêntico.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Os consertos que falham:** publicar antes de gravar, retry em memória e outbox, com os mesmos crashes. Pedidos sem evento e eventos sem pedido em cada um.
2. **Polling vs log tailing:** atraso do evento e consultas por segundo no banco de pedidos.
3. **A corrida do `UNIQUE`:** dois workers com a mesma mensagem. Quanto tempo o segundo insert espera, e o que acontece se a primeira transação fizer rollback?
4. **Pico:** curva da fila com 1 e 5 workers, comparada com a conta. Onde a escala deixa de ser linear?
5. **Ordem:** pedir e cancelar com 5 workers, sem partição, com partição e com o relay publicando em paralelo.
6. **Head-of-line:** uma mensagem que demora 30 s. Quantos outros pedidos da mesma partição atrasam?
7. **2PC:** latência a mais e o efeito de matar o coordenador entre o prepare e o commit.
8. **Coreografia vs orquestração:** o passo de antifraude e a pergunta "onde parou?".
9. **Janela de inconsistência:** com que frequência outro cliente vê o último par "reservado" e depois disponível de novo?
10. **CQRS:** p99 de "meus pedidos" e consultas nos bancos de escrita, antes e depois. Atraso da projeção no pico e tempo de reconstrução.

## Perguntas para reflexão
- Por que publicar antes de gravar não resolve a escrita dupla? E por que o retry em memória também não?
- O outbox garante at-least-once. Onde exatamente nasce a duplicata, e quem a absorve?
- O segundo insert "falha" (01:06:02), ou espera? O que isso muda no throughput sob duplicatas?
- A ordem por chave no broker basta? Onde mais a ordem pode se perder entre o commit e o consumidor?
- Por que a captura vai por último, e não a reserva de estoque?
- A captura deu timeout. Por que não compensar logo?
- Reservar o estoque no checkout, de forma síncrona e com TTL como no EC-14, ou depois, na saga? O que o cliente vê em cada caso?
- Compensação não é desfazer (01:49:04). O que fica no histórico depois de um pedido cancelado, e por que isso está certo?
- Coreografia ou orquestração: com quantos passos, ou com que tipo de compensação, você trocaria (01:53:28)?
- Por que CQRS não exige dois bancos nem event sourcing (01:56:30)? Em que situação você usaria event sourcing aqui?
- O modelo de leitura saiu errado por um bug na projeção. De onde ele é reconstruído no seu desenho?

## Fora de escopo
Event sourcing (o vídeo só o define, 01:56:53; está no EC-29), transações do Kafka (exactly-once dentro do broker; opcional no EC-22, Etapa 5), motores de saga prontos (só na comparação da Etapa 4), cache (EC-13), timeouts, retries e circuit breaker nas chamadas síncronas (EC-17), lock distribuído (EC-14 e EC-15), multirregião.
