# EC-02 — Rate limiter

- **Fonte:** [vídeo](https://www.youtube.com/watch?v=oz5c88cO5P8&t=2612s) 00:43:32 – 01:13:57 (lab em 01:13:57)
- **Dificuldade:** iniciante/intermediário
- **Conceitos de system design:** API gateway, fixed window, sliding window log, token bucket, estado compartilhado, race condition, operação atômica (script Lua no Redis), fail-open vs fail-closed, sharding por chave

## Objetivo de aprendizado
Entender por que "contadores locais mentem em sistemas distribuídos": quando vários servidores contam a mesma coisa, a contagem precisa ficar num lugar compartilhado e ser atualizada numa operação atômica.

## Contexto
Um usuário escreve um script que chama a API 1M de vezes por hora: enche o banco de lixo e deixa o sistema lento para todos. Não é invasão, é uso abusivo. O rate limiter fica na porta de entrada (API gateway) e rejeita o excesso antes de ele virar trabalho.

## Requisitos funcionais
- [x] RF-01 — Gateway HTTP que encaminha requisições para um serviço upstream (um serviço fictício simples ou o EC-01).
- [x] RF-02 — Identificar o cliente: por conta para usuários logados (header `X-User-Id` simula a autenticação) e por IP para anônimos.
- [x] RF-03 — Limite padrão de 100 requisições/minuto por cliente (configurável; o lab usa 10/min).
- [x] RF-04 — Excedeu o limite: `429 Too Many Requests` com header `Retry-After` (segundos). Rejeitar, não enfileirar.
- [x] RF-05 — Toda resposta permitida inclui `X-RateLimit-Limit`, `X-RateLimit-Remaining` e `X-RateLimit-Reset`.
- [x] RF-06 (Etapa 4) — Regras por endpoint (ex.: login mais restrito, leitura mais folgada).

## Requisitos não funcionais
- RNF-01 — Transparente para usuários normais: quem respeita o limite não percebe que ele existe.
- RNF-02 — Latência adicionada ≤ ~1 ms por requisição (Redis próximo ao gateway).
- RNF-03 — Correção com N gateways: o limite vale por cliente, não por gateway.
- RNF-04 — Comportamento definido quando o armazenamento de contadores cai (fail-open ou fail-closed, por regra).

## Estimativas de capacidade
- Estado por cliente (contador + timestamp ou tokens + último refill): ~50 bytes → 10M usuários ≈ 500 MB (cabe em uma máquina).
- 10M usuários × 100 req/dia = 1B req/dia ≈ 12 mil req/s; pico 3× ≈ 35 mil req/s.
- Não confundir: a média é 100 req/**dia**; o limite de 100 req/**minuto** só pega abuso, porque o uso normal vem em pequenas rajadas.
- Sliding window log guarda 100 timestamps por usuário ≈ 2,5 KB → 25 GB para 10M usuários, e cresce com o limite.
- Um Redis faz ~100 mil ops/s → 1 instância basta para 35 mil/s; 1M req/s precisaria de ~10 instâncias.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| * | `/*` | Gateway: aplica o limite e encaminha ao upstream, ou responde `429` |

Upstream fictício com três rotas, para as regras da Etapa 4: `POST /api/login`, `POST /api/links`, `GET /api/links/{code}`.

## Modelo de dados
Estado por cliente, por algoritmo:
- Fixed window: `rl:{cliente}:{minuto}` → contador (expira com a janela).
- Sliding window log: `rl:{cliente}` → sorted set de timestamps.
- Token bucket: `rl:{cliente}` → hash `{ tokens, last_refill }`. Refill contínuo: `tokens = min(capacidade, tokens + decorrido × taxa)`.

Regras (Etapa 4) em arquivo de configuração (YAML/JSON): rota → capacidade, taxa e modo de falha.

## Arquitetura alvo
```mermaid
flowchart LR
  C[Clientes] --> LB[Load balancer]
  LB --> G1[Gateway 1]
  LB --> G2[Gateway 2]
  LB --> G3[Gateway 3]
  G1 & G2 & G3 -- script Lua atômico --> R[(Redis)]
  G1 & G2 & G3 --> UP[Serviço upstream]
```

## Plano de implementação incremental

**Etapa 1 — Fixed window em memória, um gateway**
- Gateway único com contador por cliente em memória, zerado a cada minuto do relógio.
- `429` + `Retry-After` e headers `X-RateLimit-*`.
- Identificação por `X-User-Id` ou IP.

**Etapa 2 — Sliding window log e token bucket**
- Implementar os dois algoritmos atrás da mesma interface, escolhidos por config.
- Token bucket: capacidade 100 (rajada) e refill de 100/60 ≈ 1,67 token/s (taxa sustentada), configuráveis separadamente.
- `Retry-After` calculado a partir do estado do algoritmo.

**Etapa 3 — Vários gateways**
- 3 gateways atrás de um load balancer (nginx round-robin).
- Primeiro, rodar com estado em memória e demonstrar que o cliente consegue ~3× o limite.
- Mover o estado para o Redis com leitura e escrita separadas (`GET` → calcula → `SET`) e demonstrar a race condition.
- Corrigir com um script Lua executado atomicamente pelo Redis.
- Cuidado com IP atrás do load balancer: usar `X-Forwarded-For` apenas vindo do proxy confiável.

**Etapa 4 — Produção: regras por endpoint e falhas**
- Regras por rota (ex.: login 5/min, criar link 100/min, ler link 10.000/min).
- Timeout curto na chamada ao Redis (ex.: 50 ms).
- Modo de falha por regra: **fail-open** (deixa passar; padrão para API comum) ou **fail-closed** (bloqueia com `503`; para login, onde o limite impede ataques de adivinhação de senha).
- Medir a latência adicionada pelo gateway (p50/p99).

**Etapa 5 (opcional) — Otimizações de grande escala**
- Contador local no gateway sincronizado com o Redis a cada poucas centenas de ms (abordagem descrita para a Stripe). Clientes já bloqueados são rejeitados sem chamada ao Redis. Trade-off: o limite fica levemente frouxo entre as sincronizações.
- Sharding: várias instâncias de Redis, cliente → instância por hash da chave. Todos os pedidos de um cliente caem na mesma instância.

## Critérios de aceite
- [x] Testes cobrem: dentro do limite passa, acima do limite `429` com `Retry-After`, headers presentes, identificação por conta e por IP.
- [x] Etapa 2: teste determinístico (relógio injetável) de cada algoritmo, incluindo a borda da janela.
- [x] Etapa 3: 500 requisições concorrentes do mesmo cliente, com capacidade 100 e 3 gateways → exatamente 100 permitidas.
- [x] Etapa 4: com o Redis parado, a rota fail-open responde normalmente e a rota fail-closed responde `503`.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Lab do curso:** limite de 10/min; a 11ª requisição recebe `429`.
2. **Borda da janela:** 10 requisições no segundo 59 e 10 no segundo 00. Fixed window deixa passar 20; sliding log, 10; token bucket depende da capacidade.
3. **Memória:** simule 100 mil clientes ativos e meça o consumo de cada algoritmo (`INFO memory`, `MEMORY USAGE`).
4. **Contadores locais mentem:** 3 gateways com estado em memória → quantas requisições passam?
5. **Race condition:** Redis sem atomicidade vs script Lua sob 500 requisições concorrentes.
6. **Redis caiu:** pare o Redis e chame `/api/login` e `/api/links`.
7. **Custo do limiter:** p50/p99 chamando o upstream direto vs pelo gateway.

## Perguntas para reflexão
- Por que o limiter fica no gateway e não perto do banco?
- Por que rejeitar em vez de enfileirar o excesso?
- Que problema tem limitar só por IP (escritório com NAT, atacante trocando de IP)?
- O token bucket permite rajadas: isso é defeito ou recurso? Como se compara à borda da janela fixa?
- Para um endpoint de pagamento, fail-open ou fail-closed? Por quê?
- Se o Redis caiu porque o sistema já estava sobrecarregado, o que fail-open causa?

## Fora de escopo
Autenticação real, limites por plano de assinatura, rate limit global distribuído entre regiões.
