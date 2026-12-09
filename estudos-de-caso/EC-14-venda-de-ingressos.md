# EC-14 — Venda de ingressos (tipo Ticketmaster)

- **Fonte:** [vídeo 5](https://www.youtube.com/watch?v=fhdPyoO6aXI&t=143s) 00:02:23 – 00:58:06 (requisitos em 00:02:23, entidades e API em 00:09:24, compra em duas fases em 00:14:35, design de alto nível em 00:17:42, expiração da reserva em 00:28:10, lock distribuído em 00:31:10, busca em 00:37:24, mapa de assentos em tempo real em 00:46:43, fila virtual em 00:51:24, escala em 00:54:18)
- **Dificuldade:** intermediário
- **Relação com outros ECs:**
  - O EC-11 já resolve o double booking com update condicional, a reserva pendente com expiração, o pagamento fora da transação, a reconciliação e a busca com Elasticsearch + CDC. A Etapa 1 parte dessa solução, aplicada a assentos.
  - O que é novo aqui é o pico de um evento só: a reserva no Redis com TTL, o mapa de assentos para 100 mil pessoas e a fila virtual.
  - O EC-15 aplica a mesma reserva com TTL a motoristas.
- **Conceitos de system design:** compra em duas fases, reserva temporária (hold) com TTL, expiração preguiçosa vs job agendado, lock distribuído com TTL (`SET NX PX`), dono do lock, update condicional como garantia final (fencing), pagamento assíncrono com webhook, autorizar e capturar, anulação e estorno, invariantes, CAP por caminho, long polling vs SSE, fan-out com agregação, fila virtual (sala de espera), controle de admissão, token de admissão assinado, justiça na fila, partição quente

## Objetivo de aprendizado
Vender um evento disputado (100 mil pessoas para 20 mil assentos no mesmo minuto) sem vender um assento duas vezes e sem derrubar o backend.
Duas lições:
- O Redis com TTL segura o assento e melhora a experiência, mas quem garante que não há venda dupla é o update condicional no banco.
- Quando há mais gente do que assentos, a resposta não é escalar o backend. É controlar quem entra (fila virtual).

## Contexto
Site de venda de ingressos: a pessoa abre a página do evento, vê o mapa de assentos, reserva e paga (vídeo 00:02:43).
A compra tem duas fases (00:14:35): escolher os assentos, que ficam reservados por 10 minutos, e pagar dentro desse prazo. O pagamento usa um processador tipo Stripe, que responde de forma assíncrona por webhook (00:26:44).

Premissas:
- a busca de eventos fica de fora: é a Etapa 5 do EC-11, e o vídeo usa a mesma solução (Elasticsearch + CDC, 00:37:24 – 00:42:23);
- o cadastro de eventos por administradores fica de fora (00:09:58);
- o usuário vem do token no header, nunca do body (00:15:58);
- o processador de pagamento é um mock com latência, recusas, webhooks atrasados, repetidos e fora de ordem, todos configuráveis;
- uma reserva tem de 1 a 4 assentos do mesmo evento, tudo ou nada. O vídeo usa um assento só (00:15:34).

## Requisitos funcionais
- [ ] RF-01 — Página do evento: evento, local, artista e mapa de assentos com o estado de cada um (livre, reservado, vendido).
- [ ] RF-02 — Reservar de 1 a 4 assentos por 10 minutos (00:14:53), tudo ou nada. Assento reservado por outra pessoa ou vendido → `409`, e nenhum dos assentos pedidos fica reservado.
- [ ] RF-03 — Desistir da reserva antes do prazo.
- [ ] RF-04 — Confirmar com pagamento. Os assentos só viram vendidos quando o webhook do processador confirma. Pagamento recusado: a reserva continua até o prazo, e a pessoa pode tentar de novo.
- [ ] RF-05 — Reserva vencida volta a ficar livre no instante em que vence, sem esperar um job (00:30:55).
- [ ] RF-06 — Minhas compras.
- [ ] RF-07 (Etapa 3) — Mapa de assentos atualizado em tempo real.
- [ ] RF-08 (Etapa 4) — Sala de espera para eventos marcados: posição na fila, estimativa de espera e aviso de esgotado.

## Requisitos não funcionais
- RNF-01 — Consistência forte na compra, disponibilidade na visualização (00:05:30 – 00:06:52). Nenhum assento é vendido duas vezes, aconteça o que acontecer (Redis fora, instância morta, webhook repetido). Ver o evento continua funcionando mesmo com a compra degradada, e o mapa pode atrasar ~1 s.
- RNF-02 — Pico: de 100 mil a 1 milhão de pessoas no mesmo evento (00:07:51, 00:50:51). Quem não puder ser atendido espera na fila em vez de receber `5xx`.
- RNF-03 — A reserva dura 10 minutos, com tolerância de 1 s.
- RNF-04 — Dinheiro: todo pagamento capturado corresponde a uma compra confirmada. Os outros são anulados (autorização) ou estornados (captura).
- RNF-05 — Latência (premissa deste EC): reservar com p99 < 300 ms para quem já passou pela fila; mudança no mapa visível em até 1 s.

## Estimativas de capacidade
O vídeo deixa as contas para quando elas mudam uma decisão (00:54:27). As que mudam:
- **Leitura vs escrita** (00:07:07): com conversão de 1%, são ~100 visualizações por compra. As partes fixas da página (evento, local, artista) podem ficar em cache sem expirar (00:56:12). Só o estado dos assentos muda.
- **Quem compra:** 1 milhão de pessoas para 50 mil assentos (00:50:51), com 2 assentos por compra, dão 25 mil compradores, ou seja, 2,5% das pessoas. Os outros 97,5% vão sair sem ingresso, e o sistema deveria dizer isso cedo.
- **Sem fila:** 1 milhão de pessoas recarregando o mapa a cada 5 s são 200 mil leituras por segundo, e quase todo clique num assento disputado vira uma escrita que falha.
- **Mapa em tempo real** (00:49:27): 100 mil pessoas olhando o mapa enquanto 20 mil assentos mudam de estado em ~5 minutos (~67 mudanças por segundo).
  - Se cada mudança virar uma mensagem para cada pessoa, como o vídeo propõe (00:50:11), são ~6,7 milhões de mensagens por segundo.
  - Com um resumo das mudanças por pessoa a cada segundo, são 100 mil por segundo.
- **Expiração com job:** com um cron a cada 10 minutos, um assento que devia voltar às 12:00 pode ficar preso até ~12:10 (o exemplo do vídeo: 19 minutos de reserva em vez de 10, 00:30:55).
- **Fila:** tempo para esgotar = assentos ÷ (pessoas admitidas por minuto × fração que compra × assentos por compra). Admitindo 500 pessoas por minuto, com 80% comprando 2 assentos, saem 800 assentos por minuto, e 50 mil assentos esgotam em ~62 minutos.
- **Laboratório:**
  - um evento com 20 mil assentos (configurável);
  - preferência por assento com distribuição de Zipf, para todo mundo querer as primeiras fileiras;
  - de 10 mil a 100 mil usuários virtuais no k6, até onde a máquina aguentar (vários containers do k6, se precisar).

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| GET | `/events/{id}` | Evento, local e artista (parte fixa, cacheável) |
| GET | `/events/{id}/seats` | Mapa: estado de cada assento + versão do mapa |
| POST | `/events/{id}/holds` | `{ ticket_ids }` → `201 { hold_id, expires_at }` ou `409` |
| DELETE | `/holds/{id}` | Desiste da reserva (só o dono) |
| POST | `/holds/{id}/confirm` | `{ payment_method }` → `202 { booking_id }`: autoriza o pagamento; o resultado chega pelo webhook |
| POST | `/webhooks/payments` | Chamado pelo mock do processador. Assinado e idempotente |
| GET | `/bookings/{id}`, `/me/bookings` | Estado da compra / minhas compras |
| GET | `/events/{id}/stream` | (Etapa 3) SSE com as mudanças do mapa |
| POST | `/events/{id}/queue` | (Etapa 4) Entra na sala de espera → `{ queue_id }` |
| GET | `/queue/{id}` | (Etapa 4) Posição, estimativa, `sold_out` e, quando admitido, o token de admissão |
| GET | `/metrics` | Reservas/s e `409`/s, reservas ativas, vendas, pagamentos por estado, conexões SSE, mensagens/s, tamanho da fila, admitidos ativos |

## Modelo de dados
Postgres. A compra exige transação e update condicional; o vídeo escolhe Postgres e diz que um NoSQL com transações também serviria (00:22:14).
- `events(id, venue_id, performer_id, name, starts_at, on_sale_at, queue_enabled, admission_rate)`
- `venues(id, name, city, layout JSONB)`, `performers(id, name)`
- `tickets(id, event_id, section, row, number, price_cents, status available|sold, booking_id, hold_id, hold_user_id, hold_expires_at)` + índice `(event_id)`. As três colunas `hold_*` existem só na Etapa 1. Na Etapa 2 a reserva vai para o Redis.
- `bookings(id, hold_id UNIQUE, user_id, event_id, ticket_ids, amount_cents, status pending_payment|confirmed|failed|refunded, payment_id UNIQUE, created_at)`. O `UNIQUE` em `hold_id` impede que a mesma reserva gere duas compras.
- `payment_events(provider_event_id PRIMARY KEY, booking_id, type, received_at)`. Deduplica os webhooks.
- Redis, na Etapa 2:
  - `hold:t:{ticket_id}` → `hold_id`, com TTL;
  - `hold:{hold_id}` → `{ user_id, event_id, ticket_ids }`, com TTL;
  - `holds:e:{event_id}`, um ZSET de `ticket_id` com score = vencimento, para montar o mapa com uma consulta;
  - `sold:e:{event_id}`, um SET dos assentos vendidos, reconstruível a partir do banco.
- Redis, na Etapa 4: `queue:{event_id}` (ZSET por chegada ou por sorteio) e `admitted:{event_id}` (ZSET de usuário → vencimento da admissão).

## Arquitetura alvo
```mermaid
flowchart LR
  C[Cliente] --> SE[Sala de espera]
  SE <--> RQ[(Redis: fila)]
  AC[Controle de admissão] --> RQ
  C -- token de admissão --> API[API de eventos e reservas]
  API <-->|reservas com TTL| RH[(Redis: reservas)]
  API -- update condicional --> PG[(Postgres)]
  API -- autoriza / captura / anula --> PSP[Mock do processador]
  PSP -. webhook .-> API
  API -- mudanças --> PS[[Pub/sub por evento]]
  PS --> GW[Gateway SSE] -- resumo por segundo --> C
```

## Plano de implementação incremental

**Etapa 1 — Duas fases, com a reserva no banco**
- Ponto de partida: a reserva pendente com update condicional do EC-11 (Etapas 2 e 3), aplicada a assentos. Reservar é um único update, tudo ou nada:

  ```sql
  UPDATE tickets
     SET hold_id = $h, hold_user_id = $u, hold_expires_at = now() + interval '10 minutes'
   WHERE event_id = $e AND id = ANY($ids) AND status = 'available'
     AND (hold_expires_at IS NULL OR hold_expires_at < now())
  ```

  Se o número de linhas afetadas for menor que o de assentos pedidos, desfaz a transação e responde `409`.
- **Expiração preguiçosa:** "reservado" é calculado (`hold_expires_at > now()`). Não existe status `reserved` gravado, então não há job de limpeza nem atraso. O vídeo descarta guardar o vencimento no banco por deixar o modelo "confuso", com um status que não corresponde à realidade (00:29:40). Sem a coluna de status `reserved`, essa confusão não existe. Medir o atraso do cron do vídeo (00:29:52) como experimento.
- **Pagamento:**
  1. `confirm` cria a compra `pending_payment` e pede ao mock uma autorização, com o `hold_id` como chave de idempotência.
  2. O webhook chega e o app tenta vender, numa transação: `UPDATE tickets SET status = 'sold', booking_id = $b WHERE id = ANY($ids) AND hold_id = $h AND status = 'available'`.
  3. Se todos os assentos foram vendidos, captura o pagamento e confirma a compra. Se não (a reserva venceu e outra pessoa pegou um dos assentos), anula a autorização e marca a compra como `failed`.
  4. O webhook é idempotente (`payment_events`) e funciona fora de ordem e repetido.
- O vídeo cobra e só depois marca vendido (00:27:24). Autorizar e só capturar depois do update condicional evita cobrar quem perdeu o assento.
- Script de invariantes, rodado depois de todo teste de carga e de caos:
  - nenhum assento em duas compras confirmadas;
  - toda captura no mock tem compra confirmada;
  - toda autorização sem compra confirmada foi anulada.
- **Mostrar o problema:** abertura de vendas no k6, com milhares de usuários na mesma fração de segundo pedindo as primeiras fileiras. Medir:
  - reservas/s e p99;
  - fração de `409`;
  - CPU do Postgres e espera por lock (`pg_stat_activity`, `pg_locks`).

  As escritas se concentram em poucas linhas de um único evento, e o banco vira o gargalo.

**Etapa 2 — Reserva no Redis, com o banco como garantia** (vídeo 00:31:10 – 00:35:00)
- A solução do vídeo: a reserva vira uma chave no Redis com TTL de 10 minutos, e reservar não escreve no banco (00:31:56). Implementar com um script Lua, que faz tudo de forma atômica:
  - confere se nenhum assento pedido está em `sold:e:{event_id}`;
  - cria `hold:t:{ticket_id}` para cada assento com `NX` e TTL, tudo ou nada;
  - registra os assentos em `holds:e:{event_id}`.
- O vídeo só diz que grava a chave com TTL. Sem `NX`, a segunda pessoa sobrescreve a reserva da primeira. O valor é o `hold_id`, para que só o dono possa desistir ou confirmar (comparar e apagar, também em Lua).
- **Mapa:** o vídeo busca os assentos livres no banco e consulta cada um no Redis (00:32:29), o que dá 20 mil consultas por visualização. Comparar com `MGET` em lote e com uma leitura do ZSET do evento (`ZRANGE ... BYSCORE` a partir de agora).
- **Confirmação:** o update condicional da Etapa 1 continua sendo a garantia (fencing). A chave no Redis pode vencer durante o pagamento. Por exemplo, a pessoa confirma aos 9:59 e o processador demora 30 s, e outra pessoa reserva o mesmo assento nesse intervalo.
  - Reproduzir com TTL de 10 s nos testes e 15 s de latência no mock: as duas pessoas autorizam, só uma leva, e a outra tem a autorização anulada.
  - Correção a medir: ao iniciar o pagamento, o dono renova a reserva por mais alguns minutos (`PEXPIRE` se o valor bater).
- **Redis fora** (00:33:51): o vídeo aceita perder as reservas dos últimos 10 minutos, e "quem pagar primeiro leva", porque o Postgres garante a escrita (00:34:26). Isso só vale com o update condicional.
  - Reproduzir parando o Redis e também com um failover (réplica promovida sem as últimas escritas).
  - Conferir zero vendas duplas e contar as autorizações anuladas.
  - Decidir o que fazer com reservas novas enquanto o Redis está fora (voltar à reserva no banco da Etapa 1, ou `503` com `Retry-After`) e medir.
- Medir reservas/s e p99 sob o mesmo pico da Etapa 1.

**Etapa 3 — Mapa de assentos em tempo real** (vídeo 00:46:43 – 00:50:31)
- **Mostrar o problema:** com o mapa carregado uma vez, a maior parte dos cliques no pico cai em assentos que já foram pegos (00:47:44). Medir a taxa de `409` em função da idade do mapa.
- Três versões, comparadas sob a mesma carga:
  1. polling a cada N segundos;
  2. long polling (00:48:21);
  3. Server-Sent Events (00:49:27). O vídeo prefere SSE a WebSocket porque o fluxo só vai do servidor para o cliente (00:49:50).
- Toda reserva, desistência, venda e vencimento publica no canal do evento, pelo pub/sub do EC-07 entre instâncias.
- Vencimentos também precisam virar evento. O aviso de chave expirada do Redis (keyspace notifications) só sai quando o Redis remove a chave, o que pode atrasar. Varrer o ZSET do evento por score a cada segundo.
- **Agregação:** o vídeo empurra cada mudança (00:50:11). O gateway SSE junta as mudanças e manda um resumo por segundo para cada conexão. Medir mensagens/s e CPU do gateway nas duas formas.
- Reconexão sem buraco: o mapa tem número de versão. Quem reconecta recebe o mapa inteiro e depois só os resumos com versão maior.
- Medir:
  - latência mudança → tela (p99);
  - memória e CPU por 10 mil conexões;
  - taxa de `409` em cada versão.

**Etapa 4 — Fila virtual** (vídeo 00:50:51 – 00:53:19)
- **Mostrar o problema:** mesmo com Redis e SSE, 100 mil pessoas ao mesmo tempo veem o mapa "apagar" em segundos (00:50:51). O p99 do backend dispara, e quase todo clique falha.
- Sala de espera para eventos com `queue_enabled` (00:51:41):
  - entrar na fila é um `ZADD` em `queue:{event_id}`;
  - a posição é um `ZRANK`;
  - comparar ordem de chegada com sorteio. O vídeo lembra que a ordem de chegada favorece quem está perto dos servidores (00:52:17).
- **Atualização da posição:** o cliente consulta a posição com intervalo e variação aleatória (jitter), ou recebe por SSE, como o vídeo sugere (00:52:50). Medir quanto cada forma custa com 100 mil pessoas esperando. A sala de espera recebe o pico inteiro, então precisa ser barata.
- **Controle de admissão**, duas políticas:
  1. a do vídeo: a cada 100 assentos vendidos, entram as próximas 100 pessoas (00:52:32);
  2. por capacidade: entram R pessoas por segundo, com no máximo K pessoas comprando ao mesmo tempo. Quem foi admitido e não reserva em T minutos perde a vez.

  Comparar o tempo até esgotar e a capacidade ociosa do backend.
- **Token de admissão:** assinado (HMAC), com usuário, evento e validade. A rota de reserva exige o token quando a fila está ligada; sem ele, `403`. Testar quem tenta pular a fila chamando a API direto.
- **Esgotado:** quando os assentos livres (sem contar as reservas ativas) chegam a zero, a fila avisa. Se reservas vencerem, mais pessoas entram.
- Medir, com e sem fila, a 100 mil usuários:
  - p99 e erros do backend de reservas;
  - distribuição do tempo na fila;
  - tempo até esgotar;
  - fração dos admitidos que comprou.

## Critérios de aceite
- [ ] Testes cobrem os RFs com o mock do processador. O script de invariantes passa depois de todo teste de carga e de caos.
- [ ] Etapa 1: 1.000 pedidos simultâneos pelo mesmo assento → exatamente uma reserva. Pedido de 4 assentos com 1 já reservado → nenhum dos 4 fica reservado.
- [ ] Etapa 1: reserva vencida fica livre em até 1 s depois do prazo (TTL curto configurável nos testes). Webhook repetido ou fora de ordem não muda o resultado.
- [ ] Etapa 2: TTL de 10 s e processador com 15 s de latência → zero vendas duplas, e quem perdeu o assento teve a autorização anulada. Parar o Redis durante a carga → zero vendas duplas.
- [ ] Etapa 3: com 10 mil conexões SSE, a mudança de um assento aparece em até 1,5 s no p99. O `NOTES.md` compara a taxa de `409` das três versões.
- [ ] Etapa 4: reservar sem token de admissão válido → `403`. Com 100 mil usuários virtuais (ou o máximo que a máquina aguentar) e a fila ligada, o backend de reservas não devolve nenhum `5xx` e fica dentro do RNF-05.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Contas:** fração que compra, mensagens/s do mapa com e sem agregação, tempo até esgotar com cada taxa de admissão.
2. **Expiração:** quanto tempo um assento fica preso com cron a cada 1, 5 e 10 minutos, contra a expiração preguiçosa.
3. **Pico:** reservas/s, p99 e espera por lock com a reserva no Postgres (Etapa 1) e no Redis (Etapa 2).
4. **Mapa:** 20 mil consultas uma a uma vs `MGET` vs ZSET do evento.
5. **Pagamento lento:** compras perdidas por reserva vencida durante o pagamento, com e sem renovar a reserva ao iniciar o pagamento.
6. **Redis fora:** autorizações anuladas, reservas perdidas e tempo até voltar ao normal.
7. **Tempo real:** taxa de `409` com polling de 30 s e de 5 s, long polling e SSE.
8. **Fila:** ordem de chegada vs sorteio; política do vídeo vs taxa fixa; tempo até esgotar; capacidade ociosa.

## Perguntas para reflexão
- O Redis segura o assento; o banco impede a venda dupla. O que quebra se o update condicional sair e sobrar só o lock no Redis?
- O vídeo descarta guardar o vencimento no banco porque o modelo fica confuso (00:29:40). Na sua Etapa 1, ficou? O que de fato justificou levar a reserva para o Redis?
- Por que autorizar e só depois capturar, em vez de cobrar direto como no vídeo (00:27:24)?
- Ordem de chegada favorece quem está perto dos servidores (00:52:21). Sorteio é justo para quem? E contra robôs?
- O vídeo sugere particionar por `event_id` (00:55:30). Onde fica o show mais disputado? O que resolve o pico de um evento só?
- 97,5% das pessoas na fila vão sair sem ingresso. Quando e como avisar?
- O mapa (consistência eventual) mostra o assento livre e a reserva (consistência forte) responde `409`. Isso viola o requisito? O que a pessoa deve ver?
- A sala de espera recebe o pico inteiro. O que a deixa barata o bastante para isso?
- O vídeo pula as estimativas no começo e faz as contas só quando elas decidem algo (00:54:27). Qual conta deste EC mudou uma decisão?

## Fora de escopo
Busca de eventos (EC-11, Etapa 5; o vídeo usa Elasticsearch + CDC e cache da busca em CDN, 00:37:24 – 00:46:22), cadastro de eventos, vários tipos de ingresso e preço dinâmico, revenda, robôs e CAPTCHA (o rate limit por usuário é o EC-02), e-mail de confirmação (EC-03), pagamento real, sharding (só discutir, 00:55:20), multirregião.
