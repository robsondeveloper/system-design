# EC-23 — Agregador de cliques em anúncios

- **Fonte:** [vídeo 10](https://www.youtube.com/watch?v=Zcv_899yqhI&t=115s) 00:01:55 – 00:58:34 (roteiro em 00:01:55, requisitos em 00:04:16, interface e fluxo de dados em 00:10:51, design de alto nível em 00:14:12, deep dives em 00:29:43: latência em 00:29:59, escala em 00:35:58, tolerância a falhas em 00:41:26, reconciliação em 00:45:17, Lambda e Kappa em 00:48:40, idempotência em 00:52:26)
- **Dificuldade:** avançado
- **Relação com outros ECs:**
  - O clique é um redirect com registro, como o do encurtador (EC-01). O cache do destino entra pronto.
  - O stream é o log do EC-22 (ou um Kafka ou Redpanda, se a Trilha 8 for feita fora de ordem). Partição quente, retenção e commit de offset vêm de lá.
  - As janelas fixas lembram as do rate limiter (EC-02), mas aqui os eventos chegam atrasados e fora de ordem.
  - A reconciliação segue a ideia do EC-11: um job lento confere o caminho rápido e corrige.
  - O EC-24 usa as mesmas janelas e o mesmo checkpoint para contar visualizações.
- **Conceitos de system design:** caminho do clique com redirect, evento bruto vs agregado, banco de escrita vs banco de leitura, agregação em lote, processamento de stream, janela fixa (tumbling), tempo do evento vs tempo de processamento, watermark e eventos atrasados, resultado parcial, escrita idempotente do agregado (upsert), checkpoint do estado com a posição no stream, retenção para replay, partição quente, agregação em dois níveis, reconciliação, arquitetura Lambda e Kappa, idempotência por impressão, ID de impressão assinado (HMAC com expiração), deduplicação com `SET NX` e TTL, rollups (minuto, hora, dia), OLAP

## Objetivo de aprendizado
Contar cliques por anúncio e por minuto, com consulta em menos de 1 segundo e dado com menos de 1 minuto de atraso, sem perder nem contar duas vezes. Três lições:
- Agregar antes de consultar. O banco de escrita guarda eventos; o de leitura guarda contagens prontas.
- Num stream, "o minuto terminou" é uma decisão (o watermark), não um fato. Eventos atrasados e releituras depois de uma queda exigem que o agregado seja gravado de forma idempotente.
- A exatidão vem de um caminho lento que confere o rápido. Esse desenho tem nome, e é o que o vídeo diz não ser (Lambda).

## Contexto
O exemplo do vídeo (00:04:16): um site mostra anúncios, o usuário clica e vai para o site do anunciante, e o anunciante consulta quantos cliques teve por minuto, hora ou dia. Escolher qual anúncio mostrar fica fora (00:06:25). Escala do vídeo: 10 milhões de anúncios e 10 mil cliques por segundo no pico (00:07:37).

Premissas:
- **serviço de anúncios mock:** entrega anúncios com `ad_id` e, a partir da Etapa 5, uma impressão assinada. O destino de cada anúncio fica num banco;
- **clientes simulados:** usuários que clicam uma vez, bots que clicam várias vezes na mesma impressão, bots que inventam impressões, e clientes com rede lenta ou relógio atrasado;
- **escala de laboratório:** 10 mil anúncios com popularidade Zipf, 2 mil cliques por segundo, picos configuráveis;
- o stream processor é implementado. Flink, Spark e Kinesis entram só como comparação ou discussão.

## Requisitos funcionais
- [ ] RF-01 — O clique redireciona (`302`) para o site do anunciante, e o clique é registrado antes do redirect (00:18:30).
- [ ] RF-02 — O anunciante consulta os cliques de um anúncio, ou de todos os seus, num intervalo, com granularidade de minuto, hora ou dia (00:05:44).
- [ ] RF-03 — Vários cliques na mesma impressão contam uma vez. Uma impressão inventada não conta (00:09:47, 00:56:32).
- [ ] RF-04 — O minuto em andamento aparece como parcial, marcado como tal (00:34:50).
- [ ] RF-05 — Um job periódico recalcula as contagens a partir dos eventos brutos, corrige as diferenças e alerta (00:45:49).

## Requisitos não funcionais
- RNF-01 — Consulta em menos de 1 s no p99: uma semana por hora e um dia por minuto, para um anúncio ou para um anunciante com 100 anúncios (00:09:05).
- RNF-02 — Atraso: o parcial aparece em até 10 s, e o minuto fechado em até 1 min depois do fim (00:09:30).
- RNF-03 — Nenhum clique aceito se perde, nem com o agregador, o click processor ou um broker caindo (00:09:13).
- RNF-04 — Depois da reconciliação, a contagem final bate com a recontagem dos eventos brutos.
- RNF-05 — Aguentar o pico (10 mil por segundo em produção, 2 mil no laboratório) com um anúncio recebendo 30% dos cliques.
- RNF-06 — Tudo mensurável: cliques aceitos, duplicados e recusados por motivo, lag do agregador, eventos atrasados aceitos e descartados, idade do último minuto fechado, diferenças achadas pela reconciliação.

## Estimativas de capacidade
- **Volume:** 10 mil cliques por segundo são 600 mil por minuto. Linhas agregadas por (anúncio, minuto): no máximo 600 mil por minuto, ou 864 milhões por dia, se todo clique fosse de um anúncio diferente. O vídeo pula essa conta (00:38:36). Na prática, os cliques se concentram em poucos anúncios, e o número real sai do laboratório com Zipf.
- **Rollups:** uma semana de um anúncio por minuto são 10.080 linhas; por hora, 168. Um anunciante com 100 anúncios numa semana por hora são 16.800 linhas: cabe em 1 s com índice em `(anunciante, hora)`. Os rollups por hora e por dia são o que segura o RNF-01, não o banco escolhido.
- **Escrita:** 10 mil escritas por segundo cabem num Postgres bem configurado, como o próprio vídeo diz (00:27:46). O motivo para separar o banco de eventos do de contagens é a consulta de agregação, não a escrita.
- **Shards do Kinesis** (00:37:23): 1.000 registros ou 1 MB por segundo por shard, e o vídeo acerta. São pelo menos 10 shards no pico, e um anúncio com 30% do tráfego precisa de 3 shards sozinho.
- **Deduplicação:** guardar no Redis cada impressão clicada por 24 h custa ~173 milhões de chaves a 2 mil cliques por segundo de média, ~14 GB a ~80 bytes por chave. Se o pico de 10 mil por segundo durasse o dia todo, seriam 864 milhões de chaves e ~69 GB. A validade da assinatura define o TTL e, com ele, a memória.
- **Recuperação:** o vídeo dispensa o checkpoint porque, com janelas de 1 minuto, haveria "no máximo um minuto" para reler (00:44:13). Mas a posição de onde o agregador recomeça (o "cursor" de 00:42:37) é guardada justamente no checkpoint: no Flink, os offsets da fonte fazem parte dele. Sem checkpoint, o job recomeça do fim do stream (perde o que não tinha lido) ou do começo da retenção (relê 7 dias). E, se os parciais gravados a cada 10 s forem somados em vez de sobrescritos, a releitura conta duas vezes. O Flink também não tem checkpoint ligado por padrão (o vídeo fala em 15 minutos, 00:43:34): o intervalo é configurado.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| GET | `/ads?placement=` | Mock: anúncios com `ad_id` e, a partir da Etapa 5, `impression_id`, `expires_at` e `signature` |
| GET | `/click?ad_id=&impression_id=&expires_at=&signature=` | Registra o clique e responde `302` para o destino |
| GET | `/metrics/ads/{ad_id}?from=&to=&granularity=minute\|hour\|day` | `[{ bucket, clicks, partial }]` |
| GET | `/metrics/advertisers/{id}?from=&to=&granularity=` | Soma dos anúncios do anunciante, por bucket |
| POST | `/admin/reconcile?from=&to=` | Roda a reconciliação num intervalo |
| GET | `/metrics` | Os contadores do RNF-06 |

## Modelo de dados
- **Evento de clique:** `{ click_id, ad_id, advertiser_id, impression_id, user_id?, event_time, received_at }`. A chave no stream é discutida na Etapa 4.
- **Etapa 1:** `clicks` com um evento por linha, no Postgres.
- **Banco de leitura:** `ad_clicks_minute(ad_id, minute, clicks, partial)` com chave primária `(ad_id, minute)`, mais `ad_clicks_hour` e `ad_clicks_day`, e as versões por anunciante. Toda escrita é um upsert do valor completo do bucket, nunca um incremento: gravar duas vezes dá o mesmo resultado.
- **Estado do agregador:** contagens por (anúncio, minuto) das janelas abertas, o watermark e o offset de cada partição lida. O checkpoint grava os três juntos.
- **Eventos brutos para a reconciliação:** arquivos por hora num armazenamento de objetos local (MinIO), escritos por um consumidor separado do stream.
- **Deduplicação (Etapa 5):** `SET imp:{impression_id} NX EX {ttl}` no Redis.

## Arquitetura alvo
```mermaid
flowchart LR
  B[Navegador] -->|clique com impressão assinada| CP[Click processor]
  CP -->|302| ADV[Site do anunciante]
  CP --> R[(Redis<br/>deduplicação)]
  CP -->|evento| S[[Log de cliques<br/>EC-22]]
  S --> AG[Agregador<br/>janela de 1 min + watermark]
  AG -->|upsert parcial e final| OL[(Banco de leitura<br/>minuto, hora, dia)]
  AG -.->|checkpoint: estado + offsets| CK[(Checkpoints)]
  S --> AR[Arquivador] --> RAW[(Eventos brutos<br/>por hora)]
  RAW --> RC[Reconciliação<br/>job em lote] -->|corrige e alerta| OL
  A[Anunciante] --> Q[Query service] --> OL
```

## Plano de implementação incremental

**Etapa 1 — Cliques no banco e consulta direta** (00:14:12 – 00:24:33)
- Click processor: recebe o `ad_id`, busca o destino (com o cache do EC-01), grava o evento no Postgres e responde `302`.
- **Por que só o `ad_id`** (00:16:56 – 00:19:10): se o navegador recebe a URL de destino, um bloqueador de anúncios pode ir direto a ela sem registrar o clique. Com só o `ad_id`, o destino sai do servidor depois do registro. Medir o p99 do redirect: agora ele inclui a gravação do clique.
- Query service: `GROUP BY` direto na tabela de eventos (00:23:19).
- **Mostrar:** o tempo da consulta de uma semana cresce com a tabela. Medir com 1, 10 e 50 milhões de eventos. Contar também os cliques de bots que repetem a mesma impressão: entram todos.

**Etapa 2 — Agregação em lote** (00:25:07 – 00:29:02)
- Um job agendado a cada 5 minutos lê os eventos novos, agrega por (anúncio, minuto) (00:26:51) e faz upsert no banco de leitura. Os rollups por hora e por dia não estão no vídeo: entram aqui por causa da conta das estimativas.
- Dois bancos (00:28:10): a consulta de agregação deixa de competir com as escritas, e uma falha de um lado não derruba o outro.
- **Mostrar:**
  - a consulta cai para milissegundos;
  - o dado chega com até 5 minutos de atraso, mais a duração do job (00:30:06);
  - reduzir o intervalo para 1 minuto e 30 segundos até o custo fixo de cada execução dominar (00:30:31). Medir o atraso e a CPU por intervalo.

**Etapa 3 — Stream com janela e watermark** (00:29:59 – 00:35:58)
- O click processor publica no log de cliques. O agregador, implementado, lê as partições e mantém em memória as contagens por (anúncio, minuto) (00:32:18).
- **Tempo do evento:** o minuto de cada clique vem do `event_time`, não da hora em que o agregador o leu. O watermark é o maior `event_time` visto menos um atraso permitido (10 s). Uma janela fecha quando o watermark passa do fim dela.
- **Parcial a cada 10 s** (00:33:53): o agregador grava o valor do minuto aberto como parcial e, ao fechar, como final. O vídeo chama isso de "flush interval"; no Flink é um gatilho de disparo antecipado. O que importa é a escrita: um upsert do valor, para que regravar não some.
- **Mostrar os atrasados:** clientes com rede lenta e relógio atrasado. Comparar:
  - janela por tempo de processamento: o clique cai no minuto errado;
  - janela por tempo do evento: medir quantos chegam depois do atraso permitido e vão para um contador de descartados.

  O vídeo só cita eventos fora de ordem como uma das causas de imprecisão (00:45:32).
- Medir o atraso do clique até o parcial e até o final.

**Etapa 4 — Falhas e partição quente** (00:35:58 – 00:45:10)
- **Retenção** (00:42:07): 7 dias no log, para o agregador poder reler.
- **Mostrar a queda:** `kill -9` no agregador no meio de um minuto, em três versões:
  - sem checkpoint, recomeçando do fim do stream: perde o que não tinha lido;
  - sem checkpoint, recomeçando do começo da retenção: relê tudo, e com incremento em vez de upsert, conta duas vezes;
  - com checkpoint (estado, watermark e offsets gravados juntos) e upsert: a contagem fica exata.

  Medir o tempo de recuperação com checkpoint a cada 10 s, a cada 1 minuto e sem checkpoint. É o argumento que falta no vídeo (00:44:04 – 00:45:10).
- **Partição quente** (00:39:08): um anúncio com 30% dos cliques. Com a chave = `ad_id`, uma partição só recebe tudo. Duas correções:
  - a do vídeo, um sufixo de 0 a N na chave dos anúncios populares (00:39:55), com o click processor precisando saber quais são (00:40:19);
  - contar não precisa de ordem. A chave do stream pode ser o `impression_id`, espalhado por igual, e o agregador faz dois níveis: cada instância soma localmente o que leu e repassa as somas parciais, agrupadas por `ad_id`, para quem é dono do anúncio. Ninguém precisa saber o que está quente.

  O vídeo supõe uma tarefa do Flink por shard (00:37:56). No Flink, ler as fontes e agrupar por chave são etapas separadas, e a segunda correção é o caminho natural. Comparar lag e p99 das duas.

**Etapa 5 — Deduplicação e reconciliação** (00:45:17 – 00:58:25)
- **Impressão** (00:54:16): o serviço de anúncios gera um `impression_id` por anúncio mostrado. Dois cliques na mesma impressão contam uma vez; o mesmo anúncio mostrado de novo outro dia é outra impressão.
- **Deduplicação** (00:55:43): o vídeo consulta o Redis e, se a impressão não está lá, segue. Entre consultar e gravar, dois cliques simultâneos passam juntos. Teste de corrida: consultar e depois gravar contra `SET NX` com TTL numa operação só.
- **Impressões inventadas** (00:56:32): o bot troca um caractere e gera impressões novas. Correção: o serviço assina `impression_id` e `expires_at` com HMAC (00:57:36), e o click processor confere antes do Redis. Uma chave simétrica basta, porque quem assina e quem confere é a mesma empresa. A expiração limita o TTL da deduplicação e, com ele, a memória.
- **Duplicatas que o Redis não vê:** os retries do click processor para o stream também duplicam, e um failover do Redis esquece chaves. O agregador deduplica de novo por `impression_id`, com estado por chave e TTL, ou o produtor é idempotente (EC-22, Etapa 5). Medir duplicatas com cada camada.
- **Reconciliação** (00:45:49): um arquivador grava os eventos brutos por hora. Um job recalcula as contagens, com as mesmas regras de deduplicação, compara com o banco de leitura, corrige e alerta. Injetar um defeito no agregador (perder 1% dos eventos de uma partição) e mostrar a reconciliação achando e corrigindo.
- **Lambda ou Kappa** (00:48:40): um stream que dá o tempo real e um job em lote que recalcula e sobrescreve é a arquitetura Lambda como foi proposta, com a camada em lote como a verdade. O vídeo a descreve assim (00:49:31) e depois diz que o desenho não é nenhuma das duas (00:50:10). Kappa seria corrigir relendo o próprio stream com uma versão nova do agregador. O `NOTES.md` compara as duas.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa, com os serviços reais do compose.
- [ ] Etapa 1: o `NOTES.md` traz o tempo da consulta de uma semana por tamanho da tabela e o p99 do redirect.
- [ ] Etapa 2: consulta de uma semana por hora em menos de 1 s, e o atraso medido por intervalo do job.
- [ ] Etapa 3: parcial em até 10 s e minuto final em até 1 min. Com clientes atrasados, os cliques caem no minuto do `event_time`, e os descartados aparecem num contador.
- [ ] Etapa 4: depois de `kill -9` no agregador, a contagem com checkpoint e upsert bate com a contagem esperada. As duas versões sem checkpoint reproduzem a perda e a duplicação.
- [ ] Etapa 4: com um anúncio recebendo 30% dos cliques, o lag fica estável com a agregação em dois níveis.
- [ ] Etapa 5: o teste de corrida conta um clique por impressão com `SET NX`. Impressões com assinatura inválida ou vencida são recusadas. A reconciliação acha e corrige o defeito injetado.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Consulta:** tempo por tamanho da tabela de eventos (Etapa 1) e por granularidade no banco de leitura (Etapas 2 a 5).
2. **Intervalo do lote:** atraso e CPU com o job a cada 5 min, 1 min e 30 s.
3. **Atraso permitido:** eventos descartados e atraso do minuto final com 0, 10 e 60 s de atraso permitido.
4. **Checkpoint:** tempo de recuperação e contagens erradas com checkpoint a cada 10 s, 1 min e nenhum.
5. **Partição quente:** lag e p99 com um anúncio recebendo 10%, 30% e 50%, com sufixo na chave e com dois níveis.
6. **Deduplicação:** duplicatas que passam com consultar-e-gravar, com `SET NX`, com `SET NX` e failover do Redis, e com a deduplicação também no agregador.
7. **Memória da deduplicação:** chaves e bytes no Redis por TTL (1 h, 24 h, 7 dias).
8. **Reconciliação:** quanto tempo leva para achar um defeito de 0,1%, 1% e 10%, por frequência do job.

## Perguntas para reflexão
- Por que o clique passa pelo servidor antes do redirect? O que isso custa em latência para o usuário?
- Quando um minuto está "completo"? Quem decide, e o que acontece com um clique que chega depois?
- Por que o upsert do valor é mais seguro que o incremento, e quando ele não basta?
- O vídeo diz que checkpoint não faz sentido com janelas pequenas. O que precisaria estar guardado em outro lugar para isso ser verdade?
- Contar precisa de ordem? Que chave de partição isso libera?
- Se a reconciliação sempre corrige, por que não usar só o lote? E por que não só o stream?
- Uma impressão assinada impede qual fraude, e qual continua passando?

## Fora de escopo
Escolha e exibição dos anúncios (00:06:25), detecção de fraude além da deduplicação (00:10:20), segmentação por público e conversões (00:10:28), rastreamento entre dispositivos, cobrança dos anunciantes, multirregião, Flink, Spark e Kinesis como dependências (só na comparação) e bancos OLAP dedicados (ClickHouse, Druid, Pinot; o EC-24 discute).
