# EC-29 — Conta digital com event sourcing (tipo EventStoreDB)

- **Fonte:**
  - [vídeo 18](https://www.youtube.com/watch?v=8JKjvY4etTY&t=1s) 00:00:01 – 00:54:23, Greg Young, "Event Sourcing", GOTO Aarhus 2014. Trechos usados:
    - o saldo como equação em 00:01:44, o resultado derivado que não se discute em 00:02:32, só guardar fatos em 00:03:04, o carrinho como eventos em 00:05:19, o estado transitório e os eventos como livro de registro em 00:05:50, o left fold em 00:06:13;
    - sem update nem delete em 00:07:00, quanto custa guardar em 00:08:21, cabe num micro SD em 00:08:54, estorno parcial e total em 00:09:34, o mesmo estado final por caminhos diferentes em 00:10:37, perder informação em 00:11:30, "o único modelo que não perde informação" em 00:12:02, sistemas contábeis com uma coluna de tipo em 00:12:10;
    - o relatório de itens removidos em 00:12:47, a projeção como left fold em 00:14:05, projeções que começam no evento zero em 00:15:02, o replay que leva o fim de semana em 00:15:26, o relatório em qualquer ponto do passado em 00:16:14, o passado que não muda mas pode ser visto de outro jeito em 00:17:09;
    - escrita sequencial em 00:17:56, 50 a 100 mil transações por segundo num nó em 00:18:13, o teste que reexecuta todos os comandos em 00:19:18, o ataque do superusuário em 00:20:12, o disco WORM em 00:23:35, uma escrita a cada 100 ms para notar a troca do disco em 00:24:15;
    - milhões de streams pequenos em 00:24:53, ~50 eventos num pedido de hipoteca em 00:25:23, ler 20 linhas em vez de 1 em 00:25:40, o livro de ofertas com milhões de eventos em 00:25:56, o snapshot lido de trás para frente em 00:26:12, o snapshot dentro do stream e o problema de concorrência em 00:26:38, ao lado do stream em 00:27:04, evitar snapshots em 00:27:19, que trazem de volta o versionamento em 00:27:36;
    - o log de transações do banco em 00:29:40, consultar por nome em 00:29:55, os modelos de leitura em 00:30:22, n modelos que assinam os eventos em 00:37:33, assinatura dirigida pelo servidor ou pelo consumidor em 00:38:44, o canal de controle em 00:39:23, o Kafka e o blog em 00:39:54, o consumidor que guarda onde está em 00:41:19;
    - "que empresa grande usa" em 00:42:56, atores em memória com snapshot a cada milhão de eventos em 00:43:29, funcional e não orientado a objetos em 00:44:27, o melhor framework em 00:45:09, o crescimento contra a lei de Moore em 00:46:06, 3 a 5 mil mensagens por segundo em 00:47:03, mais de 10 transações por segundo em 00:47:12, CQRS em 00:47:36;
    - nas perguntas: o que guardar no evento em 00:50:14, versionar em 00:50:53, migrar um sistema existente em 00:51:43, saldo inicial ou histórico em 00:52:17, rodar lado a lado em 00:53:15.
  - [vídeo 19](https://www.youtube.com/watch?v=ck7t592bvBg&t=3s) 00:00:03 – 00:28:01, Martin Fowler, "Event Sourcing", YOW! 2016. Trechos usados:
    - apagar o estado e refazê-lo a partir do log em 00:02:11, o controle de versão em 00:03:33, auditoria em 00:04:37, depurar com uma cópia da produção em 00:06:09, o estado histórico em 00:07:15, CQRS em 00:09:16, quem se enrola com ele em 00:11:07, vários estados de saída em 00:11:50;
    - a imagem em memória em 00:14:44, a LMAX em 00:15:51, o snapshot no fim do dia em 00:17:56, o failover quente em 00:18:04, o evento retroativo na folha de pagamento em 00:19:16, o estado que não existe em 00:20:29, minutos de máquina contra dias de gente em 00:21:09;
    - os custos: técnica pouco conhecida em 00:22:21, a assincronia que não é obrigatória em 00:22:56, sempre manter o estado em 00:24:32, os sistemas externos e a cotação de câmbio em 00:25:20, os identificadores em 00:26:07, o esquema dos eventos em 00:26:23, só em uma ou duas áreas do sistema em 00:27:33.
  - [vídeo 20](https://www.youtube.com/watch?v=K4bj31fJGFk&t=19s) 00:00:19 – 00:42:11, Greg Young, "Event Sourcing: the bad parts", CodeCrafts 2022. Trechos usados:
    - 2 mil transações por segundo e 30 GB por dia em 2007 em 00:02:55, 800 modelos do mesmo stream em 00:08:03, eventos provisórios em 00:09:48, o modelo estrutural que é mais fácil de versionar em 00:16:01;
    - versionar eventos em 00:19:55: só mudanças aditivas e tipo novo em 00:20:54, serialização fraca ou híbrida em 00:21:11, valores padrão em 00:21:29;
    - consistência eventual em 00:25:02, não mostrar o dado que acabou de mudar em 00:26:20, devolver a posição e passá-la na leitura em 00:27:15, CQRS sem dois bancos em 00:28:08, nada de transação distribuída entre modelos de leitura em 00:32:38, modelos em três continentes em 00:34:12, o modelo que diz quanto está atrasado em 00:37:02, a posição global para projeções que juntam muitos streams em 00:38:40.
  - [vídeo 21](https://www.youtube.com/watch?v=jzMghF8n26E) 00:00:00 – 00:34:34, Renato Augusto, "Event Sourcing: aprenda a construir sistemas que vão além do CRUD" (2026). Trechos usados:
    - o status que se sobrescreve em 00:02:50, a tabela de histórico com chave estrangeira em 00:05:38, o extrato como linha do tempo em 00:07:57, uma tabela por tipo de operação em 00:10:04, EventStoreDB ou Kafka em 00:11:42;
    - o stream por conta em 00:16:59, a projeção como consumidor em 00:19:04, o saldo calculado na projeção em 00:20:46, o Pix duplo e a consistência eventual em 00:24:45, validar no event store em 00:25:44, o snapshot em 00:26:41, o replay para devolver a tarifa em 00:30:53, várias projeções em 00:32:28.
  - Onde as palestras param:
    - o [CQRS Documents](https://cqrs.wordpress.com/wp-content/uploads/2010/11/cqrs_documents.pdf), do Greg Young (2010): o event store num banco relacional, com duas tabelas e duas operações e a versão esperada na escrita ("Building an Event Storage"), o snapshot numa tabela à parte ("Rolling Snapshots") e o event store usado como fila ("Event Storage as a Queue");
    - o livro dele, [Versioning in an Event Sourced System](https://leanpub.com/esversioning): versão nova só se for conversível da antiga, upcasting, esquema fraco e copy-replace;
    - os artigos do Fowler sobre [event sourcing](https://martinfowler.com/eaaDev/EventSourcing.html) (2005), com os gateways desligados no replay, as consultas externas registradas e o estorno, e sobre a [LMAX](https://martinfowler.com/articles/lmax.html) (2011): 6 milhões de pedidos por segundo numa thread, sem E/S na regra, snapshot toda noite e reinício em menos de um minuto.
  - O que os vídeos erram:
    - o vídeo 21 diz que guardar o histórico num banco relacional exigiria uma tabela por tipo de operação (00:10:04) e que é preciso um banco próprio, o EventStoreDB ou o Kafka (00:11:42). Uma tabela com o tipo e o conteúdo do evento basta. É o desenho do CQRS Documents, e o vídeo 18 já dizia que sistemas contábeis fazem assim (00:12:10);
    - o Kafka como event store (vídeo 21, 00:11:57): ele não grava condicionado à versão esperada de um stream. O [KIP-27](https://cwiki.apache.org/confluence/display/KAFKA/KIP-27+-+Conditional+Publish), que propunha isso para a partição, está "em discussão" desde 2015. E ler os eventos de uma conta exige varrer a partição;
    - o snapshot "configurado no banco, dentro do event store" (vídeo 21, 00:27:13): no CQRS Documents, quem grava o snapshot é um processo da aplicação, numa tabela à parte e com a versão que ele representa. Dentro do stream, ele disputa a versão com os comandos (vídeo 18, 00:26:38). E é opcional: o documento recomenda começar sem;
    - o replay que "corrige o passado" (vídeo 21, 00:32:13): os eventos passados não mudam (vídeo 18, 00:17:09). O replay com a regra nova calcula quanto devolver, num estado que "não existe" (vídeo 19, 00:20:29), e a devolução entra como eventos novos;
    - "o único modelo que não perde informação" (vídeo 18, 00:12:02): não perde o que entrou no evento. O que ficou de fora se perde como no CRUD, e o próprio Greg diz nas perguntas que escolher o conteúdo do evento é trabalho de análise (00:50:30);
    - "você já usa event sourcing: é o log de transações do banco" (vídeo 18, 00:29:40): o banco recicla o log depois do checkpoint, e a fonte da verdade continua sendo o estado. O PITR do EC-13 guarda o log só por uma janela.
  - O que os vídeos e as fontes omitem:
    - o vídeo 21 resolve o Pix duplo validando no event store (00:25:44), mas dois Pix concorrentes leem o mesmo saldo e os dois são gravados. Falta a versão esperada, que só aparece no CQRS Documents;
    - o CQRS Documents põe uma coluna autoincremental para um processo perseguir a tabela de eventos. Num banco relacional, o número sai na inserção, não no commit, e quem persegue pode pular um evento que confirma depois de um número maior. A Etapa 3 mostra;
    - a lista de empresas que abre o vídeo 21 (00:00:00) vem sem fonte. O vídeo 18 chama esse critério de péssimo (00:42:56).
- **Dificuldade:** intermediário/avançado
- **Relação com outros ECs:**
  - O EC-18 faz CQRS com uma projeção alimentada pela outbox de um banco transacional. Aqui os eventos são a fonte da verdade, e o event store é a própria fila: não há outbox.
  - O EC-22 constrói o log em que o consumidor guarda a posição. A assinatura das projeções daqui é a mesma ideia (vídeo 18, 00:39:54). O que o log do EC-22 não tem é a gravação condicionada à versão de um stream.
  - A versão esperada é o update condicional do EC-11 e do EC-14 aplicado ao stream.
  - O snapshot do EC-26 é do estado inteiro da máquina de estados. Aqui é por conta, opcional e guardado ao lado.
  - Ler o que escreveu pela posição é o read-your-writes do EC-10, agora contra uma projeção em vez de uma réplica.
  - Créditos não precisam da versão esperada porque comutam sem quebrar o limite: é a I-confluência do EC-28.
  - Reconstruir uma projeção relendo o log é o Kappa do EC-23.
- **Conceitos de system design:** fato vs estado, evento vs comando, stream por agregado, left fold, event store em duas operações, versão esperada (concorrência otimista), estorno total, idempotência do comando, conta quente, posição global, assinatura catch-up dirigida pelo consumidor, checkpoint na mesma transação, buraco na sequência, projeção e modelo de leitura, reconstrução, ler o que escreveu pela posição, cópia de auditoria e ataque do superusuário, snapshot ao lado do stream, imagem em memória (LMAX), versionamento de eventos (aditivo, tipo novo, upcasting, esquema fraco), modelo paralelo e correção retroativa, gateway desligado no replay, identificador determinístico, reexecução de comandos como teste, migração de CRUD (saldo inicial vs histórico, lado a lado)

## Objetivo de aprendizado
Construir uma conta corrente cuja fonte da verdade são os eventos, e sentir onde isso ajuda e onde cobra. Três lições:
- Guardar o fato, não o estado. O saldo é uma equação sobre as transações (vídeo 18, 00:01:44). Com os fatos, uma pergunta que ninguém fez ainda tem resposta para o passado inteiro. Com o estado, a resposta começa hoje (00:13:50).
- O event store é simples: duas operações (CQRS Documents). O difícil é o de sempre: validar uma regra contra dados velhos. A versão esperada no stream é o update condicional dos ECs anteriores. A projeção é um modelo de leitura com atraso. A posição global pede cuidado para não pular eventos.
- O custo aparece com os anos. Os eventos não mudam, e por isso o código carrega todas as versões que já existiram. O replay não pode repetir efeitos externos. A correção do passado entra como fato novo.

## Contexto
O banco digital do laboratório tem contas correntes com depósito, saque, Pix enviado e recebido, compra no débito, estorno, cheque especial com limite e uma tarifa por dia no negativo. O banco quer:
- o extrato e o saldo em qualquer data;
- relatórios que ainda não inventou;
- uma auditoria em que ninguém, nem o DBA, muda o histórico sem ser notado.

Premissas:
- de 1 mil a 100 mil contas no seed, com parâmetros. A maioria tem poucos eventos por dia. Algumas contas são quentes: um marketplace que recebe centenas de Pix por segundo;
- Postgres para o event store e para os modelos de leitura, em bancos separados a partir da Etapa 3 (configurável);
- mocks com latência e falhas configuráveis: o SPI (Pix), a rede de cartão (compras e estornos) e o câmbio (cotação que muda a cada consulta);
- valores em centavos inteiros.

## Requisitos funcionais
- [ ] RF-01 — Abrir conta, depositar, sacar, enviar e receber Pix, aprovar compra no débito e alterar o limite.
- [ ] RF-02 — Saldo e extrato da conta.
- [ ] RF-03 — Estorno de compra e devolução de Pix como eventos novos. Nada é apagado nem alterado.
- [ ] RF-04 — Nenhuma operação deixa o saldo abaixo do limite, mesmo com comandos concorrentes na mesma conta.
- [ ] RF-05 — Saldo de uma conta em qualquer data passada.
- [ ] RF-06 — Um relatório criado depois que os dados existem cobre o histórico inteiro: contas que ficaram mais de 3 dias seguidos no negativo.
- [ ] RF-07 — (Etapa 3) Depois de um comando, uma consulta que informa a posição dele vê o efeito do comando.
- [ ] RF-08 — (Etapa 5) Corrigir uma tarifa cobrada errado no passado, devolvendo o valor a cada conta afetada.
- [ ] RF-09 — (Etapa 6) Migrar as contas do sistema CRUD da Etapa 1 sem parar o atendimento.

## Requisitos não funcionais
- RNF-01 — Gravação: p99 do append até 20 ms, com 500 comandos por segundo no total.
- RNF-02 — Atraso das projeções: p99 até 1 s em regime.
- RNF-03 — Carga da conta: p99 até 20 ms com até 1 milhão de eventos no stream (Etapa 4).
- RNF-04 — Imutabilidade: o banco recusa UPDATE e DELETE na tabela de eventos. Uma alteração feita por fora disso é detectada em até 1 s (Etapa 3).
- RNF-05 — Nenhum evento é pulado por uma projeção, com qualquer padrão de escritas concorrentes (Etapa 3).
- RNF-06 — Tudo mensurável:
  - appends, conflitos de versão e novas tentativas;
  - eventos por stream e tamanho médio do evento;
  - atraso e eventos por segundo de cada projeção;
  - leituras que esperaram pela posição e leituras velhas;
  - tempo de carga da conta, com e sem snapshot;
  - divergências achadas pelos verificadores.

## Estimativas de capacidade
- **Volume** (vídeo 18, 00:08:21 – 00:09:19 e 00:46:06 – 00:47:21):
  - **o caso comum:** a 10 transações por segundo e 1 KB por evento, são 864 MB por dia e 315 GB por ano. Cabe num micro SD;
  - **o limiar do Greg:** a 5 mil por segundo, são 432 GB por dia e 158 TB por ano. A partir de 3 a 5 mil mensagens por segundo, guardar tudo vira um projeto (00:47:03);
  - **a referência de 2007** (vídeo 20, 00:02:55): 2 mil transações por segundo e 30 GB por dia dão ~174 bytes por transação. Se cada transação for um evento, é esse o tamanho do evento.
- **Carga de uma conta:**
  - um pedido de hipoteca tem ~50 eventos (vídeo 18, 00:25:23), e ler 50 linhas custa quase o mesmo que ler uma;
  - uma conta com 5 eventos por dia acumula 1.825 por ano;
  - o marketplace que recebe 500 Pix por segundo acumula 43,2 milhões de eventos por dia num único stream. Sem snapshot ou memória, cada comando relê o dia inteiro. É o livro de ofertas do vídeo 18 (00:25:56).
- **Conta quente:** com a versão esperada, os comandos de um stream passam um por vez. Se ler, decidir e gravar leva 5 ms, um stream aceita ~200 comandos por segundo sem conflito. Acima disso, as novas tentativas se acumulam. A saída é não verificar o que não precisa de verificação: um crédito nunca deixa o saldo abaixo do limite.
- **Reconstruir uma projeção:**
  - **leitura do log:** 500 milhões de eventos a 700 mil por segundo, o número do vídeo 18 (00:15:26), são 12 minutos;
  - **escrita do modelo:** se a projeção grava 5 mil linhas por segundo, uma por vez, são 28 horas: o fim de semana do vídeo. Em lotes, a 50 mil por segundo, são menos de 3 horas;
  - **conclusão:** o gargalo é escrever o modelo, não ler o log.
- **Imagem em memória** (artigo da LMAX):
  - **vazão:** 6 milhões de pedidos por segundo numa thread, sem E/S no meio da regra;
  - **reinício:** o snapshot da noite mais o replay do dia, em menos de um minuto;
  - **comparação:** uma ida ao banco por comando, como na Etapa 2, limita cada thread a centenas ou poucos milhares de comandos por segundo.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/contas` | Abre uma conta |
| POST | `/contas/{id}/depositos`, `/saques`, `/pix`, `/limite` | Comandos. Cada um leva um `id_comando` para idempotência e devolve `{ versao, posicao }` |
| POST | `/webhooks/pix-recebido`, `/webhooks/cartao` | Pix recebido, compras e estornos vindos dos mocks |
| GET | `/contas/{id}/saldo?posicao_minima=` | Saldo pelo modelo de leitura; espera a posição ou responde com o atraso (Etapa 3) |
| GET | `/contas/{id}/saldo?em=2026-03-01` | Saldo numa data, pelo fold até ela |
| GET | `/contas/{id}/extrato` | Extrato pelo modelo de leitura |
| GET | `/relatorios/dias-no-negativo` | O relatório do RF-06 |
| POST | `/admin/projecoes/{nome}/reconstruir` | Apaga o modelo e reprocessa desde a posição zero |
| POST | `/admin/modelo-paralelo` | Reprocessa o histórico com outra regra num store separado e devolve as diferenças (Etapa 5) |
| GET | `/metrics` | Os contadores do RNF-06 |

## Modelo de dados
- **eventos:**
  - colunas: posição global (bigint), stream (`conta-<id>`), versão no stream, tipo, versão do esquema, dados (jsonb), metadados (id do comando, correlação, usuário) e horário;
  - único em (stream, versão): é o que faz valer a versão esperada;
  - a partir da Etapa 2, um trigger recusa UPDATE e DELETE.
- **Tipos de evento:** `ContaAberta`, `DinheiroDepositado`, `SaqueRealizado`, `PixEnviado`, `PixRecebido`, `PixDevolvido`, `CompraNoDebitoAprovada`, `CompraEstornada`, `LimiteAlterado`, `TarifaCobrada`, `TarifaEstornada`. A Etapa 5 acrescenta `CompraInternacionalAprovada`, e a Etapa 6, `SaldoMigrado`. Os nomes estão no passado: é algo que já aconteceu (CQRS Documents).
- **comandos:** id, conteúdo e resultado. Servem à idempotência e ao teste de reexecução da Etapa 5.
- **checkpoints:** projeção e última posição processada, gravados na mesma transação do modelo de leitura.
- **snapshots** (Etapa 4): stream, versão representada, versão do esquema do estado e o estado.
- **Modelos de leitura:** saldo por conta (com a versão e a posição), linhas do extrato, dias no negativo por conta.

## Arquitetura alvo
```mermaid
flowchart LR
  C[App e clientes] -->|comandos| S[Serviço da conta<br/>decidir + versão esperada]
  S -->|append| E[(Event store<br/>eventos no Postgres)]
  M[Mocks: SPI, cartão,<br/>câmbio] <--> S
  E -->|assinatura catch-up| P1[Projeção<br/>saldo e extrato]
  E --> P2[Projeção<br/>dias no negativo]
  E --> P3[Cópia de auditoria<br/>append-only com hashes]
  P1 --> R[(Modelos de leitura)]
  P2 --> R
  C -->|consultas com posição| R
  K[Snapshotter<br/>Etapa 4] --> E
```

## Plano de implementação incremental

**Etapa 1 — A conta CRUD e as perguntas que ela não responde** (vídeo 18, 00:01:44 – 00:02:48 e 00:12:47 – 00:14:05; vídeo 21, 00:02:50 – 00:11:19)
- A tabela `contas(id, saldo, limite)` recebe um UPDATE por operação, e os mocks enviam Pix, compras e estornos.
- **Mostrar:**
  - **"por que meu saldo é este?":** o cliente contesta o saldo, e não há como refazer a conta (vídeo 18, 00:02:07);
  - **o relatório novo:** o banco pergunta quantas contas ficaram mais de 3 dias seguidos no negativo no último ano. A resposta começa no dia em que o relatório é criado (00:13:50);
  - **a tarifa errada:** um bug cobra R$ 2,50 também nos dias em que o saldo voltou a ficar positivo antes do fechamento. Quem foi afetado, e quanto devolver? Não há como saber;
  - **o superusuário** (00:20:12): um UPDATE direto no saldo não deixa rastro.
- **A correção que o vídeo 21 descarta** (00:05:38): uma tabela de movimentos gravada na mesma transação do saldo. Ela responde às perguntas, mas cria duas fontes da verdade. Um caminho de código, ou um UPDATE manual, que mexe numa e não na outra faz o saldo divergir da soma dos movimentos.
- Verificador: em toda conta, o saldo é a soma dos movimentos. Rodá-lo depois de um cenário com um caminho de código que esquece o movimento e contar as divergências. A saída é ter uma fonte só: a próxima etapa.

**Etapa 2 — Eventos como fonte da verdade, com versão esperada** (vídeo 18, 00:03:04 – 00:12:40; vídeo 21, 00:12:25 – 00:18:39 e 00:24:45 – 00:26:20; CQRS Documents, "Building an Event Storage")
- **Event store implementado no Postgres, sem biblioteca:**
  - `append(stream, versao_esperada, eventos)` grava numa transação e falha com conflito se o stream não estiver na versão esperada;
  - `ler(stream)` devolve os eventos em ordem de versão.

  São as duas operações do CQRS Documents. O stream de cada conta se chama `conta-<id>` (vídeo 21, 00:16:59).
- **A conta como função:**
  - `decidir(estado, comando)` devolve os eventos ou uma recusa;
  - `aplicar(estado, evento)` devolve o novo estado;
  - o estado é o fold dos eventos (vídeo 18, 00:06:13).

  O aplicar não tem regra nem efeito colateral: o evento já aconteceu.
- **Estorno total** (vídeo 18, 00:10:14): a compra estornada vira um evento novo, e o trigger recusa UPDATE e DELETE.
- **Idempotência:** o comando reenviado com o mesmo id devolve o resultado da primeira vez (EC-11, EC-18).
- **Mostrar:**
  - **o Pix duplo** (vídeo 21, 00:24:45): a conta tem R$ 1.000, e chegam dois Pix de R$ 1.000 ao mesmo tempo. Sem versão esperada (append sem verificação), os dois passam e o saldo fica em −R$ 1.000. Com versão esperada, um recebe conflito, relê o stream e é recusado por falta de saldo. Rodar 1.000 vezes;
  - **as perguntas da Etapa 1:**
    - o extrato é o stream;
    - o saldo numa data é o fold até ela (vídeo 19, 00:07:15);
    - o relatório novo cobre o passado todo;
    - as tarifas cobradas estão todas lá, uma por evento;
  - **a conta quente:** o marketplace recebe de 10 a 1.000 Pix por segundo. Medir a vazão e os conflitos de duas formas:
    - tudo com versão esperada;
    - créditos gravados sem verificação, porque nunca deixam o saldo abaixo do limite (a I-confluência do EC-28). Os débitos continuam verificados e ainda disputam com os créditos.
- Verificador: em toda conta, refazer o fold dá o saldo que o serviço respondeu, e em nenhuma versão do stream o saldo fica abaixo do limite.

**Etapa 3 — Projeções, assinaturas e ler o que escreveu** (vídeo 18, 00:14:05 – 00:16:30 e 00:37:33 – 00:41:48; vídeo 20, 00:25:02 – 00:39:27; vídeo 21, 00:19:04 – 00:25:44; CQRS Documents, "Event Storage as a Queue")
- **Posição global** na tabela de eventos. Cada projeção lê a partir do seu checkpoint, sem fila no meio: o event store é a fila (CQRS Documents), e quem guarda onde parou é o consumidor (vídeo 18, 00:41:19). O checkpoint é gravado na mesma transação do modelo de leitura. Uma projeção nova começa do evento zero (00:15:02).
- **Projeções:**
  - saldo e extrato (vídeo 21, 00:20:46);
  - dias no negativo, o relatório da Etapa 1, criada depois que os dados existem;
  - uma cópia de auditoria: um arquivo só de acréscimo, em que cada evento leva o hash do anterior, e o último hash vai para fora do banco a cada 100 ms. É o WORM do vídeo 18 (00:23:35 e 00:24:15).
- **Mostrar:**
  - **o buraco na sequência:** duas transações pegam as posições 10 e 11, e a 11 confirma primeiro. A projeção lê a 11, grava o checkpoint 11 e nunca vê a 10. O teste injeta uma pausa antes do commit e conta os eventos perdidos. Há duas correções, e cada uma tem seu custo medido:
    - serializar a atribuição da posição com um lock na transação do append. O vídeo 18 diz que um nó lineariza 50 a 100 mil transações por segundo (00:18:13);
    - o leitor só avança até antes da transação mais antiga ainda aberta;
  - **ler o que escreveu** (vídeo 20, 00:27:15): o comando devolve a posição, e a consulta a informa. A projeção espera até alcançá-la ou responde quanto está atrasada (00:37:02). Contar as leituras velhas com e sem a posição;
  - **a regra no modelo de leitura** (vídeo 21, 00:25:01): com a projeção atrasada 2 s, contar quantos Pix passam além do saldo se a validação lê a projeção. A regra fica no stream;
  - **modelos independentes:** uma projeção lenta ou quebrada não atrasa as outras, e reconstruir uma não toca nas outras (vídeo 20, 00:31:54). Nada de transação distribuída entre elas (00:33:57);
  - **reconstrução:** o tempo para reconstruir o extrato com 1, 10 e 50 milhões de eventos, gravando linha por linha e em lotes. O gargalo está na leitura do log ou na escrita do modelo (vídeo 18, 00:15:26)?
  - **o superusuário** (vídeo 18, 00:20:12): com o trigger desligado, um UPDATE direto num evento é detectado ao comparar o banco com a cópia de auditoria;
  - **a projeção síncrona também vale** (vídeo 19, 00:22:56): o saldo atualizado na mesma transação do append. Comparar a latência do comando com a da projeção assíncrona e ver que as leituras velhas somem.

**Etapa 4 — Carregar rápido: snapshot e imagem em memória** (vídeo 18, 00:24:53 – 00:27:52 e 00:43:29 – 00:44:20; vídeo 19, 00:14:44 – 00:18:52; CQRS Documents, "Rolling Snapshots"; artigo da LMAX)
- **Medir antes:** o tempo de carga de uma conta com 100, 10 mil e 1 milhão de eventos.
- **Snapshot ao lado do stream:** uma tabela à parte com a versão que o snapshot representa. Um processo separado grava um quando a conta passa de N eventos desde o último (CQRS Documents). Carregar a conta é ler o último snapshot e os eventos depois dele.
- **Mostrar:**
  - **o snapshot dentro do stream** (vídeo 18, 00:26:38): numa conta quente, quantas vezes o snapshot falha por conflito de versão;
  - **N = 100, 1.000 e 10.000:** o tempo de carga contra o espaço e o trabalho do snapshotter. A partir de quantos eventos o snapshot compensa (00:27:19)?
  - **mudar o formato do estado:** os snapshots antigos ficam inúteis. Descartar e refazer a partir do stream (livro de versionamento, "Snapshots").
- **Imagem em memória** (vídeo 19, 00:14:44; artigo da LMAX):
  - **o processador:** uma thread mantém todas as contas na memória, grava o evento no event store antes de responder e não faz E/S no meio da regra. Com um só escritor, o conflito de versão desaparece;
  - **o snapshot:** de todas as contas, a cada "dia" (configurável). Reiniciar é carregar o snapshot e refazer o dia;
  - **a reserva:** uma segunda instância consome os mesmos eventos e assume se a primeira cair (vídeo 19, 00:18:04);
  - **medir:** os comandos por segundo contra a Etapa 2, o tempo de reinício contra o tamanho do dia e o tempo de troca para a reserva.

**Etapa 5 — O sistema depois de anos** (vídeo 19, 00:19:16 – 00:21:25 e 00:25:20 – 00:26:38; vídeo 20, 00:16:01 – 00:22:17; vídeo 21, 00:30:53 – 00:32:20; livro de versionamento; artigo do Fowler sobre event sourcing)
- **Versionar eventos** (vídeo 20, 00:19:55):
  - **mudança aditiva:** um campo novo com valor padrão, em esquema fraco. O JSON é lido pelo nome do campo, e o que falta recebe o padrão (00:21:11);
  - **mudança de significado é tipo novo:** chegam as compras em dólar. Reaproveitar `CompraNoDebitoAprovada` com o valor em dólar e um campo `moeda` faz as projeções antigas, que ignoram o campo, somarem dólares como reais. O certo é `CompraInternacionalAprovada`, com o valor original, a cotação e o valor em reais. O livro dá a regra: uma versão nova só é versão se for conversível da antiga;
  - **upcasting:** uma cadeia de conversores na leitura entrega ao código só a versão atual de cada evento. Medir o custo da leitura com e sem os conversores;
  - **proibido:** alterar um evento gravado. O copy-replace do livro fica como último recurso, com o sistema parado (só discutir).
- **Correção retroativa** (vídeo 19, 00:19:16; vídeo 21, 00:30:53): a tarifa errada da Etapa 1, agora num sistema com eventos.
  - **o modelo paralelo:** reprocessar o histórico num store separado com a regra corrigida, comparar com o real conta a conta e gravar no real uma `TarifaEstornada` por cobrança indevida;
  - **os eventos antigos ficam:** a regra antiga não precisa continuar no código, porque o valor cobrado está no evento. O livro recomenda guardar no evento o valor calculado, em vez de recalculá-lo na projeção;
  - **teste:** depois da correção, o saldo de cada conta afetada bate com o modelo paralelo, e a cadeia de hashes da Etapa 3 mostra que nenhum evento antigo mudou.
- **Sistemas externos no replay** (vídeo 19, 00:25:20):
  - **a cotação:** se a projeção consulta o mock de câmbio, o replay feito seis meses depois dá outro saldo. A cotação vai no evento;
  - **a notificação:** uma projeção que avisa o cliente reenvia todas as notificações num replay. As chamadas externas passam por um gateway que não age durante o replay (artigo do Fowler, "External Updates").
- **Identificadores** (vídeo 19, 00:26:07): o id do Pix que o cliente vê nasce no `decidir` e vai no evento. Mostrar o bug: gerado no `aplicar`, cada replay produz outro id.
- **Reexecutar os comandos** (vídeo 18, 00:19:18): antes de publicar uma versão do serviço, rodar contra ela os comandos guardados e comparar os eventos que ela gera com os gravados. Separar as diferenças esperadas das inesperadas.

**Etapa 6 — Migrar a conta CRUD sem big bang** (vídeo 18, 00:51:43 – 00:53:58)
- Parte do banco da Etapa 1, com a tabela de movimentos. Cada conta segue uma de duas estratégias (00:52:17):
  - **saldo inicial:** um evento `SaldoMigrado` com o saldo do dia da virada, como o contador que troca de sistema no fim do ano;
  - **histórico reconstruído:** eventos gerados a partir dos movimentos, quando a soma deles bate com o saldo.
- **Lado a lado** (00:53:15):
  - o sistema antigo continua atendendo e grava cada operação também numa outbox, na mesma transação (EC-18). Um relay anexa os eventos ao event store;
  - uma projeção devolve os eventos ao esquema antigo, para quem ainda lê de lá;
  - uma reconciliação diária compara, conta a conta, o saldo antigo com o saldo derivado.
- A virada é por lote de contas, com volta atrás.
- **Mostrar:** as contas em que os movimentos não batem com o saldo (o verificador da Etapa 1) não podem ter o histórico reconstruído. Ficam com o saldo inicial, e a divergência é registrada como fato.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa, e os cenários das palestras são testes dirigidos.
- [ ] Etapa 1: o verificador acha divergências entre o saldo e os movimentos, e o relatório novo começa vazio.
- [ ] Etapa 2: o Pix duplo deixa saldo negativo sem versão esperada e nunca deixa com ela, em 1.000 rodadas. O fold bate com o saldo em todas as contas. O `NOTES.md` traz a vazão da conta quente com e sem créditos verificados.
- [ ] Etapa 3: o teste do buraco perde eventos sem correção e nenhum com ela (RNF-05). Com a posição, nenhuma leitura volta velha. A adulteração é detectada (RNF-04). O `NOTES.md` traz o tempo de reconstrução linha a linha e em lotes.
- [ ] Etapa 4: a carga da conta cumpre o RNF-03. O `NOTES.md` traz o N escolhido e a vazão da imagem em memória contra a Etapa 2.
- [ ] Etapa 5: as projeções antigas continuam certas depois das compras em dólar. Depois da correção retroativa, os saldos batem com o modelo paralelo, e nenhum evento antigo mudou. Um replay não reenvia notificações nem muda ids.
- [ ] Etapa 6: a reconciliação fecha sem divergência depois da virada, e a volta atrás de um lote funciona.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Pix duplo:** saldos negativos em 1.000 rodadas sem versão esperada, com versão esperada e validando no modelo de leitura.
2. **Conta quente:** vazão, conflitos e p99 com 10, 100 e 1.000 Pix por segundo numa conta, com tudo verificado e com os créditos sem verificação.
3. **Buraco na sequência:** eventos perdidos sem correção e com cada correção, e o custo de cada uma na vazão de escrita.
4. **Atraso e leitura velha:** p50 e p99 do atraso da projeção e a fração de leituras velhas, com e sem a posição.
5. **Reconstrução:** eventos por segundo ao reconstruir uma projeção, gravando linha por linha e em lotes de 100 e 1.000.
6. **Carga da conta:** p99 com e sem snapshot para 100, 10 mil e 1 milhão de eventos, com N = 100, 1.000 e 10.000.
7. **Imagem em memória:** comandos por segundo e tempo de reinício contra a Etapa 2.
8. **Volume:** bytes por evento medidos e a projeção do armazenamento em 5 anos a 10 e a 5 mil eventos por segundo.
9. **Correção retroativa:** tempo do modelo paralelo, contas afetadas e total devolvido.
10. **Migração:** contas por estratégia e divergências achadas na reconciliação.

## Perguntas para reflexão
- Duas sequências de operações diferentes levam ao mesmo saldo (vídeo 18, 00:11:30). Que pergunta só uma delas responde?
- Se o evento não guardou um dado, o event sourcing o recupera? O que isso diz sobre "não perder informação"?
- Por que o Pix recebido dispensa a versão esperada e o enviado não?
- Uma projeção atrasada 2 s é aceitável no extrato? E na regra do saldo (vídeo 20, 00:26:20)?
- Por que o Kafka serve para levar os eventos a outros serviços (EC-22) e não para ser a fonte da verdade da conta?
- O event store como fila e a outbox do EC-18 resolvem o mesmo problema? O que cada um exige?
- Quando o snapshot vale a pena? E "fechar o mês" num stream novo que começa com o saldo anterior, como na migração?
- Um cliente pede que seus dados pessoais sejam apagados. O que um log imutável permite fazer?
- O Greg chama o CQRS de padrão mais bobo já escrito (vídeo 18, 00:49:07), e o Fowler diz que a maioria de quem o usou se enrolou (vídeo 19, 00:11:07). As duas coisas podem ser verdade?
- Em que parte de um sistema que você conhece você não usaria event sourcing (vídeo 19, 00:27:33)?

## Fora de escopo
- Transferência entre duas contas do mesmo banco, que envolve dois streams: saga ou process manager do EC-18 (só discutir).
- Event store replicado ou distribuído (EC-20, EC-22).
- Kafka para levar os eventos a outros serviços (EC-22).
- Frameworks prontos (vídeo 18, 00:45:09) e service bus (00:38:10).
- Juntar históricos divergentes, como no git (vídeo 19, 00:12:22; EC-21 e EC-28).
- Apagar dados pessoais, copy-replace e mudança de fronteira de stream (livro de versionamento; só discutir).
- Eventos provisórios (vídeo 20, 00:09:48).
- Event sourcing no sistema inteiro (vídeo 19, 00:27:33).
