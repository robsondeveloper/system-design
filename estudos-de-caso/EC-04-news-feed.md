# EC-04 — News feed

- **Fonte:** [vídeo](https://www.youtube.com/watch?v=oz5c88cO5P8&t=7084s) 01:58:04 – 02:45:20 (lab em 02:45:01)
- **Dificuldade:** intermediário/avançado
- **Conceitos de system design:** fan-out on read vs fan-out on write, feed pré-computado em cache, cache de posts, outbox, workers idempotentes, modelo híbrido push/pull (celebridades), usuários inativos, object storage + CDN, sharding

## Objetivo de aprendizado
Escolher onde gastar o trabalho (na leitura ou na escrita) num sistema read-heavy, e perceber que a melhor resposta é híbrida: contas normais recebem push, celebridades são lidas sob demanda (pull).

## Contexto
O feed é a primeira tela de LinkedIn, X ou Instagram: posts de quem você segue, mais recentes primeiro. "Desenhe o Twitter / feed do Instagram / feed do Facebook" é o mesmo problema.

## Requisitos funcionais
- [ ] RF-01 — Seguir e deixar de seguir contas.
- [ ] RF-02 — Criar post com texto e, opcionalmente, imagem ou vídeo (Etapa 4).
- [ ] RF-03 — Ler o feed: 50 posts mais recentes das contas seguidas, em ordem cronológica decrescente.
- [ ] RF-04 — Paginação do feed por cursor.

## Requisitos não funcionais
- RNF-01 — Feed carrega em < 1 s.
- RNF-02 — Um post novo aparece nos feeds dos seguidores em poucos segundos (não minutos).
- RNF-03 — Post duplicado ocasional após refresh é aceitável.
- RNF-04 — Tabelas do banco são a fonte da verdade; caches podem ser reconstruídos.

## Estimativas de capacidade
- 10M usuários ativos/dia × 5 aberturas = 50M leituras/dia ≈ 600/s (pico 5× ≈ 3.000/s).
- 10M × 3 posts/mês ≈ 1M posts/dia ≈ 12/s. Proporção leitura/escrita ≈ 50:1.
- Follows: 10M × 200 em média = 2B linhas.
- Fan-out on read: 600 aberturas/s × 300 contas seguidas = 180 mil consultas/s, só para montar feeds.
- Cache de feeds: 500 IDs × 8 bytes = 4 KB por usuário × 10M ≈ 40 GB.
- Cache de posts: 30M posts/mês × 1 KB ≈ 30 GB.
- 360M posts/ano, nunca apagados → não cabem numa máquina (sharding).

## Dados de teste (obrigatório)
Script de seed parametrizável, por exemplo `--users 10000 --avg-follows 200 --celebrities 5 --celebrity-reach 0.5 --posts-per-user 20`, com distribuição desigual de seguidores (poucas contas com muitos seguidores) e `last_seen_at` variado (para a Etapa 3).

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/users` | Cria usuário |
| POST | `/users/{id}/follow/{target_id}` | Seguir |
| DELETE | `/users/{id}/follow/{target_id}` | Deixar de seguir |
| POST | `/posts` | Body `{ author_id, content, media_url? }` → `201 { post_id }` |
| GET | `/users/{id}/feed?limit=50&cursor=...` | Posts do feed + próximo cursor |
| POST | `/media/upload-url` | (Etapa 4) URL pré-assinada para upload direto ao storage |

## Modelo de dados
- `users(id, name, profile, is_celebrity BOOLEAN, followers_count, last_seen_at)`.
- `follows(follower_id, followee_id)` — PK `(follower_id, followee_id)` + índice em `(followee_id)`. As duas direções são consultadas: "quem eu sigo" (montar o feed) e "quem segue o João" (fan-out, a consulta mais importante do sistema).
- `posts(id, author_id, content, media_url NULL, created_at)` com índice `(author_id, created_at DESC)`.
- `outbox(id, post_id, status pending|done, created_at)` (Etapa 2).
- Redis: `feed:{user_id}` → apenas IDs de posts (máx. 500); `post:{post_id}` → conteúdo do post; `celebrity_posts:{author_id}` → posts recentes da celebridade (Etapa 3).

## Arquitetura alvo
```mermaid
flowchart LR
  APP[App] --> API[Feed API]
  API -->|post + outbox, 1 transação| PG[(Postgres)]
  RL[Outbox relay] --> PG
  RL --> Q[Fila]
  Q --> W[Workers de fan-out]
  W -->|quem segue o autor?| PG
  W -->|push do post ID| FC[(Redis<br/>feeds por usuário)]
  API -->|lê IDs| FC
  API -->|lê conteúdo| PC[(Redis<br/>cache de posts)]
  API -->|pull de celebridades| CC[(Redis<br/>posts de celebridades)]
  APP -->|mídia| CDN[CDN] --> S3[(Object storage)]
```

## Plano de implementação incremental

**Etapa 1 — Fan-out on read**
- `GET /feed` consulta quem o usuário segue, busca posts recentes dessas contas, ordena e devolve os 50 primeiros.
- Seed + teste de carga com métricas de p50/p95 e consultas ao banco por requisição.
- Objetivo: medir o desperdício (o feed é reconstruído do zero a cada abertura).

**Etapa 2 — Fan-out on write**
- `POST /posts` grava o post e uma linha em `outbox` na mesma transação.
- Relay lê o outbox a cada poucos segundos, publica um ticket `{post_id, author_id}` na fila e marca `done`.
- Worker: busca os seguidores do autor e insere o ID do post no `feed:{seguidor}` de cada um, mantendo no máximo 500 itens. A operação precisa ser idempotente (reprocessar o ticket não duplica o post). Sugestão: sorted set com score = timestamp, em que `ZADD` já é idempotente, + `ZREMRANGEBYRANK`.
- `GET /feed`: lê os IDs do Redis, busca o conteúdo no cache de posts (`MGET`), e em caso de miss lê do banco e preenche o cache (cache-aside, LRU).
- Métrica de atraso de propagação: tempo entre o post salvo e a escrita no feed do último seguidor.

**Etapa 3 — Modelo híbrido**
- `is_celebrity` quando `followers_count ≥ CELEBRITY_THRESHOLD` (100 mil no curso; padrão de laboratório: 1.000).
- Posts de celebridade não passam por fan-out; vão para `celebrity_posts:{author_id}`.
- `GET /feed` junta o feed pré-computado com as listas das celebridades seguidas e devolve os 50 mais recentes.
- Fan-out só para usuários ativos (`last_seen_at` nos últimos 30 dias). Quando um inativo volta, o feed é montado uma vez por fan-out on read e gravado no cache.

**Etapa 4 — Mídia e prioridade no fan-out**
- Upload de mídia direto para object storage (MinIO simulando S3) via URL pré-assinada; o post guarda só o link. Discutir a CDN no `NOTES.md`.
- Fan-out em duas passadas: primeiro os seguidores online ou ativos nas últimas horas, depois o resto.

**Etapa 5 (opcional) — Feed ranqueado**
- Curtidas (`POST /posts/{id}/like`) com contadores no Redis.
- Serviço de scoring: pega ~500 candidatos (feed + celebridades), calcula a pontuação (idade do post, curtidas, interação do leitor com o autor) e devolve os 50 melhores. A pontuação é calculada na leitura porque curtidas mudam o tempo todo.
- Nada mais muda: tabelas, fila, workers e cache de posts continuam iguais.

## Critérios de aceite
- [ ] Testes cobrem: seguir/deixar de seguir, criar post, feed com os posts certos na ordem certa, paginação.
- [ ] Etapa 2: p95 de `GET /feed` menor que o da Etapa 1 sob a mesma carga (números no `NOTES.md`).
- [ ] Etapa 2: reprocessar o mesmo ticket não duplica o post no feed.
- [ ] Etapa 2: com crash entre gravar o post e publicar, nenhum post deixa de chegar aos feeds.
- [ ] Etapa 3: post de celebridade aparece nos feeds sem nenhum fan-out.
- [ ] Etapa 3: usuário inativo que volta recebe um feed correto.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Lab do curso:** publique um post e veja-o no feed do seguidor imediatamente (feed pré-computado).
2. **Leitura vs escrita:** p50/p95 de `GET /feed` nas Etapas 1 e 2 com a mesma carga.
3. **Quantos seguem:** latência da Etapa 1 para usuários que seguem 50 vs 2.000 contas.
4. **Worker morre no meio do fan-out:** o ticket é reprocessado; confira que não há duplicatas.
5. **Celebridade:** tempo de fan-out de um post de uma conta com 5 mil seguidores na Etapa 2 vs Etapa 3.
6. **Power user:** usuário que segue 200 celebridades; latência buscando os posts no banco vs nas listas de celebridade em cache.
7. **Duas passadas:** tempo até os seguidores ativos verem o post, com e sem priorização.

## Perguntas para reflexão
- Por que réplicas de leitura não resolvem o problema da Etapa 1?
- Por que o feed em cache guarda só IDs, e não o post inteiro?
- O que o outbox evita? Desenhe a falha que acontece sem ele.
- O que acontece quando uma conta cruza o limiar e vira celebridade?
- Por que a pontuação do feed ranqueado não pode ser pré-computada?
- Por que o curso sugere Cassandra para posts e um banco relacional para usuários e follows?

## Fora de escopo
Comentários, ranking com ML, sharding real (discutir no `NOTES.md`), CDN real, multi-região.
