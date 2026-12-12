# Estudos de Caso — System Design

Repositório para praticar system design implementando sistemas reais, um estudo de caso (EC) por vez.
Cada EC fica em seu próprio arquivo em `estudos-de-caso/` e foi escrito para ser entregue a um code agent: requisitos objetivos, etapas incrementais e critérios de aceite verificáveis.

- **Fontes:**
  - Vídeo 1 (EC-01 a EC-04): [System Design Interview Prep for Beginners (Full Course)](https://www.youtube.com/watch?v=oz5c88cO5P8) — YouTube, ~2h45
  - Vídeo 2 (EC-05 a EC-09): [System Design Course – APIs, Databases, Caching, CDNs, Load Balancing & Production Infra](https://www.youtube.com/watch?v=C842vFY5kRo) — freeCodeCamp, ~2h05. Apesar do título, cobre escala e load balancing, design de APIs, protocolos, autenticação, autorização e segurança. Cache, CDN e bancos em profundidade ficam para outras partes do curso, fora deste vídeo.
  - Vídeo 3 (EC-10 a EC-12): [Design Software Systems Like a Senior Engineer – Complete Course](https://www.youtube.com/watch?v=soTfFFIQQ8U) — freeCodeCamp, ~3h17. Abre com um framework de entrevista (resumido em Fundamentos) e depois desenha três sistemas do zero: streaming de música, reserva de hotel e mensageiro.
  - Vídeo 4 (EC-13): [System Design for Beginners (2026)](https://www.youtube.com/watch?v=SE2KF-vxvS0) — KodeKloud, ~1h25. Um único app de fotos cresce de um servidor até réplicas e shards, e cada componente entra quando um problema pede. Traz labs próprios (load balancer, índice, cache, réplica), que o EC-13 transforma em etapas.
  - Vídeos 5 e 6 (EC-14 e EC-15): [Design Ticketmaster](https://www.youtube.com/watch?v=fhdPyoO6aXI) (~59 min) e [Design Uber](https://www.youtube.com/watch?v=lsKU38RKQSo) (~1h03) — Hello Interview. Breakdowns de entrevista com um ex-staff engineer da Meta: um sistema por vídeo, seguindo o roteiro do canal (resumido em Fundamentos).
  - Vídeo 7 (EC-16 a EC-18): [System Design Architecture Patterns Full Course in 2 Hours](https://www.youtube.com/watch?v=TnoW2ZrzUWI) — Cloud X Berry, ~2h05. Uma loja online fictícia atravessa cinco módulos de padrões: estrutura, entrada e comunicação, mensagens confiáveis, falhas e dados entre serviços. Cada padrão entra depois que a solução simples quebra, com o custo dito. Canal pequeno e vídeo recente. As contas conferem; os ECs apontam uma contradição (qual módulo carrega a loja) e o que o vídeo deixa de fora.
  - Vídeo 8 (EC-19 a EC-21): [Distributed Systems lecture series](https://www.youtube.com/playlist?list=PLeKd45zvjcDFUEv_ohr_HdUFe97RItdiB) — Martin Kleppmann (Universidade de Cambridge), 23 aulas curtas, ~7h. É a segunda metade do curso de sistemas concorrentes e distribuídos de Cambridge: modelos de sistema, tempo físico e lógico, broadcast, replicação, consenso (Raft), consistência e dois casos reais (edição colaborativa e Spanner). As aulas não desenham sistemas: ensinam algoritmos com pseudocódigo, e os ECs os transformam em três sistemas. As contas conferem. Dois pontos divergem de fontes primárias: a regra de commit do Raft dita na aula não tem a checagem de termo que as notas do curso trazem, e a espera no commit do Spanner é de ~8 ms em média, não 4 ms.
  - Vídeos 9 a 11 (EC-22 a EC-24): [Kafka System Design Deep Dive](https://www.youtube.com/watch?v=DU8o-OTeoCc) (~44 min), [Design an Ad Click Aggregator](https://www.youtube.com/watch?v=Zcv_899yqhI) (~1h02) e [Top-K System Design](https://www.youtube.com/watch?v=y-tA2NW4LNY) (~1h32) — Hello Interview. O primeiro explica uma tecnologia; os outros dois desenham sistemas de streaming que a usam. As contas de escala conferem. Os ECs corrigem padrões do Kafka citados errado (retenção por tamanho, fator de replicação, `acks`), o checkpoint dispensado no agregador, o desenho final que o vídeo diz não ser Lambda e o descarte de eventos atrasados num sistema que prometeu resultado exato.
  - Vídeos 12 a 14 (EC-25 e EC-26): [SWIM – Protocol to Build a Cluster](https://www.youtube.com/watch?v=0bAJ4iNnf5M) (~41 min, Vladislav Shpilevoy, do Tarantool, no FOSDEM 2020), [Raft lecture (Raft user study)](https://www.youtube.com/watch?v=YbZ3zDzDnrw) (~58 min, John Ousterhout) e [MIT 6.824, Lecture 7: Fault Tolerance: Raft (2)](https://www.youtube.com/watch?v=4r8Mz3MMivY) (~1h18, primavera de 2020). O primeiro descreve um protocolo de membership por gossip e as extensões que a produção pediu. Os outros dois são aulas de Raft, das quais interessam a troca de membros e o snapshot, o que o EC-20 deixou de fora. As contas conferem. Os ECs corrigem três pontos:
    - a ordem da suspeita no SWIM: na palestra, o nó é declarado morto sem prazo para se defender;
    - a afirmação de que toda troca de configuração precisa de duas fases: trocar um servidor por vez dispensa a fase intermediária, ao custo de um bug achado em 2015;
    - o que a aula de Raft deixa de fora: o nó novo vazio e o nó removido que derruba o líder.

    A legenda automática do vídeo do FOSDEM sai em russo. A transcrição veio de uma recópia com os mesmos tempos.
  - Vídeos 15 a 17 (EC-27 e EC-28): [L6: Byzantine Fault Tolerance](https://www.youtube.com/watch?v=_e4wNoTV3Gw) (~27 min, aula introdutória de um curso de sistemas distribuídos, 2016), [Practical Byzantine Fault Tolerance](https://www.youtube.com/watch?v=Uj638eFIWg8) (~56 min, Barbara Liskov no colóquio de EECS do MIT de 2001) e [Byzantine Fault Tolerance for Peer-to-Peer Collaboration Software](https://www.youtube.com/watch?v=VKHBRU3cKXw) (~46 min, Martin Kleppmann, 2023). O primeiro apresenta o problema dos generais bizantinos. O segundo apresenta o PBFT, replicação que tolera réplicas que mentem. O terceiro trata de colaboração entre pares sem consenso e sem confiança. As contas conferem. Os ECs corrigem cinco pontos:
    - a escolha do primário no PBFT, que é v mod n, e não o que a palestra diz;
    - "criptografado", onde o PBFT só autentica com MACs e não dá privacidade;
    - quem junta 2f + 1 respostas na execução otimista: o cliente, não o primário;
    - as assinaturas, que o vídeo 15 deixa para outros artigos e que o próprio artigo de 1982 já usa, para qualquer número de traidores;
    - a sincronia, de que o algoritmo do vídeo 15 depende sem que o vídeo diga.

    A palestra do Kleppmann omite o resultado central do artigo em que se baseia: sem consenso, não há limite para o número de pares mentirosos. Os artigos do PBFT vêm de cópias da Microsoft Research, porque o servidor do MIT que os hospeda recusava conexões.
  - Vídeos 18 a 21 (EC-29): [Event Sourcing](https://www.youtube.com/watch?v=8JKjvY4etTY) (~54 min, Greg Young no GOTO Aarhus 2014), [Event Sourcing](https://www.youtube.com/watch?v=ck7t592bvBg) (~28 min, Martin Fowler no YOW! 2016), [Event Sourcing: the bad parts](https://www.youtube.com/watch?v=K4bj31fJGFk) (~42 min, Greg Young no CodeCrafts 2022) e [Event Sourcing: aprenda a construir sistemas que vão além do CRUD](https://www.youtube.com/watch?v=jzMghF8n26E) (~35 min, Renato Augusto, 2026, em português). Os quatro tratam da mesma ideia: guardar os eventos como fonte da verdade e derivar o estado deles. O EC confere as palestras no CQRS Documents (2010) e no livro de versionamento do Greg Young, nos artigos do Fowler sobre event sourcing e sobre a LMAX e na proposta de append condicional do Kafka. Corrige seis pontos:
    - o vídeo 21 diz que um banco relacional exigiria uma tabela por tipo de operação e que é preciso o EventStoreDB ou o Kafka. Uma tabela com o tipo e o conteúdo do evento basta;
    - o Kafka como event store: ele não grava condicionado à versão de um stream, e a proposta para isso está em discussão desde 2015;
    - o snapshot "configurado no banco, dentro do event store": é a aplicação que o grava, numa tabela à parte e com a versão, e ele é opcional;
    - o replay que "corrige o passado": o passado não muda, e a correção entra como eventos novos;
    - "o único modelo que não perde informação" (vídeo 18): não perde o que entrou no evento;
    - "o log de transações do banco já é event sourcing" (vídeo 18): o banco recicla o log depois do checkpoint.

    O vídeo 21 resolve o Pix duplo sem a versão esperada, que só aparece no documento de 2010. E o documento omite que uma coluna autoincremental não segue a ordem de commit, o que faz uma projeção pular eventos.
  - Vídeo 22 (EC-30): [Zanzibar: Google's Consistent, Global Authorization System](https://www.youtube.com/watch?v=mstZT431AeQ) (~21 min, Ramón Cáceres no USENIX ATC '19). A palestra resume o artigo de mesmo nome, e o EC se apoia nos dois. As contas conferem. O EC corrige um ponto: a palestra diz que todo pedido interno é duplicado e que vale a primeira resposta. O artigo só duplica as leituras ao banco e ao índice, e só depois que a primeira demora. Entre os servidores do Zanzibar não duplica nada, porque copiar as checagens caras pioraria a latência.

    A palestra também omite:
    - o primeiro exemplo do "novo inimigo", resolvido pelo snapshot único e não pelo token;
    - as regras de reescrita, que dão a flexibilidade do modelo;
    - a dependência do protocolo em relação ao app, que precisa guardar e mandar o token.

    O artigo, por sua vez, não diz como trata grupos em ciclo.
  - Vídeo 23 (EC-31): [Design a Web Crawler](https://www.youtube.com/watch?v=krsuaUp__pM) (~65 min, Hello Interview, 2024). Um crawler coleta o texto de 10 bilhões de páginas em 5 dias para treinar um LLM, com o roteiro de infraestrutura dos vídeos 10 e 11. O EC confere o vídeo na RFC 9309 (robots.txt), na documentação da AWS e do Kafka, no Web Almanac 2024, no Common Crawl, no relatório do Mercator (Najork e Heydon, 2001) e no artigo de quase-duplicatas do Google (Manku et al., 2007). Corrige cinco pontos:
    - o SQS não faz backoff exponencial sozinho: o consumidor muda o visibility timeout de cada mensagem;
    - o padrão da retenção do Kafka por tamanho é sem limite, não 10 GB;
    - 2 MB é o peso da página inteira. O HTML tem ~33 kB na mediana, e a banda deixa de ser o gargalo;
    - a conta das máquinas arredonda 7.500 para 10 mil páginas por segundo e 86.400 para 100 mil segundos, e a folga cai de 2 para 1,3 vez;
    - o robots.txt padronizado não define ritmo, e "1 requisição por segundo" não é padrão de nada.

    O vídeo cita o agendador e o deixa de fora: é a fronteira do Mercator, com uma fila por host. Também omite os erros do robots.txt, a normalização de URL, a corrida no "já existe?", as quase-duplicatas e o DNS bloqueante. A versão escrita do Hello Interview já corrige o SQS e usa 8 máquinas de 200 Gbps.
  - Vídeo 24 (EC-32): [Design Dropbox or Google Drive](https://www.youtube.com/watch?v=_UZ1ngy-kOI) (~58 min, Hello Interview, 2024). Upload, download e sync de uma pasta entre dispositivos, com arquivos de até 50 GB. O EC confere o vídeo na documentação da AWS (S3, API Gateway e DynamoDB) e do Dropbox (API, central de ajuda e os posts sobre o Nucleus, o motor de sync reescrito), no LBFS (Muthitacharoen et al., 2001) e nos slides do "Inside Dropbox" (Drago et al., 2012). Corrige cinco pontos:
    - partes fixas de 5 MB não cabem nas 10.000 partes do S3 para 50 GiB: a parte cresce com o arquivo;
    - o multipart do S3 e os blocos com o hash como nome são desenhos diferentes, e só o segundo dá delta sync e deduplicação;
    - a lista de 10.000 chunks não cabe nos 400 KB de um item do DynamoDB;
    - o long polling serve justamente quando não se sabe quando a mudança vem, e é o que a API do Dropbox usa;
    - um cursor guardado na pasta não serve para dois dispositivos: ele é por dispositivo e fica com o cliente.

    A notificação por parte do multipart, que o vídeo diz não existir, passou a existir em 2026. O vídeo também omite os conflitos entre edições offline, o último estado sincronizado (as três árvores do Nucleus), o arquivo apagado e o commit atrasado que o polling por `updated_at` perde, o corte pelo conteúdo, mover e renomear, os arquivos pequenos e o teste aleatório. A versão escrita do Hello Interview usa WebSocket ou SSE e escolhe last write wins nos conflitos.
  - Vídeo 25 (EC-33): [Distributed Job Scheduler](https://www.youtube.com/watch?v=pzDwYHRzEnk) (~30 min, Jordan, canal Jordan has no life, 2024). Jobs agendados por cron e em DAGs, distribuídos entre executores, com retries. O EC confere o vídeo na documentação do PostgreSQL, do MySQL, do MongoDB, do Kubernetes (CronJob), do Airflow e do Jenkins, no cron(8) do Debian, no capítulo de MLFQ do OSTEP e no texto de Kleppmann sobre travas distribuídas (2016). Corrige seis pontos:
    - ler a tabela não trava as escritas (MVCC). A disputa é entre agendadores que pegam as mesmas linhas, e a resposta é `SKIP LOCKED`;
    - no MLFQ, o job que estoura a cota desce de prioridade, e o sistema operacional não joga fora o que ele já fez;
    - "milhões por dia" são ~116 por segundo, e os "bilhões" são o histórico de um ano;
    - 2PC não faz um binário qualquer rodar uma vez só: o efeito dele não entra na transação;
    - a trava com prazo tem saída, o fencing token;
    - o executor que só agenda a próxima ocorrência depois de um sucesso para o cron na primeira falha.

    O vídeo também omite o pico do minuto zero, as execuções perdidas, o heartbeat do job longo, o limite de tentativas, o fuso e o horário de verão, e as regras de disparo do DAG. O Kafka, que o vídeo descarta pela partição presa, ganhou filas (share groups) prontas para produção em 2026.
  - Vídeo 26 (EC-34): [Lecture 9: More Replication, CRAQ](https://www.youtube.com/watch?v=IXHzbCuADt0) (~78 min, MIT 6.824, primavera de 2020, Robert Morris). A aula termina o ZooKeeper (API, mini-transações, locks com e sem efeito manada) e apresenta a replicação em cadeia com um gerente de configuração. Acaba antes de mostrar o mecanismo do CRAQ. O EC confere a aula nos artigos do CRAQ (Terrace e Freedman, 2009), da replicação em cadeia (van Renesse e Schneider, 2004) e do ZooKeeper (Hunt et al., 2010), e na tese do Ongaro (2014). Corrige dois pontos:
    - a aula diz que não importa se o nó que o gerente tirou da cadeia está morto ou não. Importa: vivo e isolado, ele responde com dado velho a quem ainda tem a configuração antiga. O artigo da cadeia evita o caso supondo fail-stop, e a saída real é um lease;
    - no Raft, os seguidores também podem responder leituras, pedindo ao líder o readIndex (tese, §6.4). É o truque da consulta de versão do CRAQ.

    A aula também omite:
    - como o CRAQ funciona (versões limpas e sujas);
    - que o ganho de leitura cai de ~3× para ~2× com escrita pesada;
    - que a latência de escrita cresce com a cadeia;
    - que t nós aguentam t − 1 quedas;
    - a lista `Sent` do reenvio;
    - o test-and-set na cadeia;
    - o dono do lock que acorda depois de perdê-lo.
  - Vídeos 27 e 28 (EC-35): duas palestras do AWS re:Invent sobre o mesmo serviço em várias regiões. A primeira é [Best practices for creating multi-Region architectures on AWS](https://www.youtube.com/watch?v=CbkqQznZS9Y) (~55 min, 2024, com o caso da Samsung Account), sobre estratégias e decisão de failover. A segunda é [How Netflix Leverages Multiple Regions to Increase Availability](https://www.youtube.com/watch?v=hAyA86QGRnI) (~29 min, 2013), sobre o Isthmus e o ativo-ativo com Cassandra. O EC confere as duas nos relatórios de incidentes da AWS (2012 e 2025), no whitepaper AWS Fault Isolation Boundaries, na documentação do ARC, das global tables e do Cassandra, e no artigo do memcache do Facebook (2013). Na palestra da AWS não achei erro de fato. Na da Netflix, corrige três pontos:
    - na queda do ELB no Natal de 2012, a AWS desligou de propósito os fluxos do plano de controle, inclusive o de escalar. Não foi sobrecarga;
    - a conexão persistente entre regiões tira o handshake, não a distância: Virgínia–Oregon custa pelo menos ~35 ms de ida e volta;
    - o teste dos 500 ms mede a defasagem com a rede sã, não prova nada sobre a partição que o desenho promete aguentar.

    Depois das palestras, o Route 53 ganhou um plano de controle reserva fora de us-east-1, as global tables ganharam um modo forte entre 3 regiões, e a queda de us-east-1 em outubro de 2025 mostrou dependências entre regiões. As duas palestras omitem:
    - o conflito de escrita e o dado que não pode ser eventual, como o e-mail único;
    - o RPO;
    - a invalidação de cache que chega antes do dado;
    - a demora do DNS;
    - a folga de capacidade;
    - como saber que é seguro voltar.
- **Stack:** Java 25 e Spring Boot 4.2 (Maven) no backend; Angular 22 só nos ECs com navegador no desenho (EC-06, EC-07, EC-08, EC-09, EC-12, EC-14 e EC-21); JUnit 5 com Testcontainers, Playwright e k6 nos testes. As regras de uso, as pastas e o esquema de portas estão no `CLAUDE.md`.
- **Infra local:** Docker + docker-compose

---

## Como usar

1. Leia a seção **Fundamentos** abaixo uma vez.
2. Escolha um EC no índice (dentro de cada trilha, siga a ordem: a dificuldade cresce e os conceitos se acumulam).
3. Peça ao agent: `Implemente a Etapa 1 do EC-01`.
4. Ao terminar cada etapa, leia o `NOTES.md` gerado, rode os experimentos e responda às perguntas de reflexão antes de ir para a próxima.
5. Assista ao trecho do vídeo indicado no EC depois de implementar a Etapa 1: o problema que você sentiu na prática é o que o vídeo resolve em seguida.
6. Para adicionar um EC, copie `estudos-de-caso/_template.md` e inclua uma linha no índice.

### Estrutura

```
├── CLAUDE.md            regras e convenções para o code agent
├── README.md            este arquivo: índice, status e fundamentos
├── estudos-de-caso/     um arquivo de requisitos por EC + _template.md
└── implementations/     código, um diretório por EC e uma subpasta por etapa
    └── EC-XX-<slug>/
        └── etapa-N/     docker-compose.yml, NOTES.md, backend/, frontend/ (só ECs com navegador), load/
```

---

## Índice

O status fica só aqui. Legenda: ⬜ não iniciado · 🟨 em andamento · ✅ concluído

### Trilha 1 — estudos de caso (vídeo 1)

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-01](estudos-de-caso/EC-01-encurtador-url.md) | Encurtador de URL | IDs únicos, base62, cache-aside, hot key, 301 vs 302 | Iniciante | 🟨 |
| [EC-02](estudos-de-caso/EC-02-rate-limiter.md) | Rate limiter | token bucket, janelas, estado compartilhado, operação atômica, fail-open/closed | Iniciante/intermediário | ⬜ |
| [EC-03](estudos-de-caso/EC-03-notificacoes.md) | Sistema de notificações | processamento assíncrono, filas, fan-out, backoff, DLQ, idempotência, outbox | Intermediário | ⬜ |
| [EC-04](estudos-de-caso/EC-04-news-feed.md) | News feed | fan-out on read vs on write, cache de feed, outbox, modelo híbrido | Intermediário/avançado | ⬜ |

### Trilha 2 — fundamentos de infraestrutura e APIs (vídeo 2)

Pode ser feita antes ou em paralelo à trilha 1. O EC-05 abre a caixa-preta do load balancer que o EC-01 (Etapa 4) e o EC-02 (Etapa 3) usam prontos.

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-05](estudos-de-caso/EC-05-load-balancer.md) | Load balancer | escala vertical vs horizontal, algoritmos de balanceamento, consistent hashing, health check, SPOF | Iniciante | ⬜ |
| [EC-06](estudos-de-caso/EC-06-api-catalogo-rest-graphql.md) | API de catálogo (REST e GraphQL) | modelagem REST, idempotência, paginação por cursor, ETag, versionamento, GraphQL, N+1 | Iniciante/intermediário | ⬜ |
| [EC-07](estudos-de-caso/EC-07-chat-tempo-real.md) | Chat em tempo real | polling vs WebSocket, reconexão sem perda, pub/sub entre servidores, TCP vs UDP | Intermediário | ⬜ |
| [EC-08](estudos-de-caso/EC-08-autenticacao-autorizacao.md) | Autenticação e autorização | sessão vs JWT, refresh token, revogação, API keys, OAuth 2.0, OIDC, RBAC/ABAC/ACL | Intermediário | ⬜ |
| [EC-09](estudos-de-caso/EC-09-seguranca-api.md) | Segurança de API | injeção, XSS, CSRF, CORS, WAF, rede privada, rate limiting em camadas | Iniciante/intermediário | ⬜ |

### Trilha 3 — sistemas completos (vídeo 3)

Cada EC junta, num sistema inteiro, vários conceitos das trilhas anteriores. O EC-12 pressupõe o EC-07. O EC-10 e o EC-11 podem ser feitos sozinhos, mas reaproveitam ideias já vistas (cache-aside, consistent hashing, idempotência).

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-10](estudos-de-caso/EC-10-streaming-musica.md) | Streaming de música (tipo Spotify) | object storage, URL assinada, `Range`, CDN com LRU, invalidação, réplicas de leitura, read-your-writes | Intermediário | ⬜ |
| [EC-11](estudos-de-caso/EC-11-reserva-hotel.md) | Reserva de hotel (tipo Booking.com) | double booking, isolamento, `FOR UPDATE`, idempotência, pagamento fora da transação, cache de disponibilidade, Elasticsearch + CDC, sharding | Intermediário/avançado | ⬜ |
| [EC-12](estudos-de-caso/EC-12-mensageiro.md) | Mensageiro (tipo WhatsApp) | entrega offline, recibos, registro de conexões, service discovery, grupos, vários dispositivos, Kafka + gravação em lote, modo degradado, criptografia ponta a ponta | Avançado | ⬜ |

### Trilha 4 — um sistema que cresce (vídeo 4)

A porta de entrada mais suave do repositório, que pode ser feita antes de todas as outras: um só app passa por quase todos os fundamentos, e cada peça entra quando um número medido pede. As peças que outros ECs aprofundam entram aqui na versão mínima: o balanceador (EC-05), as sessões (EC-08), o read-your-writes (EC-10) e o feed com fan-out on write (EC-04). O que é novo: índices, stampede e corrida na invalidação do cache, failover e backup (o ponto único de falha do banco, que o EC-05 deixa de fora) e hot shard.

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-13](estudos-de-caso/EC-13-app-de-fotos.md) | App de fotos (tipo Instagram) | monólito num servidor, índice composto e seu custo na escrita, app sem estado, sticky sessions, TTL vs invalidação, cache stampede, réplicas, failover, backup e PITR, sharding, hot shard | Iniciante/intermediário | ⬜ |

### Trilha 5 — recurso escasso sob pico (vídeos 5 e 6)

O mesmo problema em dois sistemas: um recurso que só pode ir para uma pessoa (um assento, um motorista), segurado por alguns minutos ou segundos, enquanto milhares de pessoas o disputam ao mesmo tempo. Nos dois, o lock com TTL no Redis coordena, e o update condicional no banco garante. São os dois problemas que o vídeo 1 citava sem resolver. Pressupõem o EC-11 (update condicional e reserva pendente) e o EC-07 (tempo real).

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-14](estudos-de-caso/EC-14-venda-de-ingressos.md) | Venda de ingressos (tipo Ticketmaster) | reserva com TTL, lock distribuído, update condicional como garantia, autorizar e capturar, webhook, SSE com agregação, fila virtual, controle de admissão | Intermediário | ⬜ |
| [EC-15](estudos-de-caso/EC-15-corridas-por-app.md) | Corridas por app (tipo Uber) | estado efêmero, escrita de alta frequência, R-tree, quad tree, geohash, matching com janela de oferta, lock com TTL, fila por região, oferta vs demanda | Intermediário/avançado | ⬜ |

### Trilha 6 — padrões de arquitetura numa loja (vídeo 7)

Uma loja que vira serviços, e os padrões que a rede passa a exigir. O EC-16 vem primeiro. O EC-17 e o EC-18 partem dele e podem ser feitos em qualquer ordem. Pressupõem o EC-03 (filas, DLQ, outbox) e o EC-11 (idempotência, update condicional e reconciliação). O rate limit do curso é o do EC-02 e o cache é o do EC-13: os dois entram prontos.

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-16](estudos-de-caso/EC-16-monolito-modular-e-servicos.md) | Loja online: do monólito modular aos serviços | arquitetura hexagonal (portas e adaptadores), monólito modular, extração de serviço por motivo medido, custo da rede, API gateway, agregação, BFF, síncrono vs evento, pub/sub | Intermediário | ⬜ |
| [EC-17](estudos-de-caso/EC-17-checkout-resiliente.md) | Checkout resiliente | lei de Little, falha em cascata, timeouts e deadline, retry com backoff e jitter, timeout ambíguo e reconciliação, circuit breaker, bulkhead, degradação graciosa, correlation ID | Intermediário | ⬜ |
| [EC-18](estudos-de-caso/EC-18-pedido-distribuido.md) | Pedido distribuído | outbox, consumidor idempotente, ordem por chave, DLQ com reprocessamento, 2PC e locks presos, saga (coreografia e orquestração), compensação, CQRS e projeção | Avançado | ⬜ |

### Trilha 7 — fundamentos de sistemas distribuídos (vídeo 8)

Três sistemas que implementam os algoritmos das aulas do Kleppmann, cada um com um verificador que prova a garantia em vez de supô-la. Comece pelo EC-19, que traz os relógios, o quórum e o verificador de linearizabilidade usado no EC-20. O EC-20 e o EC-21 vêm depois, em qualquer ordem. Pressupõem o EC-17 (timeouts e retries) e o EC-13 (réplicas com primário e failover). São mais teóricos que as outras trilhas: vale ler o pseudocódigo das [notas do curso](https://www.cl.cam.ac.uk/teaching/2122/ConcDisSys/dist-sys-notes.pdf) junto com cada aula.

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-19](estudos-de-caso/EC-19-chave-valor-replicado.md) | Chave-valor replicado sem líder (tipo Dynamo) | relógio de parede vs monotônico, skew, Lamport, vetor de versão, LWW vs irmãos, idempotência, tombstone, anti-entropia, quórum, read repair, linearizabilidade, ABD, CAP | Avançado | ⬜ |
| [EC-20](estudos-de-caso/EC-20-coordenacao-com-raft.md) | Serviço de coordenação com Raft (tipo etcd) | ordem total, replicação de máquina de estados, split brain, consenso, Raft (termos, eleição, log, regra de commit), fsync, leitura linearizável, compare-and-swap, fencing, 2PC tolerante a falhas, TrueTime | Avançado | ⬜ |
| [EC-21](estudos-de-caso/EC-21-editor-colaborativo.md) | Editor colaborativo offline (tipo Google Docs) | consistência eventual forte, CRDT por operação e por estado, broadcast confiável, gossip, broadcast causal, OT, posições fracionárias, entrelaçamento, RGA, tombstones | Avançado | ⬜ |

### Trilha 8 — streaming (vídeos 9 a 11)

Um log particionado e dois sistemas que contam eventos em cima dele. Faça na ordem: o EC-22 constrói o log, o EC-23 traz janelas, watermark e checkpoint, e o EC-24 usa tudo isso para ordenar bilhões de itens. Pressupõem o EC-03 (fila com ack e DLQ), o EC-12 (Kafka em uso) e o EC-18 (ordem por chave).

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-22](estudos-de-caso/EC-22-log-distribuido.md) | Log distribuído particionado (tipo Kafka) | segmentos e offsets, chave de partição, partição quente, grupo de consumidores, commit de offset, ISR, `acks`, high watermark, produtor idempotente, compactação, retenção | Avançado | ⬜ |
| [EC-23](estudos-de-caso/EC-23-agregador-de-cliques.md) | Agregador de cliques em anúncios | redirect com registro, agregação em lote vs stream, janela com watermark, upsert idempotente, checkpoint, agregação em dois níveis, deduplicação por impressão assinada, reconciliação, Lambda e Kappa | Avançado | ⬜ |
| [EC-24](estudos-de-caso/EC-24-top-k.md) | Top-K de vídeos mais vistos | pré-agregação por janela, índice ordenado, merge de top-K por shard, cache pré-computado, folga para recuperar, janela deslizante, eventos atrasados, count-min sketch | Avançado | ⬜ |

### Trilha 9 — cluster que muda (vídeos 12 a 14)

O que as trilhas 7 e 8 supunham fixo: o conjunto de nós. Faça o EC-25 primeiro. Ele constrói a visão de quem está no cluster, barata e fracamente consistente. O EC-26 troca os membros de um grupo Raft, onde a visão precisa ser única, e usa o detector do EC-25 para propor as trocas. Pressupõem o EC-19 (detector por timeout, anti-entropia e anel) e o EC-20 (Raft).

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-25](estudos-de-caso/EC-25-membership-por-gossip.md) | Membership por gossip (tipo memberlist, SWIM) | heartbeat de todos para todos, ping e ping indireto, round-robin, disseminação por infecção, suspeita, encarnação, anti-entropia, detecção de restart, saída voluntária, visão fracamente consistente, nó lento (Lifeguard) | Intermediário/avançado | ⬜ |
| [EC-26](estudos-de-caso/EC-26-raft-com-membros-que-mudam.md) | Grupo Raft que muda de membros (tipo etcd) | configuração no log, troca direta e duas maiorias, um servidor por vez, o bug de 2015 e o no-op, aprendiz e rodadas de alcance, snapshot e InstallSnapshot, transferência de liderança, servidor removido que atrapalha, troca automática, joint consensus | Avançado | ⬜ |

### Trilha 10 — falhas bizantinas (vídeos 15 a 17)

O que todas as trilhas anteriores supunham: um nó com defeito para, em vez de mentir. Os dois ECs respondem por lados opostos. O EC-27 mantém uma ordem única com consenso, que exige membros conhecidos e menos de um terço deles mentindo. O EC-28 dispensa o consenso e aceita qualquer número de mentirosos, mas só para operações que comutam sem quebrar invariantes. Faça na ordem: o EC-28 usa o diretório do EC-27 como PKI e, na Etapa 5, como serviço de consenso. Pressupõem o EC-20 (Raft e verificadores) e o EC-21 (CRDTs e entrega causal). O EC-26 ajuda na Etapa 5 do EC-27.

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-27](estudos-de-caso/EC-27-diretorio-de-chaves-bizantino.md) | Diretório de chaves que tolera réplicas que mentem (tipo PBFT) | traidor e equivocação, generais bizantinos, 3f + 1, OM(m) e SM(m), primário e visão, pre-prepare, prepare e commit, certificado de quórum, votação do cliente, MAC vs assinatura, checkpoint e watermarks, troca de visão, transferência de estado, recuperação proativa, janela de vulnerabilidade | Avançado | ⬜ |
| [EC-28](estudos-de-caso/EC-28-colaboracao-entre-pares-sem-confianca.md) | Documento entre pares que não confiam uns nos outros (tipo Automerge) | consistência eventual bizantina, equivocação, operação assinada, grafo de hashes, reconciliação, filtro de Bloom, eclipse e Sybil, lista de acesso sem servidor, remoção mútua, senioridade, I-confluência, consenso só para o que não comuta | Avançado | ⬜ |

### Trilha 11 — eventos como fonte da verdade (vídeos 18 a 21)

Até aqui, o banco guardava o estado, e os eventos eram mensagens entre serviços. Agora os eventos são o que se guarda, e o estado é derivado deles. Pressupõe o EC-18 (CQRS, projeção e outbox) e o EC-11 (update condicional). O EC-22 (log com a posição no consumidor) e o EC-10 (read-your-writes) ajudam na Etapa 3.

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-29](estudos-de-caso/EC-29-conta-com-event-sourcing.md) | Conta digital com event sourcing (tipo EventStoreDB) | fato vs estado, stream por conta, left fold, versão esperada, estorno total, conta quente, posição global, assinatura catch-up, buraco na sequência, projeção e reconstrução, ler o que escreveu pela posição, auditoria e superusuário, snapshot ao lado, imagem em memória, versionamento de eventos, correção retroativa, replay sem efeitos externos, migração de CRUD | Intermediário/avançado | ⬜ |

### Trilha 12 — autorização como serviço (vídeo 22)

O EC-08 decide as permissões dentro do app. Aqui elas saem do app para um serviço que vários apps usam, com grupos compartilhados, herança e consistência entre a mudança de ACL e o conteúdo novo. Pressupõe o EC-08 (autorização no app), o EC-10 (réplicas e read-your-writes) e o EC-13 (cache e stampede). O EC-29 ajuda na Etapa 5, e o EC-05 e o EC-17, na Etapa 4.

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-30](estudos-de-caso/EC-30-autorizacao-global.md) | Serviço de autorização para vários apps (tipo Zanzibar) | tupla de relação, namespace, userset, regras de reescrita, checagem como expressão booleana, grupos aninhados e em ciclo, falhar fechado, novo inimigo, snapshot único, tuplas versionadas, token de consistência (zookie), tempo seguro e heartbeat, safe e recent, cache com timestamp, tabela de travas, objeto quente, duplicação com atraso, isolamento por cliente, índice de grupos, watch, busca com ACL | Avançado | ⬜ |

### Trilha 13 — gerar carga nos outros (vídeo 23)

Até aqui, os sistemas recebiam tráfego. O crawler gera tráfego para servidores de outros, e a restrição principal é não derrubá-los. Pressupõe o EC-03 (fila, backoff e DLQ) e o EC-02 (rate limit). O EC-23 e o EC-28 ajudam na Etapa 5, e o EC-05 e o EC-17, na Etapa 6.

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-31](estudos-de-caso/EC-31-web-crawler.md) | Web crawler para coletar texto (tipo Common Crawl) | fronteira, pipeline em estágios, ponteiro na fila, visibility timeout e backoff no consumidor, DLQ, reprocessar sem baixar, robots.txt (RFC 9309), politeness fraca e forte, fila por host com heap (Mercator), host gigante, normalização de URL, insert condicional, hash exato e simhash, filtro de Bloom, armadilhas, DNS bloqueante e cache, hosts divididos entre nós | Intermediário/avançado | ⬜ |

### Trilha 14 — a mesma pasta em vários dispositivos (vídeo 24)

O EC-21 sincroniza um documento olhando dentro dele. Aqui o arquivo é grande e opaco, os dispositivos ficam offline e a rede cai no meio do upload. Pressupõe o EC-10 (object storage e URL assinada) e o EC-29 (log com posição e buraco na sequência). O EC-19 ajuda nas Etapas 4 e 6, e o EC-21, na Etapa 5.

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-32](estudos-de-caso/EC-32-sincronizacao-de-arquivos.md) | Sincronização de arquivos entre dispositivos (tipo Dropbox) | URL pré-assinada, multipart e upload retomável, tamanho da parte contra limite de partes, trust but verify, notificação do storage, blocos endereçados pelo conteúdo, delta sync e deduplicação, chunking pelo conteúdo (Rabin), agrupar arquivos pequenos, coleta de órfãos, log com cursor por dispositivo, buraco na sequência, tombstone, long polling com jitter, revisão e cópia em conflito, três árvores, id estável, reconciliação, teste aleatório determinístico | Intermediário/avançado | ⬜ |

### Trilha 15 — trabalho no horário certo (vídeo 25)

Os ECs anteriores processam o que chega. Aqui o trabalho é disparado pelo relógio, em qualquer máquina livre, e roda pelo menos uma vez sem que a repetição estrague o resultado. Pressupõe o EC-03 (fila, backoff e DLQ) e o EC-31 (lease e heartbeat). O EC-14 e o EC-20 ajudam na Etapa 5, e o EC-18, na Etapa 3.

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-33](estudos-de-caso/EC-33-agendador-de-jobs.md) | Agendador de jobs distribuído com cron e DAGs (tipo Airflow) | tabela como fila com horário, claim com `SKIP LOCKED`, MVCC, lease e heartbeat, tentativa como fencing token, retry com limite e DLQ, ocorrência única por horário, política de sobreposição e de execuções perdidas, DAG com epochs, ciclo e ordenação topológica, regras de disparo, empurrar vs partição vs puxar, filas por nível e MLFQ, trava com prazo, fencing, idempotência, minuto zero e hash estável, fuso e horário de verão, histórico particionado | Intermediário/avançado | ⬜ |

### Trilha 16 — réplicas em fila (vídeo 26)

O EC-20 replica com uma maioria que vota em cada escrita. Aqui a maioria fica só no gerente de configuração, e os dados seguem por uma cadeia que não vota. O líder carrega menos, a cadeia tolera mais quedas, e a leitura pode ir a qualquer réplica. Pressupõe o EC-19 (verificador de linearizabilidade) e o EC-20 (consenso e lease). O EC-25 ajuda na detecção de quedas, e o EC-33, nos locks.

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-34](estudos-de-caso/EC-34-replicacao-em-cadeia.md) | Armazenamento replicado em cadeia com leitura em qualquer réplica (tipo CRAQ) | replicação em cadeia, commit na cauda, pipeline, primário/backup, carga do líder, fail-stop, gerente de configuração, t − 1 quedas com t nós, lista `Sent`, deduplicação, split brain, ZooKeeper (efêmeros, sequenciais, watch, versão), epoch, znode ready, muitas cadeias, CRAQ (versões limpas e sujas, consulta de versão), modos de consistência, test-and-set e incremento na cabeça, mini-transação, efeito manada, lock sem manada, fencing, lease de leitura, partição parcial, nó lento | Avançado | ⬜ |

### Trilha 17 — o mesmo serviço em várias regiões (vídeos 27 e 28)

Os ECs anteriores aguentam a queda de uma máquina ou de uma zona. Aqui cai uma região inteira, e a distância entre as cópias passa de 1 ms para dezenas. Pressupõe o EC-19 (LWW, relógios, anti-entropia), o EC-18 (outbox) e o EC-13 (failover dentro da região). O EC-20 ajuda na Etapa 4, e o EC-17, na Etapa 6.

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-35](estudos-de-caso/EC-35-servico-multirregiao.md) | Serviço em várias regiões, ativo-ativo e com failover (tipo Netflix) | região e zona, RTO e RPO, os seis passos da recuperação, borda em várias regiões (Isthmus), GeoDNS e TTL, replicação assíncrona por log, defasagem, last writer wins, região dona por chave, consenso entre regiões, unicidade global, invalidação de cache entre regiões, marcador remoto, plano de controle vs plano de dados, estratégias e árvore de decisão de failover, folga de capacidade, failback, dependência escondida, deriva entre regiões, game day, Chaos Kong | Avançado | ⬜ |

