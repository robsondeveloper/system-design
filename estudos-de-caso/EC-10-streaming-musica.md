# EC-10 — Streaming de música (tipo Spotify)

- **Fonte:** [vídeo 3](https://www.youtube.com/watch?v=soTfFFIQQ8U&t=1429s) 00:23:49 – 00:51:14 (requisitos em 00:25:00, capacidade em 00:26:37, fluxos de leitura e escrita em 00:31:16, API em 00:35:24, armazenamento em 00:40:00, escala em 00:44:34)
- **Dificuldade:** intermediário
- **Conceitos de system design:** estimativa de capacidade (o dado pesado define a arquitetura), metadados no banco relacional vs arquivos em object storage, URL assinada com expiração, streaming por `Range` (HTTP 206), validação de upload, objeto imutável, CDN com LRU, chave de cache, invalidação (purge) vs TTL, custo de egress, API sem estado, índice certo antes de escalar, réplicas de leitura, atraso de replicação, read-your-writes

## Objetivo de aprendizado
Ver na prática por que o vídeo separa os metadados (pequenos, relacionais) do áudio (grande, imutável) e por que o áudio não deve passar pela API. Depois, medir o que a CDN e as réplicas de leitura resolvem e os problemas novos que cada uma traz: chave de cache, conteúdo desatualizado e leitura logo depois da escrita.

## Contexto
Uma plataforma de música com 500 mil usuários e 40 milhões de músicas (vídeo 00:25:00). Artistas fazem upload; usuários buscam, tocam, curtem, seguem artistas e montam playlists. O áudio é OGG ou AAC em 64, 128 ou 320 kbps; a média é ~3 MB por música a 128 kbps.
Premissas: o áudio é imutável (vídeo 00:40:23): para mudar uma música, o artista sobe um arquivo novo. O storage é um mock local (convenção do repositório). A autenticação é simplificada (header `X-User-Id`), porque JWT é o assunto do EC-08.

## Requisitos funcionais
- [ ] RF-01 — Artista faz upload de uma música (`POST /songs`, multipart): formato validado pelos bytes iniciais (não pela extensão), tamanho máximo configurável, duração e bitrate extraídos do arquivo.
- [ ] RF-02 — Busca de músicas, artistas e playlists (`GET /search?q=&type=&limit=&offset=`).
- [ ] RF-03 — Músicas de um artista e músicas em alta, com filtro opcional por gênero (as mais tocadas nas últimas 24 h).
- [ ] RF-04 — Tocar uma música: metadados + meio de obter o áudio (Etapa 1: pela API; a partir da Etapa 2: URL assinada no storage).
- [ ] RF-05 — Playlists: criar, ver (com `?include=songs`), adicionar músicas numa posição, remover música.
- [ ] RF-06 — Curtir e descurtir músicas; listar as curtidas do usuário; seguir artista.
- [ ] RF-07 — Registrar uma reprodução (`POST /songs/{id}/plays`), base para "em alta".
- [ ] RF-08 (Etapa 2) — Pular para qualquer ponto da música sem baixar o arquivo inteiro (`Range`).
- [ ] RF-09 (Etapa 3) — Áudio e páginas públicas (artista, em alta) servidos por edges de CDN; dados pessoais (`/users/me/...`) nunca ficam em cache compartilhado.
- [ ] RF-10 (Etapa 4) — Quem acabou de criar ou alterar uma playlist sempre vê a própria alteração, mesmo lendo de uma réplica.

## Requisitos não funcionais
- RNF-01 — Tempo até o primeiro byte de áudio: p99 < 300 ms com edge próximo (latência de rede simulada no laboratório).
- RNF-02 — A API não transfere bytes de áudio a partir da Etapa 2 (medido em `/metrics`).
- RNF-03 — URL de áudio expira (TTL configurável); URL adulterada ou vencida → `403`.
- RNF-04 — Metadados consistentes para quem escreveu (read-your-writes); para os outros usuários, atraso de alguns segundos é aceitável.
- RNF-05 — Upload inválido não deixa nada para trás: nem objeto no storage, nem linha no banco.

## Estimativas de capacidade
Refaça as contas do vídeo antes de usar os números:
- **Áudio:** 40 M músicas × 3 MB = **120 TB** (o vídeo diz 90 TB em 00:27:27). Com réplicas regionais e versões re-enviadas, 2 a 3× isso: 240–360 TB.
- **Metadados das músicas:** 40 M × 100 B = 4 GB. 100 B é otimista (só título e chave do arquivo já passam disso); mesmo a 1 KB por música são 40 GB, que cabem num banco só.
- **Usuários:** 500 mil × 1 KB = 500 MB.
- **Banda:** 500 mil usuários × 12 músicas/dia × 3,5 MB ≈ 21 TB/dia ≈ **2 Gbit/s em média**, com picos de 3 a 5×. É esse o custo de egress (vídeo 00:28:59): o provedor cobra por GB que sai da rede dele.
- **Escala do vídeo (00:44:34):** 200 M músicas → 600 TB de áudio; 50 M usuários → ~2 PB/dia ≈ 200 Gbit/s. Nenhum servidor de origem entrega isso sozinho; só uma CDN.
- **Conclusão (a mesma do vídeo):** o áudio domina armazenamento e banda. Os metadados são pequenos, relacionais e muito lidos.
- **Laboratório:** catálogo de 2 mil músicas de 20–60 s (~0,5 MB cada, geradas por script com `ffmpeg`), popularidade com distribuição de Zipf (poucas músicas concentram a maior parte das reproduções). Tudo configurável.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/songs` | Upload (multipart: arquivo + `title`, `artist_id`, `genre`) → `201`; `415` formato inválido; `413` grande demais |
| GET | `/songs/{id}` | Metadados + `stream_url` (assinada a partir da Etapa 2) |
| GET | `/songs/{id}/stream` | (Etapa 1) Áudio servido pela própria API |
| POST | `/songs/{id}/plays` | Registra uma reprodução |
| GET | `/songs/trending?genre=&limit=` | Mais tocadas nas últimas 24 h |
| GET | `/search?q=&type=song\|artist\|playlist&limit=&offset=` | Busca |
| GET | `/artists/{id}` e `/artists/{id}/songs?limit=` | Página e músicas do artista |
| POST | `/playlists` | Body `{ "name": "...", "is_public": true }` |
| GET | `/playlists/{id}?include=songs` | Playlist, opcionalmente com as músicas |
| PUT | `/playlists/{id}/songs` | Body `{ "song_ids": [..], "position": 5 }` |
| DELETE | `/playlists/{id}/songs/{song_id}` | Remove da playlist |
| POST/DELETE | `/songs/{id}/like` | Curtir / descurtir |
| GET | `/users/me/playlists?limit=` e `/users/me/liked-songs?limit=&offset=` | Dados do usuário |
| POST | `/users/me/follows` | Body `{ "artist_id": 7 }` |
| GET | `/metrics` | Requisições, bytes de áudio enviados pela API, queries por destino (primário/réplica) |

Storage mock (Etapa 2): `PUT /objects/{key}` (só a API, com chave de serviço), `GET /objects/{key}?expires=&sig=` com `Range`, `POST /admin/fault` (latência, banda, taxa de erro) e `/metrics` (bytes enviados, `206`, `403`).
Edge de CDN (Etapa 3): mesma interface de leitura que a origem, mais `POST /purge` (`{ "path": "..." }` ou `{ "prefix": "..." }`) e `/metrics` (hits, misses, bytes vindos da origem, evicções, bytes em uso).

## Modelo de dados
Postgres, como no vídeo (00:40:00 – 00:44:34): o modelo tem muitas junções (playlist ↔ música ↔ artista) e consultas como "músicas dos artistas que eu sigo".
- `users(id, email, password_hash, created_at, last_login_at, subscription_type, country)`
- `artists(id, name, country)`
- `songs(id, title, genre, duration_s, bitrate_kbps, file_key, created_at)`. Guarde a **chave** do objeto, não a URL: a URL é assinada a cada leitura e o host (origem ou edge) pode mudar.
- `artist_songs(artist_id, song_id, PRIMARY KEY (artist_id, song_id))`
- `playlists(id, owner_id → users, name, is_public, created_at)`
- `playlist_items(playlist_id, song_id, position, added_at, PRIMARY KEY (playlist_id, position))` + índice em `song_id`
- `likes(user_id, song_id, created_at, PRIMARY KEY (user_id, song_id))`, `follows(user_id, artist_id, PRIMARY KEY (user_id, artist_id))`
- `plays(user_id, song_id, played_at)` + índice em `played_at`
- Etapa 1 apenas: `song_audio(song_id, data BYTEA)`.

Chave do objeto no storage (vídeo 00:40:37): `artists/{artist_id}/albums/{album_id}/songs/{song_id}-{versão}.ogg`. As "pastas" são só um prefixo: o object storage é um mapa plano de chave → bytes.

## Arquitetura alvo
```mermaid
flowchart LR
  C[App / k6] --> E1[Edge NA] & E2[Edge EU]
  E1 & E2 -- áudio, miss --> ST[(Storage mock<br/>origem)]
  E1 & E2 -- metadados públicos, miss --> LB[Load balancer]
  C -- dados pessoais --> LB
  LB --> A1[API 1] & A2[API 2]
  A1 & A2 -- escrita --> P[(Postgres primário)]
  A1 & A2 -- leitura --> R1[(Réplica 1)] & R2[(Réplica 2)]
  P -. replicação .-> R1 & R2
  A1 & A2 -- upload --> ST
  A1 & A2 -. purge .-> E1 & E2
```

## Plano de implementação incremental

**Etapa 1 — MVP: tudo no Postgres, áudio pela API**
- Schema, seed (usuários, artistas, músicas, playlists, reproduções) e todos os RFs de metadados com consultas simples (`ILIKE` na busca, `limit/offset` como no vídeo).
- Upload: validar formato pelos bytes iniciais (`OggS`, ADTS, `ftyp`) e tamanho; extrair duração e bitrate (pode usar `ffprobe`, não é o objeto de estudo); gravar o áudio em `song_audio`.
- `GET /songs/{id}/stream` lê o `BYTEA` e devolve o arquivo inteiro, sem suporte a `Range`.
- Medir com 10, 50 e 200 reproduções simultâneas: memória e CPU da API, conexões do pool ocupadas, tamanho do banco, tempo de um `pg_dump` e tempo para "pular para o minuto 2".

**Etapa 2 — Object storage, URL assinada e `Range`**
- Storage mock implementado (não MinIO): objetos em disco, `PUT` e `GET` por chave, `Range` com `206 Partial Content` e `Content-Range` corretos, latência, banda e falhas configuráveis.
- URL assinada (vídeo 00:30:36): `sig = HMAC-SHA256(segredo, método + chave + expires)`. O storage recalcula e recusa (`403`) se a assinatura não bater ou se `expires` passou. O segredo é compartilhado só entre API e storage.
- Fluxo de leitura do vídeo (00:31:16): a API valida o usuário, lê os metadados, assina a URL e devolve as duas coisas. O cliente busca o áudio direto no storage, em pedaços (`Range`).
- Fluxo de escrita (00:33:02): validar → gravar no storage → inserir metadados. Registrar no `NOTES.md` o que sobra quando a segunda escrita falha.
- Repetir as medições da Etapa 1.

**Etapa 3 — CDN: edges com LRU e invalidação**
- Mostrar o problema: com a origem "longe" (`tc netem delay 150ms` entre cliente e storage), todo início de música paga a viagem, e 100% dos bytes saem da origem (egress).
- Edge implementado (não Varnish/nginx): proxy HTTP com cache em memória limitado em bytes, eviction LRU (vídeo 00:46:07) implementada com mapa + lista duplamente ligada. No miss, busca o objeto inteiro na origem e serve o `Range` pedido a partir do cache.
- **Chave de cache:** o edge valida a assinatura (tem o segredo) e usa só o caminho do objeto como chave. Com a query string na chave, cada URL assinada vira um miss: medir isso.
- Duas edges ("NA" e "EU") com latências diferentes até a origem; o cliente escolhe a mais próxima por config (sem GeoDNS).
- O que cachear: áudio é imutável (versão na chave), então pode ficar em cache sem prazo. Páginas públicas mutáveis (`/artists/{id}`, `/songs/trending`) usam `Cache-Control: max-age` curto e, no caso do artista, purge quando ele é alterado (o vídeo põe a invalidação no fluxo de upload, 00:34:46). Rotas `/users/me/...` respondem `Cache-Control: private` e o edge respeita.
- Comparar LRU com FIFO no mesmo cenário.

**Etapa 4 — Escalar as leituras de metadados**
- Mostrar o problema: com a CDN absorvendo o áudio, sobram as leituras pessoais (playlists, curtidas, busca). Teste de carga com 1, 2 e 3 instâncias da API (sem estado, vídeo 00:46:25): o throughput para de subir porque o gargalo é o banco (Postgres com `cpus: 1`).
- Primeiro o mais barato, o índice certo. O vídeo diz que indexar o título "lida com erros de digitação e buscas parciais" (00:44:09). Medir com `EXPLAIN ANALYZE`: um índice B-tree não ajuda `ILIKE '%termo%'`, um índice trigram (`pg_trgm` + GIN) ajuda. Erro de digitação precisa de similaridade, não de índice comum.
- Réplicas de leitura (vídeo 00:47:02): replicação em streaming com 1 primário e 2 réplicas. Escritas no primário, leituras nas réplicas.
- Mostrar o problema novo: injetar atraso na réplica (`recovery_min_apply_delay = '2s'`), criar uma playlist e lê-la em seguida → `404`.
- Read-your-writes, duas versões:
  1. por tempo: depois de escrever, o usuário lê do primário por N segundos (a regra que o vídeo usa no sistema de hotel, 01:50:39);
  2. por posição do log: a escrita devolve o LSN do primário (`pg_current_wal_lsn()`), e a leitura só vai a uma réplica que já aplicou esse LSN (`pg_last_wal_replay_lsn()`).
- Comparar as duas: fração das leituras que volta ao primário e leituras desatualizadas observadas.

## Critérios de aceite
- [ ] Testes cobrem os RFs, incluindo upload com formato inválido (`415`) e grande demais (`413`) sem deixar objeto nem linha.
- [ ] Etapa 2: `Range: bytes=1000-1999` → `206` com exatamente 1.000 bytes e `Content-Range` correto; `Range` fora do arquivo → `416`.
- [ ] Etapa 2: URL vencida → `403`; mudar um caractere da chave ou do `expires` → `403`.
- [ ] Etapa 2: durante 200 reproduções simultâneas, a API envia 0 bytes de áudio.
- [ ] Etapa 3: o mesmo objeto pedido com duas assinaturas diferentes é miss na primeira vez e hit na segunda.
- [ ] Etapa 3: com Zipf e cache de 10% do catálogo, a taxa de hit do LRU fica a no máximo 10 pontos percentuais do teto teórico (a fração das reproduções que cai nas músicas mais populares que cabem no cache).
- [ ] Etapa 3: depois do purge, a próxima leitura da página do artista no edge traz o dado novo; `/users/me/playlists` nunca é servido do cache.
- [ ] Etapa 4: com 2 s de atraso na réplica, 1.000 ciclos "cria playlist → lê" do mesmo usuário dão 1.000 respostas `200`.
- [ ] Etapa 4: `EXPLAIN` da busca usa o índice trigram.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Contas do vídeo:** refaça armazenamento e banda para 500 mil e 50 M usuários. Qual número muda alguma decisão de arquitetura?
2. **Áudio no banco vs no storage:** 50 reproduções simultâneas. Memória e CPU da API, bytes pela API, tempo até o primeiro byte e tempo para pular para o minuto 2, Etapa 1 vs Etapa 2.
3. **URL que vence no meio:** TTL de 30 s numa música de 60 s, com pausa. O que o player precisa fazer quando o próximo `Range` volta `403`?
4. **Tamanho do cache:** taxa de hit com cache de 1%, 5%, 10% e 25% do catálogo; LRU vs FIFO.
5. **Chave de cache:** taxa de hit com e sem a query string na chave.
6. **Egress:** bytes que saem da origem por hora de teste, sem edge e com duas edges.
7. **Distância:** tempo até o primeiro byte com edge próximo (miss e hit) vs origem distante.
8. **Busca:** p99 de `ILIKE '%x%'` sem índice, com B-tree e com trigram, com 100 mil e 1 milhão de títulos.
9. **Réplicas:** throughput das leituras pessoais com 0, 1 e 2 réplicas; fração das leituras que volta ao primário em cada versão de read-your-writes.

## Perguntas para reflexão
- O vídeo trata o áudio como imutável. O que isso compra para a CDN? E se fosse permitido sobrescrever o arquivo na mesma chave?
- Uma URL assinada protege o quê? Quem tem a URL pode compartilhá-la até ela vencer. Como escolher o TTL?
- No upload, storage primeiro e banco depois, ou o contrário? O que sobra em cada tipo de falha, e quem limpa?
- O upload passa pela API. Com 1 GB por arquivo (um podcast em vídeo, por exemplo), o que muda? (O EC-12 faz o upload direto com URL pré-assinada, e o EC-32, em partes e retomável.)
- O vídeo usa `limit/offset` na busca e nas curtidas. Onde isso quebra? (Veja o EC-06.)
- `playlist_items` guarda `position`. Quanto custa inserir uma música na posição 5 de uma playlist com 10 mil itens? Existe modelo melhor?
- "Em alta" calculado a cada requisição sobre `plays` aguenta quanto tempo? O cache de 60 s no edge resolve ou só esconde?
- Réplica de leitura ajuda quando o gargalo é escrita?
- A pirâmide do vídeo (00:48:57) põe o planejamento na base e o código no topo. Neste EC, quais decisões você tomou antes de escrever código, e quais só apareceram medindo?

## Fora de escopo
Transcodificação para várias qualidades (o seed pode gerar as três versões), DRM, recomendações, assinatura e pagamento, autenticação real (EC-08), sharding do banco (vídeo 00:47:33; está no EC-11), replicação do storage entre regiões (vídeo 00:48:02; só discutir no `NOTES.md`), pipeline de analytics (EC-23 e EC-24).
