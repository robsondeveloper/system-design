# EC-12 — Mensageiro (tipo WhatsApp)

- **Fonte:** [vídeo 3](https://www.youtube.com/watch?v=soTfFFIQQ8U&t=6790s) 01:53:10 – 03:16:46 (requisitos em 01:54:42, estimativas em 01:56:24, arquitetura em 01:59:06, modelo de dados em 02:09:29, vários dispositivos em 02:15:35, fluxos online e offline em 02:20:17, grupos em 02:25:02, mídia em 02:28:53, Kafka e lotes em 02:34:11, criptografia em 02:41:48, sharding em 02:52:22, falhas em 03:00:43)
- **Dificuldade:** avançado
- **Pré-requisito:** EC-07 (WebSocket, heartbeat, reconexão sem perda, pub/sub entre servidores). Este EC começa onde ele para.
- **Conceitos de system design:** entrega garantida com destinatário offline, `ack` só depois de gravar de forma durável, at-least-once + deduplicação, recibos (enviado/entregue/lido), registro de conexões, roteamento entre servidores, service discovery, presença, fan-out em grupo, vários dispositivos por usuário, sincronização incremental, URL pré-assinada para mídia, retenção, Kafka com partição por conversa, gravação em lote, DLQ, modo degradado, buffer e log local, contrapressão, estratégias de particionamento, criptografia ponta a ponta

## Objetivo de aprendizado
Garantir que uma mensagem com `ack` chegue a todos os dispositivos do destinatário, esteja ele online, offline ou trocando de servidor, e que a queda de qualquer peça (chat server, Redis, Kafka, gravador) não perca mensagem. A lição principal: registro de conexões e pub/sub só deixam a entrega mais rápida; quem garante que ela acontece é o que foi gravado de forma durável.

## Contexto
Mensagens 1:1 e em grupos de até 100 pessoas (vídeo 01:54:42), entregues mesmo a quem está offline, com mídia (imagem, vídeo, áudio), status enviado → entregue → lido, presença (online / visto por último) e vários dispositivos por usuário (celular, tablet, desktop).
O servidor guarda só o necessário: a mensagem entregue sai do servidor, e a não entregue fica no máximo 30 dias. A legenda automática diz "40 dias" (01:58:45), mas no mesmo vídeo ela troca "30" por "40" ao falar dos dias do mês (01:02:56).
Premissas: aqui o destino é uma pessoa (todos os dispositivos dela), não uma sala como no EC-07. Push (APNs/FCM) é um mock com latência e falhas, como no EC-03. O storage de mídia é o mock do EC-10 ou um mínimo com URL assinada. Autenticação simplificada: um token fixo por dispositivo (autenticação é o EC-08).

## Requisitos funcionais
- [ ] RF-01 — Enviar mensagem 1:1 por WebSocket; `ack` com `message_id` atribuído pelo servidor; reenvio idempotente por `client_msg_id`.
- [ ] RF-02 — Entrega em tempo real aos dispositivos online do destinatário.
- [ ] RF-03 — Destinatário offline: a mensagem fica pendente, um push é enviado, e tudo chega na reconexão, em ordem e sem duplicatas.
- [ ] RF-04 — Status por destinatário: enviado (servidor aceitou), entregue (dispositivo confirmou), lido. O remetente recebe as mudanças, mesmo que esteja offline quando elas acontecem.
- [ ] RF-05 (Etapa 2) — Presença: online / visto por último, para quem está com a conversa aberta.
- [ ] RF-06 (Etapa 3) — Grupos de até 100 membros: criar, adicionar e remover membros, enviar; status agregado ("entregue a 40 de 60").
- [ ] RF-07 (Etapa 3) — Vários dispositivos: a mensagem chega a todos os dispositivos do destinatário e aos outros dispositivos do remetente; lida em um, fica lida em todos; dispositivo novo sincroniza os últimos 30 dias e busca o resto sob demanda.
- [ ] RF-08 (Etapa 3) — Mídia: upload e download direto no storage por URL pré-assinada; a mensagem carrega só a chave.
- [ ] RF-09 (Etapa 4) — Pendências, recibos e mídia expiram depois de 30 dias.
- [ ] RF-10 (Etapa 7, opcional) — Criptografia ponta a ponta 1:1: o servidor guarda e repassa só texto cifrado.

## Requisitos não funcionais
- RNF-01 — Latência envio → entrega com os dois online: p99 < 500 ms (vídeo 01:55:35) no laboratório.
- RNF-02 — Durabilidade: o `ack` de envio só sai depois de a mensagem estar gravada de forma durável (banco, Kafka ou log local com `fsync`). A queda de qualquer componente isolado não perde mensagem com `ack`.
- RNF-03 — Entrega at-least-once por dispositivo; o cliente deduplica pelo `message_id` e o usuário vê cada mensagem uma vez.
- RNF-04 — Ordem: numa conversa, as mensagens de um mesmo remetente aparecem na ordem de envio.
- RNF-05 — O chat server nunca transfere bytes de mídia.

## Estimativas de capacidade
Números do vídeo (01:56:24 – 01:59:00), com as contas conferidas:
- 1 bilhão de usuários, 500 M ativos por dia, 50 M conexões simultâneas no pico, 20 mensagens por usuário/dia.
- **Escrita:** 500 M × 20 = 10 bilhões de mensagens/dia ≈ **115 mil/s** em média e 350 a 580 mil/s no pico (3 a 5×). É esse volume que justifica o Kafka e a gravação em lote.
- **Armazenamento:** 1 KB por mensagem → 10 TB/dia → 3,6 PB/ano se tudo ficasse no servidor. Por isso só o não entregue fica retido.
- **Banda:** o vídeo estima 10 KB/s por conexão × 50 M = 500 GB/s (01:58:10). Confira: 115 mil mensagens/s × 1 KB ≈ 115 MB/s de texto. Mesmo somando entregas, recibos e heartbeats, fica longe de 500 GB/s. A banda pesada é a mídia, que não passa pelo chat server.
- **Conexões:** com ~100 mil conexões por chat server (vídeo 02:32:57), 50 M conexões pedem ~500 servidores, que caem e são reimplantados o tempo todo. Daí o service discovery.
- **Heartbeats:** 50 M conexões com heartbeat a cada 10 s = 5 M heartbeats/s. Não dá para escrever no Redis a cada heartbeat. O registro é renovado em intervalos longos (o vídeo usa 300 s, 02:12:10) e a presença só é gravada quando muda de estado.
- **Fan-out:** uma mensagem num grupo de 100 é 1 escrita e até 99 entregas, vezes os dispositivos de cada membro. Vários dispositivos dobram as entregas (02:19:54).
- **Lote:** o vídeo estima 1.000 inserts × 5 ms = 5 s, contra ~50 ms para um insert em lote, um ganho de 100× (02:40:21). Meça.
- **Laboratório:** 10 mil usuários simulados com 1 a 3 dispositivos cada, 2 a 3 chat servers e grupos de até 100. O gerador de carga põe usuários online e offline e os faz trocar de servidor.

## API
WebSocket `GET /ws?token=`, com frames JSON, como no protocolo do vídeo (02:12:16):

| Direção | Frame | Descrição |
|---------|-------|-----------|
| S → C | `hello { session_id, server_time, unread_count }` | Na conexão, antes de drenar as pendências |
| C → S | `send { client_msg_id, to \| group_id, content, media_key? }` | Envia |
| S → C | `ack { client_msg_id, message_id, status: "sent" }` | Gravado de forma durável |
| S → C | `message { message_id, conversation_id, from, content, media_key?, created_at }` | Entrega (também aos outros dispositivos do remetente) |
| C → S | `delivered { message_ids }` / `read { message_ids }` | Confirmações do dispositivo |
| S → C | `receipt { message_id, user_id, status, at }` | Mudança de status, para o remetente e para os outros dispositivos de quem leu |
| C → S | `sync { conversation_id?, before?, limit }` | Histórico sob demanda (dispositivo novo, rolar para cima) |
| C ↔ S | `presence_subscribe { user_id }` / `presence { user_id, online, last_seen }` | Presença |
| C ↔ S | `ping` / `pong` | Heartbeat |

REST: `POST /groups`, `POST/DELETE /groups/{id}/members`, `POST /media/uploads` (→ `{ media_key, upload_url, expires_at }`), `GET /media/{key}` (→ URL de download assinada), `GET /metrics` (conexões, mensagens/s, latência de entrega, pendências, lag do Kafka, tamanho do log local, bytes de mídia no chat server).

## Modelo de dados
Postgres na escala de laboratório. O `NOTES.md` deve discutir por que o vídeo escolhe Cassandra ou DynamoDB para as mensagens (02:01:15): muita escrita, acesso sempre por chave (conversa + tempo), sem junções.
- `users(id, phone UNIQUE, username, created_at, last_seen)`, `devices(id, user_id, created_at)`
- `conversations(id, type direct|group)`, `groups(id → conversations, name, created_by, created_at)`, `group_members(group_id, user_id, role, joined_at)`
- `messages(conversation_id, message_id, sender_id, sender_device_id, client_msg_id, content, media_key, created_at, deleted_at, PRIMARY KEY (conversation_id, message_id), UNIQUE (sender_id, client_msg_id))`
- `pending(device_id, message_id, conversation_id, created_at, PRIMARY KEY (device_id, message_id))`. É o "inbox" do vídeo (02:23:08), mas por dispositivo, porque cada dispositivo confirma por conta própria. A linha sai quando aquele dispositivo confirma a entrega.
- `receipts(message_id, user_id, status sent|delivered|read, updated_at, PRIMARY KEY (message_id, user_id))`. O vídeo usa um único `status` na mensagem (02:10:48), o que não funciona em grupo.
- `message_id`: único e ordenável por tempo (vídeo 02:20:43), no estilo Snowflake: milissegundos + id do servidor + sequência.
- Redis: `conn:{user_id}` (hash dispositivo → servidor, com TTL: o registro de conexões do vídeo, 02:11:51), `presence:{user_id}` (com TTL) e o canal pub/sub `server:{server_id}`.

## Arquitetura alvo
```mermaid
flowchart LR
  D[Dispositivos] -- WebSocket --> LB[Traefik]
  LB --> C1[Chat server 1] & C2[Chat server 2]
  C1 & C2 -- registro e health check --> SD[Consul]
  SD -- servidores saudáveis --> LB
  C1 & C2 <-->|conexões, presença, pub/sub| R[(Redis)]
  C1 & C2 -- produz --> K[[Kafka]]
  K --> W[Gravador em lote] --> PG[(Postgres)]
  W -. mensagem com defeito .-> DLQ[[DLQ]]
  C1 & C2 --> PUSH[Mock de push]
  D -- URL pré-assinada --> ST[(Storage mock)]
```

## Plano de implementação incremental

**Etapa 1 — Conversa 1:1 num servidor, com offline e recibos**
- Um chat server. Ao receber `send`, numa transação: grava `messages`, uma linha de `pending` para cada dispositivo do destinatário e o `receipt` `sent`. Só então manda o `ack`. A gravação é síncrona, uma mensagem por vez: é o ponto de partida que a Etapa 4 vai medir.
- Entrega: dispositivo conectado neste servidor recebe na hora. Usuário sem nenhum dispositivo conectado recebe push pelo mock: um por usuário enquanto ele continuar offline, não um por mensagem.
- Na conexão (fluxo do vídeo em 02:22:31): drena o `pending` do dispositivo em ordem de `message_id` e depois passa às mensagens ao vivo, sem buraco nem duplicata entre as duas fases (o mesmo cuidado da reconexão do EC-07).
- `delivered` apaga a linha de `pending` e atualiza `receipts`; `read` atualiza `receipts`. O recibo vai ao remetente se ele estiver online; se não, ele recebe os recibos alterados na próxima conexão.
- Cliente simulador, usado nos testes e na carga: conecta, envia, confirma, cai, volta e registra quando cada mensagem chegou.
- Medir mensagens/s máximas e p99 do `ack`. Matar o servidor deixa todos offline até ele voltar.

**Etapa 2 — Vários chat servers: registro, roteamento, descoberta e presença**
- 2 a 3 chat servers. Registro de conexões no Redis: ao conectar, `conn:{user_id}` ganha a entrada dispositivo → servidor, com TTL renovado em intervalo longo (não a cada heartbeat).
- Roteamento: o servidor de origem consulta o registro e publica no canal `server:{id}` de cada servidor de destino, que entrega ao socket local. Se o dispositivo já não está lá (registro desatualizado), nada acontece: a mensagem continua em `pending` e sai na próxima conexão.
- Service discovery (vídeo 02:07:46): os chat servers se registram no Consul com health check, e o Traefik lê o catálogo e só manda conexões novas para servidores saudáveis. Consul e Traefik são importados: health check e balanceamento já foram implementados no EC-05, e aqui o assunto é o registro dinâmico.
- Desligamento gracioso: com `SIGTERM`, o servidor sai do Consul, avisa os clientes e fecha as conexões aos poucos. Os clientes reconectam depois de uma espera aleatória (jitter), para não chegarem todos ao mesmo tempo no servidor que sobrou.
- Presença (vídeo 02:03:22): online quando o primeiro dispositivo conecta; offline quando o último desconecta ou quando o TTL de `presence:{user_id}` vence sem heartbeat, e aí grava `last_seen`. Os eventos vão só para quem assinou (quem está com a conversa aberta) e só quando o estado muda.

**Etapa 3 — Grupos, vários dispositivos e mídia**
- Grupos (vídeo 02:25:02): a lista de membros vem do banco, com cache no Redis. A mensagem é gravada uma vez (02:28:40), com uma linha de `pending` por dispositivo de cada membro e push para quem está offline.
- Fan-out por servidor: consultar o registro de todos os membros de uma vez (pipeline ou `MGET`), agrupar os dispositivos por servidor e publicar uma vez por servidor, com a lista de destinatários. O vídeo publica um canal por usuário (02:26:30): comparar as duas formas.
- Status agregado para o remetente: "entregue a N de M", "lido por N de M".
- Vários dispositivos (02:15:35): o registro guarda todos os dispositivos do usuário. Cada mensagem vai a todos os dispositivos do destinatário e aos outros dispositivos do remetente. `read` num dispositivo gera `receipt` para os outros dispositivos do mesmo usuário.
- O status só avança (`sent` < `delivered` < `read`), então juntar dois estados é ficar com o maior. O vídeo resolve conflitos entre dispositivos com last-write-wins e número de versão (02:18:57): verificar se aqui existe conflito de verdade.
- Dispositivo novo: sincroniza os últimos 30 dias de cada conversa e busca o resto com `sync { before }` (sincronização incremental, 02:19:09).
- Mídia (02:28:53): `POST /media/uploads` devolve uma URL pré-assinada de upload. O cliente envia o arquivo direto ao storage e manda a mensagem só com o `media_key`; quem recebe pede a URL de download. TTL de 30 dias, igual à retenção.

**Etapa 4 — Persistência assíncrona: Kafka, gravação em lote e DLQ**
- Mostrar o problema: com uma gravação síncrona por mensagem (Etapas 1 a 3), o banco satura e o p99 do `ack` dispara antes de os chat servers chegarem ao limite.
- O chat server produz no Kafka (tópico `messages`, chave = `conversation_id` para manter a ordem por conversa, `acks=all`) e manda o `ack` depois da confirmação do Kafka. O vídeo manda o `ack` antes de enfileirar (02:00:20): medir a diferença e decidir. A entrega a quem está online continua em paralelo pelo pub/sub.
- Gravador em lote (vídeo 02:34:11 – 02:41:00): consumer group com as partições divididas entre as instâncias. Acumula até N mensagens ou T ms e faz `INSERT` de várias linhas com `ON CONFLICT DO NOTHING` em `messages`, `pending` e `receipts`. O offset só é confirmado depois do commit no banco (at-least-once, por isso o insert precisa ser idempotente).
- Corrida a tratar: um dispositivo que conecta depois do pub/sub e antes de o gravador criar o `pending` perde a mensagem. Depois de gravar, o gravador avisa por pub/sub os servidores onde os destinatários estão conectados, para drenarem de novo.
- Falhas no lote: retry com backoff. Se a falha persistir, dividir o lote ao meio até isolar a mensagem com defeito, que vai para a DLQ (02:35:56) sem travar a partição.
- Retenção (vídeo 02:58:02): job agendado e idempotente que expira `pending` com mais de 30 dias, mídia vencida e entradas órfãs do registro, em lotes pequenos para não travar o banco. Alternativa a medir: particionar `messages` e `pending` por dia e apagar partições inteiras.

**Etapa 5 — Falhas: Redis e Kafka fora do ar**
- **Redis fora** (vídeo 03:00:43): sem registro, sem pub/sub e sem presença. O envio continua funcionando (Kafka e banco). Em modo degradado, cada chat server consulta a cada N segundos o `pending` dos dispositivos conectados a ele: a entrega fica mais lenta, mas nada se perde. Quando o Redis volta, cada servidor regrava no registro as conexões que tem e sai do modo degradado. O vídeo também reconstrói um inbox no Redis a partir do banco; só faça isso se medir que um inbox no Redis compensa.
- **Kafka fora** (03:06:35): o produtor falha, e a mensagem vai para um buffer em memória limitado e para um log local só de acréscimo (append-only), com `fsync`, num volume do container (03:10:22). O `ack` sai depois do `fsync`. Quando o Kafka volta, o servidor republica o log em ordem e apaga o trecho já publicado. Se o servidor reiniciar nesse meio-tempo, ele relê o log ao subir.
- **Buffer cheio:** o vídeo descarta as mensagens mais antigas (03:09:04), que já tinham recebido `ack`. Aqui o servidor para de confirmar, e o cliente mantém a mensagem na fila de saída e tenta de novo: contrapressão em vez de perda.
- **Gravador ou banco fora:** o Kafka retém as mensagens. Medir o lag e o tempo para zerá-lo quando o serviço volta.
- Teste de caos: carga contínua, matando chat servers, Redis, broker do Kafka e gravador em momentos aleatórios. No fim, toda mensagem com `ack` chegou a todos os dispositivos do destinatário.

**Etapa 6 (opcional) — Particionar as mensagens**
- 4 instâncias de Postgres e três estratégias selecionáveis por config, como o vídeo discute (02:52:22):
  1. por usuário, com escrita dupla: cada mensagem 1:1 é gravada no shard de cada participante (02:54:39), e a leitura usa um shard só;
  2. por `message_id`: distribuição uniforme, mas abrir uma conversa consulta todos os shards;
  3. por `conversation_id`, que o vídeo não cita: uma escrita e uma leitura por conversa, mas "listar minhas conversas" precisa de um índice por usuário.
- Medir escritas por mensagem, shards consultados para abrir uma conversa e o desequilíbrio entre shards com usuários "pesados" (atividade com distribuição de Zipf).

**Etapa 7 (opcional) — Criptografia ponta a ponta**
- Servidor de chaves (vídeo 02:41:48): cada dispositivo publica uma chave de identidade, uma pre-key assinada e 100 pre-keys de uso único. Entregar o pacote de chaves consome uma pre-key de forma atômica, para que dois remetentes nunca recebam a mesma. Sem pre-keys, usa-se só a assinada e o dispositivo é avisado para repor.
- Sessão: troca de chaves no estilo X3DH com X25519 e HKDF. Cada mensagem é cifrada com AES-GCM, usando uma chave derivada de uma cadeia de KDF com contador (a catraca simétrica). Use uma biblioteca para as primitivas (libsodium ou equivalente) e implemente o fluxo do protocolo. Não é para produção.
- O vídeo diz que a mensagem é cifrada e decifrada com a chave pública de A (02:44:05). Na verdade, a troca de chaves gera um segredo compartilhado, e as mensagens usam chaves simétricas derivadas dele.
- Vários dispositivos: cada dispositivo tem chaves próprias, então o remetente cifra uma cópia por dispositivo de destino. Medir o efeito no fan-out.

## Critérios de aceite
- [ ] Testes cobrem os RFs com o cliente simulador e os serviços reais (Redis, Kafka, Postgres) no compose.
- [ ] Etapa 1: destinatário offline por 5 minutos recebe tudo na reconexão, em ordem e sem duplicatas; o remetente vê `sent` → `delivered` → `read`.
- [ ] Etapa 1: reenviar `send` com o mesmo `client_msg_id` não cria outra mensagem.
- [ ] Etapa 2: A no servidor 1 e B no servidor 2 trocam 100 mensagens com recibos. Matar o servidor 2 não perde nenhuma mensagem com `ack`, e o Traefik deixa de mandar conexões novas para ele dentro do tempo de detecção configurado (health check do Consul + atualização do Traefik).
- [ ] Etapa 2: dispositivo que cai sem fechar o socket aparece offline em até o TTL de presença, com `last_seen` correto.
- [ ] Etapa 3: grupo de 100 com 60 membros online em 3 servidores → 1 linha em `messages`, 3 publicações (uma por servidor), `pending` só para os dispositivos que ainda não confirmaram e 1 push por membro offline.
- [ ] Etapa 3: com 3 dispositivos, a mensagem enviada por um aparece nos outros dois; lida em um, aparece como lida nos três.
- [ ] Etapa 3: o chat server transfere 0 bytes de mídia; URL de mídia vencida → `403`.
- [ ] Etapa 4: matar o gravador no meio de um lote não perde nem duplica mensagens; uma mensagem com defeito vai para a DLQ e as outras do lote são gravadas.
- [ ] Etapa 4: throughput de persistência em lote ≥ 10× o da gravação síncrona, com os números no `NOTES.md`.
- [ ] Etapa 5: Redis parado por 60 s e Kafka parado por 60 s, cada um durante carga contínua → zero mensagens com `ack` perdidas. Um chat server morto enquanto o Kafka está fora republica o log local quando volta.
- [ ] Etapa 7: nenhuma linha de `messages` contém o texto original; dois pedidos simultâneos de pacote de chaves recebem pre-keys diferentes.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Contas do vídeo:** refaça banda e heartbeats. Qual premissa muda a arquitetura?
2. **Drenagem:** tempo para entregar 1.000 mensagens pendentes na reconexão. Vale o inbox no Redis que o vídeo propõe (02:23:08)?
3. **Fan-out em grupo:** operações no Redis e p99 de entrega num grupo de 100, publicando por usuário vs por servidor.
4. **Queda e reconexão em massa:** matar um servidor com 5 mil conexões. Pico de conexões no servidor que sobra e tempo até todos voltarem, com e sem jitter.
5. **Síncrono vs Kafka:** mensagens/s máximas e p99 do `ack` na Etapa 3 e na Etapa 4; `ack` antes e depois da confirmação do Kafka.
6. **Tamanho do lote:** 1, 10, 100 e 1.000 mensagens por lote: throughput e tempo entre envio e gravação.
7. **Redis fora:** latência de entrega durante a falha e tempo para voltar ao normal.
8. **Kafka fora por 30, 60 e 120 s:** tamanho do log local, memória e latência do `ack`; o que acontece quando o buffer enche.
9. **(Etapa 6) Estratégias de partição:** escritas por mensagem, shards por leitura e desequilíbrio.
10. **(Etapa 7) Custo da criptografia:** latência por mensagem e entregas a mais com vários dispositivos.

## Perguntas para reflexão
- Quando o servidor responde "enviado", onde a mensagem precisa estar? O que o vídeo arrisca ao confirmar antes de enfileirar (02:00:20)?
- O registro de conexões no Redis pode estar errado (servidor morreu, dispositivo trocou de servidor). Por que isso não causa perda neste design?
- O vídeo afirma que WebSocket exige balanceador L4 em vez de L7 (02:07:24). Nginx, Traefik e os balanceadores L7 de nuvem fazem proxy de WebSocket. O que um L4 compra e o que se perde?
- O status precisa de last-write-wins, ou basta ficar com o maior?
- O consumidor do vídeo extrai menções e gera prévias de links no servidor (02:37:45). Isso é compatível com criptografia ponta a ponta? Para onde essas funções vão?
- `message_id` baseado em tempo, gerado em servidores com relógios 50 ms fora de sincronia: o que acontece com a ordem? Onde isso importa e onde não?
- `pending` por mensagem vs um cursor por dispositivo (último `message_id` entregue em cada conversa): quanto cada um escreve? O que cada um facilita?
- Particionar por usuário com escrita dupla, por mensagem ou por conversa: qual escolher quando há grupos de 100?
- Feature flags (vídeo 03:11:35): o servidor remove campos novos para apps antigos. Como isso se relaciona com o versionamento de API do EC-06?
- Um usuário em Tóquio conversa com um em Londres (vídeo 03:04:29): em que região a mensagem é gravada? E se as duas regiões perderem contato entre si?

## Fora de escopo
Chamadas de voz e vídeo (WebRTC), status/stories, backup em nuvem do usuário, busca no histórico, prévias de link, criptografia em grupos (sender keys), multirregião (vídeo 03:04:29; só discutir no `NOTES.md`; o EC-35 implementa), feature flags (03:11:35; só discutir), rate limiting por ação com penalidade progressiva (vídeo 02:45:02; o algoritmo é o do EC-02, e a penalidade progressiva pode virar uma etapa extra lá), autenticação real (EC-08).