### Próximos candidatos

Os vídeos 10 e 11 só citam:
- **OLAP em tempo real e séries temporais:** Druid, Pinot e ClickHouse fazem a pré-agregação dentro do banco, com views materializadas; TimescaleDB, com agregados contínuos (vídeo 11, 01:25:08 – 01:30:02). O EC-24 só os discute.

Já viraram ECs: o banco sem ponto único de falha, que o vídeo 2 adiava (EC-13, Etapa 5), a separação do monólito em serviços, que o vídeo 4 prometia (EC-16, Etapa 3, numa loja em vez do app de fotos), o grupo de nós que muda, que as aulas do vídeo 8 assumiam fixo (EC-25 e EC-26), as falhas bizantinas, que o vídeo 8 só citava (EC-27 e EC-28), o event sourcing, que o vídeo 7 só definia (EC-29), a autorização como serviço, que o EC-08 deixava de fora (EC-30), e a multirregião, que o vídeo 3 só citava (EC-35).

---

## Fundamentos

### Framework de 6 passos (vídeo 1, 00:05)

1. **Esclarecer requisitos** (~5 min) — transformar "desenhe o Instagram" em algo concreto.
2. **Estimativas (back-of-the-envelope)** — só os números que mudam decisões (ex.: proporção leitura/escrita).
3. **API** (~5 min) — as chamadas revelam o que o sistema precisa armazenar.
4. **Design de alto nível** (10–15 min) — caixas simples que atendem aos requisitos. A versão simples precisa funcionar.
5. **Deep dives** (10–15 min) — 1 ou 2 componentes onde o problema é realmente difícil.
6. **Gargalos e escala** (~5 min) — o que quebra primeiro? O que não pode ser perdido?

