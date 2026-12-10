# EC-17 — Checkout resiliente: timeouts, retries, circuit breaker e bulkhead

- **Fonte:** [vídeo 7](https://www.youtube.com/watch?v=TnoW2ZrzUWI&t=4394s) 01:13:14 – 01:38:03, módulo 4 (dependência lenta em 01:14:07, falha em cascata em 01:15:22, timeouts de conexão e de leitura em 01:16:07, orçamento e deadline em 01:17:08, retries em 01:17:34, tempestade de retries em 01:18:22, backoff e jitter em 01:18:35, quando fazer retry em 01:19:30, retries em camadas em 01:20:26, circuit breaker em 01:21:44, breaker com retry em 01:23:33, chamadas lentas em 01:24:54, bulkhead em 01:25:17, degradação graciosa em 01:28:38, observabilidade em 01:32:29, correlation ID em 01:35:08)
- **Dificuldade:** intermediário
- **Relação com outros ECs:**
  - O EC-03 já tem backoff, DLQ e circuit breaker por provedor, mas no caminho assíncrono: a mensagem espera na fila. Aqui o cliente espera na tela. O orçamento é de segundos, e o que acaba são as threads do servidor.
  - A chave de idempotência no pagamento e a reconciliação do caso ambíguo vêm do EC-11 (Etapa 3).
  - O `429` com `Retry-After` é o do EC-02. A cópia velha usada como fallback é o cache do EC-13.
  - Os serviços são os da loja do EC-16 (a partir da Etapa 3). Também dá para fazer sozinho, com um serviço de pedidos e três mocks.
- **Conceitos de system design:** dependência lenta vs fora do ar, pool de threads, lei de Little, falha em cascata, timeout de conexão, de leitura e total, orçamento de tempo, deadline propagado, retry, tempestade de retries, backoff exponencial, jitter, limite de tentativas, erros que valem retry, retries em camadas (amplificação), chave de idempotência, timeout ambíguo e reconciliação, circuit breaker (fechado, aberto, meio aberto, janela, mínimo de chamadas, o que conta como falha), falhar rápido, bulkhead (pool por dependência vs limite de concorrência), pool de conexões com espera limitada, degradação graciosa (essencial, opcional, substituível), fallback, observabilidade (métrica, log, trace), correlation ID, alerta pelo que o cliente sente

## Objetivo de aprendizado
Manter o checkout de pé quando uma dependência fica lenta ou cai, e saber, por um número, que cada proteção está funcionando.
Três lições:
- Lento é pior que fora do ar. A lei de Little diz quantas threads ficam presas: chegadas por segundo × tempo de espera. Com ela dá para calcular em quantos segundos uma dependência lenta para o serviço inteiro.
- Cada proteção limita uma coisa (01:37:11 – 01:37:20):
  - o timeout limita quanto tempo uma chamada espera;
  - o retry cobre falhas de segundos;
  - o breaker para de chamar durante falhas de minutos;
  - o bulkhead limita quantas chamadas esperam ao mesmo tempo.
- Toda proteção precisa de um sinal e de um teste. Um fallback que nunca rodou quebra no dia em que for preciso (01:31:23).

## Contexto
O checkout do serviço de pedidos faz três chamadas enquanto o cliente espera (01:25:17):
- pagamento: um hold no cartão. É essencial;
- estoque: confirma que o produto existe. É essencial;
- recomendações: "leve também as meias". É opcional.

No mesmo serviço, o histórico de pedidos não chama o pagamento (01:15:06), e a página do produto mostra o nível de estoque (01:29:39).

Premissas:
- o servidor do serviço de pedidos atende no máximo 200 requisições ao mesmo tempo (01:14:47). Em stacks sem pool de threads (Node, Go), um limite fixo de concorrência na entrada faz esse papel. O recurso que acaba muda (threads, memória, sockets, conexões), e o `NOTES.md` registra qual foi;
- pagamento, estoque e recomendações são mocks. Um endpoint admin liga cada modo de falha:
  - latência normal (distribuição configurável, ~300 ms no pagamento, 01:14:25);
  - lento (30 s, 01:14:25);
  - gotejando: manda 1 byte por segundo;
  - `503`, e `429` com `Retry-After`;
  - recusa do cartão (`402`);
  - fora do ar (conexão recusada) e máquina sumida (pacotes descartados, sem resposta à conexão);
  - "aplica e não responde": faz o hold e perde a resposta;
  - capacidade limitada: atende N por segundo e enfileira o resto, ficando mais lento quanto mais chega;
- o mock de pagamento aceita `Idempotency-Key` e tem `GET /holds?idempotency_key=` e `POST /holds/{id}/void`.

## Requisitos funcionais
- [ ] RF-01 — Checkout: hold, confirmação de estoque e recomendações para a página de confirmação. Responde pedido aceito ou um erro claro.
- [ ] RF-02 — Histórico de pedidos, que não depende do pagamento.
- [ ] RF-03 — Página do produto com o nível de estoque.
- [ ] RF-04 — Quando o essencial falha, a mensagem é clara e nada se perde: "Não conseguimos processar pagamentos agora. Seu carrinho está salvo." (01:30:43).
- [ ] RF-05 — Reconciliação: todo hold que ficou sem pedido é anulado.
- [ ] RF-06 — Um sinal por proteção em `/metrics`, um painel e alertas.

## Requisitos não funcionais
- RNF-01 — Uma dependência lenta não afeta quem não depende dela: o p99 do histórico não muda com o pagamento em 30 s.
- RNF-02 — Checkout em até 10 s no pior caso, que é o orçamento do pagamento (01:16:53). Com o pagamento sabidamente fora do ar, a resposta sai em milissegundos.
- RNF-03 — Nunca dois holds para o mesmo checkout. Nenhum hold órfão depois da reconciliação.
- RNF-04 — Um opcional lento não derruba o checkout: recomendações em 1,8 s não mudam a taxa de sucesso dos checkouts.
- RNF-05 — Toda proteção tem métrica. Geram alerta o que o cliente sente e o que perde trabalho (01:34:35).

## Estimativas de capacidade
As contas do vídeo são todas a lei de Little (L = λ × W) e conferem:
- **Saturação** (01:14:53): 20 checkouts/s × 30 s de espera pedem 600 threads, e o pool tem 200. Ele enche em 200 ÷ 20 = **10 s**, como o vídeo diz.
- **Com timeout de 2 s:** 20 × 2 = 40 threads no pior caso. Cabe.
- **Recomendações lentas** (01:25:55): 100 checkouts/s × 1,8 s = **180 threads** presas numa dependência opcional. Sobram 20 para o resto.
- **Bulkhead de 20 para recomendações:** cada chamada ocupa a vaga por 1,8 s, então o pool atende ~11 por segundo (20 ÷ 1,8). Dos 100 checkouts por segundo, ~89 saem sem recomendações, mas todos saem.
- **Só um timeout menor resolveria?** Com 300 ms nas recomendações, ficam 100 × 0,3 = 30 threads presas. Resolve este caso, mas não um pico de 10× (300 threads). O timeout limita quanto tempo cada chamada espera; o número de chamadas presas cresce com a carga (01:26:13).
- **Política de retry** (01:20:52): 3 tentativas de 2 s mais esperas de até 1 s e até 2 s dão 6 + 3 = **9 s**, dentro do orçamento de 10 s. Confere. Com jitter total, a espera média é metade: 0,5 + 1 = 1,5 s.
- **Jitter** (01:18:58): 1.000 retries espalhados por 1 s dão ~1 chamada por milissegundo, em vez de 1.000 no mesmo instante.
- **Camadas** (01:20:39): 3 tentativas no app × 3 no serviço de pedidos × 3 no serviço de pagamento = **27** chamadas ao provedor por clique. Em geral, aⁿ.
- **Breaker durante 10 minutos fora do ar** (conta deste EC): a 20 checkouts/s com 3 tentativas, são 36 mil chamadas a um provedor que está tentando voltar. Se a queda for de timeouts (máquina sumida), cada cliente espera 9 s, como no vídeo (01:21:24). Se for conexão recusada, espera só os backoffs, até 3 s. Com o breaker (janela de 20, mais de 50% de falhas, 30 s aberto), passam ~10 chamadas até ele abrir e depois algumas de teste a cada 30 s: dezenas no total, e respostas em milissegundos.
- **Laboratório:** os números do vídeo cabem num notebook (200 de concorrência, 20 e 100 checkouts/s). A queda de 10 minutos vira 2 minutos, e os 30 s de breaker aberto viram 10 s.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/checkout` | `{ items, payment_method }` → `201 { order_id, recommendations }`, `402` (cartão recusado) ou `503 { message, cart_saved: true }` |
| GET | `/orders` | Histórico |
| GET | `/products/{id}` | Produto com estoque, ou "costuma ser enviado em 2 dias" quando o estoque vem da cópia (01:29:39) |
| GET | `/metrics` | Ver "Etapa 6" |
| POST | `/admin/faults` | Nos mocks: `{ endpoint, mode, params }` |
| POST | `/holds`, `GET /holds?idempotency_key=`, `POST /holds/{id}/void` | No mock de pagamento |

## Modelo de dados
- `orders(id, user_id, status, hold_id, idempotency_key UNIQUE, total_cents, created_at)`
- `payment_attempts(idempotency_key PRIMARY KEY, order_id, status pending|held|failed|unknown|voided, attempts, last_error, created_at, updated_at)`. Guarda o que se sabe de cada hold pedido. `unknown` é o caso ambíguo, que a reconciliação resolve.
- Cópia do estoque para a página do produto: em memória ou Redis, `stock_copy:{product_id}` → `{ level, fetched_at }`. Só para mostrar na tela, nunca para vender (01:30:00).

## Arquitetura alvo
```mermaid
flowchart LR
  C[Cliente] --> GW[Gateway<br/>correlation ID]
  GW --> H
  subgraph OS[Serviço de pedidos]
    direction TB
    H[Handler do checkout<br/>orçamento de 10 s] --> BP[Bulkhead pagamento<br/>breaker + retry + timeout]
    H --> BE[Bulkhead estoque<br/>breaker + timeout]
    H --> BR[Bulkhead recomendações<br/>breaker + timeout curto + fallback vazio]
  end
  BP --> PAY[Mock de pagamento]
  BE --> INV[Mock de estoque]
  BR --> REC[Mock de recomendações]
  RJ[Job de reconciliação] --> PAY
  OS --> PR[(Prometheus)] --> GF[Painel e alertas]
  OS -. traces .-> JG[Jaeger, opcional]
```

## Plano de implementação incremental
O retry, o breaker e o bulkhead são implementados, não importados. O conceito é o objeto de estudo. Resilience4j, Polly e similares entram só como comparação no `NOTES.md`.

**Etapa 1 — MVP sem proteção**
- O checkout chama pagamento, estoque e recomendações, uma depois da outra, com o cliente HTTP no padrão da biblioteca. Muitas bibliotecas esperam para sempre se ninguém configurar (01:15:48). Registrar no `NOTES.md` o padrão da que foi usada.
- Testes cobrem os RFs com os mocks normais.
- **Mostrar o problema** (01:14:25): pagamento em 30 s, 20 checkouts/s e, em paralelo, um cliente lendo o histórico.
  - Medir em quantos segundos o servidor satura (comparar com os 10 s da conta) e o p99 do histórico, que nem chama o pagamento.
  - Pôr um cliente na frente do serviço de pedidos (o gateway do EC-16 ou um script) e ver a falha subir: as requisições dele também se acumulam (01:15:06).

**Etapa 2 — Timeouts e orçamento** (vídeo 01:15:30 – 01:17:34)
- Toda chamada que sai do serviço tem timeout: HTTP, banco (`statement_timeout`, espera por conexão do pool) e broker (01:15:48).
- **Conexão vs leitura** (01:16:07):
  - um timeout de conexão curto (ex.: 200 ms) para a máquina sumida;
  - um timeout de leitura que cobre o trabalho real;
  - um limite total da chamada.

  Mostrar com o modo gotejando: o timeout de leitura nunca dispara, porque mede o intervalo entre pedaços de dados (01:16:28). Só o limite total pega.
- **Valor do timeout:** um pouco acima das respostas normais mais lentas (01:16:49). Medir o p99,9 do mock normal e justificar o número escolhido.
- **Orçamento e deadline** (01:16:53 – 01:17:14):
  - o checkout tem 10 s para o pagamento;
  - o gateway manda um header com o instante limite (`X-Deadline`);
  - cada serviço desconta o que já gastou e não começa um trabalho que não cabe mais.
- **O caso ambíguo** (01:17:27): ligar "aplica e não responde" no pagamento. O checkout dá timeout, mas o hold existe. Contar os holds sem pedido. Esse número é o problema da Etapa 3.
- **Medir de novo:** com o pagamento em 30 s, o p99 do histórico volta ao normal, e o checkout falha em 2 s.

**Etapa 3 — Retries com backoff, jitter e idempotência** (vídeo 01:17:34 – 01:21:44)
- **Mostrar o problema:** retry imediato num laço, com o mock de capacidade limitada (100/s) e uma falha de 5 s. Medir quanto tempo ele leva para voltar ao normal depois que a falha acaba, comparando: sem retry, retry imediato, backoff, e backoff com jitter. A tempestade de retries transforma uma lentidão curta em queda (01:18:22).
- **Política** (01:20:49):
  - backoff exponencial com jitter total: espera aleatória entre 0 e `base × 2^tentativa`;
  - no máximo 3 tentativas, e nada depois que o orçamento acaba;
  - retry só no que pode passar na próxima (01:20:00): timeout, conexão caída, `503`, e `429` respeitando o `Retry-After`. Nunca `400` nem cartão recusado.
- **Idempotência** (01:19:37): uma chave por checkout, gravada em `payment_attempts` antes da primeira tentativa e reenviada em todas. O hold acontece uma vez só.
- **Uma camada só** (01:20:26): montar o caso das três camadas e contar as 27 chamadas no mock. Depois deixar o retry só no serviço de pedidos; as outras camadas repassam o erro.
- **Depois da última tentativa, o hold pode existir.** O vídeo para no retry. Aqui:
  - a tentativa fica `unknown`;
  - um job de reconciliação consulta o mock pela chave;
  - se houver hold sem pedido, o job anula. Como no EC-11, Etapa 3.
- **Opcional, fora do vídeo:** orçamento de retries, um teto de retries como fração das chamadas (ex.: 10%), como no livro de SRE do Google. Comparar com a política fixa durante uma queda longa.

**Etapa 4 — Circuit breaker** (vídeo 01:21:44 – 01:24:54)
- **Mostrar o problema:** pagamento fora do ar por 2 minutos, no modo máquina sumida. Contar as chamadas que chegam ao mock e medir a espera de cada cliente (~9 s).
- **Breaker implementado**, um por dependência (01:24:01):
  - fechado: conta os resultados numa janela das últimas 20 chamadas;
  - abre com mais de 50% de falhas, desde que haja um mínimo de 10 chamadas (01:24:08). Assim, duas falhas às 3 da manhã não abrem nada;
  - aberto: falha na hora, sem chamar;
  - depois de 30 s, meio aberto: deixa passar algumas chamadas de teste e bloqueia o resto.
- **O que conta como falha** (01:24:15): timeout e `503` contam; cartão recusado não, porque o pagamento respondeu certo.
- **Meio aberto:** o vídeo diz que, "em muitas bibliotecas", uma falha no teste reabre o breaker (01:23:25). Depende da biblioteca. Hystrix e Polly testam com uma chamada. O Resilience4j deixa passar N chamadas (10 por padrão) e decide pela taxa de falhas delas. Implementar com N configurável e testar os dois jeitos.
- **Com o retry** (01:23:33): toda tentativa passa pelo breaker. Com o breaker aberto, o retry desiste na hora, sem esperar o backoff.
- **Chamadas lentas** (01:24:54): opcionalmente, contar como falha a chamada acima de um limiar de tempo. A Etapa 5 mostra o caso que escapa quando isso fica desligado.
- **Medir de novo:** chamadas ao mock durante a queda (de milhares para dezenas), o p50 do checkout (de ~9 s para milissegundos) e o tempo até voltar ao normal quando o mock volta.

**Etapa 5 — Bulkhead e degradação graciosa** (vídeo 01:25:17 – 01:32:07)
- **Mostrar o problema** (01:25:17): recomendações em 1,8 s com timeout de 2 s e 100 checkouts/s. Nada falha, o breaker não abre, e os checkouts param por falta de thread. Medir a taxa de sucesso e o p99.
- **Primeiro, só o timeout:** reduzir o das recomendações para 300 ms e medir. Depois repetir com 10× a carga e ver voltar.
- **Bulkhead** (01:26:39 – 01:27:37):
  - um pool ou semáforo por dependência: 20 para recomendações, outros para pagamento e estoque;
  - cheio, a chamada é recusada na hora, e o fallback entra;
  - comparar os dois jeitos. Com um pool separado, a requisição pode desistir no próprio timeout mesmo com a chamada ainda rodando. Com um semáforo, que é mais barato, ela depende do timeout da chamada (01:27:05);
  - um pool de conexões por dependência, com espera curta por conexão livre, senão a requisição só espera em outro lugar (01:27:15).
- **Tamanho de cada parte** (01:27:58): pela lei de Little, chamadas ao mesmo tempo numa hora cheia (chegadas × latência normal) mais uma folga. O custo é capacidade parada: as vagas do pagamento ficam vazias enquanto as recomendações sofrem (01:28:07).
- **Degradação graciosa**, numa tabela no `NOTES.md` com uma linha por dependência (01:31:46):

  | Dependência | Tipo | Fallback |
  |-------------|------|----------|
  | Recomendações | opcional | lista vazia; a página fecha o espaço (01:29:39) |
  | Estoque na página do produto | substituível | cópia de até 60 s; "costuma ser enviado em 2 dias" (01:29:39) |
  | Pagamento | essencial | mensagem clara, carrinho salvo, nada de fingir sucesso (01:30:43) |

  - Nunca assumir que o essencial funcionou. Aceitar o pedido e cobrar depois é decisão de negócio, tomada de propósito, não um fallback escondido no código (01:31:01).
  - A cópia do estoque é só para mostrar. A reserva de verdade acontece no pedido (01:30:00).
- **Contar e testar fallbacks** (01:31:23):
  - cada fallback incrementa um contador;
  - um teste automatizado derruba cada dependência opcional e substituível e confere que a página responde do jeito da tabela.

**Etapa 6 — Observabilidade e game day** (vídeo 01:32:29 – 01:36:17)
- **Correlation ID** (01:35:08):
  - o gateway gera o ID;
  - ele vai em toda chamada, evento e mensagem de fila, e em toda linha de log (JSON estruturado);
  - uma busca pelo ID mostra todos os passos de um checkout.
- **Um sinal por proteção** (01:33:53 – 01:34:35):
  - taxa de timeouts por dependência;
  - retries ÷ primeiras tentativas;
  - estado de cada breaker;
  - recusas de cada bulkhead;
  - execuções de cada fallback;
  - tentativas `unknown` e holds anulados pela reconciliação.
- **Alertas** (01:34:35):
  - acordam alguém: checkouts falhando, p99 do checkout e o breaker do pagamento aberto;
  - ficam só no painel: o breaker das recomendações e as recusas do bulkhead.
- **Trace (opcional):** OpenTelemetry e Jaeger. A propagação do contexto já foi feita à mão com o correlation ID; a biblioteca só a padroniza (01:35:35).
- **Game day:** um script roda os cenários das etapas em sequência e confere três coisas: cada alerta esperado disparou, nenhum alerta indevido disparou, e o painel mostra a causa.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa, com os mocks em modo normal.
- [ ] Etapa 2: com o pagamento em 30 s, o p99 do histórico fica dentro de 10% do de referência. Com o pagamento gotejando, o checkout termina no limite total.
- [ ] Etapa 3: 1.000 checkouts com 20% de "aplica e não responde" → no máximo um hold por checkout e, depois da reconciliação, zero holds sem pedido.
- [ ] Etapa 3: `400` e cartão recusado nunca recebem retry; `429` espera o `Retry-After`.
- [ ] Etapa 4: com o pagamento fora do ar, o breaker abre depois de pelo menos 10 chamadas, o checkout responde `503` em menos de 50 ms, e um teste de unidade cobre as transições fechado → aberto → meio aberto → fechado e meio aberto → aberto.
- [ ] Etapa 5: recomendações em 1,8 s e 100 checkouts/s → a taxa de sucesso dos checkouts é igual à de referência, e o contador do fallback sobe.
- [ ] Etapa 5: o teste que derruba cada dependência não essencial passa.
- [ ] Etapa 6: o game day termina com todos os alertas esperados e nenhum indevido.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Lento vs fora do ar:** pagamento recusando conexão vs respondendo em 30 s, sem proteção. Qual derruba o serviço, e em quanto tempo?
2. **Lei de Little:** variar a carga (10, 20, 40 checkouts/s) e a latência do pagamento, e comparar o tempo até saturar com λ × W.
3. **Gotejamento:** mock mandando 1 byte por segundo, com só o timeout de leitura e depois com o limite total.
4. **Deadline:** sem e com o `X-Deadline`, quanto trabalho os serviços de baixo fazem depois que o cliente já desistiu?
5. **Tempestade:** tempo de recuperação depois de uma falha de 5 s com retry imediato, com backoff e com backoff + jitter. Gráfico das chamadas por segundo no mock.
6. **Amplificação:** retry nas três camadas vs só numa. Chamadas ao mock por clique.
7. **Hold fantasma:** "aplica e não responde" em 20%, sem e com chave de idempotência, e com e sem reconciliação.
8. **Breaker:** queda de 2 minutos, com e sem breaker. Chamadas ao mock, p50 do checkout e o comportamento na volta, com N = 1 e N = 10 chamadas de teste no meio aberto.
9. **Timeout vs bulkhead:** recomendações lentas a 100 e a 1.000 checkouts/s, com só timeout curto e com bulkhead.
10. **Game day:** os cenários em sequência, com o painel aberto. Quanto tempo leva para achar a causa de cada um só pelo painel e pelos logs?

## Perguntas para reflexão
- Por que uma dependência lenta é mais perigosa que uma fora do ar?
- O timeout de leitura não disparou com o mock gotejando. Que limite pegou, e onde mais esse problema aparece?
- Depois do último timeout, o hold existe ou não? Quem descobre, e quando?
- Por que o backoff sozinho não basta, e o que o jitter muda?
- Qual camada deve fazer retry, e por quê essa?
- O breaker das recomendações abriu às 3 da manhã. Alguém deve ser acordado? E se fosse o do pagamento (01:34:35)?
- Timeout limita quanto tempo e bulkhead limita quantas. Dê um caso em que só o timeout não basta.
- Que fallback seria perigoso no pagamento? Em que situação aceitar o pedido e cobrar depois é uma decisão válida (01:31:01)?
- Se esta dependência ficar lenta, o que mais ela para (01:28:21)? Responda para cada dependência do seu checkout.
- O vídeo pede quatro perguntas antes de "é só fazer retry" (01:21:24). Quais são, e qual delas o seu código respondeu errado na primeira versão?

## Fora de escopo
Service mesh (Envoy e Istio fazem timeout, retry e breaker fora do código: alternativa discutida no `NOTES.md`), descarte de carga por prioridade no servidor (load shedding), limites de concorrência adaptativos, failover entre regiões, caos em produção, filas e DLQ (EC-03, EC-18), cache (EC-13), rate limit (EC-02).
