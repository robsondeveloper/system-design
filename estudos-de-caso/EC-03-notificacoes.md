# EC-03 — Sistema de notificações

- **Fonte:** [vídeo](https://www.youtube.com/watch?v=oz5c88cO5P8&t=4461s) 01:14:21 – 01:58:04 (lab em 01:57:39)
- **Dificuldade:** intermediário
- **Conceitos de system design:** processamento assíncrono, fila durável com ack, workers, fan-out, isolamento por canal, exponential backoff, dead letter queue, idempotência, at-least-once, transactional outbox, circuit breaker, prioridade

## Objetivo de aprendizado
Entender por que entrega exactly-once é impossível em sistemas distribuídos, e como chegar perto dela com at-least-once + idempotência. Separar "aceitar o pedido" de "fazer o trabalho".

## Contexto
Quando algo acontece no produto (pagamento aprovado, código de login, promoção), o usuário certo recebe a mensagem certa nos canais certos: push, SMS, e-mail e in-app. Outros serviços (pedidos, reembolsos) chamam o sistema de notificações. A entrega real é feita por provedores externos (APNS/FCM, Twilio, SendGrid), que são lentos (~0,5 s) e podem cair.

## Requisitos funcionais
- [ ] RF-01 — `POST /notify` registra a notificação e responde `202 Accepted` com `notification_id` sem esperar o envio.
- [ ] RF-02 — Canais: push, SMS, e-mail e in-app; cada notificação indica os seus.
- [ ] RF-03 — Categorias: `transactional` (pagamento, código de login) e `marketing` (promoções).
- [ ] RF-04 — Preferências: o usuário pode desligar marketing por canal. Transacionais não podem ser desligadas.
- [ ] RF-05 — In-app: listar notificações não vistas, contar não vistas e marcar como vista.
- [ ] RF-06 (Etapa 5) — Notificação pode ter `expires_at`: expirada não é enviada (código de login vale ~1 min).

## Requisitos não funcionais
- RNF-01 — Transacionais chegam em poucos segundos; marketing tolera atraso.
- RNF-02 — Não perder notificações (fila durável; o banco é a fonte da verdade).
- RNF-03 — Duplicata é pior que perda: o usuário **idealmente** nunca vê a mesma notificação duas vezes ("idealmente" porque garantir isso é impossível).
- RNF-04 — Um provedor lento ou fora do ar não atrasa os outros canais.
- RNF-05 — Absorver rajadas: campanha de 1M de notificações às 9h.

## Estimativas de capacidade
- 10M notificações/dia ≈ 115/s em média. O que importa é o pico: 1M de uma vez numa campanha.
- Cada chamada a provedor leva ~0,5 s. Envio síncrono em 3 canais prende o servidor por 1–2 s por notificação.
- ~100 escritas/s de linhas pequenas: Postgres resolve.

## Provedores simulados (obrigatório)
Um serviço `mock-providers` com endpoints `/push`, `/sms`, `/email` (e um segundo provedor de e-mail para a Etapa 5), configuráveis em tempo de execução:
- `latency_ms`, `error_rate`, `down` (liga/desliga);
- `timeout_after_send_rate`: registra a entrega mas não responde (o caso ambíguo);
- suporte opcional a header `Idempotency-Key` (descarta repetidas);
- `GET /deliveries` lista as entregas registradas, para os testes contarem duplicatas.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/notify` | Body `{ user_id, category, channels[], message, expires_at? }` → `202 { notification_id }` |
| GET | `/users/{id}/notifications?unseen=true` | Lista in-app e total de não vistas |
| POST | `/notifications/{id}/seen` | Marca como vista |
| PUT | `/users/{id}/preferences` | Ex.: `{ "marketing": { "sms": false, "email": true } }` |

## Modelo de dados
- `users(id, name, email, phone, device_token)` — o `device_token` é coletado na instalação do app e usado para push.
- `notification_preferences(user_id, channel, marketing_enabled)`.
- `notifications(id UUID, user_id, category, message, created_at, expires_at NULL, seen BOOLEAN DEFAULT false)` — `seen` só faz sentido no in-app, o único canal em que sabemos se o usuário viu.
- `notification_deliveries(notification_id, channel, status pending|sent|failed|skipped, attempts, last_error, updated_at)` com PK `(notification_id, channel)`. Adaptação ao curso, que usa um único `status`: com uma fila por canal, cada canal precisa do próprio estado.
- `outbox(id, notification_id, status pending|published, created_at)` (Etapa 4).

## Arquitetura alvo
```mermaid
flowchart LR
  S[Serviços do produto] -->|POST /notify| API[Notification API]
  API -->|1 transação| PG[(Postgres<br/>notificações + outbox)]
  RL[Outbox relay] -->|lê pendentes| PG
  RL --> X{{Exchange fan-out}}
  X --> QP[fila push] --> WP[workers push] --> P1[APNS/FCM mock]
  X --> QS[fila sms] --> WS[workers sms] --> P2[SMS mock]
  X --> QE[fila email] --> WE[workers email] --> P3[Email mock]
  X --> QI[fila in-app] --> WI[workers in-app]
  WP & WS & WE & WI --> R[(Redis<br/>chaves de idempotência)]
  WP & WS & WE --> DLQ[Dead letter queue]
```

## Plano de implementação incremental

**Etapa 1 — Envio síncrono**
- `POST /notify` grava no banco, chama os provedores em sequência, atualiza para `sent` e só então responde.
- Preferências e in-app já funcionando.
- Objetivo: sentir o problema (latência alta, throughput baixo, estado desconhecido após crash).

**Etapa 2 — Assíncrono com filas por canal**
- `POST /notify` grava e publica um "ticket" pequeno (só o `notification_id`) numa exchange de fan-out (RabbitMQ) e responde `202`.
- Uma fila por canal, cada uma com seus workers (fila durável em disco, ack manual, vários consumidores; ordem estrita não é necessária).
- O worker busca a notificação e o usuário no banco, verifica a preferência (marketing desligado → `skipped` + ack), chama o provedor, marca `sent` e dá ack.
- In-app: o worker só marca como entregue; o app consulta as não vistas.

**Etapa 3 — Falhas: backoff e DLQ**
- Retry com exponential backoff (1 s, 2 s, 4 s, …) e jitter, de preferência sem bloquear o worker (ex.: filas de retry com TTL + dead-letter exchange).
- Após N tentativas (ex.: 5) → dead letter queue e status `failed`.
- Script para inspecionar e reprocessar a DLQ.

**Etapa 4 — Duplicatas e escrita dupla**
- Chave de idempotência no Redis por `notification_id + canal` (só o `notification_id`, como no curso, bloquearia os outros canais da mesma notificação). Ordem: `SET NX` com TTL (~60 s) **antes** de chamar o provedor; já existe → descarta o ticket; falha no provedor → remove a chave para permitir o retry.
- Enviar a mesma chave ao provedor no header `Idempotency-Key`.
- Transactional outbox: `POST /notify` grava a notificação e uma linha em `outbox` na mesma transação e não publica mais nada. Um relay lê pendentes (`FOR UPDATE SKIP LOCKED`), publica e marca `published`. Se publicar duas vezes, a idempotência resolve.

**Etapa 5 — Follow-ups do curso**
- Prioridade: em cada canal, fila `transactional` e fila `marketing`, com workers dedicados para transacionais que o marketing não pode usar.
- Circuit breaker por provedor: após N falhas seguidas, para de chamar; a cada ~30 s, uma única chamada de teste verifica se voltou. Mensagens esperam na fila sem consumir tentativas.
- Provedor secundário de e-mail como fallback.
- Expiração: worker descarta notificação com `expires_at` vencido.

## Critérios de aceite
- [ ] Testes cobrem: `202` imediato, entrega nos canais pedidos, preferência de marketing respeitada, transacional ignora preferência, fluxo in-app (lista, contagem, marcar vista).
- [ ] Etapa 2+: `POST /notify` responde em < 50 ms mesmo com provedores a 1 s.
- [ ] Etapa 2+: com o e-mail a 5 s de latência, o p95 de SMS e push não muda.
- [ ] Etapa 3: provedor fora do ar → retries espaçados → DLQ após N tentativas.
- [ ] Etapa 4: com crash aleatório do worker após enviar e antes do ack, zero duplicatas nos provedores com idempotência ligada.
- [ ] Etapa 4: com crash da API entre a gravação no banco e a publicação, zero notificações perdidas.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Lab do curso:** um evento faz fan-out para os workers de push e e-mail por filas separadas; observe duplicatas e mensagens indo para a DLQ.
2. **Síncrono vs assíncrono:** latência de `POST /notify` e throughput com provedores a 500 ms (Etapa 1 vs 2).
3. **Worker morre:** `docker kill` num worker durante o processamento → a mensagem é reentregue.
4. **Provedor lento:** e-mail a 5 s; meça o p95 por canal.
5. **Rajada:** 20 mil notificações; observe a fila crescer, escale com `docker compose up --scale email-worker=5` e meça o tempo de esvaziamento.
6. **Duplicatas:** worker com `CRASH_AFTER_SEND_RATE=0.1`, 1.000 notificações; conte duplicatas no mock com e sem idempotência.
7. **Timeout ambíguo:** `timeout_after_send_rate` no mock → duplicatas mesmo com a chave no Redis; ligue o `Idempotency-Key` no provedor e veja sumirem.
8. **Escrita dupla:** API com `CRASH_BEFORE_PUBLISH` → a Etapa 2 perde notificações; a Etapa 4 não.
9. **Prioridade:** 50 mil de marketing + 1 código de login; tempo de entrega do código antes e depois da Etapa 5.
10. **Queda de 1 hora (encurtada para 2 min):** com e sem circuit breaker, conte as chamadas ao provedor fora do ar.

## Perguntas para reflexão
- Por que exactly-once é impossível? Descreva o cenário exato em que a idempotência ainda falha.
- Por que gravar a chave **antes** de chamar o provedor, e por que ela precisa de TTL?
- Por que uma fila por canal, e não uma só?
- Por que a ordem estrita não importa aqui? Em que sistema importaria?
- Por que o ticket na fila carrega só o ID, e não a mensagem inteira?
- O que acontece no seu design durante 1 hora de e-mail fora do ar?

## Fora de escopo
Provedores reais, templates e i18n, Kafka (alternativa válida; discutir no `NOTES.md`; o EC-22 implementa um log como o dele).