### Como fazer boas perguntas (vídeo 1, 00:08)

Antes de perguntar, pense: **a resposta muda meu design?** Se não muda, declare a premissa e siga.
Quatro perguntas que levam longe:
- Quantos usuários e qual a taxa de crescimento?
- O sistema tem mais leitura ou mais escrita?
- Que dado não podemos perder?
- Qual deve ser a latência das ações importantes?

Evite "SQL ou NoSQL?" (a decisão é sua, com base no padrão de acesso) e "precisa ser escalável?" (a resposta não informa nada).
Erro mais comum: fazer a pergunta certa e depois ignorar a resposta (ex.: 10 mil usuários e um design multi-região).

### O que é avaliado e como dividir o tempo (vídeo 3, 00:03 – 00:23)

O desenho é só uma de cinco dimensões avaliadas (00:03:19):
- **Comunicação e colaboração:** perguntar antes de supor e confirmar as premissas no caminho.
- **Pensamento estruturado:** quebrar o problema vago em passos e saber em qual deles você está.
- **Julgamento técnico:** justificar cada escolha (banco, cache, fila) pelos requisitos, não pelo hábito, e dizer qual alternativa foi descartada e por quê.
- **Profundidade prática:** pensar em falhas e em escala, não só no caminho feliz.
- **Gestão do tempo:** não gastar a entrevista inteira num bloco só.

