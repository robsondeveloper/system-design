# EC-05 — Load balancer

- **Fonte:** [vídeo 2](https://www.youtube.com/watch?v=C842vFY5kRo&t=185s) 00:03:05 – 00:31:01 (escala vertical vs horizontal em 00:13:32, algoritmos em ~00:17:04, health checks em ~00:24:00, SPOF em ~00:27:00)
- **Dificuldade:** iniciante
- **Conceitos de system design:** servidor único, separação web tier / data tier, escala vertical vs horizontal, load balancer L7, round robin, weighted, least connections, least response time, IP hash, consistent hashing, health check ativo e passivo, single point of failure, redundância, self-healing

## Objetivo de aprendizado
Abrir a "caixa-preta" do load balancer que EC-01 e EC-02 usam: entender como cada algoritmo escolhe o servidor, quando cada um erra, como o balanceador descobre que um servidor morreu e por que ele próprio vira um ponto único de falha.

## Contexto
Um app começa num servidor só (vídeo 00:03:05). Com mais usuários, o curso mostra dois caminhos: dar mais CPU e RAM à mesma máquina (escala vertical) ou adicionar máquinas iguais (escala horizontal). A escala vertical tem teto e não tem redundância. A horizontal precisa de algo no meio que decida para qual servidor cada requisição vai: o load balancer.
Premissas: tráfego HTTP (balanceamento L7), servidores de app idênticos no código mas não necessariamente na capacidade. Neste EC o load balancer é implementado, não importado: o algoritmo é o objeto de estudo. nginx/HAProxy servem só como comparação.

## Requisitos funcionais
- [ ] RF-01 — Load balancer HTTP que encaminha cada requisição para um backend de um pool configurável (arquivo ou variável de ambiente).
- [ ] RF-02 — Algoritmos selecionáveis por config: round robin, weighted round robin, least connections, least response time, IP hash e consistent hashing.
- [ ] RF-03 — A resposta inclui o header `X-Backend-Id` (qual backend atendeu) e o LB repassa `X-Forwarded-For`.
- [ ] RF-04 (Etapa 4) — Health check ativo: `GET /health` em cada backend a cada intervalo. O backend sai do pool após N falhas seguidas e volta após M sucessos seguidos.
- [ ] RF-05 (Etapa 4) — Sem backend saudável, o LB responde `503` (não fica pendurado).
- [ ] RF-06 (Etapa 4) — Falha de conexão num `GET` é repetida uma vez em outro backend. `POST` nunca é repetido automaticamente.
- [ ] RF-07 (Etapa 6) — Duas instâncias de LB; a queda de uma não derruba o serviço.
- [ ] RF-08 — Backend de exemplo (o "app") com:
  - `GET /api/products/{id}` (lê do Postgres, como o exemplo do vídeo em 00:05:06);
  - `GET /api/work?cost_ms=N` (ocupa CPU por N ms, para simular requisições pesadas);
  - `POST /api/cart/items` e `GET /api/cart` com o carrinho **em memória**, por cliente (deliberadamente stateful, para a Etapa 5);
  - `GET /health` e `POST /admin/fault` (liga/desliga falha: responde `500`, fica lento ou trava), para os experimentos.

## Requisitos não funcionais
- RNF-01 — Latência adicionada pelo LB: p50 ≤ ~1 ms no laboratório.
- RNF-02 — Tempo de detecção de falha configurável e documentado: `intervalo × falhas seguidas`.
- RNF-03 — Correção: o LB nunca encaminha para um backend fora do pool.
- RNF-04 — Sem ponto único de falha na camada de balanceamento (Etapa 6). O banco continua sendo um SPOF neste EC; o vídeo deixa isso para a parte de bancos do curso.

## Estimativas de capacidade
O vídeo não dá números. Estes são de laboratório e servem para tomar decisões:
- Capacidade de um backend: medir na Etapa 1 (req/s com `cpus: 1` para `cost_ms=10`). Com N backends iguais, o teto esperado é ~N× isso, até o LB virar o gargalo.
- Requisições perdidas numa queda sem retry: `taxa × fração do pool × tempo de detecção`. Ex.: 1.000 req/s, 3 backends, health check a cada 2 s com 3 falhas → até 6 s × 333 req/s ≈ 2.000 erros. Esse número justifica o retry e o health check passivo da Etapa 4.
- Afinidade ao adicionar o 4º backend: com `hash(ip) mod N`, ~75% dos clientes mudam de servidor (só os resíduos 0, 1 e 2 de `h mod 12` ficam). Com consistent hashing, ~25% (só os que caem no novo trecho do anel).

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| * | `/*` (LB) | Encaminha ao backend escolhido; `503` se não houver backend saudável |
| GET | `/lb/metrics` (LB) | Requisições, conexões ativas, latência média e estado de saúde por backend |
| GET | `/api/products/{id}` (app) | Produto do Postgres |
| GET | `/api/work?cost_ms=N` (app) | Trabalho de CPU sintético |
| POST/GET | `/api/cart/items`, `/api/cart` (app) | Carrinho em memória, por `X-Client-Id` |
| GET | `/health` (app) | `200` quando saudável |
| POST | `/admin/fault` (app) | Body `{ "mode": "none" \| "error" \| "slow" \| "hang" }` |

## Modelo de dados
- Postgres: `products(id BIGINT PRIMARY KEY, name TEXT, description TEXT, price_cents INT)`, populado por script de seed (quantidade configurável). Só existe para o app ter um data tier separado, como no vídeo (00:07:04).
- Estado do LB, em memória: lista de backends `{ id, url, weight, healthy, active_conns, ewma_latency_ms, consecutive_ok, consecutive_fail }`.
- Anel de consistent hashing: lista ordenada de `(hash, backend_id)` com V nós virtuais por backend (ex.: 100). Busca binária pelo primeiro hash ≥ `hash(chave)`, voltando ao início do anel.

## Arquitetura alvo
```mermaid
flowchart LR
  C[Clientes / k6] --> VIP{{IP virtual}}
  VIP --> LB1[LB ativo]
  VIP -.failover.-> LB2[LB standby]
  LB1 & LB2 -- health check --> A1[App 1]
  LB1 & LB2 --> A2[App 2]
  LB1 & LB2 --> A3[App 3]
  A1 & A2 & A3 --> PG[(Postgres)]
```

## Plano de implementação incremental

**Etapa 1 — Servidor único e escala vertical**
- App + Postgres em containers separados (web tier e data tier, como no vídeo em 00:07:04).
- Teste de carga com concorrência crescente em `/api/work?cost_ms=10`, com o app em `cpus: 1`, depois `2` e `4`.
- Medir req/s e p99 em cada configuração e registrar onde para de melhorar (o teto do host).
- Derrubar o container do app durante o teste: 100% de erro. Esses são os dois limites da escala vertical citados no vídeo: teto de recursos e falta de redundância.

**Etapa 2 — Escala horizontal com round robin**
- LB próprio (proxy reverso HTTP) na frente de 3 instâncias do app, todas com `cpus: 1`.
- Round robin: a requisição `i` vai para o backend `i mod N`. Contador atômico, porque o LB atende requisições em paralelo.
- `X-Backend-Id`, `X-Forwarded-For` e `/lb/metrics`.
- Demonstrar três problemas para as próximas etapas:
  - um backend mais fraco (`cpus: 0.5`) recebe a mesma fatia que os outros e puxa o p99 de todos;
  - com durações muito diferentes (`cost_ms` entre 1 e 500), round robin acumula fila num backend enquanto outro fica ocioso;
  - matar um backend gera ~1/3 de erros até alguém tirá-lo da config manualmente.

**Etapa 3 — Algoritmos que olham para o backend**
- **Weighted round robin** (vídeo ~00:21:03): peso por capacidade. Implementar a versão "suave" (smooth weighted round robin), que intercala os backends em vez de mandar rajadas para o mais pesado.
- **Least connections** (vídeo ~00:18:40): escolhe o backend com menos conexões ativas. Contador incrementado ao encaminhar e decrementado ao terminar a resposta, inclusive em erro.
- **Least response time** (vídeo ~00:19:08): combina latência recente (média móvel exponencial) e conexões ativas. Ex.: escolher o menor `ewma_latency_ms × (active_conns + 1)`.
- Rodar os cenários da Etapa 2 (backend fraco e durações variáveis) com cada algoritmo e comparar p99 e distribuição.

**Etapa 4 — Health checks e failover**
- Health check ativo (vídeo ~00:24:00): `GET /health` com timeout curto, a cada `interval` (ex.: 2 s). Fica fora do pool após `unhealthy_threshold` falhas (ex.: 3) e volta após `healthy_threshold` sucessos (ex.: 2). A histerese evita que um backend instável fique entrando e saindo.
- Health check passivo: erro de conexão ou timeout numa requisição real conta como falha imediata, sem esperar o próximo ciclo.
- Retry: `GET` que falhou na conexão é repetido uma vez em outro backend. `POST` não, porque não é idempotente (o EC-06 trata desse tema).
- `503` imediato quando o pool está vazio.
- Repetir o experimento de matar um backend e comparar com a Etapa 2.

**Etapa 5 — Afinidade de cliente: IP hash e consistent hashing**
- Mostrar o problema: com round robin, o carrinho em memória "some" em 2 de cada 3 requisições.
- **IP hash** (vídeo ~00:20:06): `hash(ip) mod N`. O carrinho para de sumir. Medir o que acontece ao adicionar um 4º backend: quantos clientes mudam de servidor e perdem o carrinho.
- **Consistent hashing** (vídeo ~00:23:10): anel com nós virtuais. Repetir a medição. Comparar também o equilíbrio da carga com 1, 10 e 100 nós virtuais por backend.
- Comparar com a alternativa que dispensa afinidade: carrinho fora do app (Redis ou Postgres). Registrar no `NOTES.md` quando cada abordagem faz sentido.

**Etapa 6 — O load balancer como SPOF**
- Mostrar o problema: com um LB, matar o LB derruba tudo, mesmo com 3 backends saudáveis (vídeo ~00:28:00).
- **Redundância + health check entre LBs** (vídeo ~00:29:03): duas instâncias em ativo/standby com um IP virtual (ex.: keepalived/VRRP no container; o k6 roda dentro da rede do compose, porque o IP virtual não é acessível do host no Docker Desktop). Aqui o keepalived pode ser importado: o objeto de estudo é o failover, não o protocolo VRRP.
- **Self-healing** (vídeo ~00:30:02): o LB que morreu volta sozinho (`restart: unless-stopped`, ou um supervisor que recria o container quando o health check falha).
- Medir o tempo sem serviço ao matar o LB ativo: só com restart vs com failover.

## Critérios de aceite
- [ ] Testes cobrem cada algoritmo com backends falsos e relógio/latências injetáveis.
- [ ] Etapa 2: 300 requisições sequenciais com 3 backends → exatamente 100 em cada.
- [ ] Etapa 3: weighted com pesos 1:2:4 e 7.000 requisições → 1.000 / 2.000 / 4.000, e o backend de peso 4 nunca recebe mais de 2 requisições seguidas (a versão ingênua manda 4 seguidas).
- [ ] Etapa 3: least connections nunca escolhe um backend com mais conexões ativas que outro saudável.
- [ ] Etapa 4: backend com `fault=hang` sai do pool em ≤ `interval × unhealthy_threshold` + timeout; com o pool vazio, resposta `503` em menos de 1 s.
- [ ] Etapa 4: `GET` com falha de conexão é atendido por outro backend; `POST` não é repetido.
- [ ] Etapa 5: com 10 mil chaves, passar de 3 para 4 backends remapeia 20–30% delas com consistent hashing e mais de 60% com `mod N`.
- [ ] Etapa 6: matar o LB ativo durante um teste de carga não gera mais erros do que o tempo de failover medido explica.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Teto vertical:** req/s e p99 com `cpus` 1, 2 e 4. Onde a curva achata?
2. **Horizontal:** 1, 2, 3 e 4 backends atrás do LB. O ganho é linear? Em que ponto o LB vira o gargalo?
3. **Backend fraco:** um backend com `cpus: 0.5`. Compare p99 global entre round robin, weighted, least connections e least response time.
4. **Durações variáveis:** `cost_ms` aleatório entre 1 e 500. Round robin vs least connections.
5. **Queda:** `docker kill` num backend no meio do teste. Conte os erros na Etapa 2 e na Etapa 4 e confira com a estimativa `taxa × fração × detecção`.
6. **Backend lento, não morto:** `fault=slow` (responde em 5 s, mas `/health` responde rápido). O health check ativo detecta? E least response time?
7. **Remapeamento:** carrinhos perdidos ao adicionar o 4º backend: `mod N` vs consistent hashing.
8. **Nós virtuais:** desvio padrão da carga por backend com 1, 10 e 100 nós virtuais.
9. **SPOF:** tempo sem serviço ao matar o LB: um LB com restart vs dois LBs com IP virtual.

## Perguntas para reflexão
- Por que o vídeo recomenda round robin só para servidores com capacidade parecida?
- Least connections conta conexões, não custo. Em que cenário ele erra?
- Um `/health` que só responde `200` prova o quê? Ele deveria consultar o banco? O que acontece com todos os backends se o banco cair e o `/health` depender dele?
- IP hash com muitos usuários atrás do mesmo NAT (um escritório, uma operadora móvel): o que acontece com a carga?
- Afinidade de sessão é solução ou remendo? O que muda quando o app não guarda estado?
- Por que não repetir um `POST` que falhou? E se a falha foi depois de o backend gravar no banco?
- Com dois LBs ativo/standby, metade da capacidade de balanceamento fica parada. Quando valeria ativo/ativo?

## Fora de escopo
Balanceamento geográfico (vídeo ~00:22:02; só discutir no `NOTES.md`), DNS, LBs de hardware (F5, Citrix) e de nuvem (AWS ELB), balanceamento L4 (TCP), TLS no LB, SPOF do banco (replicação, failover e backup; estão no EC-13, Etapa 5).
