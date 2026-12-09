# EC-09 — Segurança de API (ataque e correção)

- **Fonte:** [vídeo 2](https://www.youtube.com/watch?v=C842vFY5kRo&t=7022s) 01:57:02 – 02:05:22 (fim do vídeo)
- **Dificuldade:** iniciante/intermediário
- **Conceitos de system design:** rate limiting em camadas (por endpoint, por usuário/IP, global), CORS, injeção de SQL, WAF, rede privada (VPN), CSRF, XSS, defesa em profundidade, falso positivo

## Objetivo de aprendizado
Ver cada ataque funcionar antes de corrigi-lo, e entender em que camada cada defesa age: no código (injeção, XSS), no navegador (CORS, CSRF, cookies), no perímetro (WAF, rede privada) ou no volume (rate limiting). Nenhuma camada substitui as outras.

## Contexto
O vídeo compara APIs a portas de entrada do sistema e apresenta sete técnicas de proteção (~01:57:02). Este EC usa um app de laboratório com as falhas dos exemplos do vídeo: uma carteira de pontos com transferência entre usuários (o exemplo de CSRF do banco, ~02:02:07), comentários em produtos (o exemplo de XSS, ~02:03:04), busca de produtos (injeção) e um painel admin (rede privada).
Premissas: tudo roda localmente. O "site malicioso" é outro container numa origem diferente (ex.: `http://evil.localhost:9000`). Os ataques são scripts e testes automatizados contra o próprio app.

## Requisitos funcionais
- [ ] RF-01 — Login com sessão em cookie (reaproveitar o EC-08, Etapa 2).
- [ ] RF-02 — `GET /api/products/search?q=` busca produtos pelo nome.
- [ ] RF-03 — `POST /api/products/{id}/comments` e a página `/products/{id}`, que exibe os comentários em HTML.
- [ ] RF-04 — `POST /api/transfers` transfere pontos do usuário logado para outro.
- [ ] RF-05 — API admin `GET /admin/users` e `POST /admin/users/{id}/disable`.
- [ ] RF-06 — Pasta `attacks/` com um script (ou teste) por ataque, que imprime "VULNERÁVEL" ou "BLOQUEADO".
- [ ] RF-07 (Etapa 5) — Rate limit por endpoint, por usuário/IP e global, com `429`.

## Requisitos não funcionais
- RNF-01 — Cada correção tem um teste de regressão que roda o ataque e espera "BLOQUEADO".
- RNF-02 — Usuários legítimos não são afetados: a suíte de testes funcionais continua passando depois de cada correção.
- RNF-03 — Falsos positivos medidos: quantas requisições legítimas o WAF bloqueia.
- RNF-04 — Tudo mensurável: bloqueios por regra (WAF, rate limit, CSRF, CORS) em `/metrics`.

## Estimativas de capacidade
O vídeo não dá números (ele avisa que os do exemplo são ilustrativos, ~01:59:00). Os de laboratório que mudam decisões:
- Limite por IP de 100 req/min contra 1.000 bots, cada um com seu IP: 100 mil req/min ≈ 1.700 req/s passam pelo limite por IP. Por isso o vídeo propõe também um limite global (~01:58:05).
- O limite global sai da capacidade medida do backend (ex.: 80% do req/s máximo do teste de carga). Acima dele, todo mundo recebe `429`, inclusive usuários legítimos: o limite global protege o sistema, não o usuário.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/auth/login`, `/auth/logout` | Sessão em cookie |
| GET | `/api/products/search?q=` | Busca por nome |
| GET | `/products/{id}` | Página HTML com os comentários |
| POST | `/api/products/{id}/comments` | Body `{ "text": "..." }` |
| POST | `/api/transfers` | Body `{ "to_user_id": 2, "points": 100 }` |
| GET/POST | `/admin/users`, `/admin/users/{id}/disable` | API administrativa |
| GET | `/metrics` | Bloqueios por defesa |

## Modelo de dados
Postgres: `users(id, email, password_hash, points INT CHECK (points >= 0), is_admin)`, `products(id, name)`, `comments(id, product_id, author_id, text, created_at)`, `transfers(id, from_user_id, to_user_id, points, created_at)`.
A transferência debita e credita na mesma transação: o foco aqui é segurança, mas o saldo não pode ficar errado.

## Arquitetura alvo
```mermaid
flowchart LR
  subgraph inet [Internet]
    U[Usuário]
    EV[Site malicioso<br/>evil.localhost]
    BOT[Bots]
  end
  U & EV & BOT --> WAF[WAF + rate limit]
  WAF --> APP[App público]
  subgraph priv [Rede privada]
    VPNC[Cliente da VPN] --> ADM[API admin]
  end
  APP & ADM --> PG[(Postgres)]
```

## Plano de implementação incremental
Em cada etapa: primeiro o ataque funciona contra a versão anterior, depois a correção, depois o mesmo ataque bloqueado.

**Etapa 1 — App vulnerável e os ataques**
- Implementar o app (RF-01 a RF-06) com as falhas de propósito, cada uma marcada com um comentário `// VULNERÁVEL: ...`:
  - busca montando o SQL por concatenação de string;
  - comentários gravados e exibidos sem escape;
  - transferência aceita só com o cookie de sessão (`SameSite=None`), sem token anti-CSRF;
  - CORS que reflete qualquer `Origin` com `Access-Control-Allow-Credentials: true`;
  - API admin na mesma porta pública do app, protegida só por login.
- Um script de ataque para cada falha em `attacks/`:
  - injeção: `q=' OR '1'='1` lista tudo; uma variante com `UNION` lê a tabela `users`;
  - XSS armazenado: comentário com `<script>` que envia `document.cookie` para o servidor do atacante;
  - CSRF: página em `evil.localhost` com formulário oculto que faz `POST /api/transfers` sozinho;
  - CORS: `fetch` de `evil.localhost` com `credentials: 'include'` lê o saldo da vítima;
  - admin: chamada a `/admin/users` de fora da rede privada.
- Ataques de navegador (XSS, CSRF, CORS) rodam num navegador headless (ex.: Playwright), porque quem aplica essas regras é o navegador, não o servidor.

**Etapa 2 — Injeção**
- Queries parametrizadas em todo acesso ao banco (vídeo ~02:00:01: "parameterized queries" ou as proteções do ORM).
- Validação de entrada: tamanho máximo, tipos, lista fechada para campos de ordenação.
- Usuário do banco com o mínimo de permissões: o app não precisa de `DROP` nem de ler tabelas que não usa.

**Etapa 3 — Navegador: XSS, CSRF e CORS**
- **XSS** (vídeo ~02:03:04): escape na saída, conforme o contexto (HTML, atributo, JavaScript); `Content-Security-Policy` que proíbe scripts inline; cookie de sessão `HttpOnly`, para que um script injetado não consiga lê-lo.
- **CSRF** (vídeo ~02:02:07): token anti-CSRF por sessão, exigido em toda requisição que altera estado, mais `SameSite=Lax` no cookie.
- **CORS** (vídeo ~01:59:40): lista fechada de origens (só a do front-end); nada de refletir o `Origin` recebido.
- Rodar de novo os ataques da Etapa 1 e mostrar quais defesas bloqueiam cada um. Um ataque pode ser barrado por mais de uma.

**Etapa 4 — Perímetro: WAF e rede privada**
- **WAF** implementado à mão como proxy reverso na frente do app (vídeo ~02:01:02): regras para palavras-chave de SQL suspeitas, métodos HTTP incomuns (`TRACE`, `CONNECT`), corpos acima de um tamanho e `<script` em parâmetros. Cada bloqueio é registrado com a regra que o causou.
- Medir falsos positivos com tráfego legítimo de propósito: um produto chamado "Select Chair", um comentário "não dê drop na tabela de preços".
- **Rede privada** (vídeo ~02:01:40): a API admin passa a ouvir só numa rede Docker interna, sem porta publicada. Um container `vpn-client` ligado a essa rede faz o papel de quem está na VPN. (Uma VPN real, como WireGuard, é opcional: o conceito é "a API não é alcançável da internet".)

**Etapa 5 — Rate limiting em camadas**
- Reaproveitar o rate limiter do EC-02 (token bucket no Redis) e aplicar três camadas (vídeo ~01:57:10 – 01:59:00):
  - por endpoint: login e transferência mais restritos que busca;
  - por usuário logado ou por IP;
  - global, dimensionado pela capacidade medida do backend.
- Simular 1.000 bots com IPs diferentes (header `X-Forwarded-For` aceito só do proxy confiável, como no EC-02).
- Mostrar que o limite por IP não segura os bots e que o limite global segura o backend, mas também bloqueia usuários legítimos durante o ataque.

## Critérios de aceite
- [ ] Etapa 1: todos os scripts de `attacks/` imprimem "VULNERÁVEL".
- [ ] Etapa 2: os ataques de injeção imprimem "BLOQUEADO" e a busca continua achando produtos com aspas no nome (ex.: `Pão d'Água`).
- [ ] Etapa 3: XSS, CSRF e CORS imprimem "BLOQUEADO" no navegador headless; o front-end legítimo continua funcionando.
- [ ] Etapa 4: `/admin/users` não responde do host nem do app público, e responde do `vpn-client`.
- [ ] Etapa 4: o relatório de falsos positivos do WAF está no `NOTES.md`.
- [ ] Etapa 5: com 1.000 IPs simulados, o backend não passa do limite global; o teste também mede quantas requisições legítimas receberam `429` durante o ataque.
- [ ] `NOTES.md` em cada etapa, com uma tabela ataque × defesa × etapa em que foi bloqueado.

## Experimentos
1. **Injeção:** o que o `UNION` consegue ler na Etapa 1? E com o usuário do banco com permissões mínimas, mas ainda sem query parametrizada?
2. **WAF sozinho:** desligue as queries parametrizadas e deixe só o WAF. Ache uma variação do ataque que passa pelas regras.
3. **Falsos positivos:** % de requisições legítimas bloqueadas pelo WAF num conjunto de 1.000 buscas e comentários realistas.
4. **CORS não é firewall:** chame a API com `curl` usando o cookie da vítima, com CORS restrito. O que o CORS impediu e o que não impediu?
5. **XSS com e sem `HttpOnly`:** o script injetado consegue ler o cookie? Ainda consegue fazer uma transferência em nome da vítima?
6. **Bots:** req/s que chegam ao backend com só o limite por IP vs com o limite global, e quantos usuários legítimos são bloqueados em cada caso.

## Perguntas para reflexão
- Por que o WAF é defesa em profundidade, e não substituto da query parametrizada?
- O CORS protege quem: o servidor ou o usuário no navegador?
- Se a API usasse só `Authorization: Bearer` (sem cookie), o CSRF continuaria sendo um risco? E o XSS?
- O limite global vai disparar num pico legítimo (uma promoção). Como diferenciar pico de ataque?
- "A API admin está na VPN" basta? O que acontece se um notebook da empresa for comprometido?
- Qual destas defesas você aplicaria primeiro num sistema existente, e por quê?

## Fora de escopo
Proteção DDoS de rede (L3/L4), WAF gerenciado de nuvem, VPN real obrigatória, pentest, gestão de segredos, varredura de dependências, segurança de autenticação (EC-08).