Cinco passos para 60 minutos (00:09:21):
1. **Requisitos** funcionais e não funcionais, e o que fica de fora (5–10 min).
2. **Dados e API** (15–20 min): entidades, chaves, índices, onde a consistência precisa ser forte, contratos e escolha do banco.
3. **Arquitetura de alto nível** (15–20 min): o caminho de leitura e o de escrita, do cliente ao banco. Os passos 2 e 3 podem vir em qualquer ordem.
4. **Gargalos, escala e confiabilidade** (5–10 min): pontos únicos de falha, fallbacks, redundância, monitoramento e alertas.
5. **Trade-offs e extensões:** o que foi priorizado, o que foi sacrificado e o que muda com 10× a carga.

Ao fim de cada passo, confirme com o entrevistador antes de seguir. É o roteiro do vídeo 1 com as estimativas dentro dos requisitos e o monitoramento dentro da confiabilidade.
A pirâmide do vídeo (00:48:57) resume a premissa deste repositório: planejamento na base, escolha de tecnologia no meio, código no topo, a parte que exige menos raciocínio.

### Altitude, custo e justificativa (vídeo 4, 00:05 – 00:50)

- **Altitude** (00:05:41): "desenhe o Instagram" pede alto nível (HLD: caixas, fluxo de dados, trade-offs). "Desenhe o botão de curtir" ou "um cache em memória" pede baixo nível (LLD: classes, estruturas de dados, como não contar a mesma curtida duas vezes). Diga logo em que altitude vai responder. Responder na altitude errada é um dos jeitos mais comuns de perder a entrevista (00:08:41).
- **Quinta pergunta, quanto custa** (00:14:49): o vídeo 4 soma o custo às quatro perguntas do vídeo 1. O design certo não é o que tem mais componentes; é o que atende às outras quatro respostas pelo menor preço.
- **Cada caixa com a sua resposta** (00:17:22): "adiciono um cache porque combinamos que a leitura domina". Cada componente se justifica por uma resposta dada nos requisitos.
- **Ordem** (00:50:06): padrões de acesso primeiro, forma dos dados depois, tecnologia por último.
- **Começar simples:** monólito (00:19:05) e escala vertical (00:24:24) até um número medido pedir outra coisa.

