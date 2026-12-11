# EC-33 — Agendador de jobs distribuído com cron e DAGs (tipo Airflow)

- **Fonte:**
  - [vídeo 25](https://www.youtube.com/watch?v=pzDwYHRzEnk&t=15s) 00:00:15 – 00:30:17, Jordan (ex-engenheiro do Google), "Distributed Job Scheduler", canal Jordan has no life, 2024. Trechos usados:
    - o problema: binários executados em outro nó em 00:00:23, o DAG com dois crons em 00:00:39;
    - os requisitos: binários no S3 em 00:01:13, rodar uma vez só e o 2PC em 00:01:38, ver o status em 00:01:52, DAGs em 00:02:09, milhões de jobs por dia em 00:02:34;
    - a visão geral: o agendador recorrente em 00:02:57, a tabela consultada a cada 30 s ou 1 min em 00:03:14, os executores e o histórico em 00:03:23;
    - cron:
      - as duas tabelas em 00:04:06, a primeira ocorrência gravada no upload em 00:04:22, o CDC no lugar do 2PC em 00:04:46;
      - o executor agenda a próxima ocorrência em 00:05:09 – 00:05:41;
    - DAG:
      - a tabela de DAGs em 00:05:49, o exemplo de 5 jobs em 00:06:11, filhos e epochs em 00:06:38 – 00:08:04;
      - as raízes como filhas das folhas em 00:08:12 – 00:08:52, a ordenação topológica em 00:09:16, a transação de várias linhas em 00:09:32, o erro que se propaga em 00:10:19;
      - MySQL e depois MongoDB em 00:10:36 – 00:11:54, um DAG por partição em 00:10:52;
    - a tabela do agendador: as colunas em 00:12:03, o timestamp que vira prazo em 00:12:35 – 00:13:56;
    - desempenho: dados em memória e "bilhões" de tarefas em 00:14:20, o índice que se reordena e as travas da leitura em 00:14:36 – 00:15:15, partições em 00:15:23, réplica de leitura em 00:15:38 – 00:16:04;
    - balanceamento:
      - o consistent hashing em 00:16:39, o load balancer com pings em 00:17:04, o Kafka e a partição presa em 00:17:33 – 00:18:13, a fila em memória em 00:18:13 – 00:18:52;
      - as filas por nível em 00:18:57 – 00:20:52: a analogia com o sistema operacional em 00:19:24, 10 s, 1 min e 1 h em 00:19:56 – 00:20:13, os executores grandes lendo as filas de baixo em 00:20:22;
    - o status: em 00:20:53, o índice por status e timestamp em 00:21:42, réplicas para o usuário em 00:22:07, a partição por tempo e hash em 00:22:38;
    - uma vez só:
      - os quatro caminhos para rodar duas vezes em 00:23:17 – 00:24:06, at-least-once em 00:24:13;
      - a trava distribuída no ZooKeeper em 00:24:42, o TTL da trava em 00:25:15 – 00:25:46, "não é o fim do mundo" em 00:26:03, as três opções em 00:26:35 – 00:27:55;
    - o diagrama final em 00:27:59 – 00:30:17.
  - Onde o vídeo para:
    - a documentação do PostgreSQL sobre [MVCC](https://www.postgresql.org/docs/current/mvcc-intro.html) e [`SKIP LOCKED`](https://www.postgresql.org/docs/current/sql-select.html) (desde a [9.5](https://www.postgresql.org/docs/9.5/release-9-5.html)), e a do MySQL 8.0 sobre [leitura sem trava](https://dev.mysql.com/doc/refman/8.0/en/innodb-consistent-read.html) e [leitura com trava](https://dev.mysql.com/doc/refman/8.0/en/innodb-locking-reads.html);
    - a documentação do MongoDB sobre [atomicidade](https://www.mongodb.com/docs/manual/core/write-operations-atomicity/) e [transações](https://www.mongodb.com/docs/manual/core/transactions/);
    - o [CronJob do Kubernetes](https://kubernetes.io/docs/concepts/workloads/controllers/cron-jobs/) (criação aproximada, `concurrencyPolicy`, `startingDeadlineSeconds` e `timeZone`), as [execuções de DAG do Airflow](https://airflow.apache.org/docs/apache-airflow/stable/core-concepts/dag-run.html) (catchup e backfill) e as [regras de disparo](https://airflow.apache.org/docs/apache-airflow/stable/core-concepts/dags.html);
    - a [sintaxe de cron do Jenkins](https://www.jenkins.io/doc/book/pipeline/syntax/#cron-syntax) (o `H`) e o [cron(8) do Debian](https://manpages.debian.org/bookworm/cron/cron.8.en.html) (horário de verão);
    - o capítulo 8 do [OSTEP](https://pages.cs.wisc.edu/~remzi/OSTEP/cpu-sched-mlfq.pdf) (Arpaci-Dusseau), sobre a fila multinível com realimentação (MLFQ);
    - [Kleppmann, "How to do distributed locking"](https://martin.kleppmann.com/2016/02/08/how-to-do-distributed-locking.html) (2016), sobre o fencing token;
    - o [KIP-932](https://cwiki.apache.org/confluence/display/KAFKA/KIP-932%3A+Queues+for+Kafka) (filas no Kafka) e o [anúncio do Kafka 4.2](https://kafka.apache.org/blog/2026/02/17/apache-kafka-4.2.0-release-announcement/);
    - a parte aberta da [versão escrita do Hello Interview](https://www.hellointerview.com/learn/system-design/problem-breakdowns/job-scheduler) para o mesmo problema, que pede 10 mil jobs por segundo e início até 2 s depois do horário.
  - O que o vídeo erra:
    - **as travas da leitura** (00:14:36 – 00:15:15): o vídeo diz que ler a tabela pega muitas travas e disputa com as escritas. No PostgreSQL, ler nunca bloqueia escrever, e escrever nunca bloqueia ler (MVCC). No InnoDB, a leitura comum não põe trava nenhuma. A disputa de verdade é entre os agendadores que pegam as mesmas linhas. A resposta padrão é `SELECT ... FOR UPDATE SKIP LOCKED` (PostgreSQL 9.5, MySQL 8.0), que a documentação do MySQL indica para tabelas usadas como fila. Atualizar o timestamp indexado também não reordena uma lista: tira uma entrada da árvore B e põe outra, em O(log n);
    - **a fila multinível ao contrário** (00:19:24 – 00:19:47): o vídeo diz que, no sistema operacional, o job que não termina no tempo vai para uma fila de prioridade mais alta. No MLFQ é o contrário. O job que gasta a sua cota desce uma fila (OSTEP, regra 4), e as filas de baixo têm fatias de tempo mais longas. O objetivo é favorecer os jobs curtos sem saber de antemão quem é curto. E o sistema operacional pausa e retoma o job. O desenho do vídeo mata o job no limite e o roda de novo do começo: o trabalho feito se perde, e os efeitos colaterais acontecem de novo;
    - **a escala que se contradiz** (00:02:34 e 00:14:28): o vídeo fala em milhões de jobs por dia e, mais adiante, em bilhões de tarefas para agendar. 10 milhões por dia são ~116 por segundo. Um Postgres com um índice dá conta, e partições, réplicas e fila em memória entram antes de qualquer conta. Os bilhões são o histórico de um ano, não as tarefas pendentes. O que aperta de verdade é o pico do minuto zero (omissões);
    - **"uma vez só" com 2PC** (00:01:38): o vídeo diz que rodar cada job uma vez só exigiria uma série de 2PCs, lentos demais. Não é questão de velocidade. O efeito de um binário qualquer, como um e-mail ou a chamada a outra API, não participa de transação nenhuma. O Kubernetes diz que o CronJob cria o Job "aproximadamente uma vez" por horário, que podem sair dois ou nenhum, e que os Jobs devem ser idempotentes. O vídeo chega lá no fim (00:27:24), pela idempotência;
    - **o TTL da trava "sem saída"** (00:25:15 – 00:26:03): o vídeo conclui que nada fica robusto sem consistência forte, e que esta deixaria tudo lento. A trava do ZooKeeper já é fortemente consistente, e o problema é outro: o processo pausado que não sabe que perdeu a trava. A resposta é o fencing token. A cada aquisição, um número que só cresce (no ZooKeeper, o zxid ou a versão do znode), e o recurso recusa a escrita com número menor que o último que viu (Kleppmann, 2016). Só funciona com recursos que conferem o número;
    - **a próxima ocorrência do cron presa ao fim da atual** (00:05:09 – 00:05:41): o executor só agenda a próxima ocorrência depois que a atual termina com sucesso. Se o job falha de vez, o cron para para sempre. Se demora mais que o intervalo, as próximas se atrasam em fila. O Kubernetes cria cada ocorrência pelo horário e decide a sobreposição por uma política: `Allow` (padrão), `Forbid` (pula a nova) ou `Replace` (troca a que está rodando).
  - O que mudou depois do vídeo: o Kafka prendia o job curto atrás do longo, porque cada partição tem um consumidor só (00:17:42 – 00:18:13). O KIP-932 criou os share groups, com mais consumidores que partições e confirmação de cada mensagem. Eles chegaram como acesso antecipado no Kafka 4.0 e foram declarados prontos para produção no 4.2, em fevereiro de 2026.
  - O que o vídeo omite:
    - **o minuto zero:** crons tendem a cair no mesmo horário. O Jenkins cita uma dúzia de jobs diários com `0 0 * * *` como um pico grande à meia-noite. A sintaxe dele tem o `H`: um minuto tirado do hash do nome do job, estável para cada job e espalhado entre os jobs;
    - **as execuções perdidas:** o agendador fica fora do ar por duas horas. Rodar todas as ocorrências perdidas, só a última ou nenhuma? O Kubernetes roda só a mais recente, dentro de um prazo (`startingDeadlineSeconds`), e acima de 100 perdidas registra um aviso. No Airflow, o catchup roda todas e vem desligado por padrão;
    - **o job longo:** o prazo de 5 minutos (00:13:00) vence no meio de um job de 20 minutos, e o job roda de novo enquanto o primeiro continua. O vídeo atualiza o prazo a cada passo do agendamento, mas nada o estende durante a execução. Falta o heartbeat do EC-31;
    - **o limite de tentativas:** o job é tentado de novo até alguém marcá-lo como concluído ou falho (00:21:08), mas ninguém diz quem marca a falha nem depois de quantas tentativas. Faltam backoff, limite e DLQ (EC-03);
    - **o fuso e o horário de verão:** "toda segunda ao meio-dia" depende do fuso. O Kubernetes aceita um fuso por CronJob (`.spec.timeZone`). Sem ele, vale o fuso local do controlador. No cron do Debian, quando o relógio adianta, os jobs da hora pulada rodam logo depois da mudança. Quando atrasa, os da hora repetida não rodam de novo. Mudanças de mais de 3 horas contam como correção do relógio;
    - **a falha no meio do DAG:** o vídeo marca os descendentes como "concluídos com erro" (00:10:19). O Airflow tem estados e regras de disparo: por padrão (`all_success`), a tarefa espera todos os pais terem sucesso, e o descendente de uma falha fica `upstream_failed`.
- **Dificuldade:** intermediário/avançado
- **Relação com outros ECs:**
  - O EC-03 traz a fila durável, o backoff, a DLQ e o outbox com `FOR UPDATE SKIP LOCKED`. Aqui a fila é uma tabela com horário, e o `SKIP LOCKED` é o centro do desenho.
  - O EC-31 traz o visibility timeout e o heartbeat. O timestamp que cresce a cada passo (00:13:00) é o mesmo mecanismo: um lease.
  - O EC-14 e o EC-20 trazem o fencing (o update condicional e o termo). Aqui o token é o número da tentativa.
  - O EC-18 traz o outbox e o CDC, que o vídeo usa para criar a primeira ocorrência (00:28:43).
  - O EC-05 traz o consistent hashing, a primeira forma de distribuir que o vídeo descarta (00:16:39). O EC-22 é o Kafka com um consumidor por partição.
  - O EC-17 traz o jitter, que aqui espalha os crons do minuto zero.
- **Conceitos de system design:** tabela como fila com horário, polling e atraso de início, claim atômico com `SKIP LOCKED`, MVCC (ler não bloqueia escrever), lease e heartbeat, tentativa como fencing token, retry com backoff, limite e DLQ, ocorrência única por (job, horário), política de sobreposição e de execuções perdidas, DAG com epochs, ordenação topológica e ciclo, transação de várias linhas ou documento único, regras de disparo, empurrar vs partição vs puxar, bloqueio na cabeça da fila, filas por nível e MLFQ, trabalho jogado fora, at-least-once, trava com prazo, fencing, idempotência, pico do minuto zero e hash estável, fuso e horário de verão, relógio do banco vs relógio do processo, histórico particionado por tempo

## Objetivo de aprendizado
Rodar milhões de jobs no horário certo, em qualquer máquina livre, sem perder execuções quando algo cai e sem que uma execução repetida estrague o resultado. Três lições:
- Um agendador é uma fila com horário. O núcleo é pegar a próxima tarefa sem disputa (`SKIP LOCKED`) e com prazo (lease). O resto, como retry, recuperação de queda e distribuição entre executores, sai disso.
- "Uma vez só" não existe para um binário qualquer. O que existe é pelo menos uma vez, mais um recurso que recusa a tentativa velha (fencing) ou um efeito que pode se repetir (idempotência).
- O tempo é parte do requisito. Em que fuso, o que fazer com o horário perdido e com o que se sobrepõe, e como não pôr todo mundo no minuto zero: são decisões de produto, e o código tem que deixar explícito o que escolheu.

## Contexto
Os times de uma empresa enviam binários e pedem que rodem agora, numa data ou por cron, sozinhos ou em DAGs com dependências. O sistema escolhe um executor livre, roda o binário, guarda o status e tenta de novo quando algo falha. São milhões de jobs por dia (00:02:34).

Premissas:
- **os binários** são scripts guardados no MinIO. O executor baixa o script e o roda num subprocesso, com limite de tempo;
- **o job simulado** padrão é um script parametrizado: dura um tempo sorteado de uma distribuição, falha com uma probabilidade e grava um efeito num serviço externo;
- **o serviço externo simulado (ledger):** recebe os efeitos com a chave da execução e, a partir da Etapa 5, o token. Ele registra cada efeito, o intervalo de cada execução e o maior token por chave. É a verdade dos testes: execuções duplicadas, execuções simultâneas e efeitos repetidos. Uma opção faz ele não conferir nada, como uma API que não colabora;
- **o relógio do laboratório:** acelerado (padrão 60×, 1 minuto em 1 s) e com defasagem configurável por processo;
- **injeção de falhas:** perder a confirmação do executor, pausar um executor (`SIGSTOP`) por um tempo, matar agendadores e executores, derrubar o broker quando houver um;
- **duas classes de executor:** pequenos e grandes, para as filas por nível;
- PostgreSQL para tudo, menos os binários.

## Requisitos funcionais
- [ ] RF-01 — Enviar um binário e agendar a execução: agora, numa data ou por cron (00:01:13 e 00:02:09).
- [ ] RF-02 — Rodar o binário em qualquer executor livre, baixado do object storage (00:01:30).
- [ ] RF-03 — Ver o status de cada execução: pendente, rodando, sucesso ou falha, com o erro e as tentativas (00:01:52).
- [ ] RF-04 — Repetir a execução quando o executor cai ou o job falha por motivo passageiro, com backoff e limite de tentativas. Depois do limite, a execução fica como falha e vai para a DLQ.
- [ ] RF-05 — (Etapa 2) Por cron, uma política de sobreposição (permitir, pular, substituir) e uma de execuções perdidas (todas, só a última dentro de um prazo, nenhuma).
- [ ] RF-06 — (Etapa 3) DAGs: tarefas com dependências e raízes por cron, uma execução do DAG por vez, regra de disparo por tarefa (00:02:09 e 00:08:43).
- [ ] RF-07 — (Etapa 4) Classe de executor por job, declarada ou aprendida pelo histórico de duração.
- [ ] RF-08 — (Etapa 6) Cron num fuso escolhido, com regra explícita para o horário de verão.

## Requisitos não funcionais
- RNF-01 — Pontualidade: a partir da Etapa 2, com o sistema em dia, o atraso entre o horário agendado e o início no executor fica em p99 < 2 s (a meta da versão escrita do Hello Interview).
- RNF-02 — Disponibilidade: com dois agendadores ou mais, matar qualquer agendador ou executor não perde execução.
- RNF-03 — Pelo menos uma vez: toda ocorrência agendada roda ao menos uma vez, salvo quando a política manda pular. O ledger confere.
- RNF-04 — Efeito uma vez só (Etapa 5): com fencing e idempotência, zero efeitos repetidos no ledger, mesmo com execuções repetidas.
- RNF-05 — Vazão: medir execuções por segundo por agendador. Meta de laboratório: 500 por segundo com 4 agendadores e um PostgreSQL.
- RNF-06 — Tudo mensurável:
  - atraso de início (p50, p99), por classe e no minuto zero;
  - execuções por estado, tentativas e mensagens na DLQ;
  - claims por segundo, linhas puladas e esperas por trava;
  - execuções duplicadas, simultâneas e efeitos repetidos, vindos do ledger;
  - trabalho jogado fora (segundos de execuções mortas) e ociosidade dos executores;
  - tamanho e idade da fila pendente, por classe.

## Estimativas de capacidade
- **Ritmo:** 10 milhões de jobs por dia são ~116 por segundo em média. Cada execução escreve ~4 vezes (criar, pegar, começar, terminar), mais os heartbeats: ~500 escritas por segundo. Um PostgreSQL aguenta. A versão escrita do Hello Interview pede 10 mil por segundo, ~86 vezes mais: aí a partição entra.
- **O pico:** se 1 milhão de crons diários usam `0 0 * * *` (premissa), são 1 milhão no mesmo minuto, ~17 mil por segundo durante um minuto, 140 vezes a média. Espalhados pelo `H` ao longo do dia, voltam a ~12 por segundo.
- **O atraso do polling:** consultando a cada 30 s (00:03:14), o início atrasa em média 15 s e até 30 s. A meta de 2 s pede polling de ~1 s, ou buscar a próxima janela com antecedência e disparar por timer.
- **O prazo do lease:** com prazo de 5 min (00:13:00) e sem heartbeat, um job de 20 min é pego de novo a cada 5 min: chega a 4 execuções simultâneas antes de a primeira terminar.
- **As filas por nível do vídeo:** um job de 30 min perde 10 s no nível 1 e 1 min no nível 2 antes de rodar no 3: ~4% de trabalho jogado fora, e três execuções com efeitos. Um job de 50 s perde 10 s (20%) e roda duas vezes.
- **Histórico:** 10 milhões por dia são 3,65 bilhões de execuções por ano. São os "bilhões" do vídeo (00:14:28), que pertencem ao histórico, não à tabela que o agendador consulta. A tabela quente tem só o que vence nos próximos minutos e o que está rodando.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/binaries` | Envia o script → chave no object storage |
| POST | `/jobs` | Binário, agendamento (agora, data, ou cron com fuso), políticas (sobreposição, perdidas, tentativas) e classe → id |
| POST | `/dags` | Tarefas, dependências, cron das raízes e regra de disparo por tarefa → id, ou `400` com o ciclo encontrado |
| GET | `/jobs/{id}/executions` | Execuções com status, tentativas, executor, atraso de início e erro |
| GET | `/dags/{id}/runs` | Execuções do DAG e o estado de cada tarefa |
| POST | `/internal/claim` | O executor livre pede trabalho da sua classe (modo puxar) |
| POST | `/internal/executions/{id}/heartbeat`, `/internal/executions/{id}/finish` | Estende o prazo; grava o resultado com o número da tentativa |
| GET | `/metrics` | Os contadores do RNF-06 |
| POST, GET | `/ledger/effects`, `/ledger/report` | O serviço externo simulado: efeito com chave e token; relatório de duplicados e simultâneos |
| POST | `/admin/relogio`, `/admin/falhas` | Aceleração e defasagem do relógio; perda de confirmação, pausa e queda de processos |

## Modelo de dados
- **jobs:** id, binário, tipo de agendamento, expressão cron, fuso, políticas de sobreposição e de execuções perdidas, tentativas máximas, classe.
- **executions** (a tabela do agendador do vídeo, 00:12:03):
  - id, job, `scheduled_for` (o horário da ocorrência, que não muda), `run_at` (quando a linha pode ser pega: o horário, depois o prazo do lease ou do backoff), status, tentativa, dono, último erro;
  - **único** (job, `scheduled_for`): dois agendadores que calculam a mesma ocorrência de um cron criam uma linha só;
  - **índice parcial** por `run_at` só nas linhas pendentes ou rodando. O vídeo indexa (status, timestamp) para tudo (00:21:42). O parcial fica do tamanho do trabalho em aberto, não do histórico.
- **dags e dag_tasks:** o DAG, e cada tarefa com filhos, pais, o epoch visto de cada pai (00:06:38) e a regra de disparo. Num experimento, o DAG inteiro numa linha JSONB: a mudança é atômica sem transação de várias linhas, o motivo do vídeo para o MongoDB (00:11:46).
- **history:** as execuções terminadas saem da tabela quente para uma tabela particionada por dia.
- **ledger** (no serviço externo): (job, `scheduled_for`) → efeitos, o maior token visto e os intervalos de execução.
- **Postgres ou MongoDB?** O vídeo começa no MySQL e troca pelo MongoDB pela flexibilidade (00:11:30). No MongoDB, uma operação num documento é atômica, e as transações de vários documentos existem. No Postgres, o JSONB dá a mesma flexibilidade para o DAG, e as execuções ficam na mesma transação. Discutir no `NOTES.md`.

## Arquitetura alvo
```mermaid
flowchart LR
  U[Usuário] --> API[API]
  API --> PG[(PostgreSQL<br/>jobs, execuções, DAGs)]
  API --> OS[(MinIO<br/>binários)]
  S1[Agendador 1] -->|cria ocorrências<br/>cron e DAG| PG
  S2[Agendador 2] --> PG
  E1[Executor pequeno] -->|claim por classe<br/>SKIP LOCKED + lease| PG
  E2[Executor grande] --> PG
  E1 -.heartbeat.-> PG
  E1 --> OS
  E1 -->|efeito com chave<br/>e tentativa| L[Ledger<br/>serviço externo simulado]
  E2 --> L
  PG --> H[(Histórico<br/>particionado por dia)]
```

## Plano de implementação incremental

**Etapa 1 — Um agendador que consulta a tabela** (00:02:50 – 00:05:41 e 00:12:03 – 00:13:56)
- A tabela de execuções com `run_at` e status. Um agendador consulta a cada N s as linhas com `run_at <= agora` e status pendente, e as passa a um pool de executores no mesmo processo.
- Ao pegar uma linha, o agendador soma 5 min ao `run_at` (00:13:00), para tentar de novo se o executor cair.
- **O cron como no vídeo:** o upload cria o job e a primeira ocorrência. O executor cria a próxima ocorrência ao terminar com sucesso.
- **Mostrar:**
  - **o atraso de início** (p50 e p99) com polling de 1, 10 e 30 s;
  - **a corrente do cron:** um job que falha uma vez para de rodar para sempre; um job mais longo que o intervalo empurra as próximas ocorrências;
  - **o job longo:** um job de 20 min (de laboratório) roda de novo a cada 5 min enquanto o primeiro continua. Contar as execuções simultâneas no ledger;
  - **dois agendadores**, para não depender de um só: cada job roda duas vezes;
  - **o agendador fora do ar** por 10 min: as ocorrências perdidas rodam todas juntas quando ele volta, e o atraso de início dispara;
  - **o minuto zero:** 2.000 crons com `0 * * * *`. O atraso de início no minuto zero contra o resto da hora.

**Etapa 2 — Claim atômico, lease, heartbeat e retries** (00:12:35 – 00:16:04 e 00:20:53 – 00:22:45; documentação do PostgreSQL e do Kubernetes)
- **O claim:** vários agendadores (ou os próprios executores) pegam lotes com `SELECT ... FOR UPDATE SKIP LOCKED` e, na mesma transação, gravam dono, tentativa + 1 e `run_at = agora + prazo`. O `run_at` que cresce vira um lease explícito.
- **Heartbeat:** o executor estende o prazo enquanto o job roda. Se parar de mandar, o prazo vence e outro pega a linha.
- **O resultado com a tentativa:** o executor grava o fim com `WHERE id = ? AND tentativa = ?`. A tentativa velha não sobrescreve a nova.
- **Retries:** a falha passageira volta com `run_at` em backoff exponencial com jitter. Depois do limite, a execução fica como falha e vai para a DLQ (o reprocessamento do EC-03).
- **O cron arrumado:**
  - o agendador cria a próxima ocorrência quando a atual vence, não quando ela termina. O único (job, `scheduled_for`) impede ocorrências duplicadas;
  - **sobreposição:** `Allow`, `Forbid` ou `Replace`, como no Kubernetes;
  - **perdidas:** todas, só a última dentro de um prazo (como o `startingDeadlineSeconds`) ou nenhuma, como o catchup desligado do Airflow.
- **Índice parcial** por `run_at` nas linhas abertas. As terminadas vão para o histórico.
- **Mostrar:**
  - **as travas da leitura** (o erro do vídeo): leituras comuns em paralelo com as escritas não esperam nada. A espera aparece quando dois agendadores pegam as mesmas linhas. Vazão e esperas com `FOR UPDATE` sem `SKIP LOCKED` e com ele, para 1, 2, 4 e 8 agendadores;
  - **réplica de leitura** (00:15:38): buscar as linhas vencidas na réplica atrasada e pegar no primário. Contar as linhas que já tinham sido pegas;
  - **o job longo:** execuções simultâneas sem e com heartbeat;
  - **a corrente do cron:** o job que falha continua rodando nos horários seguintes, e cada política de sobreposição faz o que diz;
  - **perdidas:** com o agendador fora por 10 min, quantas ocorrências rodam em cada política;
  - **índice:** tempo da consulta de vencidas com 1, 10 e 100 milhões de linhas no histórico, com índice em (status, `run_at`) para tudo e com o índice parcial.

**Etapa 3 — DAGs com epochs** (00:05:45 – 00:11:54; Airflow)
- **O upload:** as raízes são as tarefas sem pais. A ordenação topológica (algoritmo de Kahn, à mão) serve para recusar um grafo com ciclo, com o ciclo na resposta (00:09:16).
- **O epoch** (00:06:38 – 00:08:04): quando uma tarefa termina, a mesma transação marca o epoch dela em cada filho e agenda os filhos cujos pais estão todos no mesmo epoch.
- **A corrida dos pais:** dois pais terminam ao mesmo tempo. Sem travar a linha do filho, os dois podem achar que falta o outro (o filho nunca roda), ou os dois podem agendar o filho. Com a linha do filho travada, ou com o único (tarefa, epoch) na tabela de execuções, o filho roda uma vez.
- **Uma execução do DAG por vez** (00:08:28): as raízes como filhas das folhas. O truque cria um ciclo de propósito, e a validação do upload precisa ignorar essas arestas.
- **A falha:** o vídeo marca os descendentes como "concluídos com erro" (00:10:19). Aqui, as regras do Airflow: `all_success` (padrão), `none_failed` e `all_failed`, com o estado `upstream_failed` para quem não pode rodar.
- **Onde guardar o DAG:** uma linha por tarefa com transação, ou o DAG inteiro numa linha JSONB (o documento do vídeo).
- **O CDC do vídeo** (00:28:43): aqui o DAG e as execuções estão no mesmo banco, e uma transação local basta. Comparar no `NOTES.md` com o caso em que estão em bancos diferentes, que pede outbox ou CDC (EC-18).
- **Mostrar:**
  - o DAG de 5 tarefas do vídeo, em várias execuções seguidas, com a ordem de cada uma;
  - **a corrida:** 1.000 vezes com os dois pais terminando juntos, sem e com a trava: filhos que nunca rodam e filhos que rodam duas vezes;
  - **sobreposição:** execuções do DAG simultâneas sem e com o truque;
  - **falha no meio** com cada regra de disparo: o que roda, o que fica `upstream_failed` e quando as raízes voltam a rodar;
  - **custo:** tempo da transação de fim de tarefa num DAG de 10, 100 e 1.000 tarefas, em linhas e em JSONB.

**Etapa 4 — Distribuir entre executores e as filas por nível** (00:16:12 – 00:20:52; OSTEP, cap. 8)
- **Três modos de distribuir**, com 1% de jobs de 10 min e o resto de 1 s:
  - **empurrar por consistent hashing** do id do job (EC-05; 00:16:39);
  - **partição fixa por executor**, um consumidor por partição, que é o caso do Kafka (00:17:42). Simulado em código, sem Kafka;
  - **puxar:** o executor livre pede a próxima execução (claim com `SKIP LOCKED`), como a fila em memória do vídeo (00:18:13).
- **As filas por nível do vídeo** (00:19:56 – 00:20:46): uma coluna de nível. O nível 1 roda nos executores pequenos com limite de 10 s, o 2 com 1 min e o 3 nos grandes com 1 h. Quem passa do limite é morto e volta no nível seguinte. Os executores grandes pegam do nível 1 e 2 quando o 3 está vazio (00:20:22).
- **A alternativa:** a classe vem declarada no job, ou do histórico de duração dele, e o job vai direto ao nível certo. É a ideia do MLFQ de aprender pelo comportamento, sem matar o job.
- **Mostrar:**
  - **a cabeça da fila presa:** atraso de início p99 dos jobs curtos e ociosidade dos executores em cada modo. Na partição fixa, o job curto espera atrás do longo com outros executores parados;
  - **o load balancer com pings** (00:17:04), só discutir: quem sabe quem está livre? No modo puxar, o próprio executor;
  - **trabalho jogado fora:** segundos de execuções mortas e efeitos repetidos no ledger, com as filas do vídeo e com a classe declarada ou aprendida;
  - **inanição:** com o nível 3 cheio de jobs longos, o atraso dos jobs do nível 1 quando os executores pequenos estão todos ocupados. Comparar com a regra 5 do MLFQ, que sobe todos os jobs de tempos em tempos (só discutir).

**Etapa 5 — Uma vez só: trava, fencing e idempotência** (00:22:50 – 00:27:55; Kleppmann, 2016)
- **Os quatro caminhos do vídeo** para rodar duas vezes (00:23:17 – 00:24:06), reproduzidos com injeção de falhas: a confirmação do executor se perde, o prazo vence com o job rodando, o broker cai (no modo com broker) e o executor cai.
- **Trava com prazo** (00:24:42): uma trava por job, com dono e validade, implementada no PostgreSQL. Pausar um executor (`SIGSTOP`) por mais que o prazo mostra o que o vídeo diz (00:25:38): dois executores rodando o mesmo job ao mesmo tempo.
- **Fencing:** a tentativa gravada no claim é o token. O executor manda o token com cada efeito, e o ledger recusa o efeito com token menor que o maior que já viu para aquela execução. O executor pausado acorda e é recusado.
- **Idempotência:** a chave do efeito é (job, `scheduled_for`). O ledger guarda a chave, e o efeito repetido não duplica.
- **A API que não colabora:** com o ledger sem conferir nada, como um serviço de e-mail, medir os efeitos repetidos. É o "não é o fim do mundo" do vídeo (00:26:03): quanto custa, e para quem?
- **Mostrar:** uma tabela com os quatro caminhos nas linhas e, nas colunas, sem proteção, com trava, com trava e fencing, e com idempotência. Em cada célula, execuções duplicadas, execuções simultâneas e efeitos repetidos.

**Etapa 6 — Tempo e escala: fuso, horário de verão, relógios, o minuto zero e partições** (cron(8) do Debian; Kubernetes; Jenkins)
- **Fuso por job,** como o `.spec.timeZone` do Kubernetes. A próxima ocorrência é calculada no fuso do job e gravada em UTC. Testes com as datas de mudança de horário de verão de `America/New_York`:
  - um job às 2:30 no dia em que 2:00 pula para 3:00, e outro às 1:30 no dia em que 1:00–2:00 se repete;
  - três regras: a do cron do Debian (a hora pulada roda logo depois, a repetida não roda de novo), calcular em UTC e uma opção por job.
- **Relógios defasados:** com 2 s de defasagem entre agendadores, comparar o relógio de cada processo com o `now()` do banco como referência única. Contar execuções adiantadas.
- **O minuto zero:** sem nada, com jitter aleatório e com o `H` do Jenkins (o minuto vem do hash do nome do job). Medir a carga por segundo e o atraso de início no minuto zero. O `H` deixa cada job sempre no mesmo minuto, e o jitter não.
- **A conta e a partição:**
  - medir a vazão máxima de um PostgreSQL com o claim da Etapa 2, em execuções por segundo, e refazer a conta do vídeo (milhões por dia) e a da versão escrita (10 mil por segundo);
  - particionar a tabela quente por hash do id (o vídeo combina hash com faixa de tempo, 00:22:38), com um agendador por partição. Medir a vazão com 1, 2 e 4 partições. Uma faixa de tempo sozinha concentra tudo na faixa atual.
- **Mostrar:** execuções por regra nos dias de mudança de horário; execuções adiantadas com cada relógio; o pico com cada forma de espalhar; vazão por número de partições.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa, com o ledger como verdade para execuções e efeitos.
- [ ] Etapa 1: o `NOTES.md` traz o atraso por intervalo de polling, a corrente do cron quebrada, as execuções simultâneas do job longo e as duplicadas com dois agendadores.
- [ ] Etapa 2: com 4 agendadores e sem falhas injetadas, zero execuções duplicadas; o job longo não roda duas vezes com heartbeat; o cron continua depois de uma falha; o atraso cumpre o RNF-01.
- [ ] Etapa 3: o upload recusa um ciclo; a corrida dos pais roda o filho exatamente uma vez em 1.000 tentativas; cada regra de disparo se comporta como a documentação do Airflow.
- [ ] Etapa 4: no modo puxar, nenhum executor fica ocioso com trabalho na fila da sua classe. O `NOTES.md` traz o trabalho jogado fora com as filas do vídeo e com a classe aprendida.
- [ ] Etapa 5: com fencing e idempotência, zero efeitos repetidos nos quatro caminhos (RNF-04).
- [ ] Etapa 6: os testes de horário de verão passam com a regra escolhida, e o `NOTES.md` traz o pico do minuto zero e a vazão por partição.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Atraso de início:** p50 e p99 por intervalo de polling (1, 10 e 30 s), e com busca antecipada e timer.
2. **Claim:** vazão e esperas por trava com 1, 2, 4 e 8 agendadores, com `FOR UPDATE` e com `SKIP LOCKED`; linhas já pegas ao buscar na réplica.
3. **Lease:** execuções simultâneas por duração do job (1, 5 e 20 min de laboratório) e prazo (1 e 5 min), sem e com heartbeat.
4. **Cron:** ocorrências rodadas por política de sobreposição e de execuções perdidas, com o agendador fora por 10 min.
5. **DAG:** a corrida dos pais sem e com trava; sobreposição sem e com o truque das raízes; custo da transação por tamanho do DAG, em linhas e em JSONB.
6. **Distribuição:** atraso p99 dos jobs curtos e ociosidade nos três modos, com 1% e 10% de jobs longos.
7. **Níveis:** trabalho jogado fora e efeitos repetidos com as filas do vídeo e com a classe aprendida; atraso do nível 1 com o nível 3 cheio.
8. **Uma vez só:** a tabela dos quatro caminhos por proteção.
9. **Tempo:** execuções nos dias de horário de verão por regra; execuções adiantadas com relógio do processo e do banco.
10. **Pico e escala:** carga e atraso no minuto zero sem nada, com jitter e com `H`; vazão por número de partições.

## Perguntas para reflexão
- Por que "uma vez só" é impossível para um binário qualquer, e o que você garante no lugar?
- O prazo do lease: curto demais repete jobs longos, longo demais demora a recuperar um executor que caiu. Como o heartbeat muda essa escolha?
- Quem deve criar a próxima ocorrência de um cron: quem a executa ou quem a agenda? O que cada escolha faz quando um job falha?
- Para um backup diário, um relatório de hora em hora e um lembrete por e-mail, qual política de execuções perdidas e de sobreposição você escolheria?
- O `SKIP LOCKED` dá uma visão inconsistente dos dados (documentação do MySQL). Por que isso é aceitável numa fila?
- O MLFQ desce os jobs longos, e o desenho do vídeo os sobe para máquinas maiores. O que cada um otimiza?
- O fencing só protege recursos que conferem o token. O que fazer com uma API externa que não confere nada?
- O truque das raízes como filhas das folhas serializa o DAG. Quando você queria execuções sobrepostas?
- Um job às 2:30 no dia em que o relógio pula de 2:00 para 3:00: rodar logo depois, não rodar ou rodar em UTC? Quem deveria decidir?
- Com 10 mil jobs por segundo, o que deste desenho quebra primeiro?

## Fora de escopo
- Isolamento dos jobs (containers, cgroups, sandbox): o executor roda o script num subprocesso com limite de tempo.
- Alocação por recursos (CPU e memória) e encaixe de jobs em máquinas, como o Borg (só discutir).
- Cancelar e reagendar jobs (a versão escrita do Hello Interview também deixa de fora).
- Logs completos e saída dos jobs: só o erro resumido.
- Backfill manual de intervalos passados, como no Airflow (só discutir).
- Os share groups do Kafka (KIP-932; só discutir, com o EC-22).
- Autenticação e cotas por time (EC-08 e EC-02).
- Multirregião.
