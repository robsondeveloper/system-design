# EC-06 — API de catálogo de e-commerce (REST e GraphQL)

- **Fonte:** [vídeo 2](https://www.youtube.com/watch?v=C842vFY5kRo&t=1861s) 00:31:01 – 00:47:17 (design de API), 01:04:22 – 01:24:52 (REST e GraphQL) e 00:07:12 – 00:13:32 (escolha do banco)
- **Dificuldade:** iniciante/intermediário
- **Conceitos de system design:** API como contrato, contract-first, modelagem de recursos, métodos HTTP seguros e idempotentes, status codes, filtragem, ordenação, paginação por offset vs cursor, cache HTTP (ETag), versionamento e depreciação, GraphQL (schema, query, mutation, erros), over/under-fetching, N+1, limite de profundidade, gRPC

## Objetivo de aprendizado
Desenhar uma API que outro desenvolvedor usa sem ler a documentação (vídeo ~00:39:00), e medir, em vez de supor, quando REST e quando GraphQL é a melhor escolha.

## Contexto
Uma loja tem produtos, avaliações (reviews) e vendedores. O front-end tem duas telas: a listagem (busca com filtros) e a página do produto (produto + vendedor + avaliações com o nome do autor).
Premissas do curso: o vídeo usa e-commerce como exemplo de dado bem estruturado, com relações claras, e por isso indica um banco relacional (00:12:06). Os quatro princípios de uma boa API são consistência, simplicidade, segurança e performance (00:40:00 – 00:41:06).

## Requisitos funcionais
- [ ] RF-01 — CRUD de produtos em `/api/v1/products`: `GET` coleção, `GET` item, `POST`, `PUT` (substitui tudo), `PATCH` (altera só os campos enviados), `DELETE`.
- [ ] RF-02 — Recurso aninhado: `GET`/`POST /api/v1/products/{id}/reviews`.
- [ ] RF-03 — Status codes corretos: `200`, `201` + `Location` na criação, `204` no `DELETE`, `400` para entrada inválida, `404` para recurso inexistente, `500` para erro inesperado.
- [ ] RF-04 — Formato de erro único em toda a API, ex.: `{ "error": { "code": "VALIDATION_ERROR", "message": "...", "fields": {...} } }`.
- [ ] RF-05 (Etapa 2) — Filtros (`?category=...&in_stock=true`), ordenação (`?sort=price_asc`) e paginação na listagem.
- [ ] RF-06 (Etapa 2) — `ETag` em `GET /products/{id}`; `If-None-Match` igual devolve `304` sem corpo.
- [ ] RF-07 (Etapa 3) — `/api/v2` com uma mudança incompatível, convivendo com `/api/v1`.
- [ ] RF-08 (Etapa 4) — Endpoint `/graphql` com a tela de produto inteira numa requisição e a mutation `createReview`.
- [ ] RF-09 (Etapa 5) — Queries mais profundas que o limite configurado são rejeitadas antes de executar.

## Requisitos não funcionais
- RNF-01 — Consistência: plural para coleções, mesmo casing (`snake_case` ou `camelCase`, escolha um) em todos os campos, nenhum verbo na URL (vídeo ~01:16:04).
- RNF-02 — `GET` nunca altera estado (seguro) e `PUT`/`DELETE` repetidos têm o mesmo efeito (idempotentes) (vídeo ~01:11:04).
- RNF-03 — Tempo da listagem não pode crescer com o número da página.
- RNF-04 — Clientes da v1 continuam funcionando enquanto a v2 existe.
- RNF-05 — Tudo mensurável: contador de queries SQL por requisição e bytes por resposta em `/metrics`.

## Estimativas de capacidade
O vídeo não dá números. Os de laboratório que mudam decisões:
- Catálogo de 100 mil produtos × ~1 KB (com descrição) ≈ 100 MB num `GET /products` sem paginação. Por isso a paginação é obrigatória, e não um detalhe.
- `OFFSET 99980 LIMIT 20` faz o banco percorrer ~100 mil linhas para devolver 20. Com cursor (keyset), a consulta usa o índice e lê ~20 linhas em qualquer página.
- Página do produto em REST: 1 (produto) + 1 (vendedor) + 1 (reviews) + até 10 (autores, se a review só traz `author_id`) = até 13 idas e voltas. A 50 ms de RTT de celular, são ~150 ms em paralelo ou ~650 ms em sequência.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| GET | `/api/v1/products?category=&in_stock=&sort=&limit=&cursor=` | Listagem filtrada, ordenada e paginada |
| GET | `/api/v1/products/{id}` | Um produto (`ETag` a partir da Etapa 2) |
| POST | `/api/v1/products` | Cria → `201` + `Location` |
| PUT | `/api/v1/products/{id}` | Substitui o produto inteiro |
| PATCH | `/api/v1/products/{id}` | Atualiza só os campos enviados |
| DELETE | `/api/v1/products/{id}` | Remove → `204` |
| GET | `/api/v1/products/{id}/reviews?limit=&cursor=` | Avaliações do produto |
| POST | `/api/v1/products/{id}/reviews` | Cria avaliação |
| GET | `/api/v1/sellers/{id}`, `/api/v1/users/{id}` | Vendedor e autor |
| * | `/api/v2/...` | (Etapa 3) Mesmos recursos com o preço no formato novo |
| POST | `/graphql` | (Etapa 4) Queries e mutations |

Contract-first (vídeo ~00:44:04): o contrato OpenAPI da v1 é escrito antes do código e fica em `openapi.yaml`.

## Modelo de dados
Postgres:
- `sellers(id, name)`, `users(id, name)`.
- `products(id BIGINT PK, seller_id FK, name, description, category, price_cents INT, in_stock BOOL, created_at, updated_at)`.
- `reviews(id BIGINT PK, product_id FK, author_id FK, rating SMALLINT, body TEXT, created_at)`.
- Índices para o cursor: `(category, price_cents, id)` e `(created_at, id)`. O `id` no fim desempata e torna a ordem total, sem o que o cursor pula ou repete itens.

Justificativa: dados estruturados com relações claras (produto → vendedor, produto → reviews → autor) e necessidade de joins, como no exemplo de e-commerce do vídeo (00:12:06). Um banco de documentos guardaria tudo num documento só (00:12:06), mas a página "reviews de um autor" ficaria cara.

## Arquitetura alvo
```mermaid
flowchart LR
  W[Front-end web/mobile] -- REST /api/v1, /api/v2 --> API[Serviço de catálogo]
  W -- POST /graphql --> API
  API -- batching por requisição --> PG[(Postgres)]
  API -. Etapa 6: gRPC .-> INV[Serviço de estoque]
```

## Plano de implementação incremental

**Etapa 1 — REST bem modelada (MVP)**
- Escrever `openapi.yaml` primeiro; os testes validam respostas contra o contrato.
- CRUD de produtos, reviews aninhadas, `PUT` vs `PATCH`, status codes e formato de erro único (RF-01 a RF-04).
- Validação de entrada com `400` e erro por campo.
- A listagem devolve **todos** os produtos, como um MVP faria. Script de seed com quantidade configurável (ex.: 100 mil produtos).
- Medir tamanho e tempo de `GET /products` com 1 mil, 10 mil e 100 mil produtos.

**Etapa 2 — Performance da leitura: filtros, ordenação, paginação e cache HTTP**
- Filtros e ordenação por query string (vídeo ~01:07:06), validados contra uma lista fechada de campos. Ordenar por um campo arbitrário vindo da URL abre espaço para injeção de SQL.
- Paginação por `page`/`limit` (offset) e por cursor opaco (base64 de `{ valor_da_ordenação, id }`), as duas por config, para os experimentos (vídeo ~01:09:06).
- `limit` com teto (ex.: 100).
- `ETag` (hash do conteúdo ou `updated_at`) e `Cache-Control` em `GET /products/{id}`; `304` quando nada mudou.
- Medir: latência da página 1 vs página 5.000 em cada tipo de paginação; duplicatas e itens pulados quando produtos são inseridos durante a navegação.

**Etapa 3 — Versionamento e ciclo de vida**
- Mudança incompatível: na v2, `price_cents: 1999` vira `price: { "amount_cents": 1999, "currency": "BRL" }`.
- `/api/v1` continua respondendo no formato antigo; os testes de contrato da v1 continuam passando sem alteração.
- Depreciação (vídeo ~00:45:04): respostas da v1 levam os headers `Deprecation` e `Sunset`. Métrica de uso da v1 por cliente (header `X-Client-Id`), para saber quando a v1 pode ser desligada.
- Uma única implementação por baixo e adaptadores de formato por versão. Duas cópias do código divergem.

**Etapa 4 — GraphQL na página do produto**
- Schema com `Product`, `Seller`, `Review`, `User`; query `product(id)`; mutation `createReview(input: CreateReviewInput!)` com input type (vídeo ~01:24:05).
- Erros como no vídeo (~01:23:04): status `200`, campo `errors` com `code` e `path`, e dados parciais quando parte da query falha.
- Medir a página do produto em REST (Etapa 2) e em GraphQL: idas e voltas, bytes transferidos e tempo total com latência de rede simulada (ex.: `tc netem delay 50ms` no container do cliente).
- Medir também o número de queries SQL por requisição GraphQL. Esse número é o problema da Etapa 5.

**Etapa 5 — N+1 e queries abusivas**
- N+1 (não está no vídeo): com resolvers ingênuos, a query "20 produtos com vendedor e 5 reviews com autor" faz dezenas de queries. Corrigir com batching por requisição, implementado à mão: o resolver registra os IDs pedidos, e no fim do tick do event loop (ou da camada de execução) uma única query `WHERE id = ANY(...)` busca todos.
- Limite de profundidade (vídeo ~01:24:05): rejeitar antes de executar queries com profundidade acima de N (ex.: 7). O schema tem ciclos (`Product.seller.products.seller...`), então sem limite uma query pequena gera trabalho enorme.
- Comparar o número de queries SQL e a latência antes e depois do batching.

**Etapa 6 (opcional) — gRPC entre serviços**
- Extrair estoque e preço para um serviço interno (vídeo ~00:35:02 e ~00:56:05: gRPC com protocol buffers e HTTP/2, comum entre microsserviços).
- O catálogo chama o serviço de estoque por REST/JSON e por gRPC, escolhidos por config.
- Medir tamanho do payload e p50/p99 sob concorrência alta.

## Critérios de aceite
- [ ] Testes cobrem todos os métodos, status codes e o formato de erro, validando contra `openapi.yaml`.
- [ ] `GET` repetido não muda nada; `PUT` e `DELETE` repetidos dão o mesmo estado final; `POST` repetido cria dois recursos.
- [ ] Etapa 2: com cursor, inserir 50 produtos durante a navegação não gera duplicata nem item pulado; com offset, o teste mostra o problema.
- [ ] Etapa 2: p99 da página 5.000 com cursor fica na mesma ordem de grandeza da página 1.
- [ ] Etapa 2: `If-None-Match` com o `ETag` atual devolve `304` sem corpo.
- [ ] Etapa 3: a suíte de contrato da v1 passa sem alteração depois da v2.
- [ ] Etapa 4: a página do produto em GraphQL usa 1 requisição HTTP.
- [ ] Etapa 5: a query de 20 produtos com vendedor, reviews e autores faz no máximo 4 queries SQL.
- [ ] Etapa 5: query com profundidade acima do limite é rejeitada sem nenhuma query SQL.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Sem paginação:** tamanho e tempo de `GET /products` com 1 mil, 10 mil e 100 mil produtos.
2. **Offset vs cursor:** latência por número da página e `EXPLAIN ANALYZE` das duas consultas.
3. **Lista que muda:** navegue página a página enquanto outro processo insere produtos. Conte duplicatas e itens pulados.
4. **Cache HTTP:** 1.000 `GET` do mesmo produto com e sem `If-None-Match`: bytes transferidos e CPU do serviço.
5. **REST vs GraphQL:** idas e voltas, bytes e tempo da página do produto, com 0 ms e 50 ms de latência simulada.
6. **Over-fetching:** bytes da listagem em REST (produto inteiro) vs GraphQL (só `name` e `price`).
7. **N+1:** queries SQL por requisição antes e depois do batching.
8. **Query abusiva:** profundidade 3, 7 e 15 sem limite. Quantas queries SQL e quanto tempo?
9. **(Etapa 6) JSON vs protobuf:** bytes por mensagem e p99 a 1.000 req/s.

## Perguntas para reflexão
- O vídeo diz que a melhor API é a que se usa sem ler a documentação. Que decisões desta API vão contra isso?
- Por que `POST` não é idempotente? Como tornar "criar pedido" seguro para o cliente repetir (veja o EC-03)?
- O que o cursor perde em relação ao offset? (Pular direto para a página 50, saber o total de páginas.) Isso importa para quem?
- GraphQL responde `200` mesmo com erro. O que isso quebra em monitoramento, cache e load balancer?
- REST ganha cache HTTP de graça e GraphQL via `POST` não. Onde fica o cache numa API GraphQL?
- Quando versionar pela URL (`/v2`) e quando evoluir o schema sem versão, como o vídeo sugere para GraphQL (00:38:00)?

## Fora de escopo
Autenticação (EC-08), rate limiting (EC-02), subscriptions do GraphQL, busca textual, cache de aplicação (EC-01), gRPC no navegador.