### Roteiro do Hello Interview (vídeos 5 e 6)

Requisitos → entidades principais → API → design de alto nível → deep dives (vídeo 5, 00:01:22). O que muda em relação aos roteiros anteriores:
- **Requisitos funcionais:** no máximo três, no formato "o usuário deve conseguir...". O resto vai para uma lista explícita de fora de escopo, e o entrevistador confirma (vídeo 5, 00:08:14).
- **Não funcionais específicos e com número:** "escalável" não diz nada. "Aguentar o pico de um show", "matching em menos de 1 minuto" ou "consistência forte na compra e disponibilidade na busca" dizem (vídeo 5, 00:04:27; vídeo 6, 00:06:53). São esses requisitos que escolhem os deep dives.
- **Entidades antes do esquema:** listar só os nomes. As colunas aparecem no design de alto nível, cada vez que uma seta chega ao banco (vídeo 6, 00:12:18).
- **Uma rota por requisito**, e o usuário sai do token no header, nunca do body (vídeo 5, 00:15:58).
- **Contas só quando decidem algo:** sem estimativa de DAU e armazenamento logo no começo. A conta entra no meio do design, quando o resultado muda uma escolha, como as 600 mil posições por segundo do EC-15 (vídeo 5, 00:54:27; vídeo 6, 00:35:11). É a regra do vídeo 1 ("só os números que mudam decisões") levada ao pé da letra.
- **Profundidade por nível:** pleno passa com o design de alto nível e boas respostas; sênior aprofunda dois pontos por conta própria; staff aprofunda mais e, de preferência, ensina algo ao entrevistador (vídeo 6, 00:32:48).

### O problema antes do padrão (vídeo 7)

O curso apresenta cada padrão sempre do mesmo jeito: o problema, a solução simples e onde ela quebra, e só então o padrão, com o que ele custa (00:02:16). O resultado é uma lista de perguntas para revisar qualquer desenho:
- **Cada seta:** quem chama precisa da resposta para continuar? Se precisa, é chamada com timeout. Se não, é evento, e a tela mostra o status real (00:44:54).
- **Cada mensagem:** e se ela chegar atrasada, duas vezes ou nunca (00:41:26)?
- **Duas escritas seguidas em dois sistemas:** e se o processo morrer entre elas (00:51:46)?
- **Cada dependência:** se ela ficar lenta, o que mais ela para (01:28:21)?
- **Cada "é só fazer retry":** a chamada é idempotente? Quais erros recebem retry? Tem backoff com jitter? Qual camada faz o retry (01:21:24)?
- **Cada padrão:** como saberíamos que ele está funcionando (01:32:29)?
- **Cada divisão em serviços:** que problema ela resolve? "Mais moderno" não é resposta (00:19:27).
- **Cada nome novo de padrão:** que problema ele resolve, antes de como funciona (02:05:31)?

Em entrevista, quando perguntarem quando você *não* usaria um padrão, diga o custo primeiro e depois o sinal que faz valer a pena pagá-lo (00:30:04).

### Modelo de sistema antes do algoritmo (vídeo 8)

Antes de escolher um algoritmo, o curso do Kleppmann diz o que se supõe sobre a rede, os nós e o tempo. O resultado é mais uma lista de perguntas para revisar um desenho:
- **Precisa mesmo ser distribuído?** Se o problema cabe numa máquina, fique nela. Distribuir abre uma caixa de Pandora de problemas (aula 1.1, 00:14:05).
- **Qual é o modelo?** Rede confiável, com perda ou arbitrária; nós que param, que voltam ou que mentem; tempo síncrono, parcialmente síncrono ou assíncrono (aula 2.3, 00:18:58). Errar o modelo derruba o algoritmo (00:19:30). O padrão dos sistemas reais é parcialmente síncrono com crash-recovery (aula 6.1, 00:06:38).
- **O que um timeout prova?** Nada: a mensagem se perdeu ou atrasou, o nó pausou ou morreu, e não dá para distinguir (aula 2.4, 00:05:55).
- **Qual relógio?** O de parede para datas e o monotônico para durações (aula 3.2, 00:13:01). Nenhum dos dois ordena eventos entre máquinas; para isso existem os relógios lógicos (aula 4.1).
- **O relógio sustenta a segurança ou só a vivacidade?** No Raft, só a vivacidade (aula 6.1, 00:08:41). Um lease, por exemplo, põe a segurança na conta do relógio.
- **Qual "consistência"?** A palavra tem vários sentidos (aula 7.1, 00:00:09): o C do ACID, read-after-write, linearizabilidade, eventual. E linearizabilidade não é serializabilidade (aula 7.2, 00:03:14).
- **Quanta coordenação cada garantia pede?** Da mais cara à mais barata (aula 7.3, 00:10:58): commit atômico fala com todos; consenso e compare-and-swap, com uma maioria e com timeouts; leitura e escrita linearizáveis, com uma maioria e sem relógio; consistência eventual não espera ninguém.

