# EC-07 — Chat em tempo real (polling, WebSocket, TCP vs UDP)

- **Fonte:** [vídeo 2](https://www.youtube.com/watch?v=C842vFY5kRo&t=2837s) 00:47:17 – 01:04:22 (polling vs WebSocket em ~00:52:01, TCP e UDP em 00:59:10)
- **Dificuldade:** intermediário
- **Conceitos de system design:** protocolos de aplicação (HTTP, WebSocket, AMQP, gRPC), request/response vs push do servidor, polling, conexões de longa duração, heartbeat, reconexão sem perda, pub/sub entre servidores, TCP vs UDP, perda de pacotes, head-of-line blocking

## Objetivo de aprendizado
Escolher o protocolo pelo padrão de interação, como o vídeo recomenda (~00:57:04): medir o custo do polling, ver o que muda quando o servidor passa a empurrar os dados e entender por que chamadas de vídeo e jogos aceitam perder pacotes.

## Contexto
O exemplo do vídeo (~00:52:01): dois usuários conversam por chat. Com HTTP puro, o cliente precisa perguntar ao servidor de tempos em tempos se há mensagens novas. A maioria das respostas volta vazia: latência maior, banda desperdiçada e servidor ocupado à toa. Com WebSocket, depois do handshake inicial o servidor envia a mensagem assim que ela chega.
Premissas: salas de chat com até algumas centenas de participantes; ordem por sala; nenhuma mensagem aceita pelo servidor pode se perder, nem durante uma reconexão.

## Requisitos funcionais
- [ ] RF-01 — Enviar mensagem para uma sala: `POST /rooms/{id}/messages` (HTTP) ou frame `send` (WebSocket).
- [ ] RF-02 — Receber as mensagens da sala em ordem.
- [ ] RF-03 — Histórico: `GET /rooms/{id}/messages?after={message_id}&limit=`.
- [ ] RF-04 (Etapa 2) — Conexão WebSocket por cliente; o servidor envia as mensagens novas sem o cliente pedir.
- [ ] RF-05 (Etapa 2) — Ao reconectar, o cliente informa o último `message_id` recebido e recebe o que perdeu.
- [ ] RF-06 (Etapa 3) — Dois usuários da mesma sala conectados em servidores diferentes conversam normalmente.
- [ ] RF-07 (Etapa 4) — Canal de "posição ao vivo" (ex.: cursor ou avatar se movendo, 20 atualizações/s) por TCP e por UDP, escolhidos por config.

## Requisitos não funcionais
- RNF-01 — Latência de entrega (envio → exibição no outro cliente): p99 < 200 ms no laboratório, sem latência de rede simulada.
- RNF-02 — Durabilidade: mensagem com `ack` do servidor está gravada no banco.
- RNF-03 — Custo de cliente ocioso: próximo de zero requisições por segundo.
- RNF-04 — Ordem por sala garantida pelo `message_id` crescente da sala, não pela ordem de chegada no socket.

## Estimativas de capacidade
O vídeo não dá números. Os de laboratório que mudam decisões:
- Polling a cada `T` segundos: latência média de entrega ≈ `T/2`, pior caso ≈ `T`. 10 mil clientes ociosos com `T = 2 s` → 5 mil req/s, quase todas com resposta vazia. Diminuir `T` melhora a latência e piora a carga na mesma proporção.
- WebSocket: 10 mil conexões ociosas → ~0 req/s, mais um heartbeat a cada ~30 s (~330 frames/s). O custo vira memória por conexão: medir (varia muito por stack, de poucos KB a dezenas de KB).
- Posição ao vivo a 20 atualizações/s: cada atualização substitui a anterior. Uma atualização que chega 300 ms atrasada já não serve para nada.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/rooms/{id}/messages` | Body `{ "client_msg_id": "uuid", "text": "..." }` → `201 { "message_id": 42 }` |
| GET | `/rooms/{id}/messages?after=&limit=` | Histórico; no polling, `after` é o último id recebido |
| GET | `/ws?room={id}&after={message_id}` | (Etapa 2) Upgrade para WebSocket |
| GET | `/metrics` | Requisições, respostas vazias, conexões abertas, mensagens entregues, latência de entrega |

Frames WebSocket (JSON): cliente → `{ "type": "send", "client_msg_id": "...", "text": "..." }`; servidor → `{ "type": "message", "message_id": 42, ... }`, `{ "type": "ack", "client_msg_id": "...", "message_id": 42 }`, `ping`/`pong`.

## Modelo de dados
Postgres: `messages(room_id BIGINT, message_id BIGINT, author_id BIGINT, client_msg_id UUID, text TEXT, created_at TIMESTAMPTZ, PRIMARY KEY (room_id, message_id), UNIQUE (room_id, client_msg_id))`.
- `message_id` sequencial por sala (ex.: contador por sala atualizado na mesma transação) dá a ordem e permite "me mande tudo depois do 41".
- `client_msg_id` torna o envio idempotente: o cliente pode reenviar após uma reconexão sem duplicar a mensagem.

Redis (Etapa 3): canal pub/sub `room:{id}` entre as instâncias do servidor de WebSocket.

## Arquitetura alvo
```mermaid
flowchart LR
  C1[Cliente A] -- WebSocket --> LB[Load balancer]
  C2[Cliente B] -- WebSocket --> LB
  LB --> S1[Servidor WS 1]
  LB --> S2[Servidor WS 2]
  S1 & S2 -- grava --> PG[(Postgres)]
  S1 & S2 -- publica / assina room:id --> R[(Redis pub/sub)]
```

## Plano de implementação incremental

**Etapa 1 — Chat com polling HTTP**
- `POST` e `GET` de mensagens (RF-01 a RF-03), com `client_msg_id` idempotente.
- Cliente de teste (script) que faz polling a cada `T` segundos (configurável) e registra o momento em que cada mensagem aparece.
- Gerador de carga: N clientes em M salas, a maioria ociosa, alguns enviando.
- Métricas: req/s, fração de respostas vazias, bytes, latência de entrega (`recebido_em − created_at`).

**Etapa 2 — WebSocket**
- Upgrade em `/ws`, inscrição na sala, envio e recebimento pelo mesmo socket (vídeo ~00:53:03: depois do handshake, o servidor pode empurrar dados sem o cliente pedir).
- `ack` com o `message_id` atribuído; o cliente reenvia o que ficou sem `ack`.
- Heartbeat: o servidor envia `ping` a cada ~30 s e fecha conexões que não respondem. Sem isso, conexões mortas ficam abertas para sempre.
- Reconexão com `after={último message_id}`: o servidor manda primeiro o histórico perdido e depois as mensagens ao vivo, sem buraco nem duplicata entre as duas fases.
- Repetir as medições da Etapa 1 com a mesma carga.

**Etapa 3 — Vários servidores de WebSocket**
- Duas instâncias atrás de um load balancer (o do EC-05 ou nginx com suporte a upgrade).
- Mostrar o problema: A conectado no servidor 1 e B no servidor 2 não se veem, porque cada servidor só conhece os próprios sockets.
- Corrigir com pub/sub: o servidor grava no Postgres, publica em `room:{id}` no Redis, e cada instância entrega aos sockets locais inscritos na sala.
- Matar uma instância com clientes conectados: os clientes reconectam na outra e recuperam as mensagens pelo `after`.
- Conexões longas mudam o balanceamento: comparar round robin e least connections depois de reiniciar uma instância (EC-05, Etapa 3).

**Etapa 4 — TCP vs UDP**
- Canal separado de "posição ao vivo": o emissor envia 20 atualizações/s `{ seq, x, y, sent_at }`.
- Duas implementações por config: TCP (conexão, entrega garantida e em ordem) e UDP (datagramas, sem garantia), como o vídeo compara em 00:59:10.
- Injetar perda e atraso com `tc netem` no container (capability `NET_ADMIN`): 0%, 1%, 5% e 20% de perda.
- Medir no receptor: atualizações perdidas, atraso de cada atualização e "idade" da posição exibida.

## Critérios de aceite
- [ ] Testes cobrem envio, histórico, ordem por sala e idempotência do `client_msg_id`.
- [ ] Etapa 2: um cliente que cai e reconecta com `after` recebe todas as mensagens do período, sem duplicatas.
- [ ] Etapa 2: com 1.000 clientes ociosos conectados por 1 minuto, o servidor recebe 0 requisições HTTP além dos handshakes.
- [ ] Etapa 3: A no servidor 1 e B no servidor 2 trocam 100 mensagens na ordem certa.
- [ ] Etapa 3: matar uma instância não perde nenhuma mensagem que recebeu `ack`.
- [ ] Etapa 4: com 5% de perda, o UDP perde atualizações e o TCP não; o atraso máximo do TCP é maior que o do UDP.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Custo do polling:** 1.000 clientes, `T` = 1 s, 5 s e 10 s. Req/s, % de respostas vazias e latência de entrega média e p99.
2. **Polling vs WebSocket:** mesma carga. Req/s, bytes, CPU e memória do servidor, latência de entrega.
3. **Memória por conexão:** memória do processo com 0, 1 mil e 10 mil conexões ociosas.
4. **Conexões mortas:** derrube a rede de clientes sem fechar o socket (`docker network disconnect`). Quanto tempo elas ficam abertas com e sem heartbeat?
5. **Servidores isolados:** antes do pub/sub, quantas mensagens chegam com A e B em servidores diferentes?
6. **Rebalanceamento:** reinicie um servidor e veja a distribuição das conexões depois que os clientes voltam, com round robin e least connections.
7. **TCP vs UDP sob perda:** perdas e atraso máximo com 0%, 1%, 5% e 20% de perda.

## Perguntas para reflexão
- O WebSocket troca req/s por conexões abertas. Qual dos dois recursos acaba primeiro no seu servidor?
- Por que o `message_id` vem do servidor e não da ordem em que as mensagens chegam no socket?
- O pub/sub do Redis não guarda mensagens. Por que isso não causa perda neste design?
- O vídeo cita o AMQP (~00:54:04) para comunicação assíncrona com fila. Por que ele não substitui o WebSocket aqui? Onde ele entraria (veja o EC-03)?
- Por que o chat usa TCP e a posição ao vivo pode usar UDP? O que o jogo precisaria fazer por conta própria se uma atualização "importante" (ex.: "jogador morreu") não pudesse se perder?
- O vídeo atribui a raridade do gRPC no navegador ao suporte a HTTP/2 (~00:57:04). Os navegadores atuais falam HTTP/2; o que falta de fato para o gRPC rodar neles? (Pesquise gRPC-Web.)

## Fora de escopo
Notificações push para quem está offline (EC-03), AMQP (EC-03), criptografia ponta a ponta, presença ("digitando..."), WebRTC, QUIC/HTTP/3.
