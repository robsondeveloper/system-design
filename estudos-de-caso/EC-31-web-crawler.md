# EC-31 — Web crawler para coletar texto (tipo Common Crawl)

- **Fonte:**
  - [vídeo 23](https://www.youtube.com/watch?v=krsuaUp__pM&t=248s) 00:04:08 – 01:03:44, Evan (ex-staff engineer da Meta e cofundador do Hello Interview), "Design a Web Crawler", Hello Interview, 2024. Trechos usados:
    - o problema: texto da web para treinar um LLM em 00:04:56, só 5 dias em 00:05:12, o trabalho acaba quando o texto está guardado em 00:05:29, 10 bilhões de páginas de 2 MB em 00:06:18, recursos à vontade dentro do razoável em 00:06:42;
    - os requisitos não funcionais: tolerância a falhas em 00:07:24, politeness em 00:07:41, escala em 00:08:10, eficiência em 00:08:27, contas só quando decidem algo em 00:08:57;
    - entidades em 00:10:34, interface em 00:11:37, fluxo de dados em 00:12:11, a fronteira em 00:12:50;
    - o desenho de alto nível: a fila da fronteira em 00:15:50, o worker que faz tudo em 00:16:11, o DNS em 00:16:47, o S3 em 00:17:03;
    - tolerância a falhas: o worker que faz demais em 00:20:04, dois estágios em 00:21:13, baixar é o passo que mais falha em 00:21:29, a tabela de URLs com o link do HTML em 00:22:34, a fila de parsing em 00:23:23, o ponteiro em vez do HTML em 00:24:03, reprocessar sem baixar de novo em 00:26:55;
    - retries: o timer em memória em 00:27:47, o backoff exponencial em 00:28:27, o tópico de retry no Kafka em 00:28:51, o SQS em 00:29:46, 5 tentativas e a DLQ em 00:31:01, o worker que cai em 00:33:22, offsets e grupo de consumidores em 00:34:04, a retenção em 00:34:35, o visibility timeout em 00:35:08;
    - politeness: o robots.txt em 00:36:35, a tabela de domínios em 00:37:34, o crawl-delay e a devolução à fila em 00:38:38, o TTL do robots.txt em 00:39:10, 1 requisição por segundo por domínio em 00:39:58, o rate limiter no Redis em 00:40:13, o jitter em 00:40:44, as URLs do mesmo domínio que voltam à fila em 00:41:21, o agendador que o vídeo deixa de fora em 00:42:01;
    - escala: escalabilidade por último em 00:43:34, a conta das máquinas em 00:44:08, o teste que se faria na vida real em 00:44:32, 400 Gbps em 00:44:55, 25 mil páginas por segundo em 00:45:21, 30% da banda em 00:46:08, 4 máquinas em 00:47:28, os parsers que escalam pela fila em 00:47:54, o DNS como gargalo em 00:48:28, o cache de DNS em 00:48:52, vários provedores em 00:49:25;
    - eficiência: a URL repetida e o conteúdo repetido em 00:50:44, gravar a URL ao enfileirar em 00:52:30, o hash do HTML em 00:53:25, o índice secundário em 00:53:58, o conjunto no Redis e os 200 GB em 00:54:36, o filtro de Bloom em 00:55:59, a página perdida por falso positivo em 00:56:53, as armadilhas em 00:58:28, profundidade máxima 20 em 00:59:01;
    - outros deep dives: conteúdo dinâmico em 01:01:35, páginas grandes em 01:02:30, crawl contínuo em 01:02:57.
  - Onde o vídeo para:
    - o relatório do Mercator ([Najork e Heydon, "High-Performance Web Crawling"](https://www.cs.cornell.edu/courses/cs685/2002fa/mercator.pdf), SRC Research Report 173, 2001). Trechos usados: a arquitetura, o checkpoint e o host splitter (seção 3), a fronteira com filas da frente e de trás (3.1), o eliminador de URLs repetidas (3.2), o DNS (3.3) e os números de um crawl de 17 dias (seção 4);
    - [Manku, Jain e Das Sarma, "Detecting Near-Duplicates for Web Crawling"](https://static.googleusercontent.com/media/research.google.com/en//pubs/archive/33026.pdf) (WWW 2007): simhash de 64 bits com k = 3 para 8 bilhões de páginas (seções 1 e 4.1) e a busca por tabelas permutadas (3.1);
    - a [RFC 9309](https://www.rfc-editor.org/rfc/rfc9309.html) (Robots Exclusion Protocol, 2022) e a [página do Google](https://developers.google.com/search/docs/crawling-indexing/robots/robots_txt) sobre como ele a interpreta;
    - a documentação da AWS sobre [visibility timeout](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/sqs-visibility-timeout.html), [DLQ](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/sqs-dead-letter-queues.html) e [índices secundários globais do DynamoDB](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/GSI.html), e a [configuração do Kafka](https://kafka.apache.org/39/generated/kafka_config.html);
    - o capítulo de markup do [Web Almanac 2024](https://almanac.httparchive.org/en/2024/markup) (tamanho do HTML) e o [crawl de novembro de 2026 do Common Crawl](https://commoncrawl.org/blog/november-2026-crawl-archive-now-available);
    - a [versão escrita do Hello Interview](https://www.hellointerview.com/learn/system-design/problem-breakdowns/web-crawler), que corrige parte do vídeo.
  - O que o vídeo erra:
    - **o backoff do SQS** (00:29:46 – 00:30:38): o vídeo diz que o SQS repete com backoff exponencial configurável, sem código, e que o visibility timeout cresce sozinho: 30 s, 2 min, 5 min, 15 min. A documentação da AWS não diz isso. O timeout é um valor da fila (30 s por padrão, até 12 h). Para ter backoff, o consumidor muda o timeout da mensagem com `ChangeMessageVisibility`, a partir do número de recebimentos. O limite de tentativas é o `maxReceiveCount` da política de redrive. A versão escrita do Hello Interview diz o mesmo que a AWS;
    - **a retenção do Kafka por tamanho** (00:34:52): o vídeo arrisca 10 GB como padrão. O padrão de `log.retention.bytes` é -1, sem limite. Os 7 dias (`log.retention.hours` = 168) e o 1 MB por mensagem (`message.max.bytes` = 1.048.588) estão certos. O EC-22 corrige o mesmo engano no vídeo 9, que fala em 1 GB;
    - **os 2 MB por página** (00:06:27 e 00:45:04): é o peso da página inteira, com imagens e scripts. Um crawler de texto só baixa o HTML:
      - no Web Almanac 2024, a mediana do HTML é 33 kB comprimido no desktop e 32 kB no celular, e o p90 é ~147 kB;
      - no Common Crawl de novembro de 2026, 382,14 TiB sem compressão em 2,20 bilhões de páginas dão ~191 KB por página;
      - a banda cai de 10 a 60 vezes, e o gargalo passa a ser conexões abertas, hosts distintos e DNS. A versão escrita cita os ~30 KB do HTML, mas faz a conta com 2 MB;
    - **a conta arredondada** (00:46:27 – 00:47:28): 25 mil × 30% são 7.500 páginas por segundo, e o vídeo arredonda para 10 mil. Um dia tem 86.400 s, e o vídeo usa 100 mil. Com 7.500, uma máquina leva 15,4 dias, não 10, e duas não cabem nos 5 dias. As 4 máquinas fazem o crawl em 3,9 dias: a folga de 2 vezes virou 1,3;
    - **o robots.txt como ritmo** (00:07:55 e 00:39:58): o vídeo diz que o robots.txt define com que frequência o site pode ser visitado e que 1 requisição por segundo é o padrão da indústria. A RFC 9309 define só `user-agent`, `allow` e `disallow`. O `crawl-delay` é uma extensão que o crawler pode interpretar ou não (2.2.4), e o Google não interpreta. Não há ritmo padrão: o Mercator esperava 10 vezes a duração do último download do mesmo host (3.1).
  - O que o vídeo omite:
    - **o agendador** que ele cita e deixa de fora (00:42:57): é a fronteira do Mercator (3.1). Ela tem uma fila por host, um heap com o horário em que cada host pode ser visitado de novo e 3 filas por thread. Sem ela, as URLs do host grande voltam à fila sem parar (00:41:21). O Mercator começou com "uma thread por host de cada vez" e recebeu reclamações: sem pausa entre as requisições, ainda era rude;
    - **os erros do robots.txt** (RFC 9309, 2.3.1.2 a 2.5): 4xx libera o site inteiro; 5xx ou erro de rede proíbe o site inteiro. O cache vale até 24 h, o crawler lê pelo menos 500 KiB do arquivo e segue até 5 redirects. O vídeo só fala de um TTL (00:39:10);
    - **a URL normalizada:** o vídeo usa a URL como chave (00:51:57) sem dizer que `HTTP://A.com:80/x#y` e `http://a.com/x` são a mesma. No Mercator, ~80% dos links são relativos e precisam virar absolutos (seção 3);
    - **a corrida no "já existe?":** consultar e depois gravar deixa dois parsers passarem juntos com a mesma URL. O índice secundário do DynamoDB é atualizado de forma assíncrona (documentação da AWS), e o teste do hash também deixa passar a cópia que acabou de chegar. O insert condicional resolve a URL. No conteúdo, a cópia que passa custa só um parsing a mais;
    - **a quase-duplicata:** o hash do HTML (00:53:25) só pega cópias idênticas byte a byte. Páginas que diferem em anúncios, contadores e datas passam (Manku et al., seção 1). Com simhash de 64 bits e até 3 bits de diferença, precisão e revocação ficam perto de 0,75 (4.1);
    - **o DNS bloqueante:** no Mercator, o gargalo não era o limite do provedor, e sim o resolvedor do sistema, que faz uma consulta por vez. O DNS levava 70% do tempo de cada thread; com um resolvedor próprio e paralelo, 14% (3.3);
    - **os hosts divididos entre os nós:** no Mercator distribuído, cada processo é dono de um conjunto de hosts, com a fronteira, o cache de robots.txt e o de DNS deles. Os links para hosts de outro processo vão em lote (seção 3). Assim, nada disso precisa de um Redis global.
- **Dificuldade:** intermediário/avançado
- **Relação com outros ECs:**
  - O EC-03 traz fila com ack, backoff com jitter, DLQ e reprocessamento. Aqui eles entram prontos na Etapa 2, com duas diferenças: o backoff mora no visibility timeout da própria mensagem, e quem decide se vale repetir é o status HTTP.
  - O EC-02 limita quem chega. Aqui o sistema limita a si mesmo, para proteger o servidor do outro lado. A janela deslizante da Etapa 3 é a mesma; a fronteira da Etapa 4 a substitui por uma fila por host.
  - O EC-23 mostra a corrida de consultar e depois gravar na deduplicação. Aqui ela aparece na URL e no hash do conteúdo.
  - O filtro de Bloom do EC-28 reconcilia dois conjuntos. Aqui ele responde "já vi?" com memória fixa, e o falso positivo é uma página que nunca será guardada. O count-min sketch do EC-24 é o primo que conta.
  - O EC-05 divide chaves entre nós com consistent hashing. Na Etapa 6, a chave é o host.
  - O EC-17 traz a lei de Little e o jitter. Aqui eles dizem quantas conexões abertas o ritmo pede e por que as devoluções à fila precisam de aleatoriedade.
  - O EC-22 é o Kafka que o vídeo cita como alternativa à fila: o tópico de retry e a retenção.
- **Conceitos de system design:** fronteira, fluxo de dados como roteiro, pipeline em estágios, ponteiro na fila (claim check), at-least-once e escrita idempotente, visibility timeout, backoff no consumidor, DLQ, heartbeat da mensagem, reprocessamento sem novo download, robots.txt (RFC 9309), politeness fraca e forte, trava e janela por host, jitter, fila por host com heap (fronteira do Mercator), host gigante e distribuição de Zipf, lei de Little e E/S assíncrona, normalização de URL, insert condicional, índice atualizado de forma assíncrona, hash exato, simhash e tabelas permutadas, filtro de Bloom, armadilhas, DNS bloqueante, cache com TTL e resolvedores em rodízio, hosts particionados entre nós, troca de dono

## Objetivo de aprendizado
Coletar o texto de uma web inteira num prazo, sem derrubar os servidores de ninguém e sem perder trabalho quando algo cai. Três lições:
- Separar o passo caro e instável (baixar) do barato (processar), com o resultado do caro guardado. É isso que torna o crawl tolerante a falhas e mutável: reprocessar não baixa nada de novo.
- O crawler gera carga nos servidores de outros, e a restrição principal é não derrubá-los. Limitar o ritmo por host muda o problema. O throughput vem de muitos hosts em paralelo, o maior host limita a duração, e a estrutura certa é uma fila por host com horário, não uma fila global com devoluções.
- Conferir a premissa antes de multiplicar. Com o tamanho real do HTML, a banda deixa de ser o gargalo, e aparecem os gargalos de verdade: conexões abertas, DNS, hosts distintos e o "já vi?" em bilhões de itens.

## Contexto
Uma empresa quer um corpus de texto da web para treinar um modelo de linguagem. O crawler recebe URLs semente, percorre a web pelos links e entrega o texto de cada página. O trabalho acaba quando o texto está guardado (00:05:29). O crawl tem prazo: no problema, 5 dias para 10 bilhões de páginas; no laboratório, um orçamento de tempo.

Premissas:
- **a web simulada** (hosts `.web.test`): um serviço gera, a partir de uma semente, hosts, páginas e links, e serve todos os hosts pelo header `Host`. Padrão: 2.000 hosts e 200 mil páginas. O número de páginas por host segue Zipf, e o maior tem ~24 mil. São ~10 links por página, 80% para o mesmo host (Mercator, seções 3 e 3.2). Ela tem:
  - robots.txt variados: com `disallow`, com `crawl-delay`, em 404 e em 503;
  - falhas com a distribuição do Mercator (seção 4) e hosts que voltam depois de um tempo;
  - latência por host, alguns hosts lentos (5 s), páginas enormes e respostas sem `Content-Length`;
  - cópias exatas em outros hosts e quase-cópias, que diferem em anúncios, contadores e datas;
  - duas armadilhas e pares `/a` e `/a/` que são páginas diferentes;
  - um monitor de politeness, que registra cada requisição por host e conta requisições simultâneas e intervalos menores que a política;
  - a verdade: as páginas alcançáveis e permitidas e os grupos de duplicatas, para os testes medirem cobertura e acerto;
- **o DNS simulado:** resolve os hosts `.web.test` com latência configurável (cauda de segundos), limite de consultas por cliente, TTL por registro e 1% de nomes inexistentes;
- **escala de tempo:** orçamento de 30 min no lugar dos 5 dias e intervalo mínimo por host de 200 ms no lugar de ~1 s. A 200 ms, o maior host leva ~80 min. Ele não cabe no orçamento, como os hosts de milhões de páginas não cabem nos 5 dias;
- Postgres para URLs e hosts, MinIO para HTML e texto, uma fila com visibility timeout e DLQ (ElasticMQ, que fala a API do SQS) e Redis na Etapa 3;
- os testes de correção usam uma web pequena (50 hosts, 2 mil páginas), que o crawl termina inteira;
- o laboratório nunca acessa a internet real.

## Requisitos funcionais
- [ ] RF-01 — Receber URLs semente e percorrer a web pelos links até a fronteira esvaziar ou o orçamento (páginas, tempo) acabar (00:12:11).
- [ ] RF-02 — Para cada página HTML, guardar o texto extraído com a URL, a data e a profundidade (00:05:54).
- [ ] RF-03 — Transformar cada link em URL absoluta e pôr na fronteira só as que nunca entraram nela.
- [ ] RF-04 — Respeitar o robots.txt conforme a RFC 9309 e nunca fazer duas requisições simultâneas ao mesmo host, com um intervalo mínimo entre elas (00:07:41).
- [ ] RF-05 — Repetir downloads que falham por motivo passageiro, com backoff exponencial, até 5 tentativas. Depois, a URL vai para a DLQ com o último erro (00:31:01).
- [ ] RF-06 — (Etapa 2) Reprocessar o HTML guardado com uma extração nova, sem baixar de novo (00:26:55).
- [ ] RF-07 — (Etapa 5) Não guardar o texto de cópias nem de quase-cópias de páginas já guardadas, e parar nas armadilhas (00:50:44 e 00:58:28).
- [ ] RF-08 — Relatório do crawl: páginas por estágio e resultados por tipo (200, 404, redirect, excluída pelo robots.txt, erro de rede, erro de DNS), como a figura 6 do Mercator.

## Requisitos não funcionais
- RNF-01 — Tolerância a falhas: matar qualquer processo a qualquer momento não perde URL nem página guardada, e o crawl continua de onde estava (00:07:24).
- RNF-02 — Politeness: zero violações no monitor da web simulada (00:07:41).
- RNF-03 — Eficiência: sem quedas, nenhuma URL normalizada é baixada duas vezes com sucesso. Na Etapa 4, os recebimentos por página baixada ficam abaixo de 1,1.
- RNF-04 — Prazo: na web padrão, dentro do orçamento, cobrir pelo menos 95% das páginas alcançáveis e permitidas, fora as dos hosts que não cabem no orçamento (páginas × intervalo maior que ele). O relatório diz o que ficou de fora e por quê.
- RNF-05 — Escala (Etapa 6): páginas por segundo pelo menos 1,7 vez maiores com 2 nós, e 3 vezes com 4.
- RNF-06 — Isolamento: o cliente HTTP só resolve hosts `.web.test` pelo DNS simulado. Qualquer outro nome é recusado.
- RNF-07 — Tudo mensurável:
  - páginas e bytes por segundo, por estágio;
  - resultados por tipo;
  - tamanho das filas, tentativas e mensagens na DLQ;
  - recebimentos por página baixada e tempo ocioso dos fetchers;
  - violações de politeness, vindas do monitor da web;
  - consultas de DNS, acertos do cache e fração do tempo de download gasta em DNS;
  - acertos de "já vi" para URL, cópia e quase-cópia, e a memória de cada estrutura;
  - cobertura contra a verdade da web simulada.

## Estimativas de capacidade
Os números que mudam o desenho, refeitos com o tamanho real do HTML:
- **Ritmo:** 10 bilhões de páginas em 5 dias (432 mil s) são ~23 mil páginas por segundo. Para comparar:
  - o Mercator calculava que 1 bilhão por mês pede ~400 por segundo (seção 1) e baixou ~50 milhões de documentos por dia com 4 máquinas, em 2000;
  - o Common Crawl de novembro de 2026 baixou 2,20 bilhões de páginas em duas semanas, ~1.800 por segundo. O problema pede ~13 vezes esse ritmo.
- **Banda:**
  - **com os 2 MB do vídeo:** 23 mil × 2 MB = 46 GB/s, ~370 Gbps. É daí que saem as máquinas de 400 Gbps (00:44:55);
  - **com o HTML:** 23 mil × 33 kB ≈ 760 MB/s, ~6 Gbps pela mediana comprimida. Com os ~191 KB por página do Common Crawl, sem compressão, ~35 Gbps. Poucas máquinas dão conta da banda. O gargalo está em outro lugar.
- **Conexões abertas (lei de Little, EC-17):** se um download leva ~1 s, entre DNS, conexão, TLS e resposta, 23 mil por segundo são ~23 mil downloads em andamento. Com uma thread por download, isso pesa: o Mercator usava centenas de threads por máquina (seção 3), e o primeiro crawler do Google usava E/S assíncrona, com até 300 servidores em paralelo por processo (seção 2). Aqui o fetcher é assíncrono.
- **Politeness:**
  - com ~1 s entre requisições ao mesmo host, cada host dá no máximo 1 página por segundo. 23 mil por segundo pedem pelo menos 23 mil hosts em visita ao mesmo tempo. Com 3 filas por download em andamento (Mercator, 3.1), são ~70 mil hosts na fronteira;
  - **o host gigante:** em 5 dias, um host dá no máximo 432 mil páginas a 1 por segundo. As páginas por host seguem Zipf (Mercator, seção 4), e poucos hosts têm milhões. Esses não terminam no prazo, com qualquer número de máquinas. A decisão é de produto, não de infraestrutura: aceitar cobertura parcial, pôr um orçamento por host ou negociar um ritmo maior com o site.
- **"Já vi esta URL?":**
  - com ~10 links por página (Mercator, 3.2, em 2001), são ~230 mil consultas por segundo;
  - o Mercator guardava um fingerprint de 8 bytes por URL e cabia 1 bilhão em pouco mais de 5 GB de memória (3.2). Para 10 bilhões, ~50 GB, divididos entre os nós;
  - em disco, a consulta que não está no cache custa um seek de ~8 ms, e 1 em cada 6 ia ao disco. São 750 consultas por segundo, ~75 downloads por segundo com 10 links por página (3.2). Daí as consultas em lote.
- **"Já vi este conteúdo?":**
  - hash exato de 20 bytes: 200 GB para 10 bilhões (00:55:18);
  - simhash de 64 bits: 80 GB. O artigo fala em 64 GB para 8 bilhões (seção 3);
  - filtro de Bloom: ~9,6 bits por item para 1% de falso positivo, ~12 GB; com 0,1%, ~18 GB. Cada falso positivo é uma página nunca guardada. Até 1% de 10 bilhões são 100 milhões de páginas.
- **Armazenamento:** com 2 MB, seriam 20 PB. Pelo Common Crawl, são ~44 KB de HTML comprimido por página (87,78 TiB de WARC para 2,20 bilhões) e ~3 KB de texto comprimido (6,03 TiB de WET). Para 10 bilhões, ~440 TB de HTML e ~30 TB de texto.
- **DNS:** o Common Crawl de novembro visitou 41,2 milhões de hosts para 2,20 bilhões de páginas, ~53 páginas por host. Com cache, é uma consulta por host em vez de uma por página. Sem cache, uma consulta pode levar segundos (Mercator, 3.3).
- **O que dá errado:** no crawl de 891 milhões de URLs do Mercator (seção 4, figura 6):
  - 81,4% deram 200, 5,9% deram 404 e 3,0% deram redirect;
  - 3,9% foram excluídas pelo robots.txt;
  - 3,1% tiveram erro de TCP e 1,0%, erro de DNS.

  A web simulada usa essa distribuição como padrão.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/crawls` | Sementes, orçamento (páginas, tempo, profundidade) e política (intervalo mínimo, respeitar o `crawl-delay`) → id |
| GET | `/crawls/{id}` | O relatório do RF-08: páginas por estágio, resultados por tipo, hosts ativos e cobertura |
| POST | `/crawls/{id}/reprocessar` | Reenfileira todo o HTML guardado no parser (RF-06) |
| GET, POST | `/dlq`, `/dlq/redrive` | URLs que esgotaram as tentativas, e a devolução à fronteira |
| GET | `/metrics` | Os contadores do RNF-07 |
| GET | `http://<host>.web.test/...` | A web simulada: páginas e robots.txt |
| GET | `/admin/web/verdade` | Páginas alcançáveis e permitidas e grupos de duplicatas |
| GET | `/admin/web/politeness` | Violações por host |
| POST | `/admin/web/falhas`, `/admin/dns` | Taxas de erro, latência e hosts fora do ar; latência, limite e TTL do DNS |

A saída é o texto no object storage: um objeto por página com a URL, a data, a profundidade e o texto. A interface do vídeo é essa: sementes entram, texto sai (00:11:37).

## Modelo de dados
- **urls:** a URL normalizada (chave), host, profundidade, estado (pendente, em andamento, baixada, processada, falhou, excluída, duplicada), tentativas, status HTTP, chave do HTML, chave do texto, hash do texto, simhash e datas. Índice por (host, estado), para recarregar a fronteira.
  - **A chave:** o insert condicional na chave primária é o "já vi?" sem corrida.
  - **Na Etapa 6,** a tabela é particionada pelo host, para cada nó ler só os seus. O preço é que o host gigante vira uma partição grande.
- **hosts:** o host (chave), as regras do robots.txt, o status e a data da leitura, o crawl-delay, o último download e a sua duração, as páginas baixadas, o orçamento e o dono (Etapa 6).
- **hashes de conteúdo** (Etapa 5): o hash do texto (chave) e a URL que chegou primeiro. Os simhashes ficam em memória, nas 4 tabelas da busca.
- **object storage:** `html/{hash(url)}`, comprimido, e `texto/{hash(url)}`. O download repetido usa a mesma chave, e gravar de novo sobrescreve.
- **filas:** a fronteira (Etapas 1 a 3), a de parsing (só ponteiros) e a DLQ.
- **Em produção** (só discutir): 10 bilhões de URLs não cabem num Postgres. O vídeo usa DynamoDB com a URL como chave (00:51:57 – 00:53:00). O Mercator guarda fingerprints de 8 bytes em memória, e as URLs em disco (3.2).

## Arquitetura alvo
```mermaid
flowchart LR
  S[Sementes] --> F1
  subgraph N1[Nó 1: os hosts que o hash dá a ele]
    F1[Fronteira<br/>filas por host + heap] --> B1[Fetchers<br/>assíncronos]
    B1 --> C1[Cache de robots.txt<br/>e de DNS]
    B1 --> PQ1[[Fila de parsing<br/>ponteiros]]
    PQ1 --> P1[Parsers]
    P1 -->|links dos seus hosts| F1
  end
  subgraph N2[Nó 2]
    F2[Fronteira] --> B2[Fetchers]
  end
  P1 -->|links de hosts do nó 2, em lote| F2
  B1 --> W[(Web simulada<br/>hosts .web.test)]
  C1 --> D[DNS simulado]
  B1 --> O[(Object storage<br/>HTML e texto)]
  P1 --> O
  P1 --> M[(Postgres<br/>urls, hosts, hashes)]
  B1 -.tentativas esgotadas.-> DLQ[[DLQ]]
```

## Plano de implementação incremental

**Etapa 1 — Um worker que faz tudo** (00:12:11 – 00:18:06)
- A fronteira é uma fila simples com as sementes. O worker tira uma URL e a remove da fila na hora. Ele resolve o host no DNS simulado, baixa a página, extrai o texto e os links, grava o texto no object storage e põe os links na fila.
- O "já vi?" é um conjunto em memória dentro do worker. Não há robots.txt, limite por host nem retry.
- Rodar com 1 e com 4 workers.
- **Mostrar:**
  - **funciona:** na web pequena, o crawl cobre todas as páginas alcançáveis;
  - **queda:** matar o worker no meio perde as URLs que ele tinha tirado da fila e o conjunto de vistas. Ao voltar, ele baixa de novo o que já tinha baixado;
  - **4 workers:** cada um tem o seu conjunto de vistas, e a mesma URL é baixada várias vezes. Contar os downloads por URL;
  - **mudança de requisito:** incluir o texto alternativo das imagens obriga a baixar tudo de novo (00:26:55). Medir os bytes;
  - **erros:** um 503 passageiro vira página perdida;
  - **politeness:** a web simulada conta requisições simultâneas ao mesmo host e intervalos menores que 200 ms. No host gigante, os 4 workers batem juntos;
  - **armadilha:** o host-calendário tem um link "próximo mês" sem fim. O crawl só para pelo orçamento de tempo. Medir quanto dele foi gasto ali.

**Etapa 2 — Dois estágios, retries e quedas** (00:19:49 – 00:36:05)
- **Fetchers:**
  - tiram a URL da fronteira, baixam, gravam o HTML bruto no object storage com a chave `hash(url)` e atualizam a tabela de URLs;
  - põem na fila de parsing só o ponteiro `{url, chave}` (00:24:27), e só então apagam a mensagem da fronteira;
  - o download repetido grava na mesma chave e não duplica nada.
- **Parsers:**
  - leem o HTML pelo ponteiro, extraem o texto e os links e gravam o texto;
  - para cada link, fazem um insert condicional na tabela de URLs (`ON CONFLICT DO NOTHING`). Só o link que entrou vai para a fronteira (00:52:30). O insert é a checagem: não há "consultar e depois gravar".
- **A fila com visibility timeout** (ElasticMQ): a mensagem recebida fica invisível por um tempo e volta se não for apagada.
- **Backoff no consumidor:** o fetcher classifica a falha.
  - 404 e 410 não se repetem;
  - 5xx, timeout e erro de conexão se repetem. O fetcher muda o visibility timeout da mensagem para `min(base × 2^(recebimentos − 1), teto)` mais jitter, com `ChangeMessageVisibility` e o atributo com o número de recebimentos;
  - 429 respeita o `Retry-After`;
  - depois de 5 recebimentos, a política de redrive manda a mensagem para a DLQ (00:31:01).
- **Heartbeat:** um download que demora mais que o visibility timeout reaparece para outro fetcher. O fetcher estende o timeout enquanto baixa, como a documentação da AWS recomenda.
- **Reprocessar** (00:26:55): um comando reenfileira os ponteiros de todo o HTML guardado, e o parser roda a extração nova sem baixar nada.
- **Mostrar:**
  - **o erro do vídeo:** só com o visibility timeout da fila, sem o código de backoff, as tentativas vêm a intervalos fixos. Gráfico das tentativas no tempo, antes e depois do backoff;
  - **quedas:** matar fetchers e parsers no meio, 20 vezes, com `kill -9`. Nenhuma URL perdida, nenhuma página faltando, e os downloads repetidos contados (at-least-once);
  - **o download lento:** com o host de 5 s e o timeout de 3 s, os downloads repetidos sem e com heartbeat;
  - **a DLQ:** as URLs que nunca respondem acabam lá, com o último erro. O reprocessamento do EC-03 as devolve à fronteira;
  - **reprocessar:** o texto alternativo entra com zero bytes baixados;
  - **o Kafka como alternativa** (só discutir, EC-22): o tópico de retry com o horário da próxima tentativa na mensagem (00:28:51), o grupo de consumidores com commit de offset (00:34:04) e a retenção, que por padrão não tem limite de tamanho.

**Etapa 3 — robots.txt e limite por host** (00:36:13 – 00:41:21; RFC 9309)
- **Tabela de hosts:** as regras do robots.txt, o status e a data da leitura, o crawl-delay e o último download.
- **O robots.txt, implementado à mão** (RFC 9309):
  - o grupo do `user-agent` do crawler, ou o do `*` se nenhum casar (2.2.1); em `allow` e `disallow`, vale a regra mais longa que casa, e `allow` vence o empate (2.2.2); `*` e `$` (2.2.3);
  - 4xx: o site está liberado. 5xx ou erro de rede: o site está proibido, e o robots.txt é tentado de novo mais tarde (2.3.1.3 e 2.3.1.4);
  - cache de até 24 h (2.4), leitura de pelo menos 500 KiB (2.5) e até 5 redirects (2.3.1.2);
  - o `crawl-delay` é uma extensão (2.2.4). Uma opção diz se o crawler o respeita.
- **A ordem no fetcher** (00:38:15):
  - a URL proibida é apagada da fila e registrada como excluída. No Mercator, foram 3,9%;
  - depois vem o limite por host: uma trava por host no Redis (`SET NX` com TTL, como na versão escrita) e uma janela deslizante (o algoritmo do EC-02) com uma requisição por intervalo;
  - se o host não pode ser visitado agora, a mensagem volta à fila com o visibility timeout igual à espera, mais jitter (00:40:44).
- **Mostrar:**
  - **as violações zeram:** contadas pela web simulada, contra a Etapa 2;
  - **a trava importa:** só com a janela, um download mais longo que o intervalo se sobrepõe ao seguinte, e a web conta duas requisições simultâneas ao mesmo host;
  - **o desperdício** (00:41:21): na web com o host gigante, medir os recebimentos por página baixada, o tempo ocioso dos fetchers e as páginas por segundo. As URLs do host gigante ocupam a fila e voltam sem parar;
  - **o jitter:** sem ele, as URLs devolvidas do mesmo host voltam juntas e são devolvidas juntas de novo. Recebimentos por página sem e com jitter;
  - **os erros do robots.txt:** o host com robots.txt em 503 não recebe nenhuma requisição de página; o host com 404 é visitado por inteiro.

**Etapa 4 — Uma fila por host: a fronteira do Mercator** (00:41:21 – 00:43:13; Mercator, 3.1)
- **A fronteira vira um serviço**, com o desenho da figura 3 do Mercator:
  - **filas da frente,** uma por prioridade. Aqui, a prioridade vem da profundidade da URL;
  - **filas de trás:** cada uma tem URLs de um host só e nunca fica vazia enquanto houver trabalho. Uma tabela liga cada host à sua fila. São 3 filas por download simultâneo (3.1);
  - **um heap** com cada fila de trás e o horário em que o host dela pode ser visitado de novo;
  - **pedir uma URL:** o fetcher tira a raiz do heap, esperando se o horário ainda não chegou, e recebe a primeira URL daquela fila;
  - **devolver:** o fetcher informa quanto o download levou. O próximo horário do host é agora mais `max(10 × duração, crawl-delay se respeitado, intervalo mínimo)` (3.1);
  - **reabastecer:** quando uma fila de trás esvazia, ela recebe URLs das filas da frente, escolhidas ao acaso com preferência pelas mais prioritárias. A URL de um host que já tem fila vai para a fila dele.
- **Durabilidade:**
  - a tabela de URLs continua a fonte da verdade, com o estado de cada URL. As filas em memória guardam poucas URLs de cada host e são recarregadas do banco;
  - ao reiniciar, a fronteira se reconstrói a partir das URLs pendentes. Uma URL entregue e não devolvida volta depois de um prazo, como no visibility timeout;
  - o Mercator guarda as filas em disco, com só a cabeça e a cauda em memória (3.1), e faz checkpoint de 1 a 4 vezes por dia (seção 3). Comparar no `NOTES.md`.
- **Mostrar:**
  - **o desperdício some:** recebimentos por página e páginas por segundo contra a Etapa 3, com zero violações;
  - **a politeness fraca:** só com "um download por host de cada vez", sem a espera, a web simulada mostra o host gigante recebendo uma requisição atrás da outra. Foi isso que gerou reclamações ao Mercator (3.1);
  - **o host gigante:** a duração do crawl contra o tamanho do maior host e o intervalo. Com o orçamento de 30 min, ele não termina. Comparar a cobertura sem e com um orçamento de páginas por host;
  - **filas de trás:** páginas por segundo com 1, 3 e 10 filas por download simultâneo.

**Etapa 5 — URLs repetidas, páginas duplicadas e armadilhas** (00:50:36 – 00:59:42; Manku et al.)
- **Normalização de URL** (RFC 3986, seção 6), implementada à mão:
  - o link relativo vira absoluto;
  - esquema e host em minúsculas, porta padrão e fragmento removidos, `.` e `..` resolvidos, percent-encoding normalizado;
  - os parâmetros de rastreamento (`utm_*` e uma lista configurável) saem;
  - a barra final fica: `/a` e `/a/` podem ser páginas diferentes, e a web simulada tem os dois casos.
- **Cópia exata:**
  - o parser calcula o hash do texto extraído, não do HTML (00:53:25). O mesmo texto com outro layout ou outra data no HTML é a mesma página para o treino;
  - a tabela de hashes tem o hash como chave, e o insert condicional decide quem chegou primeiro;
  - a cópia não é guardada, e os links dela não são seguidos (Manku et al., seção 1).
- **O teste do vídeo, para comparar:** consultar e depois gravar, com um índice atualizado de forma assíncrona como o do DynamoDB (simulado com um atraso configurável). Contar as cópias que passam.
- **Quase-cópia:**
  - simhash de 64 bits implementado à mão sobre o texto, com shingles de palavras como atributos. Duas páginas são quase iguais se os fingerprints diferem em até k bits, k = 3 por padrão (4.1);
  - a busca usa 4 tabelas. Os 64 bits são divididos em 4 blocos de 16, e cada tabela é ordenada por um bloco. Dois fingerprints com até 3 bits de diferença têm pelo menos um bloco igual (3.1, exemplo 3.1);
  - comparar com a força bruta.
- **Filtro de Bloom** implementado à mão, com tamanho e número de hashes calculados para a taxa de falso positivo pedida. Ele substitui a tabela de hashes num experimento, para medir a memória contra as páginas perdidas (00:55:59).
- **Armadilhas:** profundidade máxima 20 (00:59:01), orçamento de páginas por host e limite de tamanho da URL. A web simulada tem duas:
  - **o calendário:** funda, com um link por página;
  - **o id de sessão:** larga, com cada página repetindo os links com um id novo.
- **Páginas grandes** (01:02:30): o fetcher para de ler depois de 2 MB, mesmo sem `Content-Length` (resposta em chunks), e descarta pelo `Content-Type` o que não é `text/html`.
- **Mostrar:**
  - os downloads repetidos sem e com normalização;
  - **cópia exata:** as cópias guardadas com o hash do HTML e com o hash do texto, contra a verdade da web simulada;
  - **quase-cópia:** precisão e revocação do simhash para k de 0 a 6, contra os grupos da web simulada. O artigo achou ~0,75 nas duas com k = 3;
  - **memória:** bytes por página do conjunto de hashes, do simhash e do Bloom com 1% e 0,1%, e as páginas perdidas por falso positivo;
  - **armadilhas:** páginas gastas em cada armadilha só com a profundidade, só com o orçamento por host e com os dois. A profundidade sozinha não segura o id de sessão.

**Etapa 6 — A conta certa, o DNS e os hosts divididos entre nós** (00:43:20 – 00:50:36; Mercator, seção 3 e 3.3)
- **A conta com teste** (00:44:32): medir as páginas por segundo de um nó na web simulada e refazer a estimativa com o HTML real, as conexões abertas e o host gigante.
- **Fetcher assíncrono:** N downloads em andamento por nó, com limite. Medir as páginas por segundo para cada N (lei de Little).
- **DNS** (00:48:28): o DNS simulado tem latência com cauda longa, limite de consultas por segundo por cliente e TTL por registro. Três versões:
  - **bloqueante:** uma consulta de cada vez por processo, como o `gethostbyname` sincronizado do Mercator (3.3);
  - **cache:** respeita o TTL do registro e guarda também as respostas negativas, por pouco tempo;
  - **paralelo:** várias consultas em andamento, e vários resolvedores em rodízio quando o limite de um só não basta (00:49:25).
- **Hosts divididos entre nós** (Mercator, seção 3):
  - cada nó é dono dos hosts que o consistent hashing do EC-05 lhe dá. Ele roda a fronteira, os fetchers, os parsers e os caches de robots.txt e de DNS desses hosts;
  - os links para hosts de outro nó vão ao dono em lote;
  - o Redis da Etapa 3 sai: o ritmo de um host só é decidido por um nó.
- **Parsers que escalam pela fila** (00:47:54): um script sobe e desce parsers pelo tamanho da fila de parsing de cada nó.
- **Troca de dono:** quando um nó entra ou sai, ~1/N dos hosts mudam de dono. O dono novo espera o prazo de entrega de URL antes de começar o host, para não visitar junto com o antigo.
- **Mostrar:**
  - **a conta:** páginas por segundo, banda e conexões abertas por nó, contra a estimativa do vídeo;
  - **DNS:** a fração do tempo de download gasta em DNS nas três versões. No Mercator, ela caiu de 70% para 14%;
  - **escala:** páginas por segundo com 1, 2 e 4 nós, a fração de links que fica no próprio nó e as mensagens entre nós;
  - **troca de dono:** as violações de politeness ao adicionar e remover um nó no meio do crawl, sem e com a espera.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa. O casamento de regras do robots.txt é testado com os exemplos da RFC 9309 (seção 5).
- [ ] Nenhum teste acessa a internet real (RNF-06): um teste confere que um nome fora de `.web.test` é recusado.
- [ ] Etapa 1: o `NOTES.md` traz os downloads por URL com 1 e 4 workers, as URLs perdidas numa queda, os bytes para reprocessar e as violações de politeness.
- [ ] Etapa 2: 20 quedas aleatórias sem URL perdida nem página faltando, as tentativas com backoff exponencial, e o reprocessamento sem nenhum download.
- [ ] Etapa 3: zero violações, e o host com robots.txt em 503 não recebe requisição de página. O `NOTES.md` traz os recebimentos por página na web com o host gigante.
- [ ] Etapa 4: zero violações, recebimentos por página abaixo de 1,1 (RNF-03) e mais páginas por segundo que na Etapa 3. O `NOTES.md` traz a duração do crawl contra o tamanho do maior host.
- [ ] Etapa 5: sem quedas, nenhuma URL normalizada baixada duas vezes e nenhuma cópia exata guardada, e as armadilhas param pelo orçamento por host. O `NOTES.md` traz a precisão e a revocação por k e a memória de cada estrutura.
- [ ] Etapa 6: as páginas por segundo cumprem o RNF-05, e a troca de dono não gera violações com a espera.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Linha de base:** downloads por URL, URLs perdidas e bytes para reprocessar, com 1 e 4 workers (Etapa 1) e com o pipeline (Etapa 2).
2. **Retries:** tentativas no tempo para um host que volta depois de 2 min, com timeout fixo, com backoff e com backoff e jitter.
3. **Download lento:** downloads repetidos com visibility timeout de 1, 3 e 10 s, sem e com heartbeat.
4. **Politeness:** violações nas Etapas 1 a 4; recebimentos por página e páginas por segundo nas Etapas 3 e 4, sem e com jitter.
5. **O host gigante:** duração do crawl por expoente de Zipf (0,8, 1 e 1,2) e por intervalo (100, 200 e 500 ms); cobertura no orçamento sem e com limite por host.
6. **Filas de trás:** páginas por segundo com 1, 3 e 10 filas por download simultâneo, e com a espera de 1, 5 e 10 vezes a duração.
7. **Duplicatas:**
   - downloads repetidos sem e com normalização;
   - cópias guardadas com o hash do HTML, com o hash do texto e com o simhash;
   - precisão e revocação por k;
   - memória e páginas perdidas de cada estrutura.
8. **Armadilhas:** páginas gastas em cada armadilha com cada defesa.
9. **DNS:** fração do tempo em DNS e páginas por segundo com o resolvedor bloqueante, com cache e paralelo; com 1 e 2 resolvedores quando o limite por cliente aperta.
10. **Escala:** páginas por segundo com 1, 2 e 4 nós, links locais e mensagens entre nós; violações na troca de dono.

## Perguntas para reflexão
- Por que separar baixar de processar (00:21:13)? O que cada estágio pode repetir de graça?
- Com at-least-once, uma página pode ser baixada duas vezes. O que garante que ela não aparece duas vezes no resultado?
- O visibility timeout serve para duas coisas: devolver a mensagem de quem caiu e adiar a próxima tentativa. Onde as duas entram em conflito?
- Uma janela deslizante limita quantas requisições começam por intervalo. Por que isso não garante uma requisição de cada vez por host?
- Por que o Mercator espera 10 vezes a duração do último download, em vez de um intervalo fixo? O que acontece com um servidor que começa a ficar lento?
- O maior host limita a duração do crawl, com qualquer número de máquinas. O que você negociaria: cobertura, prazo ou ritmo?
- Um 503 no robots.txt proíbe o site inteiro (RFC 9309). Por que tão conservador, se um 404 libera tudo?
- Com o filtro de Bloom, quem perceberia as páginas perdidas por falso positivo, e se importaria?
- Para treinar um modelo, por que tirar as quase-cópias, e não só as cópias exatas? Quando uma quase-cópia deveria ficar?
- Dividir os hosts entre nós tira o Redis do caminho. O que se perde? E o que acontece com um host de milhões de páginas?
- Se o crawl fosse contínuo, para um buscador (01:02:57), o que mudaria na fronteira?

## Fora de escopo
- A internet real: o laboratório só visita a web simulada.
- Conteúdo gerado por JavaScript, com navegador headless (01:01:35; só discutir).
- Crawl contínuo e frescor, com prioridade pelo histórico de mudanças de cada página, como no Mercator (seção 3; só discutir).
- Sitemaps (RFC 9309, 2.2.4; só discutir).
- Qualidade do texto para treino: remoção de menus e rodapés, idioma e filtros de conteúdo. A extração do texto usa uma biblioteca de HTML pronta.
- Tokenização e treino (00:05:29).
- O eliminador de URLs em disco com merge ordenado do Mercator (3.2; só discutir).
- Monitoramento com ferramentas prontas (01:02:06): aqui são os contadores do `/metrics`.