### Roteiro de infraestrutura do Hello Interview (vídeos 10 e 11)

Quando o sistema não tem um usuário final (um agregador, um top-K), o roteiro dos vídeos 5 e 6 muda:
- **Interface e fluxo de dados no lugar de entidades e API:** o que entra, o que sai e a lista de passos entre um e outro. O design de alto nível segue essa lista (vídeo 10, 00:02:24 – 00:03:18).
- **Requisitos que mudam a solução:** janela fixa ou deslizante, exato ou aproximado. Uma diferença pequena no requisito leva a um desenho bem diferente, e o candidato fixa a versão simples e confirma (vídeo 11, 00:07:26, 00:10:21).
- **Um requisito pode limitar outro:** um atraso máximo de 1 minuto também limita o TTL de qualquer cache no caminho (vídeo 11, 00:14:08).
- **Começar pelo que funciona e otimizar depois:** é mais fácil otimizar um sistema que funciona do que fazer funcionar um otimizado (vídeo 11, 00:05:46).
- **A conta no meio do design, para decidir:** 70 bilhões por dia viram ~800 mil escritas por segundo, e só então o banco único é descartado (vídeo 11, 00:37:50 – 00:42:30).
- **Aproximar só se ninguém se importar:** quem perceberia se a resposta estivesse errada, e se importaria (vídeo 11, 01:11:55)?

### Quem está no grupo (vídeos 12 a 14)

Os membros mudam: máquinas morrem, o cluster cresce, um deploy troca tudo. Perguntas para revisar um desenho:
- **Quem decide quem é membro?** Se a resposta precisa ser única, como quem vota ou quem é dono de um shard, ela passa pelo consenso: a configuração define o que é maioria (vídeo 13, 00:48:16). Se basta todos concordarem em alguns segundos, como quem recebe tráfego, um gossip resolve e escala para milhares de nós (vídeo 12, 00:09:11).
- **Quanto custa saber quem caiu?** Todos vigiando todos custa N² mensagens (vídeo 12, 00:02:20). Por amostragem, a carga por nó fica constante, e a notícia chega a todos em log N rodadas (00:06:42).
- **"Morto" segundo quem?** Um timeout não prova nada (vídeo 8, aula 2.4). Antes de agir, dê ao acusado tempo para se defender e uma forma de dizer qual notícia é a mais nova: encarnação, termo.
- **Uma fase só?** Desconfie de quem decide algo distribuído em uma fase (vídeo 13, 00:50:00). Quando parece dar certo, é porque o problema foi restringido, como na troca de um servidor por vez, e mesmo essa teve bug.
- **O que o nó novo precisa receber?** O estado inteiro, não só as mudanças recentes: um snapshot (vídeo 14, 00:57:45). Até alcançar os outros, ele não pode contar no quórum.
- **Trocar a máquina ou sobreviver a uma queda de energia?** São falhas diferentes. A primeira pede um jeito de pôr em dia um nó vazio; a segunda, que o estado esteja no disco (vídeo 14, 00:33:46 – 00:35:23).
- **O algoritmo funciona só com a maioria mínima de pé?** Ele nunca tem a informação completa: pode haver algo importante nos nós que estão fora (vídeo 13, 00:57:52).

### Quem pode mentir (vídeos 15 a 17)

Todo desenho distribuído decide, mesmo sem dizer, em quem confia. Perguntas para revisar um desenho:
- **Parar ou mentir?** O modelo de falha decide o número de réplicas: 2f + 1 contra paradas, 3f + 1 contra mentiras (vídeo 16, 00:06:24 e 00:12:46). Bugs e ataques raramente param a máquina. Fazem-na responder errado (00:11:02).
- **Onde está a confiança?** Um gateway que junta respostas, um servidor de sincronização, um servidor de chaves: cada ponto de confiança é o alvo do atacante. Quem não pode confiar em ninguém vota, como o cliente do PBFT (vídeo 16, 00:17:21), ou confere tudo, como o par do vídeo 17 (00:01:54).
- **Precisa de ordem total?** Gasto duplo e nome único precisam (vídeo 17, 00:07:28), e o consenso bizantino exige membros conhecidos e menos de um terço deles mentindo. Juntar edições não precisa, e aí o número de mentirosos não tem limite.
- **O resumo prova alguma coisa?** Um vetor de versão resume o que um honesto tem. Um hash do conteúdo resume o que existe, e isso vale mesmo com quem mente (vídeo 17, 00:13:38 e 00:16:20).
- **f em quanto tempo?** Num sistema que dura anos, mais de f réplicas vão falhar. A saída é recuperar periodicamente até quem parece bem (vídeo 16, 00:41:07).
- **As falhas são independentes?** Quatro cópias do mesmo binário caem juntas com o mesmo bug. Replicar não substitui diversificar (vídeo 16, 00:50:14).
- **Vale o custo?** Antes de construir, pense de novo; se ainda precisar, use uma implementação pronta (vídeo 15, 00:25:28).

### Guardar o fato ou o estado (vídeos 18 a 21)

Perguntas para decidir se um pedaço do sistema guarda eventos:
- **Que pergunta o negócio fará daqui a três anos?** Ninguém sabe (vídeo 18, 00:07:58). Se dois caminhos diferentes levam ao mesmo estado, o que os distingue se perde (00:11:30).
- **Onde está a fonte da verdade?** Em um lugar só. O estado mais uma tabela de histórico gravados juntos são duas fontes, e um dia divergem.
- **Contra o que a regra é validada?** Contra o stream, com a versão esperada. Nunca contra um modelo de leitura que pode estar atrasado (vídeo 21, 00:25:01).
- **O replay repete algum efeito?** Notificações, cobranças e consultas externas não podem acontecer de novo. O que veio de fora vai no evento (vídeo 19, 00:25:20).
- **Precisa ser assíncrono?** Não. A projeção pode ser atualizada na mesma transação (vídeo 19, 00:22:56).
- **Precisa de snapshot?** Só depois de medir a carga (vídeo 18, 00:27:19).
- **Precisa no sistema todo?** Não. Uma ou duas áreas costumam bastar (vídeo 19, 00:27:33).

### Quem pode ver (vídeo 22)

Perguntas para revisar a autorização de um desenho:
- **O que acontece quando o autorizador não responde?** O app nega. A indisponibilidade dele vira indisponibilidade de tudo (00:04:07).
- **A checagem pode usar uma ACL velha?** Para a maior parte do tráfego, sim. Para o conteúdo criado depois de uma remoção, não: é o novo inimigo (00:07:25). Quem sabe o quão nova a resposta precisa ser é o app, que guarda o token com o conteúdo.
- **Todas as leituras de uma checagem veem o mesmo instante?** Se não, a checagem junta um "antes" com um "depois" que nunca existiram juntos (artigo, seção 2.2).
- **Onde mora a regra?** Relações entre objetos e usuários vão para o serviço; regras de contexto, como horário e rede, ficam no app.
- **Quantas checagens uma tela faz?** Uma busca com 100 resultados vive na cauda da checagem, não na mediana (00:03:36).

### Gerar carga nos outros (vídeo 23)

Perguntas para revisar um desenho que chama servidores de terceiros, como um crawler, uma sincronização ou um envio em massa:
- **Quem sofre a sua carga?** O limite por destino é requisito, não otimização (00:07:41). E "uma requisição de cada vez" ainda é rude sem pausa entre elas (Mercator, 3.1).
- **A premissa da conta está certa?** Com 2 MB por página, a banda decide (00:45:04). Com o HTML real, ~33 kB, decidem as conexões abertas, o DNS e o número de hosts distintos. Confira o número antes de multiplicar.
- **O maior pedaço limita o todo?** Com um intervalo por host, o host com mais páginas define a duração mínima, com qualquer número de máquinas.
- **O passo que mais falha está isolado?** Separe o passo caro e instável do barato e guarde o resultado do caro. Repetir o barato fica de graça (00:21:29).
- **O que é "o mesmo"?** URL normalizada, mesmo texto, quase o mesmo texto: cada definição pega duplicatas diferentes e custa memória diferente.
- **O estado pode morar com o dono da chave?** Se cada host tem um dono só, a fila, o ritmo e os caches dele dispensam coordenação (Mercator, seção 3).

### Cópias em vários dispositivos (vídeo 24)

Perguntas para revisar um desenho que mantém cópias em vários dispositivos, como um sync de arquivos, um app offline ou um cliente de e-mail:
- **Por onde passam os bytes?** Metadados pelo serviço, bytes direto ao storage. Um limite de corpo no gateway, como os 10 MB do API Gateway (00:30:29), já decide isso.
- **E se a rede cair no meio?** Um upload de uma hora que recomeça do zero raramente termina. Corte em partes e confira se o tamanho da parte cabe no limite de partes.
- **Quem diz que deu certo?** Se é o cliente, confira na fonte (trust but verify, 00:39:23), ou faça o nome do bloco ser o hash do conteúdo.
- **Qual é a posição de leitura?** Um timestamp perde o que foi apagado e o que fez commit atrasado. Use uma posição atribuída no commit, uma por leitor.
- **Como o leitor sabe que há novidade?** Polling custa requisições vazias; long polling e WebSocket custam conexões abertas. Escolha pelo atraso que o produto aceita e espalhe os retornos com jitter.
- **Quem mudou: eu ou o outro?** Sem guardar o último estado em comum, apagar e criar parecem iguais. Com ele, a edição concorrente vira conflito explícito, e nada se perde.

