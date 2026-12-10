# EC-16 — Loja online: do monólito modular aos serviços

- **Fonte:** [vídeo 7](https://www.youtube.com/watch?v=TnoW2ZrzUWI&t=266s) 00:04:26 – 00:47:34, módulos 1 e 2 (regras misturadas com o banco em 00:05:22, núcleo hexagonal em 00:07:58, portas e adaptadores em 00:09:03, monólito modular em 00:13:08, microsserviços em 00:16:26, API gateway em 00:22:30, offloading em 00:25:12, agregação em 00:26:13, BFF em 00:28:21, rate limit em 00:30:18, cadeia de chamadas em 00:34:10, eventos em 00:35:50, pub/sub em 00:37:56, síncrono ou assíncrono em 00:41:33)
- **Dificuldade:** intermediário
- **Relação com outros ECs:**
  - É a separação em serviços que o vídeo 4 deixava para depois (EC-13), feita numa loja.
  - O rate limit do gateway é o do EC-02 e o token é o do EC-08. Aqui os dois só são ligados.
  - GraphQL, a alternativa ao BFF que o vídeo cita (00:29:41), está no EC-06.
  - Os eventos ficam no mínimo. Perda, duplicata e ordem aparecem aqui e são resolvidas no EC-18 (e no EC-03). As chamadas síncronas que sobram ganham proteção no EC-17.
- **Conceitos de system design:** regra de negócio vs tecnologia, arquitetura hexagonal, porta de entrada e de saída, adaptador, direção das dependências, teste com adaptador em memória, monólito modular, fronteira de módulo (tabelas próprias e API interna), transação entre módulos como acoplamento, extração de um serviço por um motivo medido, o custo da rede (latência, falha parcial, duplicata), API gateway (roteamento, offloading, agregação), autenticação no gateway e autorização no serviço, BFF, rate limit por cliente, chamada síncrona vs evento, acoplamento, pub/sub e tópico, consistência eventual na tela

## Objetivo de aprendizado
Escolher a forma do sistema pelo problema que cada decisão resolve, e medir o preço de cada uma.
Três lições:
- Separar a regra de negócio da tecnologia deixa a regra testável e trocável. Não precisa de serviços para isso.
- Microsserviços não removem a complexidade, só a levam para a rede (00:17:58). Extraia um serviço quando um número pedir e meça o que a rede passou a custar.
- Em cada seta do desenho, pergunte se quem chama precisa da resposta para continuar (00:41:54). Se precisa, é chamada com timeout. Se não, é evento, e a tela diz a verdade: "pedido recebido", não "estoque reservado" (00:39:55).

## Contexto
Uma loja online vende tênis. Atrás do botão "fazer pedido", ela confere o estoque, cobra o cartão, grava o pedido, manda o e-mail e pede à transportadora que busque a caixa (00:00:20). Começa como um app e um banco (00:04:33) e cresce até virar serviços.

Premissas:
- pagamento, e-mail e transportadora são mocks com latência e falhas configuráveis;
- o login é uma versão reduzida do EC-08: um endpoint de teste emite um JWT assinado com chave fixa;
- as recomendações ("quem comprou também levou") vêm de um mock;
- dois clientes simulados por scripts (k6), um web e um mobile. O mobile passa por um proxy que injeta latência e perda (toxiproxy ou `tc netem`).

## Requisitos funcionais
- [ ] RF-01 — Catálogo: listar produtos e ver um produto (nome, preço, fotos, descrição).
- [ ] RF-02 — Fazer pedido: confere preço e estoque, autoriza o pagamento (um hold, que separa o dinheiro sem cobrar, 00:42:12), grava o pedido, reserva o estoque, manda o e-mail de confirmação e pede o envio (00:34:12).
- [ ] RF-03 — Regras: não aceitar pedido de produto sem estoque (00:06:34). Cancelar o pedido enquanto ele não foi enviado (00:07:17).
- [ ] RF-04 — Histórico de pedidos e página da conta, com pedidos recentes, cartão salvo e recomendações (00:26:32).
- [ ] RF-05 — Status do pedido que diz o que já aconteceu: recebido, estoque reservado, enviado (00:43:50).
- [ ] RF-06 — Um serviço de fidelidade que dá pontos por pedido, criado sem mudar o serviço de pedidos (00:35:40, 00:38:32).

## Requisitos não funcionais
- RNF-01 — As regras do pedido rodam em teste sem banco e sem HTTP, em milissegundos (00:12:08).
- RNF-02 — Os clientes não conhecem o layout interno: mudar um serviço de endereço, ou dividi-lo, não muda os apps (00:23:18, 00:24:29).
- RNF-03 — Um cliente não degrada os outros: 100 requisições por minuto por usuário, com rajada de até 20 (00:30:44, 00:32:11).
- RNF-04 — E-mail e transportadora fora do ar não impedem pedidos (00:35:13).
- RNF-05 — Checkout com p99 < 1 s com as dependências saudáveis (premissa deste EC).

## Estimativas de capacidade
O vídeo tem poucos números nesses módulos. Os que decidem algo:
- **Rate limit** (00:32:11): balde de 20 e reposição de 100 por minuto. Um cliente parado consegue mandar 120 no primeiro minuto (20 + 100); depois, a média fica em 100. A janela fixa deixa passar 200 em cerca de 2 s na virada do minuto (00:31:46). Com 5 cópias do gateway contando cada uma por si, o limite vira até 5 vezes maior (00:33:10). Tudo isso já é medido no EC-02.
- **Cadeia de chamadas** (00:34:32): o cliente espera a soma. Com o estoque em 50 ms, a empresa de e-mail em 5 s (o exemplo do vídeo, 00:39:00) e a transportadora em 300 ms, o checkout leva mais de 5,3 s. Com eventos, ele espera só a parte síncrona: preço, estoque e hold, cerca de 0,4 s nos mocks.
- **Página da conta no celular** (premissa deste EC): se cada requisição do celular falha 2% das vezes, a página feita com três chamadas sai incompleta ou com erro em ~5,9% das vezes (1 − 0,98³). Com uma chamada agregada, 2%.
- **Quem carrega a loja:** o vídeo extrai o serviço de pedidos porque o módulo de pedidos "recebe muito mais tráfego que qualquer outro" (00:15:35). No módulo 5, o mesmo curso diz que a página mais acessada é a do produto (01:39:04). Com conversão de ~1% (EC-14), são ~100 visualizações por pedido. Quem precisa escalar é o catálogo, e um cache (EC-13) resolve isso sem dividir nada. A Etapa 3 mede essa conta antes de extrair.
- **Laboratório:** catálogo com 10 mil produtos; carga com 100 visualizações para cada pedido; de 10 a 50 pedidos por segundo.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| GET | `/products`, `/products/{id}` | Catálogo |
| POST | `/orders` | `{ items: [{ product_id, qty }], payment_method }` → `201 { order_id, status }`. O status é `confirmed` até a Etapa 4 e `received` na Etapa 5 |
| POST | `/orders/{id}/cancel` | `200`, ou `409` se já foi enviado |
| GET | `/orders`, `/orders/{id}` | Histórico e status |
| GET | `/account` | Página da conta, montada pelo gateway a partir da Etapa 4 |
| GET | `/bff/web/account`, `/bff/mobile/account` | Opcional (Etapa 4): uma resposta por tipo de cliente |
| GET | `/metrics` | Em cada serviço e no gateway: requisições e latência por rota, chamadas entre serviços e falhas, `429` por cliente, eventos publicados e consumidos por tipo |

O usuário vem do token no header, nunca do body.

## Modelo de dados
Postgres. Cada módulo é dono das próprias tabelas, num schema próprio (Etapa 2):
- `catalog.products(id, name, price_cents, description, photos)`
- `inventory.stock(product_id PRIMARY KEY, available, reserved)`, `inventory.reservations(order_id, product_id, qty)`
- `orders.orders(id, user_id, status, total_cents, created_at)`, `orders.order_items(order_id, product_id, qty, price_cents)`
- `payments.payment_methods(user_id, brand, last4)`, `payments.holds(order_id, provider_hold_id, amount_cents, status)`
- `notifications.sent(order_id, kind, sent_at)`, `shipping.shipments(order_id, carrier_ref, status)`, `loyalty.points(user_id, order_id, points)`

Na Etapa 3, o serviço de pedidos leva as tabelas dele para um banco próprio. Nenhum outro serviço lê esse banco.

## Arquitetura alvo
```mermaid
flowchart LR
  W[App web] --> GW[API gateway<br/>token, rate limit, correlation ID,<br/>roteamento, agregação]
  M[App mobile] --> GW
  GW -- /orders --> OS[Serviço de pedidos<br/>núcleo + adaptadores]
  GW -- resto --> MO[Monólito modular<br/>catálogo, estoque, pagamento, e-mail]
  GW -- /account --> RC[Mock de recomendações]
  OS --> ODB[(Banco de pedidos)]
  MO --> MDB[(Banco do monólito<br/>um schema por módulo)]
  OS -- preço, estoque, hold<br/>síncrono --> MO
  OS -- order_placed --> B{{Broker: tópico orders}}
  B --> MO
  B --> SH[Serviço de envio] --> CR[Mock da transportadora]
  B --> LY[Serviço de fidelidade]
```

## Plano de implementação incremental

**Etapa 1 — MVP: regras misturadas com o banco**
- Um app e um banco. O handler de `POST /orders` lê o JSON, roda o SQL e aplica as regras no mesmo lugar, como no começo do vídeo (00:05:33).
- O pedido inteiro numa transação: grava o pedido, baixa o estoque, registra o hold. O e-mail e a transportadora são chamados em seguida, na mesma requisição.
- Testes de ponta a ponta com Postgres de verdade, cobrindo os RFs.
- **Mostrar o problema:**
  - escrever o teste "não aceita pedido sem estoque" e medir quanto tempo ele leva e o que precisa subir (banco, servidor HTTP);
  - trocar o mock de pagamento por um segundo provedor, com outra API, e contar os arquivos e as linhas tocados nas regras do pedido.

**Etapa 2 — Núcleo hexagonal e monólito modular** (vídeo 00:07:58 – 00:16:16)
- **Núcleo do pedido:** as regras (estoque, total, se ainda dá para cancelar) não importam nada de banco, HTTP ou SDK.
  - Portas de entrada: `place_order`, `cancel_order`.
  - Portas de saída: `OrderRepository.save`, `PaymentGateway.hold`, `StockChecker.available`.
  - Adaptadores: o controller HTTP, o repositório Postgres, o cliente do provedor de pagamento.
  - As dependências apontam para dentro: o núcleo define as portas, e os adaptadores dependem dele (00:11:47).
- **Teste com adaptador em memória:** o repositório vira uma lista e o pagamento vira um dublê. Os testes das regras rodam sem Docker.
- **Segundo adaptador de entrada:** a mesma porta `place_order` atendida por outra entrada, uma CLI ou um consumidor de fila. O vídeo usa GraphQL (00:10:46).
- **Módulos:** catálogo, estoque, pedidos, pagamento e notificações.
  - Cada módulo tem um schema e um usuário do banco que só enxerga esse schema.
  - Os módulos conversam só pela API interna uns dos outros, que são funções.
  - Um script de checagem falha se um módulo importa o código interno de outro.
- **Inventário das transações entre módulos:** listar cada transação que atravessa schemas, como pedido + estoque + hold. O vídeo vende isso como vantagem (00:14:55). Na extração, cada uma delas vira um problema de consistência entre serviços.
- Não usar ports em tudo: o vídeo avisa que, num app pequeno, cada porta é código a mais sem retorno (00:12:29). O `NOTES.md` diz onde a fronteira foi desenhada e por quê.
- **Medir de novo:** o tempo dos testes das regras (alvo: milissegundos) e as linhas tocadas no núcleo para trocar de provedor de pagamento (alvo: zero, `git diff --stat` na pasta do núcleo).

**Etapa 3 — Extrair um serviço, quando um motivo aparecer** (vídeo 00:15:35 – 00:21:03)
- **Antes de extrair, medir o motivo do vídeo:**
  - carga com 100 visualizações por pedido, para ver qual módulo carrega a loja;
  - escalar o monólito inteiro para 3 cópias e medir a memória (RSS) e a CPU de uma cópia parada. O vídeo diz que cada cópia "carrega todos os outros módulos" (00:15:54). Na prática, o custo de um módulo parado costuma ser memória, não CPU.
- **Um motivo que dá para medir:** isolamento de falha. Uma flag (`ORDERS_CPU_HOG`) simula um bug no cálculo do pedido que prende a CPU. Medir o p99 do catálogo com a flag ligada. O vídeo também cita deploys independentes, segurança e ritmos de mudança diferentes (00:15:56).
- **Extração:**
  - o módulo de pedidos vira o serviço de pedidos, com banco próprio;
  - ele chama o monólito por HTTP para preço, estoque e hold;
  - o núcleo da Etapa 2 não muda, só os adaptadores. É a prova de que a fronteira estava no lugar certo.
- **O que a rede passou a custar** (00:17:38):
  - latência de uma chamada de função vs HTTP entre containers (µs vs ms);
  - falha parcial: com o estoque fora do ar, o checkout falha, e antes isso não acontecia;
  - duplicata: um retry depois de um timeout reserva o estoque duas vezes;
  - a transação perdida: pedido e estoque não estão mais no mesmo banco. Com falhas injetadas entre as duas escritas, contar estoques reservados sem pedido e pedidos sem estoque. Esse é o problema do EC-18.
- **Medir de novo:** o p99 do catálogo com `ORDERS_CPU_HOG` (deve parar de subir) e o p99 do checkout (deve subir, pelo custo da rede).

**Etapa 4 — API gateway** (vídeo 00:22:30 – 00:33:52)
- **Mostrar o problema:** os apps chamam cada serviço pelo endereço. Mover o histórico de pedidos para outro endereço (00:23:18) obriga os dois apps a mudar. Um script de "app antigo" que não foi atualizado começa a falhar.
- **Roteamento:** gateway implementado como um proxy reverso pequeno.
  - `/orders` vai para o serviço de pedidos; o resto continua no monólito. É assim que um monólito é desmontado aos poucos (strangler fig).
  - Mover o histórico agora muda uma rota no gateway, e os apps não percebem.
- **Offloading** (00:25:12):
  - o gateway valida o JWT, gera o correlation ID, registra o log de acesso e aplica o rate limit (token bucket do EC-02, com estado no Redis);
  - a autorização, como "este pedido é deste cliente?", fica no serviço dono do dado (00:25:32);
  - o serviço também valida o token. Teste: uma chamada direta ao serviço, sem passar pelo gateway, é recusada;
  - nenhuma regra de negócio no gateway (00:25:53).
- **Agregação** (00:27:30): `GET /account` chama pedidos, pagamento e recomendações em paralelo e monta uma resposta só.
  - Cada parte tem seu limite de tempo. Se as recomendações não chegarem a tempo, a página sai sem elas (00:28:12).
  - Medir o celular (proxy com 150 ms de RTT e perda): três chamadas do app em paralelo vs uma agregada. Comparar o p99 e a taxa de páginas incompletas.
- **BFF (opcional)** (00:28:21): uma resposta enxuta para o mobile e uma completa para o web, chamando os mesmos serviços. Comparar o tamanho em bytes da resposta. O vídeo recomenda começar sem BFF e criar um só quando as necessidades dos clientes divergirem de verdade (00:29:41).
- O gateway roda em 2 cópias. Derrubar uma e verificar que o tráfego continua (00:26:13).

**Etapa 5 — Da cadeia de chamadas aos eventos** (vídeo 00:34:10 – 00:47:34)
- **Mostrar o problema:** o serviço de pedidos chama em sequência o estoque, o e-mail e a transportadora, e espera cada um (00:34:32).
  - Com o e-mail fora do ar por 10 minutos (encurtados para 1), nenhum pedido passa: a loja recusa vendas porque não consegue mandar e-mail (00:35:13).
  - Com o e-mail em 5 s, o checkout leva 5 s.
  - Para criar o serviço de fidelidade, é preciso mudar o serviço de pedidos (00:35:40).
- **Eventos:**
  - o serviço de pedidos grava o pedido, publica `order_placed` no tópico `orders` e responde `received` (00:36:55);
  - estoque, e-mail, envio e fidelidade assinam o tópico, cada um com sua fila;
  - o evento é um fato no passado (`order_placed`), não uma ordem (`reserve_stock`) (00:36:10);
  - o formato do evento é tratado como contrato de API: tem versão, e campo novo não quebra quem já assina (00:38:52).
- **Fidelidade:** criada assinando o tópico. `git diff` no serviço de pedidos: zero linhas.
- **A tabela das setas:** para cada interação do checkout, registrar no `NOTES.md` se ela é síncrona ou assíncrona e por quê. As perguntas do vídeo:
  - quem chama precisa da resposta para continuar? (00:41:54)
  - isso poderia acontecer uma hora depois? (00:42:47)
  - se isso falhar, quem chamou deve falhar também? (00:42:59)
  - vários serviços reagem, e outros podem entrar depois? (00:43:20)

  Preço, estoque e hold continuam síncronos. E-mail, envio e pontos viram eventos (00:44:10).
- **Status honesto:** o checkout responde `received`. A página do pedido muda conforme os eventos são processados (00:43:50).
- **Os três problemas novos, medidos e deixados abertos de propósito** (00:39:20 – 00:41:04):
  - **atraso:** tempo entre `received` e `stock_reserved`, parado e com o estoque sob carga;
  - **duplicata:** matar o consumidor do estoque depois de reservar e antes do ack. Contar as reservas em dobro;
  - **perda:** matar o serviço de pedidos entre gravar e publicar (flag `CRASH_BEFORE_PUBLISH`). Contar os pedidos sem evento.
- **A última unidade** (00:44:47): a checagem de estoque no checkout não segura nada. 100 clientes disputando os últimos 10 pares: contar quantos pedidos `received` ficam sem estoque. O vídeo diz que o módulo 5 resolve isso; o EC-18 resolve.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa, com os serviços reais do compose.
- [ ] Etapa 2: os testes das regras do pedido rodam sem Docker em menos de 1 s, e trocar o provedor de pagamento não muda nenhuma linha do núcleo.
- [ ] Etapa 2: o script de fronteira falha se um módulo importar o código interno de outro, e o usuário do banco de um módulo não lê o schema de outro.
- [ ] Etapa 3: com `ORDERS_CPU_HOG` ligado, o p99 do catálogo fica igual ao de referência (±10%). O `NOTES.md` traz o custo medido da rede no checkout.
- [ ] Etapa 4: mudar o endereço do histórico de pedidos não quebra nenhum cliente. Chamada direta ao serviço sem token é recusada. Recomendações a 3 s não atrasam `/account` além do limite da parte.
- [ ] Etapa 4: 500 requisições em 10 s do mesmo usuário → passam no máximo ~37 (20 do balde + ~17 repostos em 10 s, a 100 por minuto); o resto recebe `429` com `Retry-After`.
- [ ] Etapa 5: com o e-mail fora do ar, os pedidos continuam sendo aceitos, e os e-mails saem quando ele volta. A fidelidade entra sem mudar o serviço de pedidos.
- [ ] Etapa 5: o `NOTES.md` traz os números dos três problemas abertos (atraso, duplicatas, perdas) e da última unidade vendida a mais.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Teste de regra:** tempo do teste "sem estoque" na Etapa 1 (com banco e HTTP) e na Etapa 2 (adaptador em memória).
2. **Troca de provedor:** linhas tocadas para trocar de provedor de pagamento, nas Etapas 1 e 2.
3. **Quem carrega a loja:** com 100 visualizações por pedido, CPU por módulo no monólito. Repetir com um cache no catálogo (cache-aside do EC-13) e ver se ainda sobra motivo para dividir.
4. **Custo de uma cópia:** RSS e CPU de uma cópia parada do monólito vs do serviço de pedidos sozinho.
5. **Isolamento de falha:** p99 do catálogo com `ORDERS_CPU_HOG`, antes e depois da extração.
6. **Preço da rede:** p50 e p99 do checkout antes e depois da extração. Com o estoque fora do ar, taxa de checkouts com erro.
7. **Transação perdida:** 1.000 checkouts com falha injetada entre gravar o pedido e reservar o estoque (Etapa 3). Contar as inconsistências.
8. **Celular:** `/account` com três chamadas vs uma agregada, por um link com 150 ms de RTT e 2% de perda. Comparar o p99 e a fração de páginas incompletas com a conta da seção de estimativas.
9. **Cadeia vs eventos:** p99 do checkout e taxa de sucesso com o e-mail em 5 s e com o e-mail fora do ar, nas Etapas 4 e 5.
10. **Atraso, duplicata e perda:** os três números da Etapa 5, que o EC-18 deve zerar.

## Perguntas para reflexão
- Onde você desenhou portas e onde preferiu não desenhar? O que mudaria essa decisão (00:12:29)?
- A transação que cobria pedido + estoque no monólito era uma vantagem ou uma dívida? Quando ela passou a cobrar juros?
- O vídeo extrai pedidos porque eles têm mais tráfego (00:15:35), e mais tarde diz que a página do produto é a mais acessada (01:39:04). Qual motivo seu laboratório mostrou de verdade?
- Por que a autorização fica no serviço, e não no gateway? O que acontece se alguém chegar ao serviço sem passar pelo gateway?
- Agregação no gateway ou BFF: quando a agregação vira uma regra de tela, e de quem é essa regra?
- O serviço de fidelidade começou a assinar o tópico hoje. Ele recebe os pedidos de ontem? Depende do broker: em que broker sim e em qual não?
- Por que o evento se chama `order_placed` e não `reserve_stock`? O que muda para quem publica?
- Qual seta do seu checkout você hesitou em classificar? Qual pergunta decidiu?

## Fora de escopo
Protocolo e cache de API (EC-06), sessões, OAuth e revogação (EC-08), os algoritmos de rate limit (EC-02), outbox, idempotência, ordem e saga (EC-18), timeouts, retries e circuit breaker (EC-17), service mesh, descoberta de serviços (EC-12), Kubernetes e autoescala.
