# EC-32 — Sincronização de arquivos entre dispositivos (tipo Dropbox)

- **Fonte:**
  - [vídeo 24](https://www.youtube.com/watch?v=_UZ1ngy-kOI&t=199s) 00:03:19 – 00:56:41, Evan (ex-staff engineer da Meta e cofundador do Hello Interview), "Design Dropbox or Google Drive", Hello Interview, 2024. Trechos usados:
    - os requisitos: upload, download e sync em 00:03:45 – 00:04:00, sem construir o blob storage em 00:04:30, disponibilidade acima de consistência em 00:05:40, latência baixa em 00:06:38, arquivos de 50 GB em 00:07:01, upload retomável em 00:07:14, integridade em 00:07:29, sem contas no começo em 00:08:20;
    - entidades em 00:10:10; a API: `POST /files` em 00:11:39, `GET /files/{id}` em 00:12:01, mudanças desde um timestamp em 00:12:47, "essa API está errada" em 00:13:40, o usuário pelo JWT em 00:14:42;
    - o desenho de alto nível:
      - o API gateway em 00:16:02, o serviço de arquivos em 00:16:33, o blob storage e o banco de metadados em 00:17:02 – 00:18:45, o download direto do S3 em 00:20:03;
      - a lógica no cliente em 00:20:55, a pasta local e o app em 00:21:36, as duas direções do sync em 00:22:14;
      - o serviço de sync e o `updated_at` em 00:23:09 – 00:23:56, os metadados completos na resposta em 00:24:21, FileSystemWatcher e FSEvents em 00:25:07 – 00:25:44, o banco local em 00:26:35;
    - arquivos grandes:
      - "só funciona até 5 a 10 MB" em 00:29:28, o upload duplo em 00:29:47, o limite de 10 MB do API Gateway em 00:30:29;
      - a URL pré-assinada em 00:31:43, o que ela restringe em 00:31:58, a validade em 00:32:21, 1 h 12 min para 50 GB em 00:33:09;
      - chunks de 5 MB em 00:33:48, o status por chunk em 00:34:18, SQL ou NoSQL em 00:34:42, a lista de chunks no item do DynamoDB em 00:35:19 – 00:35:47, retomar comparando chunks em 00:36:12, o fingerprint como id em 00:37:02 – 00:37:26;
    - o status do chunk: o cliente que mente em 00:38:20 – 00:39:08, trust but verify em 00:39:23, as notificações do S3 em 00:39:56 – 00:40:31, o multipart upload em 00:40:39, sem notificação por parte em 00:41:04;
    - latência: chunks em paralelo e tamanho adaptativo em 00:41:43 – 00:42:08, a CDN em 00:42:17 – 00:43:52, a compressão por tipo de arquivo em 00:43:59 – 00:45:11;
    - o sync:
      - rápido e consistente em 00:46:12, o polling adaptativo em 00:46:44 – 00:47:23, WebSocket e long polling descartados em 00:47:23 – 00:48:35, o delta sync em 00:48:52 – 00:49:54;
      - consultar o banco pela pasta em 00:50:22, o barramento de eventos com cursor em 00:50:48 – 00:52:44, o cursor guardado na pasta em 00:51:41, partição e snapshot em 00:52:52, "exagero" em 00:53:20;
      - a reconciliação em 00:54:37 – 00:55:45, a API corrigida em 00:55:55 – 00:56:34.
  - Onde o vídeo para:
    - a documentação da AWS: [multipart upload](https://docs.aws.amazon.com/AmazonS3/latest/userguide/mpuoverview.html) e os [limites dele](https://docs.aws.amazon.com/AmazonS3/latest/userguide/qfacts.html), [URLs pré-assinadas](https://docs.aws.amazon.com/AmazonS3/latest/userguide/using-presigned-url.html), [checksum no upload](https://docs.aws.amazon.com/AmazonS3/latest/userguide/checking-object-integrity.html), [abortar uploads incompletos](https://docs.aws.amazon.com/AmazonS3/latest/userguide/mpu-abort-incomplete-mpu-lifecycle-config.html), [tipos de notificação](https://docs.aws.amazon.com/AmazonS3/latest/userguide/notification-how-to-event-types-and-destinations.html), [limites do API Gateway](https://docs.aws.amazon.com/apigateway/latest/developerguide/api-gateway-execution-service-limits-table.html) e [do DynamoDB](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Constraints.html);
    - a documentação do Dropbox: o [content hash](https://docs.dropboxapi.com/dropbox-api/docs/technical-reference/content-hash) (blocos de 4 MiB com SHA-256), a API de arquivos ([`list_folder`](https://docs.dropboxapi.com/dropbox-api/api-reference/user-endpoints/files/list-folder.md), [`list_folder/continue`](https://docs.dropboxapi.com/dropbox-api/api-reference/user-endpoints/files/list-folder-continue.md), [`list_folder/longpoll`](https://docs.dropboxapi.com/dropbox-api/api-reference/user-endpoints/files/list-folder-longpoll.md) e as upload sessions, com `WriteMode` e `rev`) e a central de ajuda sobre [tamanho máximo](https://help.dropbox.com/sync/upload-limitations) e [cópia em conflito](https://help.dropbox.com/organize/conflicted-copy);
    - os posts do Dropbox sobre o Nucleus, o motor de sync reescrito: [Jayakar, "Rewriting the heart of our sync engine"](https://dropbox.tech/infrastructure/rewriting-the-heart-of-our-sync-engine) (2020) e [Goldberg, "Testing sync at Dropbox"](https://dropbox.tech/infrastructure/-testing-our-new-sync-engine) (2020);
    - [Muthitacharoen, Chen e Mazières, "A Low-bandwidth Network File System"](https://www.scs.stanford.edu/nyu/02fa/sched/lbfs.pdf) (SOSP 2001, o LBFS): chunks cortados pelo conteúdo (3.1);
    - os slides de [Drago et al., "Inside Dropbox: Understanding Personal Cloud Storage Services"](https://dev-research.spec.org/fileadmin/user_upload/documents/rg_cloud/DragoInsideDropbox.pdf) (IMC 2012): o protocolo do cliente e o tráfego medido em 42 dias;
    - a [versão escrita do Hello Interview](https://www.hellointerview.com/learn/system-design/problem-breakdowns/dropbox), que usa WebSocket ou SSE com polling de reserva e escolhe last write wins nos conflitos.
  - O que o vídeo erra:
    - **o tamanho da parte contra o número de partes** (00:07:09, 00:33:56 e 00:40:39): o vídeo diz que 50 GB é exatamente o que o Dropbox aceita e corta o arquivo em partes de 5 MB. O multipart do S3 aceita no máximo 10.000 partes, de 5 MiB a 5 GiB. Com partes de 5 MiB, o maior arquivo tem ~48,8 GiB, e 50 GiB não cabem. A central de ajuda do Dropbox fala hoje em 2 TB por arquivo, e recomenda o app acima de 375 GB, porque pelo site o upload pode não terminar. Para 2 TB, cada parte precisa de ~210 MiB. O tamanho da parte cresce com o arquivo;
    - **dois desenhos misturados** (00:35:40 – 00:41:18): o vídeo dá a cada chunk um link próprio no S3 e o hash como id, e logo depois diz que o multipart do S3 faz o mesmo. São coisas diferentes:
      - **no multipart**, o resultado é um objeto só. A parte não é um objeto: tem número e ETag, e vira um trecho do objeto no `CompleteMultipartUpload`. O multipart não divide o arquivo: quem divide é o cliente. Para retomar, o cliente lista as partes que o S3 já tem (`ListParts`) e manda o resto;
      - **com blocos endereçados pelo conteúdo,** cada bloco é um objeto cuja chave é o hash dele, e o arquivo é a lista de hashes. Só esse desenho dá o delta sync que o vídeo propõe (00:48:52) e a deduplicação. O Dropbox corta os arquivos em blocos de até 4 MiB (Drago et al., slide 2), e o content hash da API é calculado sobre blocos de 4 MiB com SHA-256. A API recebe arquivos grandes em upload sessions, sem o limite de 10.000 partes;
    - **a lista de chunks no item do DynamoDB** (00:35:19 – 00:35:47): um item tem no máximo 400 KB, com os nomes dos atributos. Com 10.000 chunks, cada um com o hash em hexadecimal, o status e o link (~200 bytes), a lista tem ~2 MB. E cada mudança de status reescreve o item inteiro. O vídeo cita a tabela de chunks à parte (00:35:04) e a descarta;
    - **o long polling descartado** (00:48:11 – 00:48:35): o vídeo diz que o long polling serve quando a resposta vem logo e que aqui não se sabe quando a mudança vem. É o contrário: ele existe para quando não se sabe. O servidor segura o pedido até haver mudança ou o tempo acabar, e o cliente pede de novo. A API do Dropbox faz isso em `list_folder/longpoll`: recebe o cursor, espera 30 s por padrão mais até 90 s de jitter e responde se há mudanças, com um `backoff` opcional. Em 2012, o cliente desktop mantinha aberta uma conexão com o servidor de notificação, com o id do dispositivo (Drago et al., slide 4);
    - **o cursor guardado na pasta** (00:51:41): com dois dispositivos na mesma pasta, cada um está num ponto diferente do log. Com um cursor só, um deles pula eventos ou relê os já aplicados. O cursor é por dispositivo, e na API do Dropbox quem o guarda é o cliente (`list_folder/continue` devolve o próximo).
  - O que mudou depois do vídeo: em 2024, o S3 não avisava a chegada de cada parte de um multipart (00:41:04). Em 2026, junto com a API `GetPart`, a AWS passou a publicar `s3:MultipartUpload:PartUploaded`. Como as outras notificações do S3, ela pode chegar mais de uma vez e fora de ordem.
  - O que o vídeo omite:
    - **o conflito:** dois dispositivos editam o mesmo arquivo antes de sincronizar. O vídeo não trata o caso. A versão escrita escolhe last write wins, que descarta uma das edições sem avisar. O Dropbox grava condicionado à revisão que o cliente conhece (`WriteMode` `update` com `rev`). Se a revisão mudou, a edição vira uma "cópia em conflito", com o nome de quem editou e a data (central de ajuda). O post de testes do Nucleus põe a perda de dado que o usuário quis sincronizar como a falha a evitar a qualquer custo;
    - **local ou remoto?** O banco local do vídeo (00:26:35) guarda o que está na pasta. Sem guardar também o último estado sincronizado, o cliente não distingue "apaguei aqui" de "criaram lá". O Nucleus guarda três árvores: a remota, a local e a sincronizada, que faz o papel da base de um merge (Goldberg, 2020);
    - **o arquivo apagado e o commit atrasado:** consultar `updated_at > T` (00:23:47 e 00:50:30) não vê a linha apagada, que precisa de tombstone (EC-19). Também perde a escrita cuja transação ganhou o timestamp antes da leitura e fez commit depois, e a escrita de um servidor com o relógio atrasado. É o buraco na sequência do EC-29. Uma posição atribuída no commit resolve os dois;
    - **o chunk fixo e a inserção:** com chunks de tamanho fixo, o delta sync só economiza quando a mudança não desloca o resto. Um byte inserido no início muda todos os chunks (LBFS, 3.1). O LBFS corta pelo conteúdo: calcula um fingerprint de Rabin numa janela de 48 bytes e corta quando os 13 bits de baixo dão um valor escolhido. Isso dá chunks de ~8 KB em média, com mínimo de 2 KB e máximo de 64 KB (3.1 e 3.1.2). Com compressão e cache, ele usa mais de uma ordem de grandeza menos banda (resumo do artigo). O Dropbox usa blocos fixos de 4 MiB;
    - **mover e renomear:** o cliente vê o disco por caminhos (00:25:07). O motor antigo do Dropbox identificava cada nó pelo caminho: renomear virava apagar e criar, e mover uma pasta virava uma operação para cada arquivo dentro dela. O Nucleus dá um id a cada nó, e mover vira mudar um atributo (Jayakar, 2020; Goldberg, 2020);
    - **o arquivo pequeno:** em 2012, de 40% a 80% dos fluxos de upload tinham menos de 100 kB, conforme a rede medida. O cliente confirmava pedaço a pedaço, e 100 pedaços levavam mais de 30 s por causa do RTT. Juntar os pedaços pequenos numa requisição aumentou a vazão média em até 65% (Drago et al., slides 8, 10 e 11);
    - **o lixo:** as partes de um multipart que nunca termina são cobradas até alguém abortar o upload, e o S3 tem uma regra de ciclo de vida para isso (`AbortIncompleteMultipartUpload`). Com blocos por hash, o bloco que nenhum arquivo usa precisa de coleta, sem apagar o que acabou de chegar para um commit em andamento;
    - **o teste do sync:** a reconciliação (00:54:37) acha a divergência depois que ela aconteceu. O Nucleus é determinístico dada uma semente. Um testador gera três árvores aleatórias e confere que o planejador termina e converge, e outro simula disco, rede e relógio, com falhas e quedas. São dezenas de milhões de execuções por noite (Goldberg, 2020).
- **Dificuldade:** intermediário/avançado
- **Relação com outros ECs:**
  - O EC-10 assina URLs com HMAC e pergunta o que muda com arquivos de 1 GB. Aqui é a resposta: o mesmo storage simulado ganha multipart, checksum e notificações.
  - O EC-12 faz upload direto por URL pré-assinada, com mídia pequena. Aqui o arquivo é grande, a rede cai no meio e o arquivo muda depois.
  - O EC-29 mostra o buraco na sequência e a posição de leitura de cada assinante. O polling por `updated_at` tem o mesmo buraco, e o cursor do dispositivo é a posição dele.
  - O EC-22 é o Kafka que o vídeo cita (00:51:13). O offset do consumidor é o cursor do dispositivo, e a retenção explica por que o cursor pode ficar inválido.
  - O EC-19 traz o tombstone do arquivo apagado e a anti-entropia da reconciliação. O EC-28 reconcilia conjuntos com Bloom e dá nome às coisas pelo hash do conteúdo, como os blocos daqui.
  - O EC-21 junta edições concorrentes com CRDT, olhando dentro do documento. Aqui o arquivo é opaco, e o conflito vira uma cópia.
  - O EC-31 usa o hash do conteúdo para responder "já vi?". Aqui o hash vira o nome do bloco.
  - O EC-03 traz a entrega at-least-once e a idempotência das notificações do storage. O EC-17 traz o jitter que espalha os pedidos de long polling.
- **Conceitos de system design:** metadados separados dos bytes, upload direto por URL pré-assinada, limite de corpo no gateway, multipart upload, upload retomável, tamanho da parte contra limite de partes, trust but verify, notificação do storage (at-least-once), checksum no upload, item grande e amplificação de escrita, blocos endereçados pelo conteúdo, delta sync, deduplicação, chunking pelo conteúdo (Rabin), compressão por tipo, agrupar pedaços pequenos, coleta de blocos órfãos, log de mudanças com cursor por dispositivo, buraco na sequência, tombstone, compactação e reset do cursor, polling adaptativo, long polling com jitter e backoff, thundering herd, revisão e escrita condicional, cópia em conflito, três árvores (base do merge), id estável vs caminho, mover atômico, reconciliação com hashes por pasta, teste aleatório determinístico com semente

## Objetivo de aprendizado
Manter a mesma pasta igual em vários dispositivos, com arquivos grandes, redes que caem e edições offline, sem perder nenhuma edição. Três lições:
- Metadados e bytes seguem caminhos diferentes. Os bytes vão direto ao storage, e o servidor só confia no que confere lá. A forma de cortar o arquivo decide o resto: retomar o upload, mandar só o que mudou e não guardar duas vezes o mesmo bloco.
- Sincronizar é ler um log de mudanças a partir de uma posição. Um timestamp não serve de posição: perde o que foi apagado e o que fez commit atrasado. A posição é por dispositivo, e o aviso de que há novidade pode ser um pedido que espera.
- Saber "quem mudou o quê" exige lembrar o último estado sincronizado. Sem ele, o cliente confunde apagar com criar. Com ele, a edição concorrente vira conflito explícito, e a regra é não perder nada.

## Contexto
Um usuário instala o app em vários dispositivos e escolhe uma pasta. O que ele cria, muda, renomeia, move ou apaga num dispositivo aparece nos outros, e também pela API (download). Os arquivos vão de poucos bytes a dezenas de GB. O vídeo fala em centenas de milhões de usuários ativos por dia (00:08:35).

Premissas:
- **um usuário, vários dispositivos:** sem compartilhamento entre usuários;
- **o storage simulado** (tipo S3), escrito para o laboratório:
  - `PUT` e `GET` por chave e URLs assinadas com HMAC e validade, como no EC-10;
  - multipart: criar, enviar parte, listar partes, completar e abortar. Os limites são configuráveis: parte mínima de 5 MiB e máximo de 100 partes no laboratório, para o problema das 10.000 partes aparecer com arquivos de 1 GB;
  - checksum SHA-256 opcional no upload: um corpo que não bate é recusado;
  - notificações num webhook, com atraso, duplicatas e reordenação configuráveis;
  - uma regra que aborta uploads incompletos depois de N minutos;
  - latência, falhas e banda configuráveis;
- **o gateway** recusa corpos acima de 10 MB, como o API Gateway (00:30:29);
- **os dispositivos simulados:** cada um é um container com uma pasta, o app de sync e um SQLite local. Um simulador de usuário cria, edita (sobrescrever, inserir no meio, anexar), renomeia, move e apaga arquivos e pastas, e tira dispositivos da rede por um tempo. Ele guarda o histórico de edições, que é a verdade para os testes;
- **a rede de cada dispositivo:** banda (padrão 20 Mbps), RTT (padrão 50 ms) e quedas configuráveis;
- **escala de laboratório:** arquivos até 2 GB no lugar de 50 GB, 3 dispositivos nos testes de correção e até 1.000 clientes simulados (só o protocolo de sync, sem pasta real) nos testes de carga;
- Postgres para os metadados e o log.

## Requisitos funcionais
- [ ] RF-01 — Upload de arquivos de até `MAX_FILE` (2 GB no laboratório) (00:03:45 e 00:07:01).
- [ ] RF-02 — Download de um arquivo pela API (00:03:53).
- [ ] RF-03 — Sincronizar a pasta entre os dispositivos nos dois sentidos: criar, mudar e apagar arquivos e pastas (00:04:00). Renomear e mover entram na Etapa 5.
- [ ] RF-04 — (Etapa 2) Upload retomável: depois de uma queda, o upload continua da última parte confirmada (00:07:14).
- [ ] RF-05 — (Etapa 3) Delta sync: mudar um trecho de um arquivo grande transfere só os blocos novos, nos dois sentidos (00:48:52).
- [ ] RF-06 — (Etapa 4) Uma mudança num dispositivo chega aos outros sem que eles consultem o servidor a cada segundo.
- [ ] RF-07 — (Etapa 5) Edições concorrentes no mesmo arquivo não perdem nenhuma versão. A que chega depois vira uma cópia em conflito.
- [ ] RF-08 — Estado do sync por dispositivo: em dia, pendente (arquivos e bytes) ou com conflitos.

## Requisitos não funcionais
- RNF-01 — Integridade (00:07:29): quando as edições param e a rede volta, todos os dispositivos e o servidor ficam iguais, com o mesmo hash por arquivo, em até 30 s. Nenhuma edição do histórico do simulador se perde: ela está no arquivo ou numa cópia em conflito.
- RNF-02 — Disponibilidade acima de consistência (00:05:40): um dispositivo sem rede, ou com o servidor fora do ar, continua lendo e editando a pasta local.
- RNF-03 — Propagação: na Etapa 4, um arquivo pequeno gravado num dispositivo aparece nos outros em p99 < 5 s.
- RNF-04 — Eficiência: bytes enviados por byte mudado; o upload de um arquivo grande usa mais de 80% da banda do dispositivo.
- RNF-05 — Custo do aviso: requisições por dispositivo por hora com a pasta parada.
- RNF-06 — O servidor não confia no cliente sobre o que está no storage (00:38:55), e as URLs assinadas valem poucos minutos.
- RNF-07 — Tudo mensurável:
  - bytes por direção e por dispositivo, e bytes que passam pelo serviço;
  - partes enviadas e reenviadas, uploads abandonados e bytes órfãos no storage;
  - blocos enviados, blocos já existentes e bytes de metadados por arquivo;
  - requisições de sync por dispositivo e latência de propagação;
  - mudanças perdidas e edições perdidas, contra o histórico do simulador;
  - conflitos e divergências achadas pela reconciliação.

## Estimativas de capacidade
- **O tempo de um upload:** 50 GB a 100 Mbps são 4.000 s, 1 h 07 min. A 1 h 12 min do vídeo (00:33:18) vale para 50 GiB. Se a conexão cai em média uma vez por hora (premissa), um upload de 1 h 07 min que recomeça do zero termina sem queda em e^(−1,1) ≈ 33% das tentativas. Retomar é requisito, não detalhe.
- **Partes:**
  - 10.000 partes × 5 MiB ≈ 48,8 GiB. Para 50 GiB, a parte precisa de pelo menos 5,12 MiB;
  - para 375 GB, ~36 MiB; para 2 TB, ~210 MiB;
  - uma parte de 210 MiB a 20 Mbps leva ~88 s. Cada queda custa até isso, e partes em paralelo dividem a banda.
- **Metadados de um arquivo:**
  - na lista dentro do item (00:35:47): 10.000 chunks × ~200 bytes ≈ 2 MB, cinco vezes os 400 KB do DynamoDB;
  - com blocos de 4 MiB e SHA-256 binário (32 bytes), 50 GB são ~11.900 blocos e ~380 KB de hashes; 2 TB são ~524 mil blocos e ~16 MiB. A lista vai para linhas, ou para um objeto à parte;
  - com o corte pelo conteúdo do LBFS (~8 KB), 50 GB viram ~6 milhões de blocos e ~200 MB de hashes. Daí o Dropbox usar 4 MiB, e daí o tamanho médio do bloco ser um parâmetro.
- **O aviso de mudança,** com 100 milhões de dispositivos ligados (premissa):
  - polling a cada 60 s: ~1,7 milhão de requisições por segundo, quase todas vazias, e 30 s de espera média;
  - long polling de 30 s mais até 90 s de jitter (média ~75 s): ~1,3 milhão por segundo, aviso em um RTT, mas 100 milhões de conexões abertas;
  - a escolha não é entre ter ou não ter conexão aberta. É entre requisições vazias e conexões paradas, e quanto atraso o produto aceita (00:47:56).
- **Arquivos pequenos:** com RTT de 100 ms e uma confirmação por pedaço, 1.000 arquivos de 10 KB levam ≥ 100 s de ida e volta para 10 MB, que a 20 Mbps passariam em 4 s.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/uploads` | Metadados (caminho, tamanho, hash) → id do upload e URL assinada (Etapa 1: o corpo vai pelo gateway; Etapa 2: uma URL por parte) |
| GET | `/uploads/{id}` | Partes que o storage já tem, para retomar |
| POST | `/uploads/{id}/complete` | O serviço confere no storage e só então marca o arquivo como pronto |
| POST | `/blocks/missing` | (Etapa 3) Lista de hashes → os que o servidor não tem, com URLs assinadas |
| POST | `/files/commit` | (Etapa 3) Caminho ou id, lista de hashes e revisão esperada → nova revisão, ou `409` com a revisão atual (Etapa 5) |
| GET | `/files/{id}` | Metadados, lista de blocos e URLs de download |
| GET | `/changes?since=` | Etapa 1: mudanças desde um timestamp (00:12:47) |
| GET | `/changes?cursor=` | Etapa 4: entradas, novo cursor e `has_more`; `410` se o cursor caiu fora do log |
| GET | `/changes/longpoll?cursor=&timeout=` | Etapa 4: responde `{changes, backoff}` quando há mudança ou o tempo acaba |
| GET | `/devices/{id}/status` | O RF-08 |
| GET | `/metrics` | Os contadores do RNF-07 |
| PUT, GET, POST, DELETE | `http://storage/...` | O storage simulado: objetos, multipart, checksum e URLs assinadas |
| POST | `/admin/rede`, `/admin/storage` | Banda, RTT, quedas e dispositivos fora da rede; latência, falhas e notificações atrasadas, duplicadas ou fora de ordem |
| GET | `/admin/verdade` | O histórico de edições do simulador e o estado esperado de cada arquivo |

## Modelo de dados
- **nodes:** id (estável, não o caminho), pai, nome, tipo (arquivo ou pasta), revisão, tamanho, content hash, apagado (tombstone), `updated_at` e, a partir da Etapa 4, a posição no log.
  - **Por que id e não caminho:** o caminho muda quando uma pasta acima é renomeada. Com o id, mover é mudar o pai e o nome de uma linha (Etapa 5).
- **file_blocks:** (id do nó, revisão, índice) → hash do bloco. Uma linha por bloco, não uma lista dentro da linha do arquivo.
- **blocks:** hash (chave), tamanho, chave no storage, contagem de referências e a data em que chegou. É a base da coleta de órfãos.
- **uploads** (Etapa 2): id do upload, nó, tamanho da parte, validade, e uma linha por parte com número, ETag, tamanho e estado.
- **log de mudanças** (Etapa 4): (posição, nó, revisão, operação). A posição vem de um contador por usuário incrementado dentro da transação do commit, então a ordem da posição é a ordem de commit, sem buraco (EC-29). Apagar é uma entrada.
- **No cliente** (SQLite): o cursor, o mapa de inode para id do nó, os hashes dos blocos que ele tem e, na Etapa 5, as três árvores.
- **Postgres ou DynamoDB?** O vídeo descarta a discussão (00:34:42) e escolhe DynamoDB. O que pesa aqui é o commit atômico de vários blocos com a revisão esperada e o contador do log na mesma transação. No Postgres, isso é uma transação. No DynamoDB, uma transação de itens, com limites de tamanho. Discutir no `NOTES.md`.

## Arquitetura alvo
```mermaid
flowchart LR
  subgraph D1[Dispositivo 1]
    P1[Pasta local] <--> A1[App de sync<br/>watcher + 3 árvores]
    A1 --- L1[(SQLite<br/>cursor, inodes, blocos)]
  end
  subgraph D2[Dispositivo 2]
    A2[App de sync]
  end
  A1 -->|metadados, commit,<br/>cursor, long polling| GW[Gateway<br/>corpo até 10 MB]
  A2 --> GW
  GW --> F[Serviço de arquivos]
  GW --> S[Serviço de sync<br/>log + long polling]
  F --> M[(Postgres<br/>nós, blocos, log)]
  S --> M
  A1 -->|blocos por URL assinada| ST[(Storage simulado<br/>tipo S3)]
  A2 --> ST
  F -.confere.-> ST
  ST -.notificação.-> F
```

## Plano de implementação incremental

**Etapa 1 — O desenho de alto nível do vídeo** (00:15:12 – 00:27:35)
- O upload passa pelo gateway e pelo serviço de arquivos, com o arquivo inteiro no corpo. O serviço grava no storage, depois os metadados no Postgres.
- O download vai direto ao storage, por URL assinada (00:20:03).
- **O cliente:**
  - um watcher na pasta (inotify, o equivalente do FSEvents) e o SQLite com o que já está na pasta (00:26:35);
  - identifica cada arquivo pelo caminho;
  - a cada mudança local, envia o arquivo inteiro;
  - a cada N s, pergunta `GET /changes?since=` com o `updated_at` mais novo que já viu e baixa os arquivos inteiros;
  - a última gravação vence.
- **Mostrar:**
  - **o limite:** um arquivo de 20 MB toma `413` no gateway. Até 10 MB, cada byte passa duas vezes pela rede do serviço (00:29:47);
  - **a queda:** derrubar a conexão no meio do upload de um arquivo de 8 MB e repetir com quedas frequentes. Medir os bytes enviados por byte do arquivo;
  - **a mudança pequena:** mudar 1 byte de um arquivo de 8 MB manda 8 MB e faz cada outro dispositivo baixar 8 MB;
  - **o apagado:** o arquivo apagado num dispositivo continua nos outros, porque a linha some e `updated_at > T` não a vê;
  - **o commit atrasado:** com um atraso injetado entre calcular o `updated_at` e o commit, e com um servidor de API com o relógio 2 s atrasado, contar as mudanças que nunca chegam aos outros dispositivos;
  - **a edição concorrente:** dois dispositivos offline editam o mesmo arquivo. Uma das edições some, e o verificador a acha no histórico;
  - **renomear uma pasta** com 1.000 arquivos: 1.000 apagamentos e 1.000 uploads.

**Etapa 2 — Upload direto, em partes e retomável** (00:29:16 – 00:42:08)
- **URL assinada:** o cliente manda só os metadados e recebe URLs para enviar direto ao storage (00:31:43). O serviço não vê nenhum byte do arquivo.
  - O que a URL fixa (00:31:58)? No storage simulado, a assinatura cobre método, chave e validade, e opcionalmente o tamanho e o tipo declarados. Tentar enviar um corpo maior que o declarado, com e sem o tamanho na assinatura. Comparar no `NOTES.md` com o que o S3 assina por padrão.
- **Multipart:** criar o upload, uma URL por parte, partes em paralelo e `complete` com a lista de números e ETags.
  - **Tamanho da parte:** `max(parte mínima, ⌈tamanho / limite de partes⌉)`, arredondado para cima. O erro do vídeo é a parte fixa.
  - **Retomar:** o cliente guarda o id do upload no SQLite. Depois de uma queda, pede as partes que o storage tem (`GET /uploads/{id}`, que lista as partes no storage) e envia só as que faltam.
  - **As partes no banco:** uma linha por parte. Num experimento, a lista vai num JSON dentro da linha do upload, como o item do vídeo, e cada atualização reescreve a lista inteira.
- **Quem diz que a parte chegou** (00:38:20 – 00:41:18):
  - **confiar no cliente:** o cliente avisa, e o serviço marca;
  - **trust but verify:** o cliente avisa, e o serviço lista as partes no storage antes de marcar. O `complete` só sai se todas estiverem lá;
  - **notificação:** o storage avisa cada parte e o fim do upload. A notificação pode chegar duas vezes, atrasada ou fora de ordem, e o serviço a aplica de forma idempotente (EC-03).
- **Lixo:** a regra do storage aborta uploads incompletos depois de N minutos. Medir os bytes órfãos sem e com ela.
- **Banda** (00:41:43): partes em paralelo e um número de partes simultâneas que se ajusta pela vazão medida.
- **Mostrar:**
  - o `413` some, e o serviço passa zero bytes;
  - **retomar:** com quedas a cada 30 s, cada queda reenvia no máximo as partes em andamento;
  - **o limite de partes:** com o limite de 100 do laboratório, um arquivo de 1 GB com partes fixas de 5 MiB falha no `complete`. Com a parte que cresce, passa;
  - **a lista na linha:** bytes escritos no banco por upload de 100, 1.000 e 10.000 partes, com a lista num JSON e com uma linha por parte. Com o JSON, cresce com o quadrado;
  - **o cliente que mente:** um cliente modificado diz que enviou partes que não enviou. Com confiança, o arquivo aparece pronto e quebrado; com trust but verify ou notificação, nunca;
  - **notificações ruins:** com duplicatas, atraso e reordenação, o estado final é o mesmo;
  - **paralelismo:** vazão com 1, 4 e 8 partes simultâneas, com RTT de 20 e 200 ms.

**Etapa 3 — Blocos endereçados pelo conteúdo e delta sync** (00:36:30 – 00:37:49 e 00:48:52 – 00:50:01; LBFS; content hash do Dropbox)
- **O arquivo vira uma lista de hashes.** Cada bloco é um objeto com chave igual ao seu SHA-256. O content hash do arquivo segue o do Dropbox: o SHA-256 da concatenação dos SHA-256 dos blocos de 4 MiB, implementado à mão.
- **Upload:**
  - o cliente corta o arquivo e calcula os hashes;
  - pergunta quais o servidor não tem (`/blocks/missing`) e envia só esses, com o checksum na URL assinada. O storage recusa o bloco cujo conteúdo não bate com o nome, e a verificação não custa uma ida a mais;
  - faz o commit da lista. O servidor confere que todos os blocos existem antes de aceitar.
- **Download:** o cliente compara a lista nova com os blocos que já tem, em qualquer arquivo local, e baixa só os que faltam (00:49:26).
- **Como cortar:**
  - **blocos fixos** de 4 MiB, como o Dropbox;
  - **pelo conteúdo,** à mão, como o LBFS: fingerprint de Rabin numa janela deslizante de 48 bytes, corte quando os bits de baixo dão um valor escolhido, com mínimo e máximo. Média de 8 KB como no artigo e de 1 MiB para arquivos grandes, para medir o custo dos metadados.
- **Compressão por tipo** (00:43:59): comprimir o bloco no transporte quando o tipo do arquivo comprime. O hash é do conteúdo sem compressão.
- **Agrupar blocos pequenos:** vários blocos numa requisição (Drago et al., slide 11).
- **Coleta de órfãos:** contagem de referências por bloco. Um bloco sem referência só é apagado depois de um período de graça, porque um commit em andamento pode estar prestes a usá-lo.
- **Mostrar:**
  - **bytes por edição** num arquivo de 500 MB: sobrescrever 1 byte no meio, inserir 1 byte no começo e anexar 1 MB no fim, com o multipart da Etapa 2, com blocos fixos e com blocos pelo conteúdo;
  - **metadados por arquivo** com cada tamanho médio de bloco;
  - **dedup:** copiar um arquivo de 500 MB para outra pasta transfere zero bytes de conteúdo;
  - **compressão:** texto contra JPEG, em bytes e em tempo;
  - **arquivos pequenos:** 1.000 arquivos de 10 KB com RTT de 100 ms, sem e com agrupamento;
  - **a corrida da coleta:** sem o período de graça, um commit aponta para um bloco que a coleta acabou de apagar. Contar os arquivos quebrados.

**Etapa 4 — O log com cursor e o aviso por long polling** (00:46:44 – 00:54:29; API do Dropbox)
- **O log:** cada commit grava uma entrada com a posição tirada de um contador do usuário, na mesma transação. Apagar também grava uma entrada.
- **O cursor:**
  - é por dispositivo, e quem o guarda é o cliente. `/changes?cursor=` devolve as entradas, o próximo cursor e `has_more`;
  - a primeira sincronização de um dispositivo lista o estado atual e recebe o cursor do fim;
  - **compactação** (00:52:52): o log guarda só as últimas N entradas, ou os últimos N minutos. Um cursor mais velho recebe `410`, e o cliente relista o estado atual e confere o que tem, como o reset da API do Dropbox.
- **O aviso, em quatro versões:**
  - polling fixo, como na Etapa 1;
  - polling adaptativo (00:47:06): mais frequente depois de uma mudança recente, mais espaçado com a pasta parada;
  - long polling: o servidor segura o pedido até haver mudança depois do cursor ou o tempo acabar, com timeout mais jitter, e responde `backoff` quando está sobrecarregado. Ao receber `changes: true`, o cliente chama `/changes?cursor=`;
  - WebSocket ou SSE, como na versão escrita: só discutir (o EC-07 e o EC-12 já os implementam).
- **O erro do vídeo, para comparar:** um cursor só, guardado na pasta (00:51:41), com dois dispositivos.
- **Mostrar:**
  - **o buraco fechado:** com o commit atrasado e o relógio defasado da Etapa 1, zero mudanças perdidas, e o arquivo apagado chega aos outros;
  - **o cursor da pasta:** entradas puladas e repetidas com dois dispositivos, contra zero com o cursor por dispositivo;
  - **o custo do aviso:** requisições por dispositivo por hora com a pasta parada, e latência de propagação p50 e p99, com polling de 1, 10 e 60 s, adaptativo e long polling;
  - **o rebanho:** com 1.000 clientes de long polling, reiniciar o serviço de sync. Sem jitter, todos voltam no mesmo segundo; com jitter, espalhados. Com `backoff`, a carga cai sob sobrecarga;
  - **o dispositivo que sumiu:** um dispositivo fora da rede por mais que a retenção do log volta, recebe `410` e converge pela relistagem.

**Etapa 5 — Conflitos, três árvores, mover e renomear** (Nucleus; API do Dropbox)
- **Id estável:** cada arquivo e pasta tem um id no servidor. O cliente reconhece um move local pelo inode, que se mantém ao renomear, e manda "mudar o pai e o nome do nó X", não "apagar e criar".
- **Três árvores no SQLite** (Goldberg, 2020):
  - a **remota,** o que o servidor disse até o cursor;
  - a **local,** o que o watcher e a varredura viram no disco;
  - a **sincronizada,** o último estado em que as duas eram iguais.
  - O planejador compara cada uma com a sincronizada: mudou só a local, envia; só a remota, aplica; as duas, é conflito.
- **Commit condicional:** o commit leva a revisão que o cliente conhece. Se o servidor tem outra, responde `409`. O cliente grava a sua versão como "nome (cópia em conflito de <dispositivo> <data>)", envia essa cópia e aplica a do servidor. O Dropbox faz o mesmo com o nome da pessoa; aqui, com um usuário só, vai o do dispositivo.
- **Casos que o planejador precisa decidir:**
  - editar num dispositivo e apagar no outro: a edição não pode sumir;
  - mover um arquivo para uma pasta que o outro dispositivo apagou;
  - ciclos: um dispositivo move A para dentro de B, e outro move B para dentro de A. O motor antigo do Dropbox duplicava as pastas. No Nucleus, as pastas originais ficam, e a ordem final depende de qual move chega primeiro (Jayakar, 2020). Aqui, o servidor recusa o move que criaria o ciclo;
  - a ordem: o servidor nunca entrega um filho antes do pai (Goldberg, 2020).
- **Mostrar:**
  - **edições perdidas** contra o histórico do simulador: last write wins da Etapa 1 contra a revisão com cópia em conflito. A meta é zero;
  - **"apaguei aqui" ou "criaram lá"?** Em cenários gerados, sem a árvore sincronizada, a fração de casos em que o cliente ressuscita um arquivo apagado ou apaga um arquivo novo;
  - **mover uma pasta** com 1.000 arquivos: operações e bytes por caminho (Etapa 1) e por id. Contar os instantes em que outro dispositivo vê a pasta em dois lugares ou em nenhum;
  - **ciclo:** dois moves cruzados offline. Sem a checagem, pastas somem; com ela, uma das moves é recusada e o cliente volta a pasta para onde o servidor diz.

**Etapa 6 — Reconciliação e teste aleatório determinístico** (00:54:37 – 00:55:45; Goldberg, 2020)
- **Reconciliação** (00:55:23): de tempos em tempos, o cliente compara o servidor, o SQLite e a pasta, e corrige o que diverge.
  - **com a lista inteira:** o servidor manda todos os nós com os hashes;
  - **com hashes por pasta:** cada pasta tem o hash dos hashes dos filhos, e a comparação só desce onde diferem, como a anti-entropia do EC-19.
  - O storage também confere os blocos: recalcula o hash de uma amostra e acusa o bloco corrompido.
- **Testador aleatório determinístico:**
  - o app de sync roda contra um disco, uma rede e um relógio falsos, num laço sem threads reais;
  - uma semente gera o roteiro: edições, moves, quedas, dispositivos fora da rede, respostas atrasadas ou reordenadas e falhas do storage;
  - no fim, confere os invariantes: as três árvores convergem, nenhuma edição do roteiro se perde, nenhum erro interno e o planejador termina em até 200 passos, como no Nucleus;
  - na falha, imprime a semente e encolhe o roteiro até o menor que ainda falha. A mesma semente rodada duas vezes dá o mesmo resultado.
- **Bugs plantados:** uma opção liga cada um, como o último write vence, o cursor na pasta, a coleta sem período de graça e o planejador sem a árvore sincronizada.
- **Mostrar:**
  - **o testador:** quantas sementes até achar cada bug plantado, e o tamanho do roteiro depois de encolhido;
  - **a reconciliação:** divergências injetadas (uma linha apagada do SQLite, um bloco corrompido no storage, um arquivo mudado com o app desligado) achadas e corrigidas, e os bytes trocados com a lista inteira e com os hashes por pasta.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa, com o verificador comparando cada dispositivo com o histórico do simulador.
- [ ] Etapa 1: o `NOTES.md` traz o `413`, os bytes por byte mudado, as mudanças perdidas pelo `updated_at` e as edições perdidas.
- [ ] Etapa 2: zero bytes pelo serviço, retomada com no máximo as partes em andamento reenviadas por queda, o arquivo de 1 GB passa com o limite de 100 partes, e o cliente que mente não deixa nenhum arquivo quebrado como pronto.
- [ ] Etapa 3: inserir 1 byte no começo de um arquivo de 500 MB transfere menos de 1% dele com o corte pelo conteúdo, e copiar um arquivo transfere zero bytes de conteúdo. A coleta com período de graça não quebra nenhum arquivo.
- [ ] Etapa 4: zero mudanças perdidas com o commit atrasado e o relógio defasado, a propagação cumpre o RNF-03, e o `NOTES.md` traz o custo do aviso em cada versão.
- [ ] Etapa 5: zero edições perdidas com edições concorrentes, e mover uma pasta com 1.000 arquivos é uma operação.
- [ ] Etapa 6: o testador acha cada bug plantado, e a reconciliação corrige as divergências injetadas.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Linha de base:** bytes por byte mudado, mudanças perdidas e edições perdidas na Etapa 1.
2. **Retomada:** bytes reenviados e tempo total com quedas a cada 10, 30 e 60 s, com upload inteiro e com partes.
3. **Partes:** vazão com partes de 5, 16 e 64 MiB e 1, 4 e 8 simultâneas, com RTT de 20 e 200 ms; o maior arquivo com o limite de partes, com a parte fixa e com a que cresce.
4. **A lista no item:** bytes escritos no banco por upload de 100, 1.000 e 10.000 partes, em JSON e em linhas.
5. **Quem confirma a parte:** arquivos quebrados com o cliente que mente, em cada estratégia; o estado final com notificações duplicadas, atrasadas e fora de ordem.
6. **Delta:** bytes por tipo de edição (sobrescrever, inserir, anexar) com multipart, blocos fixos de 4 MiB e corte pelo conteúdo com média de 8 KB e de 1 MiB; metadados por arquivo em cada caso.
7. **Arquivos pequenos:** 1.000 arquivos de 10 KB com RTT de 100 ms, sem e com agrupamento.
8. **Aviso:** requisições por dispositivo por hora e propagação p50 e p99 com polling de 1, 10 e 60 s, adaptativo e long polling; 1.000 clientes num reinício, sem e com jitter.
9. **Mudanças perdidas:** `updated_at` contra o log com posição, com commit atrasado e relógio defasado; cursor na pasta contra cursor por dispositivo.
10. **Conflitos:** edições perdidas e cópias em conflito por taxa de edição concorrente; erros do planejador sem a árvore sincronizada.
11. **Testador:** sementes até achar cada bug plantado e tamanho do roteiro encolhido.

## Perguntas para reflexão
- Por que os bytes vão direto ao storage e os metadados passam pelo serviço? O que o serviço perde de controle, e como recupera?
- O cliente diz que a parte chegou. Quando vale confiar? O que muda quando o nome do bloco é o hash do conteúdo e o storage confere o checksum?
- Multipart ou blocos por hash: o que cada um dá (retomar, delta, dedup) e o que custa (metadados, coleta)?
- Bloco fixo de 4 MiB ou corte pelo conteúdo: qual ganha para um log que só cresce, um documento do Office, um banco SQLite e um vídeo?
- Com dedup entre usuários, o que o servidor revela quando responde "esse bloco eu já tenho"?
- Polling, long polling ou WebSocket: com 100 milhões de dispositivos, onde está o custo de cada um?
- Por que o cursor fica com o cliente? O que o servidor faz quando o log precisa encolher?
- Para que last write wins é aceitável? Por que o Dropbox prefere uma cópia em conflito a juntar o conteúdo, como o CRDT do EC-21?
- O vídeo põe disponibilidade acima de consistência (00:05:40). Onde o desenho final escolhe consistência mesmo assim?
- A reconciliação acha a divergência depois. O que o teste aleatório acha que ela não acha, e o que ela acha que o teste não acha?

## Fora de escopo
- Pastas compartilhadas entre usuários e permissões (a autorização é o EC-30; só discutir).
- Histórico de versões navegável e lixeira (00:53:28; só discutir).
- Construir o blob storage (00:04:30): o storage é um mock tipo S3.
- CDN (00:42:17; está no EC-10).
- Arquivos só online, baixados sob demanda (o Smart Sync do Dropbox).
- Sync pela rede local entre dispositivos (LAN sync; só discutir).
- Criptografia ponta a ponta, antivírus e cota de armazenamento.
- Juntar o conteúdo de edições concorrentes dentro do arquivo (EC-21).
- WebSocket e SSE (EC-07 e EC-12; só discutir).
- Multirregião: o vídeo imagina cinco data centers (00:42:56; só discutir).
