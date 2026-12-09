# EC-01 — Encurtador de URL (tipo Bitly)

- **Fonte:** [vídeo](https://www.youtube.com/watch?v=oz5c88cO5P8&t=891s) 00:14:51 – 00:43:30 (lab em 00:42:50)
- **Dificuldade:** iniciante
- **Conceitos de system design:** geração de IDs (hash vs contador), base62, ofuscação reversível, concorrência em contador, cache-aside, hot key, LRU, 301 vs 302, alocação de IDs em blocos

## Objetivo de aprendizado
Projetar um sistema extremamente read-heavy (1.000 leituras para cada escrita): gerar códigos curtos que nunca se repetem e absorver picos de leitura do mesmo item com cache.

## Contexto
O usuário cola uma URL longa e recebe um link curto. Quem clica no link curto é redirecionado para a URL original.
Premissas do curso: sem links customizados, links não expiram e analytics é "bom ter" (os dois últimos entram na Etapa 5).

## Requisitos funcionais
- [ ] RF-01 — Criar link curto a partir de uma URL longa.
- [ ] RF-02 — `GET /{code}` redireciona para a URL original.
- [ ] RF-03 — Código com até 7 caracteres base62 (`0-9a-zA-Z`) que nunca se repete.
- [ ] RF-04 — Códigos não são enumeráveis: decodificar um código e somar 1 não pode gerar outro link válido de forma trivial.
- [ ] RF-05 (Etapa 5) — Expiração opcional por link.
- [ ] RF-06 (Etapa 5) — Contagem de cliques por link.
- [ ] RF-07 (Etapa 5) — Desativar um link (ex.: aponta para um golpe).

## Requisitos não funcionais
- RNF-01 — Latência: redirect em poucos milissegundos quando o código está em cache.
- RNF-02 — Durabilidade: o mapeamento código→URL nunca pode ser perdido (réplica + backup).
- RNF-03 — Unicidade: o contador nunca repete um número, nem depois de um crash.
- RNF-04 — Cache é camada de performance, não fonte da verdade: se o Redis cair, o sistema fica lento, mas continua correto.

## Estimativas de capacidade
- 1M links criados/dia → ~12 escritas/s (trivial para qualquer banco).
- 1.000 cliques por link → ~1B redirects/dia → ~11.500 leituras/s.
- Link viral: 1M cliques na primeira hora, até 100M/dia **no mesmo código** (hot key).
- 1M/dia × 10 anos ≈ 3,6B links. 62⁷ ≈ 3,5 trilhões de códigos, então 7 caracteres sobram.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/api/links` | Body `{ "url": "https://..." }` → `201 { "code": "aB3dE9x", "short_url": "http://localhost:8080/aB3dE9x" }` |
| GET | `/{code}` | `302` com header `Location`; `404` se não existe |
| GET | `/api/links/{code}/stats` | (Etapa 5) cliques do link |
| DELETE | `/api/links/{code}` | (Etapa 5) desativa o link |

## Modelo de dados
`links(code VARCHAR(7) PRIMARY KEY, long_url TEXT NOT NULL, created_at TIMESTAMPTZ NOT NULL)` no Postgres.
Justificativa: acesso chave-valor 1:1, sem joins, sem operações que tocam muitas linhas. Postgres com índice no código basta. "Precisa escalar, então NoSQL" não é argumento.
Etapa 5 adiciona `expires_at`, `disabled` e a contagem de cliques.

## Arquitetura alvo
```mermaid
flowchart LR
  U[Cliente] --> LB[Load balancer]
  LB --> A1[App 1<br/>bloco de IDs + cache local]
  LB --> A2[App 2<br/>bloco de IDs + cache local]
  A1 & A2 --> R[(Redis<br/>cache LRU)]
  A1 & A2 --> PG[(Postgres primário)]
  PG --> PGR[(Postgres réplica)]
```

## Plano de implementação incremental

**Etapa 1 — MVP: contador + base62**
- App + Postgres. Contador global (ex.: sequence do Postgres) → base62 → código.
- Redirect com `302`.
- Métrica `db_reads_total` (ou log por consulta) para o lab.
- Implementar também a estratégia de hashing (hash da URL, primeiros N caracteres, retry com sufixo em caso de colisão) atrás da mesma interface, selecionável por config, apenas para o experimento comparativo.

**Etapa 2 — Códigos imprevisíveis e contador seguro sob concorrência**
- Embaralhar o número antes do base62 com uma função **bijetora, reversível e secreta**. Exemplo: `(n × P + K) mod 62⁷`, com `P` coprimo de 62⁷ (ímpar e não múltiplo de 31). Por ser bijetora, a unicidade do contador é preservada.
- Demonstrar a race condition de um contador ingênuo (ler valor → somar 1 → gravar, em passos separados) e corrigir com operação atômica (sequence, `UPDATE ... RETURNING` ou lock).

**Etapa 3 — Cache no caminho de leitura**
- Redis em cache-aside: consulta o Redis → em caso de miss, lê do Postgres → grava no Redis.
- Redis configurado com `maxmemory` e `maxmemory-policy allkeys-lru`: links populares ficam, links mortos saem.
- Falha do Redis não quebra o redirect: timeout curto e fallback para o banco.
- Cache em memória local no app (LRU pequeno, ex.: top 1.000 códigos) para hot keys extremas.
- Explicar no `NOTES.md` por que dá para cachear agressivamente: o mapeamento nunca muda, então não há staleness.

**Etapa 4 — Escalar a geração de IDs**
- 2+ instâncias do app atrás de um load balancer (nginx).
- Alocação em blocos: cada instância reserva um intervalo (ex.: 10.000 IDs) numa operação atômica e distribui localmente. O contador central passa a ser acessado raramente e deixa de ser ponto único de falha imediato.
- Postgres com réplica (streaming replication) e backup agendado (`pg_dump` basta).

**Etapa 5 — Follow-ups: expiração, analytics e desativação**
- `expires_at` opcional; o redirect verifica a expiração (`404` ou `410`). Cuidado: o TTL do cache não pode passar da expiração.
- Contagem de cliques sem atrasar o redirect (ex.: `INCR` no Redis e consolidação periódica no Postgres).
- Desativar link: marca no banco e invalida o cache. Explicar por que isso só funciona com `302`.

## Critérios de aceite
- [ ] Testes cobrem criação, redirect, `404` e unicidade.
- [ ] Etapa 2+: 1.000 criações concorrentes geram 1.000 códigos distintos.
- [ ] Etapa 3: 200 requisições ao mesmo código geram 1 leitura no banco.
- [ ] Etapa 3: com o Redis parado, o redirect continua funcionando.
- [ ] Etapa 4: reiniciar uma instância não gera código repetido (lacunas na sequência são aceitáveis).
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Lab do curso:** crie um link e dispare 200 requisições para ele. Etapa 1: 200 leituras no banco. Etapa 3: 1.
2. **Hash vs contador:** gere 100 mil links com hash truncado em 4 caracteres (para as colisões aparecerem rápido) e meça retries por faixa de tamanho da tabela. Compare com o contador (zero retries).
3. **Enumeração:** na Etapa 1, decodifique um código, some 1 e codifique: o resultado é um link válido. Repita na Etapa 2.
4. **Race condition:** contador ingênuo + 500 criações concorrentes → conte os códigos duplicados.
5. **Hot key:** teste de carga com um único código; compare p99 e CPU do Postgres com e sem cache.
6. **301 vs 302:** troque para `301`, clique duas vezes no link pelo navegador e confira no log que o segundo clique não chega ao servidor.
7. **Cache cai:** pare o Redis durante um teste de carga. A latência sobe; a taxa de erro não.

## Perguntas para reflexão
- Por que o hashing piora com o tempo e o contador não?
- Por que staleness não é problema aqui, se é um problema em quase todo sistema com cache?
- Em que situação `301` seria a escolha certa?
- O que acontece com os IDs de um bloco reservado quando a instância morre? Isso é um problema?
- Qual dado este sistema não pode perder de jeito nenhum?

## Fora de escopo
Links customizados, autenticação, CDN real (apenas discutir no `NOTES.md`).
