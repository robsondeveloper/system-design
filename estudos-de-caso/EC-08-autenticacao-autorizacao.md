# EC-08 — Autenticação e autorização (API de documentos)

- **Fonte:** [vídeo 2](https://www.youtube.com/watch?v=C842vFY5kRo&t=5092s) 01:24:52 – 01:57:02 (autenticação até 01:45:51, autorização depois)
- **Dificuldade:** intermediário
- **Conceitos de system design:** autenticação vs autorização, 401 vs 403, Basic auth, hash de senha, sessões stateful (memória vs Redis), bearer token, JWT, access e refresh tokens, revogação, API keys, OAuth 2.0 (authorization code + PKCE, escopos), OpenID Connect (ID token), SSO, RBAC, ABAC, ACL

## Objetivo de aprendizado
Separar os conceitos que o vídeo diz que mais se confundem (~01:25:00): JWT é formato de token, não método de autenticação; bearer é um padrão ("quem tem o token entra"), não sinônimo de JWT; OAuth 2.0 é autorização delegada, não login; SSO é experiência de usuário, não protocolo. E sentir na prática o trade-off central: estado no servidor (fácil de revogar, custa uma consulta) vs token autocontido (não consulta nada, difícil de revogar).

## Contexto
Uma API de documentos, no estilo do Google Docs que o vídeo usa como exemplo de ACL (~01:52:03). Pessoas de uma empresa criam documentos, compartilham com colegas para leitura ou edição, e alguns documentos são confidenciais do departamento. Mais tarde, um app de terceiros ("backup") quer ler os documentos de um usuário com a permissão dele, como a Vercel acessando repositórios do GitHub no exemplo do vídeo (~01:53:00).
Premissas: HTTPS em tudo a partir da Etapa 1; provedores de identidade externos são simulados localmente.

## Requisitos funcionais
- [ ] RF-01 — CRUD de documentos: `GET/POST /docs`, `GET/PATCH/DELETE /docs/{id}`.
- [ ] RF-02 — Compartilhar documento: `PUT /docs/{id}/acl/{user_id}` com `read` ou `write`.
- [ ] RF-03 — Requisição sem identidade válida → `401` com `WWW-Authenticate`. Identidade válida sem permissão → `403`, ou `404` quando o usuário nem pode saber que o documento existe.
- [ ] RF-04 (Etapa 2) — `POST /auth/login` e `POST /auth/logout` com sessão em cookie.
- [ ] RF-05 (Etapa 3) — Access token JWT curto + refresh token longo; `POST /auth/refresh`; logout revoga o refresh token.
- [ ] RF-06 (Etapa 4) — Autorização combinando RBAC, ACL e ABAC, numa única função de decisão.
- [ ] RF-07 (Etapa 5) — API keys para integrações: criar (exibida uma única vez), listar, revogar, com escopos e expiração.
- [ ] RF-08 (Etapa 5) — Um app de terceiros obtém acesso de leitura aos documentos de um usuário com OAuth 2.0 (authorization code + PKCE e tela de consentimento), sem nunca ver a senha dele.
- [ ] RF-09 (Etapa 6) — "Entrar com o provedor" via OpenID Connect, com SSO entre dois apps.

## Requisitos não funcionais
- RNF-01 — Senhas guardadas só como hash lento com salt (bcrypt, scrypt ou argon2). API keys e refresh tokens guardados só como hash.
- RNF-02 — Janela de revogação explícita e documentada: quanto tempo um token roubado continua valendo depois do logout.
- RNF-03 — Cookies de sessão e de refresh com `HttpOnly`, `Secure` e `SameSite`. Nada de token em `localStorage` (vídeo ~01:38:05, por causa de XSS).
- RNF-04 — Toda decisão de autorização passa por uma função só e fica registrada (quem, o quê, qual documento, permitido ou não, por qual regra).
- RNF-05 — Tudo mensurável: consultas ao armazenamento de sessão, verificações de senha e decisões de autorização em `/metrics`.

## Estimativas de capacidade
O vídeo não dá números. Os de laboratório que mudam decisões:
- Hash de senha é lento de propósito: dezenas a centenas de ms de CPU por verificação, conforme o custo configurado (medir). A 100 ms, um núcleo valida ~10 requisições/s. Por isso Basic auth, que manda a senha em toda requisição, não escala.
- Sessão: 1 consulta ao Redis por requisição (~sub-ms na rede local). 1M sessões ativas × ~200 bytes ≈ 200 MB.
- JWT: verificar uma assinatura HMAC custa microssegundos e nenhuma consulta. Em troca, o token tem centenas de bytes em todo header, contra ~32 bytes de um ID de sessão.
- Janela de revogação de um access token = seu tempo de vida: 15 min a 1 h, segundo o vídeo (~01:38:05).

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/auth/login` | Body `{ email, password }` → cookie de sessão (Etapa 2) ou access token + cookie de refresh (Etapa 3) |
| POST | `/auth/logout` | Encerra a sessão / revoga o refresh token |
| POST | `/auth/refresh` | (Etapa 3) Novo access token a partir do cookie de refresh; rotaciona o refresh |
| GET/POST | `/docs` | Lista os documentos visíveis / cria |
| GET/PATCH/DELETE | `/docs/{id}` | Lê / edita / apaga |
| PUT/DELETE | `/docs/{id}/acl/{user_id}` | Compartilha / remove acesso |
| POST/GET/DELETE | `/api-keys`, `/api-keys/{id}` | (Etapa 5) Gerencia chaves de integração |
| GET | `/oauth/authorize` | (Etapa 5) Tela de consentimento; redireciona com `code` |
| POST | `/oauth/token` | (Etapa 5) Troca `code` + `code_verifier` por access token |
| GET | `/login/oidc`, `/login/oidc/callback` | (Etapa 6) Login pelo provedor |

## Modelo de dados
Postgres:
- `users(id, email UNIQUE, password_hash, role ['admin','editor','viewer'], department)`.
- `documents(id, owner_id, title, body, department, confidentiality ['public','internal','confidential'])`.
- `document_acl(document_id, user_id, permission ['read','write'], PRIMARY KEY (document_id, user_id))`.
- `refresh_tokens(id, user_id, family_id, token_hash, expires_at, revoked_at, replaced_by)`.
- `api_keys(id, owner_id, prefix, key_hash, scopes TEXT[], expires_at, last_used_at, revoked_at)`. O prefixo visível (ex.: `dk_live_ab12…`) identifica a chave na tela sem revelar o segredo.
- `oauth_clients(client_id, name, redirect_uris)`, `oauth_codes(code_hash, client_id, user_id, scopes, code_challenge, expires_at, used_at)`.

Redis (Etapa 2): `session:{id}` → `{ user_id, created_at }` com TTL.

Regras de autorização (Etapa 4), avaliadas nesta ordem:
1. **RBAC** define o teto pelo papel (vídeo ~01:49:00): `viewer` só lê; `editor` lê e escreve; `admin` também gerencia usuários.
2. **ACL** define o acesso por documento (vídeo ~01:51:03): dono, ou entrada em `document_acl`. `admin` vê tudo.
3. **ABAC** restringe por atributos (vídeo ~01:50:00): documento `confidential` só para quem é do mesmo `department` e em horário comercial (relógio injetável). Uma negação aqui vence as permissões anteriores.

## Arquitetura alvo
```mermaid
flowchart LR
  B[Navegador] -- HTTPS --> P[Proxy TLS]
  T[App de terceiros<br/>backup] -- OAuth 2.0 --> P
  P --> API[API de documentos<br/>authn + authorize]
  API --> PG[(Postgres)]
  API --> R[(Redis<br/>sessões)]
  B -- OIDC --> IDP[Provedor de identidade local<br/>simula Google]
  APP2[Segundo app] -- OIDC --> IDP
```

## Plano de implementação incremental

**Etapa 1 — Basic auth e HTTPS**
- `Authorization: Basic base64(email:senha)` em toda requisição (vídeo ~01:28:03); a senha é verificada contra o hash a cada chamada.
- CRUD de documentos só para o dono (sem compartilhamento ainda).
- Rodar primeiro em HTTP puro e capturar o tráfego (`tcpdump` num container na mesma rede): a senha aparece em base64, que é reversível.
- Colocar um proxy TLS na frente (certificado local, ex.: mkcert) e repetir a captura.
- Medir req/s e p50 com o custo do hash em 10 e 12.

**Etapa 2 — Sessões**
- Login verifica a senha uma vez e cria uma sessão com ID aleatório de 128 bits em cookie `HttpOnly; Secure; SameSite=Lax` (vídeo ~01:33:06).
- Primeiro com as sessões em memória. Demonstrar os dois problemas citados no vídeo: reiniciar o app desloga todo mundo, e com 2 instâncias atrás de um LB metade das requisições volta `401`.
- Mover para o Redis com TTL. Logout apaga a chave e vale na hora.
- Medir req/s e p50 contra a Etapa 1, e consultas ao Redis por requisição.

**Etapa 3 — JWT: access e refresh tokens**
- Access token JWT HS256 com `sub`, `role`, `iss`, `aud`, `iat`, `exp` (15 min) e `jti` (vídeo ~01:35:07). Assinar e verificar implementando o formato à mão (base64url + HMAC da biblioteca padrão): o formato é o objeto de estudo.
- A verificação rejeita `alg` diferente do esperado (inclusive `none`), assinatura inválida, `exp` vencido, `iss` ou `aud` errados.
- Refresh token opaco e aleatório (vídeo ~01:37:03), em cookie `HttpOnly` restrito a `/auth/refresh`, guardado como hash, válido por 7 dias.
- Rotação: cada uso do refresh gera um novo e invalida o anterior. Reuso de um refresh já trocado revoga a família inteira (sinal de roubo).
- Demonstrar o problema: depois do logout, o access token roubado continua funcionando até expirar. Medir essa janela e discutir as saídas no `NOTES.md` (TTL menor, lista de `jti` revogados, voltar a consultar estado).

**Etapa 4 — Autorização: RBAC, ACL e ABAC**
- Compartilhamento (RF-02) e as três regras do modelo de dados numa função `authorize(usuário, ação, documento, contexto) → { permitido, regra }`.
- Todos os endpoints chamam essa função; nenhum faz checagem própria.
- `404` quando o usuário não pode ler o documento (não revela que ele existe); `403` quando pode ler mas não pode a ação pedida.
- Listagem `GET /docs` filtrada no SQL pelas mesmas regras, não buscando tudo e filtrando em memória.
- Log de auditoria de cada decisão.

**Etapa 5 — Acesso de outros programas: API keys e OAuth 2.0**
- **API keys** para uma integração da própria empresa (vídeo ~01:31:04): chave aleatória com prefixo, exibida uma única vez, guardada como hash, com escopos (`docs:read`, `docs:write`), expiração e `last_used_at`. Enviada no header `Authorization` ou `X-API-Key`.
- **OAuth 2.0** para um app de terceiros agir em nome de um usuário (vídeo ~01:39:04 e ~01:53:00), com a própria API como servidor de autorização, implementado à mão:
  - `GET /oauth/authorize` mostra a tela de consentimento ("App de backup quer ler seus documentos");
  - redirect com `code` de uso único e vida curta (ex.: 60 s), amarrado ao `redirect_uri` registrado e a um `code_challenge` (PKCE);
  - `POST /oauth/token` troca `code` + `code_verifier` por um access token com `scope=docs:read`.
- Um app "backup" mínimo em outro container faz o fluxo completo. Tentar escrever com o token dele → `403 insufficient_scope`.
- Permissão efetiva = escopos do token ∩ permissões do usuário (Etapa 4).

**Etapa 6 (opcional) — OpenID Connect e SSO**
- Provedor de identidade local (ex.: Keycloak ou um servidor OIDC de teste) no papel do "Google". Pode ser importado: aqui o objeto de estudo é o lado do cliente.
- "Entrar com o provedor" (vídeo ~01:41:03): authorization code + PKCE, validação do ID token (assinatura pelas chaves públicas do provedor, `iss`, `aud`, `exp`, `nonce`) e criação da sessão própria do app, como o vídeo descreve (~01:42:07).
- SSO (vídeo ~01:42:07): um segundo app cliente no mesmo provedor. Logado no primeiro, o segundo entra sem pedir senha, por causa da sessão do provedor.

## Critérios de aceite
- [ ] Testes cobrem `401` sem credencial ou com credencial inválida, e `403`/`404` com credencial válida sem permissão.
- [ ] Etapa 1: nenhuma senha em texto puro no banco nem nos logs.
- [ ] Etapa 2: com sessões no Redis, reiniciar o app e alternar entre 2 instâncias não desloga ninguém; logout invalida a sessão na próxima requisição.
- [ ] Etapa 3: testes de JWT para assinatura adulterada, `alg: none`, token expirado, `aud` errado; teste de reuso de refresh token revogando a família.
- [ ] Etapa 3: o teste mede e registra a janela em que um access token continua válido depois do logout.
- [ ] Etapa 4: matriz de testes papel × ACL × confidencialidade × horário × ação, com o resultado esperado de cada combinação.
- [ ] Etapa 5: o banco nunca contém a API key nem o refresh token em claro; `code` reutilizado ou com `code_verifier` errado é rejeitado; token com `docs:read` não escreve.
- [ ] Etapa 6: ID token com `aud` de outro app ou `nonce` diferente é rejeitado.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Sniffing:** capture o login em HTTP e em HTTPS. O que dá para ler em cada caso?
2. **Custo do hash:** req/s com Basic auth (custo 10 e 12) vs sessão vs JWT, no mesmo endpoint.
3. **Sessão em memória:** reinicie o app e alterne entre 2 instâncias. Quantas requisições voltam `401`?
4. **Custo do estado:** consultas ao Redis por segundo com sessão vs com JWT, sob a mesma carga.
5. **Revogação:** faça logout e continue usando o access token. Por quanto tempo funciona? E com um refresh token roubado e reusado?
6. **Mudança de papel:** rebaixe um `editor` para `viewer`. Quanto tempo até ele perder a escrita com sessão? E com o papel dentro do JWT?
7. **Listagem:** 10 mil documentos e um usuário com acesso a 50. Compare o tempo de `GET /docs` filtrando no SQL e filtrando em memória.
8. **OAuth:** rode o fluxo do app de backup e mostre, nos logs, que a senha do usuário nunca passou por ele.

## Perguntas para reflexão
- Por que JWT não é "um método de autenticação"? O que de fato autentica o usuário na Etapa 3?
- O vídeo diz que o JWT é escalável porque não consulta o banco. O que você perde com isso, e quando vale a troca?
- Em que caso guardar o papel do usuário dentro do JWT é um problema?
- O access token do OAuth prova o quê? Por que ele não diz ao app de terceiros quem é o usuário (vídeo ~01:40:05)? O que o ID token do OIDC acrescenta?
- O vídeo responde `400` quando a API key falta e `401` quando é inválida (~01:32:01). Que diferença isso faz para quem consome a API?
- `admin` deveria escapar da regra ABAC de confidencialidade? Quem decide isso, e onde essa decisão fica registrada?
- ACL por documento escala para milhões de usuários e documentos? O que o vídeo diz sobre isso (~01:52:03) e como o Google Drive resolve?

## Fora de escopo
Digest auth (o vídeo a considera ultrapassada, ~01:30:02), SAML (só discutir no `NOTES.md`), MFA, recuperação de senha, cadastro aberto, federação entre empresas, autorização como serviço separado (ex.: Zanzibar).