### Trabalho agendado (vídeo 25)

Perguntas para revisar um desenho que dispara trabalho pelo relógio, como um cron, um lembrete ou um relatório:
- **O que acontece se rodar duas vezes?** Vai rodar: o Kubernetes avisa que um CronJob pode criar dois Jobs ou nenhum. Proteja o efeito com idempotência ou fencing, não o disparo.
- **Quem pega o trabalho, e até quando?** Um claim atômico (`SKIP LOCKED`) com prazo, e um heartbeat para o job que demora mais que o prazo.
- **E se o agendador ficou fora do ar?** Rodar todas as ocorrências perdidas, só a última ou nenhuma é decisão de produto. Escreva a política.
- **E se a execução anterior ainda está rodando?** Permitir, pular ou substituir: outra política explícita.
- **Todo mundo no minuto zero?** Espalhe com um hash estável do nome, não com o relógio de cada um.
- **Em que fuso, e com qual regra para o horário de verão?** "Às 2:30" pode não existir num dia e existir duas vezes em outro.

### Réplicas em cadeia (vídeo 26)

Perguntas para revisar um desenho que replica dados:
- **Quem decide quem está vivo?** Se cada réplica decide sozinha, uma partição cria duas cópias que aceitam escritas (split brain). Ponha a decisão num lugar só, com consenso, e faça as réplicas obedecerem.
- **O consenso precisa estar em cada escrita?** Pode ficar só na configuração, que é pequena e muda pouco. Os dados seguem sem votar, e t réplicas aguentam t − 1 quedas.
- **Quem manda cada escrita a quem?** Um líder que manda a todas as réplicas paga a rede de todas. Uma cadeia divide esse custo e paga em latência, que cresce com o número de réplicas.
- **A réplica sabe se está atrasada?** Se toda escrita passa por ela, sabe, e pode responder sozinha quando não há nada pendente. Se a escrita confirma por maioria, ela pode ter ficado fora da maioria e precisa perguntar.
- **O nó que saiu sabe que saiu?** Não. Proteja as escritas com um epoch em cada mensagem, e as leituras com um lease. O lease depende do relógio.
- **Quantos acordam quando o lock é liberado?** Se todos acordam, são N² pedidos. Cada um deve esperar só quem está na frente.

### Várias regiões (vídeos 27 e 28)

Perguntas para revisar um desenho que roda em mais de uma região:
- **Para quê?** Latência, regulação e disponibilidade levam a desenhos diferentes. A regulação pede regiões que não compartilham nada; a disponibilidade pede cópias.
- **Qual é o limite, do começo do problema ao fim?** Conte detectar, avisar, escalar e decidir, não só virar. Na loja de sapatos da AWS, a virada levou 15 dos 55 minutos.
- **Cada dado aguenta qual consistência?** Last writer wins serve para a posição de um vídeo. Um e-mail único pede uma região dona ou consenso, e o forte cobra a física em cada escrita.
- **O que se perde quando a região cai?** O que ela aceitou e não replicou. Meça a defasagem e escreva o RPO.
- **A recuperação depende da região que caiu?** Plano de controle, emissor de token, configuração: tudo o que a virada usa tem que estar fora dela.
- **Quando virar, e quem decide?** Uma regra escrita antes, com limiares e prazo, e um substituto para quem decide.
- **Cabe na região que sobra?** Folga provisionada, cache frio e corte de carga.
- **Já testou?** Com tráfego crescente, e depois com a região inteira.

### Padrões que se repetem

