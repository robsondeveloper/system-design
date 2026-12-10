# EC-13 — App de fotos (tipo Instagram)

- **Fonte:** [vídeo 4](https://www.youtube.com/watch?v=SE2KF-vxvS0&t=105s) 00:01:45 – 01:25:34 (falhas do servidor único em 00:02:54, requisitos em 00:08:57, perguntas em 00:12:20, monólito em 00:17:33, escala em 00:21:44, load balancer em 00:30:01, sem estado em 00:35:39, modelo de dados em 00:44:08, SQL vs NoSQL em 00:50:51, índices em 00:57:23, cache em 01:02:16, TTL e invalidação em 01:07:26, réplicas em 01:13:43, failover e backup em 01:18:26, sharding em 01:19:53; labs em 00:43:04, 01:01:05, 01:12:54 e 01:24:03)
- **Dificuldade:** iniciante nas Etapas 1 a 4, intermediário nas Etapas 5 e 6
- **Relação com outros ECs:** aqui cada peça entra na versão mínima, quando um número medido pede. O balanceador é implementado no EC-05, as sessões no EC-08, as duas versões de read-your-writes no EC-10 e o feed com fan-out on write no EC-04. O que é novo neste EC: índices, stampede e corrida na invalidação do cache, failover, backup e hot shard.
- **Conceitos de system design:** servidor único e seus modos de falha, HLD vs LLD, requisitos funcionais e não funcionais, custo como requisito, monólito primeiro, escala vertical vs horizontal, load balancer, health check passivo, app sem estado, sticky sessions, padrões de acesso antes do banco, SQL vs NoSQL (JSONB), índice B-tree, índice composto, custo do índice na escrita, cache-aside, TTL vs invalidação ativa, corrida na invalidação, cache stampede (lock, jitter, renovação antecipada), política de eviction, réplicas de leitura, atraso de replicação, read-your-writes, failover, replicação síncrona vs assíncrona, split brain, backup, PITR, réplica atrasada, RPO e RTO, sharding, chave de partição, hot shard, `mod N` vs consistent hashing vs shards lógicos, scatter-gather

## Objetivo de aprendizado
Fazer um único app crescer de um servidor até réplicas e shards, adicionando cada peça só quando um número medido pede, e ver o problema novo que cada peça traz: o índice que custa escrita, a instância que esquece a sessão, o cache que serve dado errado, a réplica atrasada, o failover que perde escrita e a réplica que copia o `DELETE` errado. É a definição do vídeo (00:04:48): system design é decidir onde cada peça fica e quanto cada escolha custa.

## Contexto
Um app onde pessoas publicam fotos, seguem outras pessoas, rolam um feed, curtem e comentam (vídeo 00:09:12).
As cinco perguntas do vídeo (00:12:20 – 00:15:29) dão as premissas:
- hoje 10 mil usuários, dobrando a cada poucos meses;
- muito mais leitura que escrita;
- uma foto enviada nunca pode ser perdida, mas a contagem de curtidas pode errar por alguns segundos;
- o feed abre em menos de 200 ms, e o upload pode levar 2 a 3 s;
- o custo conta.

Premissas deste EC:
- o feed é montado na leitura (fan-out on read), porque o fan-out on write é o assunto do EC-04;
- o storage de fotos é o mock do EC-10 ou um mínimo com `PUT`/`GET` por chave, URL assinada e falhas configuráveis;
- autenticação é login com senha e sessão em cookie, sem refresh token nem OAuth (isso fica no EC-08);
- uma região só.

## Requisitos funcionais
- [ ] RF-01 — Cadastro, login e logout com sessão em cookie.
- [ ] RF-02 — Upload de foto com legenda. A miniatura é gerada no upload, e o `201` só sai com o original e a miniatura salvos e os metadados gravados.
- [ ] RF-03 — Perfil: card (nome, avatar, bio, seguidores, seguindo) e fotos do usuário, mais recentes primeiro, com paginação por cursor.
- [ ] RF-04 — Seguir e deixar de seguir, de forma idempotente.
- [ ] RF-05 — Feed: fotos de quem eu sigo, mais recentes primeiro, 30 por página, com paginação por cursor.
- [ ] RF-06 — Curtir e descurtir, de forma idempotente: a mesma pessoa nunca conta duas vezes (vídeo 00:07:04). Comentar e listar comentários.
- [ ] RF-07 — Apagar foto: foto, curtidas e comentários saem numa transação (vídeo 00:52:19), e depois o arquivo sai do storage.
- [ ] RF-08 — Conta privada: as fotos só aparecem para seguidores, em todas as rotas (perfil, feed, foto, imagem, trending).
- [ ] RF-09 — Trending: fotos mais curtidas da última hora.
- [ ] RF-10 — Preferências do usuário (tema, idioma, notificações) com formato livre, que muda de usuário para usuário (vídeo 00:54:44).

## Requisitos não funcionais
- RNF-01 — Latência: feed com p99 < 200 ms (vídeo 00:14:24). Upload em até 3 s.
- RNF-02 — Durabilidade: foto com `201` nunca se perde (00:13:42). O original fica fora do servidor de aplicação, os metadados ficam com réplica e backup, e a Etapa 5 mede quanto se perde em cada tipo de falha.
- RNF-03 — Consistência:
  - quem escreve vê a própria escrita na hora (read-your-writes, 01:16:46);
  - os outros podem ver com segundos de atraso;
  - a contagem de curtidas pode atrasar alguns segundos (00:14:01);
  - a configuração de privacidade nunca pode ser servida desatualizada (01:10:23).
- RNF-04 — App sem estado: qualquer instância atende qualquer requisição, e matar uma instância não desloga ninguém (Etapa 3).
- RNF-05 — Custo: cada componente novo é justificado por um número medido na etapa anterior (00:14:49). O `NOTES.md` diz qual número justificou a peça.

## Estimativas de capacidade
O vídeo dá poucos números. Os marcados como premissa são deste EC.
- **Crescimento:** 10 mil usuários dobrando a cada 3 meses (premissa para "a cada poucos meses", 00:12:46) chegam a 1 milhão em ~20 meses e aos 50 milhões do trecho de sharding (01:19:53) em ~3 anos. "Projetar para milhões" é projetar para daqui a menos de 2 anos.
- **Leitura vs escrita** (00:13:01): um usuário vê centenas a milhares de fotos por mês e publica 2 a 5. Isso dá de 20:1 (100 vistas, 5 publicadas) a mais de 1.000:1. É esse número que justifica o cache e as réplicas.
- **Uploads:** com 50 M usuários e 3 fotos por mês (premissa), são 150 M fotos por mês, ~58 por segundo em média e ~175 a 290 por segundo no pico (3 a 5×). Para o Postgres, essa escrita de metadados é pouca. O volume está nos arquivos: com 2 MB por foto (premissa), são 300 TB por mês. Por isso as fotos vão para object storage, nunca para o banco nem para o disco do servidor.
- **Metadados:** 1,8 bilhão de fotos por ano com ~300 bytes cada (linha + índices, premissa) dão ~0,5 TB por ano. As curtidas crescem mais rápido: com 5 curtidas por usuário por dia (premissa), são ~90 bilhões de linhas por ano. O 1 TB do vídeo (01:19:45) chega cedo.
- **Mas 1 TB cabe numa máquina.** Servidores com vários TB de NVMe são comuns. Antes do disco, costuma acabar outra coisa: escrita no primário, working set maior que a RAM, tempo de backup e de restore, tempo para criar um índice. A Etapa 6 começa medindo qual desses limites chega primeiro.
- **Feed** (00:49:02): quem segue 200 pessoas precisa das fotos recentes de 200 autores, ordenadas por tempo. Sem índice, é uma varredura da tabela de fotos. Com o índice certo, são 200 buscas curtas no índice e a junção das 30 mais recentes.
- **Cache vs banco** (01:03:32): o vídeo diz menos de 1 ms no Redis contra 20 a 30 ms no banco. Meça. Na mesma rede, uma busca por chave primária no Postgres costuma ficar perto de 1 ms. Os 20 a 30 ms cabem numa consulta pesada, como o feed. O cache ganha mais quando evita consulta cara e quando protege o banco de milhares de consultas iguais.
- **Stampede** (01:08:33): uma chave quente que expira com 1.000 requisições esperando vira até 1.000 consultas iguais no banco. Com um lock, vira uma.
- **Resharding** (01:22:38): de `mod 4` para `mod 5`, uma chave fica no mesmo shard só se `k mod 20` for 0, 1, 2 ou 3. Ficam 20% das chaves e mudam 80%. Com consistent hashing e nós virtuais, mudam ~20%.
- **Laboratório:** seed parametrizável, de 10 mil usuários (o "hoje" do vídeo) até o padrão de 100 mil usuários e 5 milhões de fotos (o tamanho do lab do vídeo, 01:01:07). Cada usuário segue em média 200 pessoas, o que dá 20 milhões de linhas em `follows`. Seguidores, fotos por autor e curtidas seguem uma distribuição de Zipf, para existirem celebridades.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/signup` | Cria usuário (senha com hash) |
| POST | `/login` / `/logout` | Cria / apaga a sessão (cookie `HttpOnly`) |
| GET | `/users/{id}` | Card do perfil: nome, avatar, bio, seguidores, seguindo |
| PATCH | `/me` | Bio, `is_private`, preferências (JSON livre) |
| GET | `/users/{id}/photos?cursor=` | Fotos do usuário, mais recentes primeiro |
| PUT / DELETE | `/users/{id}/follow` | Seguir / deixar de seguir (idempotente) |
| POST | `/photos` | Upload multipart (imagem + legenda) → `201 { id }` |
| GET | `/photos/{id}` | Metadados + contagem de curtidas |
| GET | `/photos/{id}/image?size=thumb\|full` | Etapas 1 e 2: o app serve o arquivo. Da Etapa 3 em diante: `302` para uma URL assinada do storage |
| DELETE | `/photos/{id}` | Apaga foto, curtidas e comentários numa transação, e depois o arquivo |
| PUT / DELETE | `/photos/{id}/like` | Curtir / descurtir (idempotente) |
| POST / GET | `/photos/{id}/comments` | Comentar / listar por cursor |
| GET | `/feed?cursor=` | Fotos de quem eu sigo, 30 por página |
| GET | `/trending` | Mais curtidas da última hora |
| GET | `/metrics` | Consultas por rota e por nó do banco (primário, réplica, shard), latência por rota, hits e misses do cache por tipo de dado, recargas por chave, atraso de replicação, sessões ativas |

Toda resposta traz o header `X-Instance` com a instância que atendeu, para os testes da Etapa 3.

## Modelo de dados
Postgres, pela justificativa que o próprio vídeo pede (00:56:16): os dados são relacionais, o feed junta `follows` e `photos`, e apagar uma foto precisa de transação.
- `users(id, username UNIQUE, email UNIQUE, password_hash, bio, avatar_key, is_private, preferences JSONB, created_at)`
- `photos(id, owner_id → users, caption, image_key, thumb_key, created_at)`. O registro guarda só a chave do arquivo no storage, como o vídeo diz (00:46:13), nunca o arquivo.
- `likes(photo_id, user_id, created_at, PRIMARY KEY (photo_id, user_id))`. A chave primária impede a curtida dupla e já serve "quantas curtidas tem a foto 42".
- `comments(id, photo_id, user_id, text, created_at)`
- `follows(follower_id, followee_id, created_at, PRIMARY KEY (follower_id, followee_id))`. A chave primária já serve "quem eu sigo".

Na Etapa 1, só chaves primárias e `UNIQUE`. Os outros índices entram na Etapa 2, a partir das consultas lentas medidas.
Sessões: em memória nas Etapas 1 e 2, no Redis (`session:{token}` com TTL) a partir da Etapa 3.
Cache, na Etapa 4: `photo:{id}`, `profile:{id}`, `feed:{user_id}:p1` e `trending`, cada tipo com sua política de expiração.

**Preferências em `JSONB`, não em MongoDB.** O vídeo põe as preferências e o comportamento do usuário num segundo banco NoSQL (00:54:44), com a regra "dado estruturado vai para SQL, dado não estruturado vai para NoSQL" (00:51:03). Um `JSONB` na própria linha do usuário guarda formatos que variam, sem outro banco para operar, fazer backup e monitorar. O `NOTES.md` diz em que ponto um segundo banco compensaria (volume de eventos de comportamento, por exemplo). Vale lembrar que o Elasticsearch, que o vídeo lista como banco NoSQL (00:53:59), é um motor de busca: no EC-11 ele é um índice derivado, e a fonte da verdade continua no Postgres.

## Arquitetura alvo
Depois da Etapa 5. A Etapa 6 troca o banco único por shards.

```mermaid
flowchart LR
  C[Cliente] --> LB[Nginx]
  LB --> A1[App 1] & A2[App 2] & A3[App 3]
  A1 & A2 & A3 <-->|sessões| RS[(Redis de sessões)]
  A1 & A2 & A3 <-->|cache-aside| RC[(Redis de cache)]
  A1 & A2 & A3 -- escrita --> P[(Postgres primário)]
  A1 & A2 & A3 -- leitura --> R1[(Réplica 1)] & R2[(Réplica 2)]
  P -- WAL --> R1 & R2
  P -- base backup + WAL arquivado --> BK[(Backup)]
  M[Monitor de failover] -. health check e promoção .-> P & R1 & R2
  A1 & A2 & A3 -- fotos --> ST[(Storage mock)]
  C -. URL assinada .-> ST
```

## Plano de implementação incremental

**Etapa 1 — Monólito num servidor só**
- Um app monolítico (vídeo 00:19:05) e um Postgres, com limites de CPU e memória no compose (`cpus: 1`) para simular a máquina de US$ 10 por mês (00:01:59). As fotos ficam no disco local do container do app.
- Todos os RFs, com sessão em memória e só as chaves primárias.
- A miniatura é gerada de forma síncrona no upload: é o "CPU redimensionando imagens" do vídeo (00:02:59).
- Seed parametrizável (usuários, fotos por autor, seguidos por usuário, curtidas, parâmetro de Zipf).
- Teste de carga com uma mistura de leitura e escrita parametrizável (padrão: 85% feed e perfil, 10% curtidas, 5% uploads).
- Medir p50 e p99 do feed com 10 mil usuários e depois com 100 mil usuários e 5 milhões de fotos. Achar o ponto em que o feed passa de 200 ms e qual recurso satura primeiro: CPU do app, CPU do banco ou disco.
- Reproduzir os três modos de falha do vídeo (00:02:54 – 00:04:22): CPU saturada, banco repetindo a mesma consulta e, ao recriar o container, fotos perdidas.

**Etapa 2 — Índices a partir da consulta lenta** (vídeo 00:57:23 – 01:01:05)
- Mostrar o problema: na Etapa 1, com 5 milhões de fotos, o feed e o perfil varrem a tabela inteira.
- Achar as consultas lentas antes de criar qualquer índice (01:00:34): `pg_stat_statements` ordenado por tempo total e `log_min_duration_statement`. Para cada uma, `EXPLAIN (ANALYZE, BUFFERS)` antes e depois.
- O vídeo indexa `posted_by` e `upload_time` separadamente (01:00:19). Comparar com um índice composto `(owner_id, created_at DESC)`. Para "fotos do Alan, mais recentes primeiro", o composto entrega as linhas já na ordem. Com dois índices separados, o banco usa um deles e ordena depois. Repetir a comparação para o feed (`owner_id IN (...200 ids) ORDER BY created_at DESC LIMIT 30`).
- Índices que o padrão de acesso pede e o vídeo não cita: `follows(followee_id)` para "quem segue o Alan" e `comments(photo_id, created_at)`.
- Custo na escrita (00:59:24): inserts por segundo em `photos` com 0, 1, 3 e 6 índices, e o tamanho de cada índice. O vídeo diz que o índice é "escrito de novo" a cada cadastro (00:59:32). Na verdade, cada insert acrescenta uma entrada na B-tree de cada índice. O custo cresce com o número de índices; com o tamanho da tabela, cresce devagar (a altura da árvore e o quanto do índice cabe na memória).
- O vídeo diz que as linhas crescem "exponencialmente" com os usuários (00:58:17). Elas crescem em proporção. O que muda é o custo da busca: a varredura cresce junto com a tabela, e a busca na B-tree cresce com o logaritmo dela. Mostrar com 1, 2 e 5 milhões de fotos.
- Curtidas: o vídeo conta as linhas (00:47:02). Medir `COUNT(*)` numa foto com 1 milhão de curtidas contra uma coluna `likes_count` atualizada na mesma transação, e a disputa pelo lock dessa linha quando milhares de pessoas curtem o mesmo post de celebridade.

**Etapa 3 — Vários servidores sem estado** (vídeo 00:21:44 – 00:43:46)
- Mostrar o problema: com os índices, o limite volta a ser a CPU do servidor único (rodar a carga da Etapa 1 de novo).
- Primeiro, mais CPU para o mesmo container (escala vertical, 00:21:44). Medir até onde sobe.
- Depois, 3 instâncias atrás do Nginx em round robin (00:33:13). O Nginx é importado aqui; o EC-05 implementa o balanceador. Sem mudar uma linha de código, aparecem dois bugs, cada um com um teste automatizado que o reproduz:
  1. logout aleatório: a sessão está na memória de outra instância (00:36:07, o mesmo bug do EC-08, Etapa 2);
  2. foto que some: o arquivo está no disco de outra instância (00:24:11).
- Correção: sessões no Redis com TTL (00:38:26) e fotos no storage mock (00:04:29). O download vira `302` para uma URL assinada, o mecanismo do EC-10.
- Alternativa descartada, mas medida: sticky sessions (00:39:01), com `ip_hash` ou `hash $cookie_...` no Nginx.
  - O k6 dentro do compose tem um IP só, então com `ip_hash` toda a carga cai numa instância.
  - Matar a instância de um usuário fixado desloga esse usuário enquanto a sessão estiver em memória.
  - Com a sessão no Redis, a afinidade deixa de quebrar o login, mas continua desequilibrando a carga.
- Health check (00:31:59): o vídeo descreve o balanceador perguntando a cada poucos segundos se o servidor está vivo. O Nginx open source só faz checagem passiva: tira o servidor do pool depois de `max_fails` erros dentro de `fail_timeout`. A checagem ativa fica no Nginx Plus, no HAProxy ou no Traefik. Repetir o lab do vídeo (00:43:26): matar uma instância no meio da carga e contar os erros dentro da janela passiva.
- Medir req/s com 1, 2 e 3 instâncias. O throughput para de subir quando o banco vira o gargalo, e isso justifica a Etapa 4.
- O balanceador agora é um ponto único de falha (00:35:04). Só discutir: a redundância dele é a Etapa 6 do EC-05.

**Etapa 4 — Cache: TTL, invalidação e stampede** (vídeo 01:02:16 – 01:13:06)
- Mostrar o problema: com acessos Zipf, o post e o perfil da celebridade (01:02:36) geram a mesma consulta milhares de vezes por segundo. Medir consultas por segundo no banco por chave.
- Cache-aside no Redis (01:03:53) para o registro da foto, o card do perfil, a primeira página do feed e o trending, com a política de expiração por tipo de dado que o vídeo sugere (01:10:38):

  | Dado | Política | Por quê |
  |------|----------|---------|
  | Primeira página do feed | TTL de 30 s | Atraso de segundos é aceitável |
  | Card do perfil | TTL de alguns minutos + invalidação ao editar | Muda pouco; o autor precisa ver a própria edição |
  | Trending | TTL de 60 s | Ninguém percebe 60 s de atraso |
  | Foto | TTL + invalidação ao apagar | Foto apagada não pode continuar visível (01:06:09) |
  | Privacidade e permissões | Invalidação ativa (vídeo: sem TTL nenhum) | Atraso expõe foto privada |

  A tabela é configurável. O `NOTES.md` justifica cada valor por um requisito.
- Reproduzir o lab do vídeo (01:12:54): mudar o dado direto no banco e ver o app servir o valor antigo até o TTL vencer.
- Invalidação: apagar a chave depois do commit, não antes. O vídeo manda gravar no banco e apagar do cache "ao mesmo tempo" (01:09:31). Mostrar o que acontece com cada ordem.
- **Corrida na invalidação.** Para privacidade, o vídeo recomenda invalidação sem TTL nenhum (01:10:53). Reproduzir num teste, com atraso injetado:
  1. o leitor não acha a chave no cache e lê do banco "conta pública";
  2. o dono torna a conta privada e o app apaga a chave;
  3. o leitor grava "conta pública" no cache.

  Sem TTL, o valor errado fica no cache para sempre, e fotos privadas aparecem para quem não segue. Comparar as correções: TTL curto como rede de segurança; gravar no cache só se a versão for mais nova (número de versão na linha, comparado num script Lua); apagar de novo depois de um atraso; ou não cachear a checagem de privacidade, que é uma busca por chave primária de ~1 ms.
- **Stampede** (01:08:43): dar a todas as chaves quentes o mesmo TTL e disparar 1.000 requisições na expiração. Contar as consultas ao banco. Implementar e comparar as defesas do vídeo (01:12:03 – 01:12:15):
  1. TTL com variação aleatória (jitter);
  2. uma requisição reconstrói a chave com um lock (`SET NX PX`), e as outras esperam ou recebem o valor antigo (stale-while-revalidate);
  3. renovação antecipada das chaves quentes, antes de expirarem.
- **Eviction** (01:11:28): `maxmemory` pequeno, comparando `allkeys-lru` e `allkeys-lfu` com acessos Zipf.
- O vídeo usa o mesmo Redis para sessões e cache (01:05:37). Fazer isso primeiro, com `allkeys-lru`: sob pressão de memória, o Redis apaga sessões e o logout aleatório da Etapa 3 volta. A política de eviction vale para a instância inteira, então a correção é separar as instâncias: sessões com `noeviction`, cache com LRU ou LFU.
- Medir hit rate, consultas por segundo no banco e p99 do feed, antes e depois.

**Etapa 5 — Réplicas, failover e backup** (vídeo 01:13:01 – 01:19:29)
- Mostrar o problema: o banco é o último ponto único de falha (01:13:40). Parar o Postgres tira o app inteiro do ar. E as leituras que o cache não pega ainda pesam no primário.
- **Réplicas** (01:13:43): replicação em streaming assíncrona, com 1 primário e 2 réplicas. Escritas só no primário, porque escrever em dois lugares gera o conflito X = 9 vs X = 13 do vídeo (01:14:58). Leituras nas réplicas.
  - O roteamento pode ficar no app ou num proxy (o vídeo põe um load balancer na frente das réplicas, 01:14:29).
  - O driver pode ajudar: uma string de conexão com vários hosts e `target_session_attrs=read-write` (libpq, pgx; `targetServerType=primary` no JDBC) conecta só no nó que aceita escrita, inclusive depois de um failover.
- Atraso de replicação (01:16:20): o vídeo diz que leva alguns milissegundos. Medir em repouso e sob carga de escrita (`pg_stat_replication.replay_lag`).
- Read-your-writes (01:16:46): implementar a regra do vídeo (leituras dos próprios dados vão ao primário) e medir a fração das leituras que volta ao primário. O EC-10 compara as duas versões.
- **Cache + réplica.** Repetir a corrida da Etapa 4 com a réplica atrasada (`recovery_min_apply_delay`): a invalidação apaga a chave e o próximo miss lê da réplica o valor antigo, que volta para o cache. Corrigir: recarregar do primário as chaves invalidadas, ou esperar a réplica alcançar o LSN da escrita.
- **Failover** (01:18:31). Implementar um monitor pequeno (Patroni e repmgr fazem isso em produção, mas aqui o objeto de estudo é a decisão):
  1. faz health check no primário a cada N segundos;
  2. depois de K falhas, escolhe a réplica com o maior LSN recebido;
  3. promove essa réplica (`pg_promote()`) e aponta a outra para ela (`primary_conninfo` + reload);
  4. impede que o primário antigo volte aceitando escrita (fencing): ele só volta como réplica, depois de `pg_rewind`.
- O vídeo diz que "o app não sai do ar" (01:18:31). Medir, matando o primário sob carga:
  - quanto tempo as escritas falham (detecção + promoção + reconexão);
  - quantas escritas confirmadas somem com a replicação assíncrona (o gerador de carga registra cada `201` e confere depois);
  - o mesmo com replicação síncrona (`synchronous_standby_names = 'ANY 1 (replica1, replica2)'`): zero escritas confirmadas perdidas, ao custo da latência de cada commit e de escritas travadas se as duas réplicas caírem.
- **Backup** (01:18:57 – 01:19:31). Reproduzir o lab: um `DELETE` errado no primário chega às duas réplicas em milissegundos. Comparar três formas de recuperar, medindo RPO (quanto dado se perde) e RTO (quanto tempo até voltar):
  1. `pg_dump` noturno: o "backup de segunda à noite" do vídeo perde tudo o que foi escrito desde então;
  2. PITR: `pg_basebackup` + WAL arquivado (`archive_command`) num volume separado (longe do sistema, 01:19:27), restaurando até o segundo antes do `DELETE` (`recovery_target_time`);
  3. réplica atrasada (`recovery_min_apply_delay = '1h'`): dá uma hora para perceber o erro e copiar os dados de volta.
- Um script automatizado restaura o backup num banco novo e confere a contagem de linhas. Backup que nunca foi restaurado não prova nada.

**Etapa 6 (opcional) — Sharding** (vídeo 01:19:53 – 01:24:21)
- Mostrar o problema: medir qual limite do primário chega primeiro (inserts por segundo de curtidas, working set contra a RAM, tempo de backup e de restore) e calcular a que escala ele chega. O vídeo motiva o sharding pelo tamanho (01:19:45).
- 4 instâncias de Postgres, sem réplicas no laboratório, com roteamento implementado no app:
  - **Chave:** `user_id` (01:21:16). Usuário, fotos e as curtidas e comentários de cada foto ficam no shard do dono da foto, para contar e listar sem cruzar shards.
  - **`follows`:** fica no shard de quem segue ("quem eu sigo", usado no feed). Uma tabela `followers`, no shard de quem é seguido, atende "quem segue o Alan". Seguir vira duas escritas em shards diferentes, sem transação: definir a ordem e como reparar se a segunda falhar.
  - **IDs:** um `photo_id` único entre shards, com o shard lógico embutido (tempo + shard + sequência, no estilo Snowflake do EC-12), para rotear `GET /photos/{id}` sem consultar nada.
- Três estratégias de roteamento, selecionáveis por config:
  1. `user_id mod N`, a regra do vídeo (01:21:29);
  2. consistent hashing com nós virtuais (reaproveitar o anel do EC-05);
  3. shards lógicos, que o vídeo não cita: um número fixo de shards lógicos (ex.: 256) calculado do `user_id`, que nunca muda, e uma tabela que diz em qual servidor fica cada um. O Instagram descreveu essa abordagem no blog de engenharia: milhares de shards lógicos (schemas do Postgres) espalhados por poucos servidores.
- O vídeo diz que, no consistent hashing, cada shard é dono de uma faixa de IDs de usuário e que o shard novo só pega uma faixa de um vizinho (01:23:33). As faixas são do espaço de hash, não de IDs: faixas de ID seriam particionamento por intervalo, com todos os usuários novos no último shard. E com um ponto só por shard, o novo alivia apenas um vizinho e o anel continua desequilibrado. Com nós virtuais, ele pega um pedaço pequeno de cada shard.
- O feed vira scatter-gather: agrupar os seguidos por shard, consultar os shards em paralelo e juntar as 30 fotos mais recentes. A junção que o banco fazia agora é código no app (01:23:39). Medir o p99 contra o banco único: o shard mais lento define a latência.
- Resharding de 4 para 5, movendo os dados de verdade, em cada estratégia: linhas movidas e tempo total. Migrar um usuário (ou um shard lógico) com a carga rodando: copiar, bloquear as escritas por um instante, trocar a rota e apagar a origem.
- **Hot shard** (01:21:57): o vídeo resolve com outra chave de partição, que espalhe as celebridades (01:22:12). Com hash, juntar as celebridades num shard é azar, e outra função de hash resolve. Mas uma celebridade sozinha pode gerar mais leitura do que um shard aguenta, e nenhuma chave de partição divide as leituras de uma única chave. Isso é trabalho do cache (Etapa 4) e de réplicas por shard. Medir a carga por shard com acessos Zipf, com e sem cache.

## Critérios de aceite
- [ ] Testes cobrem os RFs com os serviços reais do compose, incluindo conta privada em todas as rotas, curtida repetida e foto apagada.
- [ ] Etapa 1: o seed gera 100 mil usuários e 5 milhões de fotos com parâmetros. O `NOTES.md` traz o p99 do feed e o recurso que satura primeiro.
- [ ] Etapa 2: nenhuma das consultas principais faz `Seq Scan` em `photos`, `follows` ou `likes` (`EXPLAIN` no `NOTES.md`). O feed fica com p99 < 200 ms com 5 milhões de fotos, ou o `NOTES.md` explica o que impede. O custo de cada índice na escrita está medido.
- [ ] Etapa 3: com 3 instâncias em round robin, 1.000 requisições seguidas de um usuário logado → zero `401`. Uma foto enviada por uma instância é baixada por qualquer outra. Matar uma instância durante a carga gera erros só dentro da janela de checagem passiva do Nginx.
- [ ] Etapa 4: um teste reproduz a corrida na invalidação da privacidade e mostra a correção. Com o cache ligado, foto de conta privada nunca aparece para quem não segue. Bio editada aparece já na requisição seguinte ao `200`. 1.000 requisições simultâneas na expiração de uma chave quente geram no máximo 1 consulta ao banco com o lock.
- [ ] Etapa 4: sessões e cache em instâncias separadas do Redis; encher o cache não desloga ninguém.
- [ ] Etapa 5: com atraso de réplica injetado, o autor vê a própria foto logo depois do upload em 100% das tentativas.
- [ ] Etapa 5: matar o primário sob carga → as escritas voltam sem intervenção manual, e o `NOTES.md` traz o tempo medido. Com replicação síncrona, zero escritas confirmadas perdidas. O primário antigo, ao voltar, não aceita escrita.
- [ ] Etapa 5: um `DELETE` acidental é recuperado por PITR até o segundo anterior, e o script de restore roda sem intervenção.
- [ ] Etapa 6: de 4 para 5 shards, `mod N` move ~80% dos usuários e consistent hashing ~20%. O `NOTES.md` traz também a fração de linhas movidas, que com Zipf pode fugir disso. O feed funciona com seguidos espalhados por todos os shards.
- [ ] `NOTES.md` em cada etapa, dizendo qual número da etapa anterior justificou a peça nova.

## Experimentos
1. **Contas do vídeo:** refaça crescimento, uploads por segundo, bytes por mês e metadados. Qual premissa muda a arquitetura?
2. **Onde o servidor único quebra (Etapa 1):** p99 do feed por número de fotos (10 mil → 5 milhões) e por carga; o recurso que satura primeiro.
3. **Upload contra feed no monólito:** p99 do feed com e sem uma rajada de uploads, com as miniaturas disputando a CPU. É o argumento do vídeo para separar serviços (00:19:33).
4. **Índices:** p99 das consultas principais sem índice, com os dois índices do vídeo e com o composto; inserts por segundo com 0, 1, 3 e 6 índices; tamanho de cada índice.
5. **Contagem de curtidas:** `COUNT(*)` vs coluna contadora; espera por lock na linha da foto da celebridade.
6. **Escala:** req/s com 1, 2 e 3 instâncias e com mais CPU numa só; onde cada uma para de subir.
7. **Sticky vs round robin:** distribuição por instância com o k6 de um IP só; sessões perdidas ao matar uma instância, com sessão em memória e no Redis.
8. **Cache:** hit rate, consultas por segundo no banco e p99 do feed com e sem cache; latência de uma leitura no Redis contra uma busca por chave primária e contra o feed no Postgres.
9. **Stampede:** consultas ao banco na expiração de uma chave quente com 1.000 requisições, sem defesa e com cada uma das três.
10. **Eviction:** hit rate com `allkeys-lru` e `allkeys-lfu` sob Zipf; sessões apagadas quando dividem a instância com o cache.
11. **Réplicas:** atraso em repouso e sob carga de escrita; throughput de leitura com 0, 1 e 2 réplicas; fração das leituras que volta ao primário com read-your-writes.
12. **Failover:** tempo sem escrita; escritas confirmadas perdidas com replicação assíncrona e síncrona; latência de escrita das duas.
13. **Backup:** RPO e RTO de `pg_dump`, PITR e réplica atrasada, com 5 milhões de fotos.
14. **(Etapa 6) Shards:** linhas movidas e tempo de resharding em cada estratégia; p99 do feed com scatter-gather; carga por shard com Zipf, com e sem cache.

## Perguntas para reflexão
- "Desenhe o Instagram" é alto nível; "desenhe o botão de curtir" é baixo nível (00:07:04). Que partes deste EC são de alto nível e quais são de baixo nível?
- O vídeo diz que a maior máquina custa o dobro da segunda maior e entrega só 20% a mais (00:22:23). Confira numa tabela de preços de nuvem: dentro de uma família, o preço cresce quase em linha reta com as vCPUs. Onde está o limite real da escala vertical?
- A partir de qual número medido neste EC valeria tirar o upload do monólito? O que se ganha e o que passa a custar (00:19:33 – 00:20:37)?
- Com a sessão no Redis, sticky session ainda atrapalha? Em que caso ela ajuda?
- O vídeo trata privacidade com invalidação e sem TTL. Depois da corrida da Etapa 4, você cachearia a checagem de privacidade?
- Cache e réplica de leitura servem dado possivelmente velho. Quando cada um compensa? O que acontece quando os dois se juntam?
- Quem decide que o primário morreu? Se o monitor só perdeu a rede e o primário continua vivo, o que acontece? Por que Patroni e ferramentas parecidas usam consenso (etcd, Consul) para decidir? (O EC-20 implementa esse consenso.)
- Replicação síncrona trava as escritas se as réplicas caírem. Para fotos, que "nunca podem ser perdidas" (00:13:42), o que vale mais: aceitar a escrita ou garantir a cópia?
- O vídeo diz para particionar o mais tarde possível (01:23:39). Quanto tempo de crescimento o índice, o cache e as réplicas compraram antes disso?
- Com quantos seguidos o feed por consulta (fan-out on read) deixa de caber em 200 ms? A partir daí, o que o EC-04 muda?

## Fora de escopo
CDN e URL pré-assinada para upload direto (EC-10), fan-out on write e feed ranqueado (EC-04), redundância do load balancer (EC-05, Etapa 6), autenticação além de sessão com senha (EC-08), TLS e DNS (vídeo 00:26:18 – 00:27:53; o vídeo deixa o TLS para outro curso), separar o monólito em serviços (o vídeo promete para mais adiante no curso, 00:21:07; aqui só discutir no `NOTES.md`; a extração, com o custo da rede medido, está no EC-16, Etapa 3), MongoDB para preferências e comportamento (00:54:44; aqui `JSONB` e discussão), analytics de comportamento, busca, notificações (EC-03), vídeos e stories, multirregião.
