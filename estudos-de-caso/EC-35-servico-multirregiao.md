# EC-35 — Serviço em várias regiões, ativo-ativo e com failover (tipo Netflix)

- **Fonte:**
  - [vídeo 27](https://www.youtube.com/watch?v=CbkqQznZS9Y&t=264s) 00:04:24 – 00:54:41, "Best practices for creating multi-Region architectures on AWS" (ARC323), AWS re:Invent 2024. Falam Joe Chapman e SangJun Kim, da AWS, e Je-min Kim, da Samsung. Trechos usados:
    - os três motivos (desempenho, regulação, disponibilidade) em 00:04:24 – 00:06:47; nada compartilhado entre países em 00:05:46;
    - fundamentos:
      - o tempo de recuperação limitado em 00:07:24 – 00:08:20; os seis passos, do problema ao fim do failover, em 00:08:20 – 00:10:09; MTTD, MTTR e MTBF em 00:10:28 – 00:11:34;
      - os dados: onde ficam, como replicam, que consistência, quanta perda em 00:11:48 – 00:12:47; o RPO e a defasagem da replicação em 00:12:50 – 00:13:11;
      - nenhuma dependência entre regiões em 00:13:47; recuperar a partir da região de destino em 00:14:14; histórias de usuário críticas em 00:14:31 – 00:15:22;
      - testar o failover em 00:15:48; observabilidade diferencial em 00:16:37 – 00:17:11;
    - estratégias: por componente em 00:18:06 – 00:19:33, por aplicação em 00:19:42 – 00:21:05, grafo de dependências em 00:21:05 – 00:22:06, portfólio em 00:22:13 – 00:23:01;
    - decisão:
      - a árvore de decisão em 00:23:41 – 00:25:17;
      - sem informação: quem decide some em 00:25:56, métricas faltando em 00:26:20 – 00:26:41, sem previsão e o limite de 2 h em 00:26:50 – 00:27:34;
      - runbook em 00:27:49 – 00:29:00; credenciais nas duas regiões em 00:29:14;
      - a linha do tempo da loja de sapatos em 00:29:40 – 00:31:07;
    - a Samsung Account:
      - 1,8 bilhão de contas em 00:33:00; 2,7 milhões de pedidos por segundo em três regiões em 00:34:28 – 00:34:38; Aurora com 200 mil transações por segundo em 00:35:12;
      - regiões perto do limite em 00:36:08 – 00:36:31; microsserviços que só existiam numa região em 00:36:41 – 00:37:15;
      - CDC com MSK e global tables em 00:37:43 – 00:38:09; ativo-ativo em 00:38:09 – 00:38:28;
      - balanceador global contra DNS em 00:39:00 – 00:40:27; o DNS levou mais de 10 min em 00:40:34 – 00:40:53; o CloudFront virou em 3 min em 00:41:06 – 00:41:31;
      - o plano de controle do Route 53 em us-east-1 em 00:41:45 – 00:42:16; o ARC em 00:42:16 – 00:43:23;
      - sobreprovisionar em 00:43:34 – 00:44:01; latência contra geolocalização em 00:44:20 – 00:45:14; países agrupados e o plano de redistribuição em 00:45:53 – 00:47:24;
      - estáticos no S3 de duas regiões em 00:49:11 – 00:49:59; testes com 2%, 10% e 50% e o game day em 00:50:51 – 00:51:48; monitoramento sintético e de usuário real em 00:52:25 – 00:53:14; o nível 2 que decide sem o nível 3 em 00:53:42 – 00:54:10.
  - [vídeo 28](https://www.youtube.com/watch?v=hAyA86QGRnI&t=57s) 00:00:57 – 00:27:54, "How Netflix Leverages Multiple Regions to Increase Availability" (ARC305), AWS re:Invent 2013, por um engenheiro da Netflix que não se apresenta. Trechos usados:
    - falha como função de escala e velocidade em 00:00:57 – 00:02:00;
    - instância, zona e região, com Chaos Monkey, Chaos Gorilla e Chaos Kong em 00:04:14 – 00:07:15; quatro noves são ~53 min por ano em 00:06:36;
    - isolamento e redundância em 00:07:32 – 00:08:44; a partição entre regiões não pode afetar nenhuma delas em 00:08:21;
    - a queda do ELB no Natal de 2012 em 00:08:53 – 00:09:41;
    - Isthmus: a borda em us-west e o túnel para us-east em 00:09:49 – 00:10:56; o Zuul com conexões persistentes e "sem penalidade de latência" em 00:11:02 – 00:11:33; o Eureka e o Cassandra em 00:11:33 – 00:12:08; o Zuul roteando e cortando carga em 00:12:15 – 00:13:12; o Denominator e o DNS como ponto único em 00:13:12 – 00:13:36;
    - ativo-ativo: a pilha inteira nas duas regiões e o GeoDNS em 00:14:09 – 00:14:32; a zona que cai sem ação em 00:14:32; virar pelo DNS e escalar a região que sobra em 00:14:48 – 00:15:05;
    - dados:
      - aplicações sem estado em 00:15:14 – 00:15:37; o Cassandra entre regiões em 00:15:46 – 00:16:03; o mesmo usuário em duas regiões em 00:16:12 – 00:16:34;
      - "eventual não é esperançosa" em 00:16:34 – 00:17:04; o teste com 96 nós, 18 TB e 1 milhão de escritas lidas 500 ms depois em 00:17:13 – 00:18:52;
      - o EVCache e a invalidação na outra região em 00:18:52 – 00:20:12;
    - configuração regional por padrão em 00:20:12 – 00:21:33; o Conformity Monkey em 00:21:50 – 00:22:46; a visão global do monitoramento em 00:22:53 – 00:23:25;
    - failover com caches frios e manada em 00:23:32 – 00:24:10; a volta só com os dados em dia em 00:24:10 – 00:24:41; Chaos Gorilla, Chaos Kong e o split-brain monkey em 00:24:41 – 00:25:33;
    - mudanças fora do pico em 00:25:42 – 00:26:15; um incidente em us-east que us-west não sentiu em 00:27:03 – 00:27:37.
  - Onde os vídeos param: a palestra da AWS fala de dados por dois minutos (00:11:48 – 00:13:38), e a da Netflix só para a posição do vídeo. O resto vem de:
    - os relatórios da AWS sobre a [queda do ELB em 24/12/2012](https://aws.amazon.com/message/680587/) e sobre a [queda em us-east-1 em 19 e 20/10/2025](https://aws.amazon.com/message/101925/);
    - o whitepaper [AWS Fault Isolation Boundaries](https://docs.aws.amazon.com/whitepapers/latest/aws-fault-isolation-boundaries/global-services.html), sobre serviços globais e planos de controle;
    - a documentação dos [routing controls do ARC](https://docs.aws.amazon.com/r53recovery/latest/dg/introduction-components-routing.html) e das [global tables do DynamoDB](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/GlobalTables.html), e o [anúncio do modo forte entre regiões](https://aws.amazon.com/about-aws/whats-new/2025/06/amazon-dynamo-db-global-tables-multi-region-strong-consistency-generally-available);
    - a documentação do Cassandra sobre [hints](https://cassandra.apache.org/doc/latest/cassandra/managing/operating/hints.html) e [repair](https://cassandra.apache.org/doc/latest/cassandra/managing/operating/repair.html);
    - o artigo ["Scaling Memcache at Facebook"](https://www.usenix.org/system/files/conference/nsdi13/nsdi13-final170_update.pdf) (Nishtala et al., NSDI 2013), §5, sobre cache entre regiões.
  - O que os vídeos erram (todos na palestra da Netflix; na da AWS não achei erro de fato, e o problema dela é o que deixa de fora):
    - **a queda do ELB no Natal de 2012** (00:09:10 – 00:09:41): a palestra diz que o plano de controle sobrecarregou e impediu os outros balanceadores de escalar. O relatório da AWS diz outra coisa. Faltavam dados de estado, e a equipe desligou de propósito vários fluxos do plano de controle, inclusive o de escalar, para não afetar mais balanceadores. No pico, 6,8% dos balanceadores foram atingidos. A lição muda: o plano de controle de uma região pode ser desligado pelo dono, por um bom motivo, e a recuperação não pode contar com ele;
    - **"sem penalidade de latência" no Isthmus** (00:11:19 – 00:11:33): a conexão persistente entre regiões tira o handshake de TCP e TLS, não a distância. Cada pedido que entra pelo Oregon e é atendido na Virgínia faz uma ida e volta entre as costas. Em linha reta são ~3.500 km, e com a luz na fibra a ~200 mil km/s a ida e volta não fica abaixo de ~35 ms. A rota real é mais longa;
    - **"eventual não é esperançosa", provado por um teste** (00:16:34 – 00:18:44): 1 milhão de escritas lidas na outra região 500 ms depois, sem faltar nenhuma. O teste mede a defasagem com a rede sã. O desenho promete aguentar uma partição entre as regiões (00:08:21), e numa partição a defasagem não tem limite. Na volta, o Cassandra só se acerta sozinho dentro da janela de hints, 3 h por padrão. Passado isso, só um repair põe a réplica em dia, e ele precisa rodar dentro do gc grace (10 dias por padrão), senão dado apagado volta. O número é uma estimativa da defasagem, não uma garantia de ler a própria escrita em outra região.
  - O que mudou depois dos vídeos:
    - **o plano de controle do Route 53** (vídeo 27, 00:41:45 – 00:42:16): desde dezembro de 2025, um endpoint reserva em us-west-2 permite publicar e mudar registros públicos durante um evento em us-east-1. A recomendação continua a mesma: não depender de plano de controle para se recuperar;
    - **as global tables:** a Samsung usa o modo eventual, em que vence a última escrita ("last writer wins"). O modo forte entre regiões (MRSC) foi anunciado em prévia no dia em que o vídeo saiu, 3/12/2024, e lançado em 30/6/2025. Uma escrita confirmada aparece em qualquer réplica. Exige exatamente 3 regiões, não tem transações nem TTL, e a latência depende das regiões escolhidas;
    - **a queda de us-east-1 em 19 e 20/10/2025:** uma corrida na automação de DNS do DynamoDB deixou vazio o registro do endpoint. Fora da Virgínia, réplicas de global tables ficaram defasadas, logins no console falharam, e o Redshift não aceitou credenciais IAM em nenhuma região. É o fundamento das dependências (vídeo 27, 00:13:47) posto à prova.
  - O que os vídeos omitem:
    - **o conflito de escrita:** o mesmo usuário no celular e na TV pode cair em regiões diferentes (vídeo 28, 00:16:19). O Cassandra e o modo eventual das global tables ficam com a última escrita pelo timestamp. A outra some sem aviso, e um relógio adiantado ganha (EC-19). Para a posição do vídeo, tudo bem. Para a senha da conta, não;
    - **o dado que não pode ser eventual:** a Samsung Account roda três regiões ativas sincronizadas por CDC (vídeo 27, 00:37:43). Se duas pessoas cadastram o mesmo e-mail em regiões diferentes no mesmo segundo, cada região aceita o seu. Unicidade pede uma região dona por chave ou consenso entre regiões, e os dois custam uma ida e volta a outra região;
    - **o RPO no failover:** o que a região perdida aceitou e não replicou some, ou volta depois em conflito. A AWS fala de RPO nos fundamentos (00:12:50), mas a Samsung não diz qual é o dela;
    - **a invalidação que chega antes do dado** (vídeo 28, 00:19:46 – 00:20:12): a Netflix invalida o cache da outra região por um canal separado da replicação do banco. Se a invalidação chega primeiro, o próximo leitor busca o valor velho no banco e o põe de novo no cache, até o TTL. O Facebook manda a invalidação pelo mesmo fluxo da replicação, e usa marcadores remotos para quem escreveu ler a própria escrita (memcache, §5);
    - **o DNS que demora:** a Netflix "só muda o DNS" (00:23:39). A Samsung mediu mais de 10 min para virar o tráfego por DNS, por causa dos caches dos provedores, e 3 min com o CloudFront na frente (vídeo 27, 00:40:34 – 00:41:31);
    - **a folga:** com 2 regiões, cada uma roda a no máximo ~50% para absorver a outra; com 3, ~67%. A Netflix escala a que sobra na hora (00:14:57), com caches frios e uma manada de clientes (00:23:48);
    - **a volta:** a Netflix só volta o tráfego quando os dados da região que estava doente estão em dia (00:24:10). Não diz como sabe, nem o que faz com as escritas que ficaram presas lá.
- **Dificuldade:** avançado
- **Relação com outros ECs:**
  - O EC-19 traz o LWW, o skew dos relógios, o quórum e a anti-entropia. Aqui eles cruzam regiões, com dezenas de milissegundos entre as cópias.
  - O EC-20 traz o consenso. O modo forte da Etapa 4 é o mesmo Raft (ou um quórum) entre regiões, e paga a distância em cada escrita.
  - O EC-18 traz o outbox. A replicação entre regiões lê o outbox de cada região, como o CDC com MSK da Samsung.
  - O EC-13 faz failover do banco dentro de uma região, por um monitor. Aqui quem cai é a região.
  - O EC-17 traz timeout, retry e corte de carga, que seguram a manada do failover. O EC-08 traz o token que pode ser validado sem chamar o emissor, e isso resolve a dependência escondida da Etapa 6.
  - O EC-30 traz o token de consistência ("pelo menos tão novo quanto"), parente do marcador remoto da Etapa 5. O EC-34 deixou as cadeias entre datacenters para este tema.
  - O vídeo 3 só citava multirregião: um primário único para escrita (hotel, EC-11) e uma pilha completa por região (mensageiro, EC-12). São a Etapa 2 e a Etapa 3 deste EC.
- **Conceitos de system design:** região e zona, isolamento e redundância, motivos (latência, regulação, disponibilidade), tempo de recuperação limitado, RTO e RPO, MTTD e MTTR, os seis passos da recuperação, borda em várias regiões (Isthmus), GeoDNS, TTL e resolvedores, conexão persistente entre regiões, ativo-ativo, replicação assíncrona por log, defasagem, last writer wins, região dona por chave, consenso entre regiões, unicidade global, invalidação de cache entre regiões, marcador remoto, plano de controle vs plano de dados, estabilidade estática, roteamento pelo plano de dados, estratégias de failover (componente, aplicação, grafo de dependências, portfólio), árvore de decisão, decidir sem informação, folga de capacidade, cache frio, failback com reconciliação, janela de hints e repair, dependência escondida de uma região, configuração com escopo regional, deriva entre regiões, game day com tráfego crescente, Chaos Kong

## Objetivo de aprendizado
Manter um serviço de pé com uma região inteira fora, e saber o que se perde quando isso acontece. Três lições:
- Multirregião é, antes de tudo, um problema de dados. A distância entre as cópias passa de 1 ms para dezenas, e cada tipo de dado escolhe o que paga: aceitar perder escritas (eventual), mandar a escrita para uma região dona, ou esperar a maioria das regiões (forte).
- A recuperação conta do começo do problema ao fim, não só a virada. Na loja de sapatos da AWS, a virada levou 15 dos 55 minutos. O resto foi detectar, avisar, escalar e decidir.
- O que a recuperação usa não pode estar na região que caiu: plano de controle, emissor de token, configuração. E só um teste mostra o que ficou para trás.

## Contexto
Um serviço de streaming com usuários nos dois lados de um continente, que guarda onde cada um parou cada vídeo (vídeo 28), e o serviço de contas que todos os outros usam para entrar (vídeo 27). A partir da Etapa 4, uma terceira região, em outro continente.

Premissas:
- **regiões simuladas:** cada região é uma rede Docker com 3 zonas. As regiões se ligam por um proxy com latência configurável (padrão: 35 ms de ida e volta entre A e B, 80 ms com C), perda e partição;
- **o banco:** um PostgreSQL por região. A replicação entre regiões é implementada: um outbox por região e um replicador por par de regiões;
- **o cache:** um Redis por região, na frente das leituras;
- **o DNS simulado:** um servidor de nomes que responde pela região do cliente, com TTL e um plano de controle (a API que muda registros) que roda numa região escolhida. Os resolvedores dos clientes guardam a resposta pelo TTL, e uma fração configurável ignora o TTL;
- **os clientes:** geradores de carga com região de origem. Alguns usuários têm dois dispositivos em regiões diferentes;
- **um emissor de tokens,** o "IAM" do laboratório, que na versão ingênua só existe numa região;
- **injeção de falhas:** derrubar uma zona, uma região ou só o balanceador de uma região; partição e latência entre regiões; relógio adiantado numa região; plano de controle do DNS fora;
- **o relógio do incidente:** cada passo (problema, detecção, aviso, escalonamento, declaração, início e fim do failover) vira um evento com horário.

## Requisitos funcionais
- [ ] RF-01 — Gravar e ler a posição de um vídeo por usuário (vídeo 28, 00:17:13).
- [ ] RF-02 — Contas: cadastro com e-mail único, troca de senha e login.
- [ ] RF-03 — (Etapa 2) Servir a borda em duas regiões, com o DNS pela região do cliente.
- [ ] RF-04 — (Etapa 3) Aceitar escritas em todas as regiões e replicar entre elas.
- [ ] RF-05 — (Etapa 4) Um modo de consistência por tipo de dado: eventual, região dona ou forte entre regiões.
- [ ] RF-06 — (Etapa 5) Cache em cada região, invalidado quando o dado muda em qualquer região.
- [ ] RF-07 — (Etapa 6) Failover e failback de uma região inteira, decididos por uma regra escrita, com roteamento que não depende da região que caiu.

## Requisitos não funcionais
- RNF-01 — Recuperação: com uma região inteira fora, o serviço volta em até 5 min do começo do problema, com decisão automática (Etapa 6).
- RNF-02 — Latência: leitura da posição com p99 < 20 ms dentro da região. O custo da escrita forte entre regiões é medido, não escondido.
- RNF-03 — Perda: na conta, zero escritas confirmadas perdidas num failover (Etapa 4 em diante). Na posição, a perda fica limitada pela defasagem p99, medida.
- RNF-04 — Unicidade: zero e-mails duplicados, inclusive com partição (Etapa 4).
- RNF-05 — Tudo mensurável:
  - defasagem da replicação por par de regiões (p50, p99, máximo) e tamanho da fila;
  - leituras velhas entre regiões, escritas descartadas pelo LWW, e-mails duplicados e senhas velhas aceitas;
  - leituras velhas no cache;
  - latência por região do cliente e tráfego por região;
  - respostas do DNS por região e idade do registro nos resolvedores;
  - os horários dos passos de cada incidente e o uso da região que sobra.

## Estimativas de capacidade
- **Os noves:** 99,99% são 52,6 min por ano (a palestra da Netflix diz ~53, 00:06:36). Uma queda de região que leva 55 min para virar, como a da loja de sapatos (00:31:07), gasta o ano inteiro.
- **A física:** Virgínia–Oregon são ~3.500 km em linha reta, e a ida e volta na fibra não fica abaixo de ~35 ms. Virgínia–Irlanda são ~5.460 km: ≥ 55 ms. Uma escrita forte em 3 regiões espera pelo menos a ida e volta até a mais próxima das outras duas.
- **A folga:** com 2 regiões, cada uma a ≤ 50%. Com 3, a ≤ 67%, se a carga da que cai se divide igual. A Samsung tem 2,7 milhões de pedidos por segundo em 3 regiões, ~900 mil em cada. Se uma cai, as outras duas passam a ~1,35 milhão cada (+50%).
- **O RPO da posição:** com defasagem p99 de 1 s e 10 mil escritas por segundo, a região que some leva até ~10 mil escritas não replicadas.
- **O DNS:** com TTL de 60 s, a maior parte dos clientes vira em ~1 min. A cauda dos resolvedores que ignoram o TTL é o que a Samsung mediu: mais de 10 min.
- **O teste da Netflix:** 96 nós (48 por região), 18 TB, 1 milhão de escritas com nível de consistência ONE, lidas na outra região 500 ms depois.
- **A volta:** o Cassandra guarda hints por 3 h. Uma região fora por mais tempo volta por repair, que precisa rodar dentro dos 10 dias do gc grace.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| PUT, GET | `/positions/{user}/{video}` | Posição do vídeo e o dispositivo |
| POST | `/accounts` | Cadastro com e-mail único → id, ou `409` |
| POST | `/accounts/{id}/password`, `/login` | Troca de senha; login → token |
| GET | `/metrics` | Os contadores do RNF-05 |
| GET | `/admin/replicacao` | Defasagem e fila por par de regiões |
| POST | `/admin/falhas` | Zona, região, balanceador, partição, latência, relógio, plano de controle do DNS |
| POST, GET | `/dns/records`, `/dns/resolve?name=&from=` | Plano de controle e plano de dados do DNS simulado |
| POST | `/routing/controls/{region}` | Liga ou desliga uma região (Etapa 6), num cluster de endpoints em várias regiões |
| POST, GET | `/admin/incidente` | Marca os passos do incidente; devolve a linha do tempo |

## Modelo de dados
- **positions:** (usuário, vídeo) → posição, dispositivo, timestamp, região de origem.
- **accounts:** id, e-mail, hash da senha, região dona, versão. **emails:** e-mail → conta, a reserva que garante a unicidade.
- **outbox,** em cada região: sequência, tabela, chave, valor, timestamp, região de origem. **replication_state:** (origem, destino) → última sequência aplicada.
- **cache,** em cada região: chave → valor, com TTL. Na Etapa 5, os marcadores remotos.
- **dns:** nome → registros por região, TTL e pesos. **routing_controls:** região → ligada ou desligada, replicado em 5 endpoints.
- **incidents:** os horários dos seis passos, a região, a estratégia e a forma de roteamento.

## Arquitetura alvo
```mermaid
flowchart LR
  U1[Clientes perto de A] --> DNS[DNS simulado<br/>por região do cliente]
  U2[Clientes perto de B] --> DNS
  DNS --> EA[Borda A] & EB[Borda B]
  subgraph A[Região A]
    EA --> SA[Serviços] --> CA[(Cache)] & DA[(PostgreSQL<br/>+ outbox)]
  end
  subgraph B[Região B]
    EB --> SB[Serviços] --> CB[(Cache)] & DB[(PostgreSQL<br/>+ outbox)]
  end
  DA <-->|replicador por par<br/>35 ms| DB
  RC[Controles de roteamento<br/>5 endpoints em regiões diferentes] -.health check.-> DNS
```

## Plano de implementação incremental

**Etapa 1 — Uma região, três zonas, e a região que cai** (vídeo 28, 00:04:14 – 00:07:15; vídeo 27, 00:07:24 – 00:11:34)
- Tudo numa região, com as réplicas espalhadas por 3 zonas e o failover do banco entre zonas pelo monitor do EC-13.
- **Os alvos antes de medir:** o tempo de recuperação limitado e a perda aceitável, para a posição e para a conta.
- **O relógio do incidente:** os seis passos (00:08:20 – 00:10:09), gravados com horário.
- **Mostrar:**
  - **uma zona cai** (Chaos Gorilla): o serviço segue sem ação humana;
  - **a região inteira cai:** tudo fora, e a linha do tempo mostra que não há o que fazer;
  - **só o balanceador da região cai,** o caso do Natal de 2012: as instâncias estão vivas e ninguém chega nelas;
  - a conta dos noves: quantas quedas de região, de quantos minutos, cabem em 99,99%.

**Etapa 2 — A borda em duas regiões (Isthmus)** (vídeo 28, 00:08:53 – 00:13:36)
- A região B ganha só a borda: um balanceador e um proxy, como o Zuul, que encaminha para os serviços e o banco de A. O DNS manda cada cliente para a borda da sua região.
- **Failover da borda:** o DNS passa todos os clientes para uma borda só.
- **Mostrar:**
  - **a latência extra para os clientes de B,** com conexão nova a cada pedido e com conexões persistentes. A diferença é o handshake. A ida e volta entre regiões fica (o erro da palestra);
  - **o balanceador de A cai:** o tráfego vira para B pelo DNS, e A continua atendendo por trás;
  - **o tempo de troca pelo DNS** com TTL de 60 e de 300 s, e com 5% dos resolvedores ignorando o TTL: a cauda que continua indo para a borda morta;
  - **a região A inteira cai:** a borda de B não tem para onde mandar.

**Etapa 3 — Ativo-ativo com replicação assíncrona** (vídeo 28, 00:14:09 – 00:18:52; vídeo 27, 00:37:43 – 00:38:28)
- **A pilha inteira nas duas regiões.** Cada região grava no seu banco e no outbox na mesma transação. Um replicador por par de regiões aplica as mudanças da outra na ordem do outbox.
- **Conflito:** vence o maior timestamp de parede, com a região como desempate, como no Cassandra.
- **A janela de retenção:** o outbox guarda as mudanças por um tempo configurável, como os hints. Uma região fora por mais tempo volta por cópia completa (a anti-entropia do EC-19), que precisa respeitar os tombstones.
- **Mostrar:**
  - **o teste da Netflix:** 1 milhão de escritas em A, lidas em B 500 ms depois: quantas faltam. Depois o mesmo com 30 s de partição entre as regiões (o split-brain monkey);
  - **a defasagem** (p50, p99, máximo) com carga crescente;
  - **o usuário com dois dispositivos:** celular em A e TV em B gravando a posição no mesmo segundo. Qual vence, e qual vence com o relógio de B 2 s adiantado;
  - **a conta:** o mesmo e-mail cadastrado em A e em B ao mesmo tempo vira duas contas. A senha trocada em A e um login em B 100 ms depois: a senha velha funciona;
  - **a partição longa:** B fora por mais tempo que a retenção, e a cópia completa na volta. Um apagamento que volta quando a cópia ignora os tombstones.

**Etapa 4 — Cada dado com o seu modo de consistência** (omissões dos vídeos; global tables; EC-20)
- Uma terceira região, C, em outro continente. Três modos, escolhidos por tabela:
  - **eventual com LWW** para a posição, como fez a Netflix;
  - **região dona:** cada conta tem uma região dona, que aceita as escritas. As outras leem a réplica e encaminham as escritas para a dona. A reserva do e-mail vai para a região dona do hash do e-mail;
  - **forte entre regiões:** a escrita só confirma com a maioria das 3 regiões (o Raft do EC-20 ou um quórum), como o modo forte das global tables.
- **Mostrar:**
  - latência de escrita e de leitura por modo e por região do cliente;
  - e-mails duplicados e senhas velhas aceitas em cada modo, repetindo os testes da Etapa 3;
  - **partição:** a região isolada continua aceitando posições. Ela encaminha as escritas de conta para a dona, e elas falham se a dona está do outro lado. No modo forte, a região em minoria fica sem escrita. É o CAP em números;
  - o custo de mudar a região dona de uma conta, quando o usuário se muda ou quando a dona cai.

**Etapa 5 — Cache em cada região** (vídeo 28, 00:18:52 – 00:20:12; memcache, §5)
- Um cache por região na frente da posição e do perfil. Três formas de invalidar:
  - **por um canal à parte,** como o EVCache: a escrita em A manda a invalidação para B por uma fila própria;
  - **pelo fluxo da replicação:** o replicador de B aplica a mudança e só então invalida o cache de B, como o Facebook;
  - **marcador remoto:** quem escreve, em B, uma conta cuja dona é A deixa um marcador em B. Enquanto ele existir, as leituras dessa chave em B vão à dona.
- **Mostrar:** leituras velhas no cache de B por forma de invalidar, com defasagem de 50, 500 e 5.000 ms; a senha trocada que o próprio usuário não vê, sem e com o marcador.

**Etapa 6 — Failover e failback como processo** (vídeo 27, 00:13:47 – 00:31:07 e 00:39:00 – 00:54:10; vídeo 28, 00:20:12 – 00:27:54; Fault Isolation Boundaries; relatório de outubro de 2025)
- **Estratégias** (00:18:06 – 00:23:01): só o banco vira para a outra região (por componente), ou a região inteira (portfólio). Medir as chamadas entre regiões e a latência na estratégia por componente.
- **Decisão:** uma árvore escrita antes, com limiares (taxa de erro, queda de pedidos, fração de métricas faltando) e a regra do prazo. Virar até (limite − duração do failover − folga), mesmo sem previsão de volta (00:27:15). Executada por um automático e, numa variante, por um "humano" simulado, com atrasos de aviso e de escalonamento.
- **Roteamento,** três formas de virar:
  - mudar o DNS pelo plano de controle, que roda numa região só. Se essa região cai, nada muda (o Route 53 em us-east-1, 00:41:54);
  - **controles de roteamento no plano de dados,** como o ARC: o estado de cada região fica num cluster de 5 endpoints em regiões diferentes, e o health check do DNS lê esse estado. Virar não depende de nenhuma região específica;
  - um proxy global na frente, como o CloudFront, que vira sem esperar o TTL.
- **A dependência escondida:** o emissor de tokens só existe em A. Com A fora, B não deixa ninguém entrar, como o login do console fora da Virgínia em outubro de 2025. Correção: um emissor em cada região e validação local do token (EC-08).
- **Capacidade:** a região que sobra recebe o dobro, com cache frio. Testar com e sem folga provisionada, com autoscaling atrasado, e com e sem corte de carga na borda (Zuul, 00:13:05; EC-17).
- **Failback:** voltar só quando o replicador alcançou a região e as escritas presas nela foram reconciliadas (00:24:10). Medir o que se perde voltando cedo.
- **Deriva:** um verificador, como o Conformity Monkey (00:21:50), compara versão e configuração entre regiões. A configuração tem escopo regional por padrão (00:20:12 – 00:21:33).
- **Game day,** como o da Samsung (00:50:51 – 00:51:48): 2%, 10%, 50% e 100% do tráfego de uma região passados para outra. Depois, o Chaos Kong: a região cai sem aviso.
- **Mostrar:**
  - a linha do tempo do incidente, com decisão automática e com o humano simulado;
  - o tempo de virada por forma de roteamento, e o failover que não acontece com o plano de controle do DNS na região que caiu;
  - escritas perdidas ou em conflito por modo de dado (o RPO);
  - erros e latência na região que sobra, com e sem folga;
  - o failback cedo demais.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa, com um verificador sobre o histórico: leituras velhas entre regiões, escritas perdidas, e-mails duplicados.
- [ ] Etapa 1: a queda de uma zona não derruba o serviço. O `NOTES.md` traz a linha do tempo da queda de região.
- [ ] Etapa 2: o `NOTES.md` traz a latência extra com e sem conexão persistente, e a cauda do DNS por TTL.
- [ ] Etapa 3: o teste dos 500 ms reproduzido, sem e com partição. O verificador acusa os conflitos do LWW e os e-mails duplicados.
- [ ] Etapa 4: zero e-mails duplicados e zero senhas velhas aceitas nos modos região dona e forte, com partição. O `NOTES.md` traz a latência de cada modo.
- [ ] Etapa 5: com a invalidação pelo fluxo da replicação, nenhum valor velho volta ao cache depois da invalidação.
- [ ] Etapa 6: failover sem depender da região que caiu, dentro do RNF-01; failback sem perder escrita confirmada de conta.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Quedas:** disponibilidade e linha do tempo com queda de zona, de balanceador e de região.
2. **Isthmus:** latência extra por pedido, com conexão nova e persistente, com 35 e 80 ms entre regiões.
3. **DNS:** fração de clientes na região morta ao longo do tempo, por TTL e por fração de resolvedores que ignoram o TTL.
4. **Defasagem:** p50, p99 e máximo por carga; o teste dos 500 ms sem e com partição.
5. **Conflitos:** escritas descartadas pelo LWW com relógios em dia e com 2 s de defasagem.
6. **Modos:** latência, duplicados e senhas velhas por modo; escrita disponível em cada região durante uma partição.
7. **Cache:** leituras velhas por forma de invalidar e por defasagem.
8. **Roteamento:** tempo de virada por forma; o failover com o plano de controle na região que caiu.
9. **Capacidade:** erros e p99 na região que sobra com 0%, 50% e 100% de folga, com e sem corte de carga, com cache frio.
10. **Game day:** 2%, 10%, 50% e 100%; RPO por modo; failback cedo demais.

## Perguntas para reflexão
- Por que você quer várias regiões: latência, regulação ou disponibilidade? Cada motivo leva a um desenho diferente (vídeo 27, 00:04:32).
- Qual dado aguenta "last writer wins", e qual não aguenta?
- Quanto custa, no mínimo, só pela física, uma escrita forte entre Virgínia, Oregon e Irlanda?
- A Netflix mediu 500 ms com a rede sã. O que esse número diz sobre a partição que o desenho promete aguentar?
- Por que a invalidação do cache na outra região precisa andar junto com a replicação do banco?
- O que da sua recuperação depende de um plano de controle, e em qual região ele está?
- Virar cedo demais custa um failover sem necessidade; tarde demais, o tempo de recuperação. Como escrever a regra antes do incidente?
- Componente, aplicação, grafo de dependências ou portfólio: o que cada estratégia troca por simplicidade?
- Quando é seguro voltar o tráfego para a região que estava doente?
- Com três regiões, quanto de cada uma fica ocioso, e quem paga?

## Fora de escopo
- Regulação e residência de dados, com regiões que não compartilham nada (vídeo 27, 00:05:46): só discutir.
- Cadeias (CRAQ) entre datacenters e o ZooKeeper entre regiões (EC-34): só discutir.
- CDN e conteúdo estático em duas origens (EC-10; vídeo 27, 00:49:11): só discutir.
- Os serviços reais da AWS (Route 53, ARC, Global Accelerator, global tables, Aurora): simulados no laboratório.
- Bancos globais prontos e o TrueTime (EC-20).
- O custo em dinheiro do tráfego entre regiões (só discutir).