| Padrão | Problema que resolve | Onde aparece |
|--------|----------------------|--------------|
| Cache-aside | Leituras repetidas de dados que mudam pouco | EC-01, EC-04, EC-11, EC-13 |
| Invalidação + TTL de segurança | Cache servindo dado velho, ou dado de privacidade velho | EC-10, EC-11, EC-13 |
| Proteção contra stampede (lock, jitter, renovação antecipada) | Chave quente expira e todos vão ao banco ao mesmo tempo | EC-13, EC-24, EC-30, EC-35 |
| Estado compartilhado + operação atômica | Contagem correta com vários servidores | EC-01, EC-02, EC-31, EC-34 |
| Lock de linha ou update condicional | Verificar e depois gravar sem corrida (double booking) | EC-11, EC-14, EC-15, EC-18, EC-20, EC-29, EC-31, EC-32, EC-33, EC-34 |
| Reserva com TTL + update condicional como garantia | Segurar um recurso escasso por um tempo: o TTL coordena, o banco garante | EC-11, EC-14, EC-15 |
| Fila virtual (controle de admissão) | Mais gente do que capacidade: deixar entrar no ritmo que o backend e o estoque aguentam | EC-14 |
| Fila durável + workers | Aceitar agora, processar depois, absorver picos | EC-03, EC-04, EC-12, EC-15, EC-18, EC-31, EC-33 |
| Gravação em lote | Throughput de escrita muito acima de um insert por vez | EC-12, EC-22, EC-24 |
| Idempotência | Entrega at-least-once sem efeito duplicado | EC-03, EC-04, EC-06, EC-07, EC-11, EC-12, EC-17, EC-18, EC-19, EC-20, EC-21, EC-22, EC-23, EC-27, EC-29, EC-31, EC-32, EC-33, EC-34 |
| Outbox | Evitar escrita dupla (banco + fila) inconsistente | EC-03, EC-04, EC-18, EC-35 |
| Ordem por chave (partição) | Eventos da mesma entidade processados fora de ordem por vários consumidores | EC-18, EC-22 |
| DLQ com reprocessamento | Mensagem que nunca dá certo: tirar da frente sem perder, e uma pessoa resolve | EC-03, EC-12, EC-18, EC-31, EC-33 |
| CDC (ler o log do banco) | Manter outro armazenamento em sincronia sem escrita dupla | EC-11, EC-18 |
| Saga + compensação | Uma ação de negócio em vários bancos, sem transação distribuída | EC-11, EC-14, EC-18 |
| CQRS (modelo de leitura + projeção) | Tela que junta vários serviços e pesa nos bancos de escrita | EC-11, EC-18, EC-29 |
| Fan-out | Um evento entregue a muitos destinos | EC-03, EC-04, EC-07, EC-12, EC-14, EC-16 |
| Chamada síncrona vs evento | Cadeia de chamadas: o cliente espera a soma, e qualquer falha derruba o pedido | EC-03, EC-16 |
| Health check + redundância | Tirar do caminho o que caiu e não depender de uma peça só | EC-05, EC-07, EC-12, EC-13, EC-25, EC-34, EC-35 |
| Failover + backup com PITR | O primário morre; um `DELETE` errado chega a todas as réplicas | EC-13, EC-35 |
| Caminho degradado | A peça rápida caiu; seguir mais devagar pelo caminho durável | EC-01, EC-02, EC-12, EC-17 |
| Timeout + orçamento de tempo | Dependência lenta prende threads, e a falha sobe em cascata | EC-01, EC-02, EC-17 |
| Retry com backoff, jitter e limite | Falha de segundos sem virar tempestade de retries | EC-03, EC-17, EC-31, EC-33, EC-34 |
| Circuit breaker | Dependência fora do ar por minutos: parar de chamar e falhar rápido | EC-03, EC-17 |
| Bulkhead (recurso separado por dependência ou prioridade) | Uma dependência lenta, ou um tipo de trabalho, consome o pool de todos | EC-03, EC-17, EC-30 |
| Correlation ID + um sinal por padrão | Seguir um pedido entre serviços e saber que cada proteção funciona | EC-17 |
| App sem estado (estado no Redis/banco) | Escalar horizontalmente sem perder sessão ou carrinho | EC-05, EC-07, EC-08, EC-10, EC-12, EC-13 |
| Object storage + URL assinada | Arquivo grande fora do banco e fora do servidor de aplicação | EC-10, EC-12, EC-13, EC-32 |
| CDN | Conteúdo pesado e popular servido perto do usuário | EC-10 |
| Índice a partir da consulta lenta | Leitura que varre a tabela inteira; cada índice a mais custa escrita | EC-10, EC-13 |
| Réplicas de leitura + read-your-writes | Escalar leitura sem esconder do usuário a própria escrita | EC-10, EC-13, EC-29, EC-30, EC-35 |
| Banco de busca separado | Busca textual, geográfica e por relevância sem pesar no banco transacional | EC-11 |
| Índice geográfico (geohash, R-tree, quad tree) | Achar o que está perto sem varrer tudo | EC-11, EC-15 |
| Estado efêmero refeito pelos clientes | Dado que muda a cada segundos: perder custa segundos, não dados | EC-12, EC-15 |
| Sharding (chave de partição) | Dividir dados e escrita entre bancos | EC-11, EC-12, EC-13, EC-24, EC-31, EC-34 |
| Consistent hashing | Adicionar um nó sem remapear quase tudo | EC-05, EC-11, EC-13, EC-19, EC-30, EC-31, EC-34 |
| Paginação por cursor | Listas grandes que mudam durante a leitura | EC-04, EC-06, EC-12, EC-13, EC-32 |
| Estado no servidor vs token autocontido | Revogar fácil vs não consultar nada | EC-08 |
| Núcleo isolado (portas e adaptadores) | Regra de negócio presa ao banco e ao framework: lenta de testar e cara de trocar | EC-16 |
| Monólito modular, extração por motivo medido | Dividir só o que tem razão; a rede passa a cobrar latência, falha parcial e duplicata | EC-13, EC-15, EC-16 |
| API gateway (roteamento, checagens comuns, agregação) | Cliente preso ao layout interno, checagem repetida em cada serviço, muitas idas e voltas no celular | EC-02, EC-16 |
| Quórum (r + w > n) + read repair + anti-entropia | Ler a escrita mais recente com réplicas fora, e réplicas que convergem sozinhas | EC-19 |
| Relógio lógico (Lamport) | Ordenar eventos sem confiar no relógio de parede, cujo skew pode passar do intervalo entre eles | EC-19, EC-21, EC-35 |
| Vetor de versão (detectar concorrência) | Duas escritas concorrentes: guardar as duas em vez de descartar uma sem avisar | EC-19 |
| Tombstone | Apagar sem que uma réplica atrasada traga o valor de volta | EC-19, EC-21, EC-25, EC-32, EC-35 |
| Consenso (Raft, PBFT) + replicação de máquina de estados | Uma ordem única de comandos, com troca automática de líder e sem split brain | EC-20, EC-26, EC-27 |
| Fencing (termo, token ou update condicional) | Líder antigo, ou dono antigo de um lock, que ainda acha que manda | EC-14, EC-20, EC-33, EC-34 |
| 2PC sobre consenso | Coordenador que morre depois do prepare e deixa todos travados | EC-20 |
| CRDT | Edição offline em várias réplicas que converge sem coordenação e sem perder edições | EC-21, EC-28 |
| Broadcast causal (holdback) | Resposta que aparece antes da pergunta; delete que chega antes do insert | EC-21 |
| Verificador sobre o histórico | Provar a garantia de consistência em vez de supô-la | EC-19, EC-20, EC-26, EC-27, EC-28, EC-29, EC-32, EC-33, EC-34, EC-35 |
| Event sourcing (eventos como fonte da verdade) | Saldo que ninguém explica, pergunta nova sobre o passado, auditoria que o DBA não consegue burlar | EC-29 |
| Versão esperada no stream (concorrência otimista) | Dois comandos que passam pela mesma regra ao mesmo tempo (Pix duplo) | EC-29 |
| Versionamento de eventos (aditivo, tipo novo, upcasting) | Evento gravado há anos que o código de hoje ainda precisa ler | EC-29 |
| Modelo paralelo (replay com outra regra) | Correção retroativa e "e se?" sem reescrever o passado | EC-29 |
| Token de consistência ("pelo menos tão novo quanto") | Réplica que responde com dado anterior a uma mudança que o cliente já viu (o novo inimigo) | EC-30 |
| Snapshot único por consulta (timestamp na chave do cache) | Resposta que junta leituras de instantes diferentes | EC-30 |
| Duplicação com atraso (hedging) | Uma réplica lenta de vez em quando define a cauda de quem faz muitas chamadas | EC-30 |
| Índice desnormalizado só onde dói (fecho transitivo de grupos) | Grupos fundos ou largos demais para seguir ponteiros a cada checagem | EC-30 |
| Pipeline em estágios (uma fila entre cada passo) | O passo caro e instável repetido porque o passo seguinte falhou ou mudou | EC-31 |
| Ponteiro na fila (claim check) | Mensagem grande demais para a fila: o conteúdo vai para o object storage, e a fila leva a chave | EC-31 |
| Fila por destino com horário mínimo (fronteira do Mercator) | Limitar o ritmo por destino sem devolver mensagens à fila sem parar | EC-31 |
| Simhash (fingerprint de semelhança) | Achar quase-cópias, que um hash exato não vê, comparando poucos bits | EC-31 |
| Upload em partes retomável (multipart) | Arquivo grande que não passa pelo gateway e recomeça do zero a cada queda | EC-32 |
| Trust but verify (o servidor confere na fonte o que o cliente diz) | Cliente que diz ter enviado o que não enviou | EC-32 |
| Blocos endereçados pelo conteúdo (nome = hash), cortados pelo conteúdo | Reenviar o arquivo inteiro por uma mudança pequena e guardar duas vezes o mesmo conteúdo | EC-32 |
| Long polling com jitter e backoff | Avisar de uma novidade sem polling vazio e sem todos voltarem no mesmo segundo | EC-32 |
| Revisão esperada + cópia em conflito | Duas edições do mesmo arquivo: last write wins descarta uma sem avisar | EC-32 |
| Último estado sincronizado (base do merge, três árvores) | Não saber se a mudança foi local ou remota e confundir apagar com criar | EC-32 |
| Id estável em vez de caminho | Renomear vira apagar e criar, e mover uma pasta vira uma operação por arquivo | EC-32 |
| Teste aleatório determinístico (semente + simulação) | Bug de concorrência que só aparece numa ordem rara de eventos, e que não se reproduz | EC-32 |
| Tabela como fila: claim com `SKIP LOCKED` + lease | Vários consumidores disputando as mesmas linhas, e o que caiu segurando trabalho | EC-03, EC-18, EC-33 |
| Puxar em vez de empurrar (o livre pede trabalho) | Job curto preso atrás de um longo enquanto outros executores ficam parados | EC-33 |
| Política explícita de sobreposição e de execuções perdidas | Agendador que volta de uma queda e dispara tudo, ou job que roda em cima da execução anterior | EC-33 |
| Dependências contadas na mesma transação (DAG com epochs) | Disparar a tarefa quando todos os pais terminam, uma vez só, mesmo com pais terminando juntos | EC-33 |
| Hash estável para espalhar horários (o `H` do Jenkins) | Todo mundo agendado no minuto zero | EC-33 |
| Fuso por agendamento e regra explícita de horário de verão | Job que roda duas vezes ou nenhuma quando o relógio muda | EC-33 |
| Replicação em cadeia (a cabeça recebe a escrita, a cauda confirma e responde) | Líder que manda cada escrita a todas as réplicas e vira o gargalo de rede | EC-34 |
| Consenso só na configuração + dados replicados sem votar | Consenso pago em cada escrita, ou réplicas que decidem sozinhas quem morreu (split brain) | EC-34 |
| Versões limpas e sujas + consulta de versão (CRAQ) | Ler em qualquer réplica sem perder a linearizabilidade | EC-34 |
| Epoch de configuração em toda mensagem | Nó tirado do grupo que continua mandando escritas como se estivesse nele | EC-34 |
| Lease de leitura | Réplica isolada que responde com dado velho sem saber que saiu | EC-20, EC-34 |
| Esperar só o antecessor (lock sem efeito manada) | Cada liberação acorda todos os que esperam e gera N² pedidos | EC-34 |
| Marcador de pronto (znode ready) | Leitor que vê uma configuração escrita pela metade | EC-34 |
| Ativo-ativo com replicação assíncrona por log entre regiões | Uma região inteira fora, ou usuários longe da única região | EC-35 |
| Região dona por chave (a escrita vai à dona) | Unicidade e senha que não aguentam last writer wins entre regiões | EC-35 |
| Invalidação do cache pelo fluxo da replicação + marcador remoto | Cache da outra região reabastecido com o valor velho antes de o dado chegar | EC-35 |
| Roteamento pelo plano de dados (estabilidade estática) | Failover que depende do plano de controle da região que caiu | EC-35 |
| Árvore de decisão de failover com prazo | Virar tarde demais, ou ninguém com autoridade para decidir | EC-35 |
| Game day com tráfego crescente + queda de região de propósito | Failover que nunca foi testado de verdade | EC-35 |
| Verificador de deriva entre regiões (versão e configuração) | Uma região rodando código ou configuração diferente sem ninguém saber | EC-35 |
| Detector por amostragem (ping, ping indireto, suspeita) | Saber quem caiu num cluster grande sem N² mensagens e sem expulsar quem perdeu um pacote | EC-25 |
| Gossip de carona (infecção) | Espalhar uma notícia a N nós em log N rodadas, com carga constante por nó | EC-21, EC-25 |
| Versão que só o dono incrementa (encarnação, geração) | Desmentir um boato sobre si e descartar notícia velha ou de antes do restart | EC-25 |
| Configuração no log (um servidor por vez ou joint consensus) | Trocar quem vota sem criar duas maiorias independentes | EC-26 |
| Membro aprendiz até alcançar | Nó novo e vazio que travaria o quórum | EC-26 |
| Snapshot + compactação do log | Log que cresce sem limite, restart que reaplica tudo e nó novo sem o começo do log | EC-26, EC-27, EC-29, EC-32 |
| Certificado de quórum (2f + 1 de 3f + 1) | Decidir com até f réplicas mentindo: dois quóruns sempre têm uma réplica correta em comum | EC-27 |
| Votação do cliente (f + 1 respostas iguais) | Réplica que responde errado; um gateway que votasse pelo cliente seria outro ponto de confiança | EC-27 |
| Recuperação proativa (reiniciar quem parece bem, com chaves novas) | Mais de f falhas ao longo da vida, em réplicas que não dá para saber se estão comprometidas | EC-27 |
| Operação assinada + id pelo hash do conteúdo (grafo de hashes) | Par que forja a autoria ou dá o mesmo nome a duas coisas diferentes (equivocação) | EC-28 |
| Reconciliação por filtro de Bloom | Sincronizar dois conjuntos grandes mandando só a diferença, em uma ida e volta | EC-28 |
| Consenso só para o que não comuta (I-confluência) | Pagar coordenação apenas nas operações que quebram um invariante quando concorrentes | EC-28 |
| Log particionado retido (a posição fica com o consumidor) | Vários consumidores, cada um no seu ritmo, relendo quando precisar | EC-22, EC-23, EC-24, EC-29, EC-30, EC-32 |
| Grupo de consumidores (cada partição com um dono) | Escalar o consumo sem processar o mesmo evento duas vezes | EC-12, EC-22 |
| Chave salgada ou agregação em dois níveis | Uma chave com tráfego demais para uma partição só | EC-22, EC-23 |
| Pré-agregação (lote ou janela) | Consulta que soma milhões de eventos a cada leitura | EC-23, EC-24 |
| Janela com watermark | Decidir quando um minuto está completo, com eventos atrasados | EC-23, EC-24 |
| Checkpoint (estado e posição juntos) + upsert | Agregador que cai sem perder nem contar de novo | EC-23, EC-24 |
| Reconciliação em lote (Lambda) | O caminho rápido erra às vezes; o lento confere e corrige | EC-11, EC-23 |
| Estrutura probabilística (count-min sketch, filtro de Bloom) | Contar ou testar pertinência em bilhões de itens com memória fixa e erro conhecido | EC-24, EC-31 |
| Defesa em camadas | Nenhuma proteção sozinha basta | EC-09 |
