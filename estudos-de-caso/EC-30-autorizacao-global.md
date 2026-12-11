# EC-30 — Serviço de autorização para vários apps (tipo Zanzibar)

- **Fonte:**
  - [vídeo 22](https://www.youtube.com/watch?v=mstZT431AeQ&t=10s) 00:00:10 – 00:21:07, Ramón Cáceres, "Zanzibar: Google's Consistent, Global Authorization System", USENIX ATC '19. Trechos usados:
    - Alice, Bob e o vídeo em 00:00:25, centenas de serviços em 00:01:03, guardar permissões e responder checagens em 00:01:16;
    - os requisitos em 00:02:33: consistente, flexível em 00:02:56, escalável em 00:03:13, rápido porque uma busca faz dezenas ou centenas de checagens em 00:03:36, disponível porque, sem resposta, o cliente tem de negar em 00:04:07;
    - namespaces e relações em 00:04:32, a tupla de relação em 00:05:01, o usuário "todos" para objetos públicos em 00:05:20, o conjunto de usuários que aponta para outro objeto em 00:06:04, hierarquias fundas e largas em 00:06:41;
    - o problema do novo inimigo em 00:07:25, o protocolo com clientes que cooperam em 00:08:46, que não são adversários em 00:09:02, os timestamps de commit do Spanner em 00:09:17, o timestamp devolvido na escrita em 00:09:48, a checagem da mudança de conteúdo em 00:10:03, a checagem do Bob com o timestamp guardado em 00:10:37;
    - a API em 00:11:24 (write, check, read, expand e watch em 00:12:01), os aclservers que distribuem o trabalho em 00:12:16, os bancos no Spanner em 00:13:03;
    - a liberdade de escolher o timestamp em 00:13:52, dados de mais de 10 s que já estão em toda parte em 00:14:09, cache e deduplicação em 00:14:26, requisições duplicadas (hedging) em 00:14:34, isolamento entre clientes em 00:15:07, o Leopard em 00:15:12;
    - os números de produção em 00:15:31, checagens "safe" e "recent" em 00:16:08, o heartbeat de 8 s em 00:16:32, 4 milhões contra 100 mil por segundo em 00:16:56, a latência em 00:17:13, a disponibilidade em 00:17:38;
    - nas perguntas: as relações não têm significado para o Zanzibar em 00:19:12.
  - Onde a palestra para: o [artigo](https://www.usenix.org/system/files/atc19-pang.pdf) (Pang et al., USENIX ATC 2019). Trechos usados:
    - os dois exemplos do novo inimigo, a consistência externa e as leituras de snapshot com atraso limitado (seção 2.2);
    - as regras de reescrita da configuração (2.3.1);
    - a escrita com tupla de trava (2.4.2), o watch (2.4.3), a checagem de mudança de conteúdo (2.4.4), o expand (2.4.5);
    - as tuplas versionadas pelo timestamp de commit e o changelog na mesma transação (3.1);
    - o atraso padrão (3.2.1), a configuração num snapshot só (3.2.2), a avaliação como expressão booleana (3.2.3), o Leopard (3.2.4);
    - cache com o timestamp na chave, timestamps arredondados e tabela de travas (3.2.5);
    - isolamento (3.2.6), hedging (3.2.7), os números de produção (seção 4) e por que relógios de Lamport não servem (seção 5).
  - O que a palestra erra: duplicar requisições. Ela diz que todo pedido interno vai a vários servidores ao mesmo tempo e que vale a primeira resposta (00:14:34). O artigo (3.2.7) restringe isso de duas formas:
    - só duplica as chamadas ao Spanner e ao Leopard, e manda a cópia apenas quando a primeira já passou de um percentil de latência medido;
    - entre os próprios servidores do Zanzibar não duplica nada, porque uma checagem pode custar muito mais que outra, e a cópia repetiria justamente as mais caras.
  - O que a palestra omite:
    - **o primeiro exemplo do novo inimigo** (artigo, 2.2): Alice tira Bob de uma pasta, e depois Charlie move documentos novos para ela. A palestra só mostra o segundo exemplo, o conteúdo novo num documento (00:07:42). O primeiro não se resolve com o token, e sim avaliando a checagem inteira num snapshot único;
    - **as regras de reescrita:** "todo editor é leitor" e "quem lê a pasta lê o documento" são uma regra na configuração, não uma tupla por objeto. É o que dá a flexibilidade de que a palestra fala;
    - **a dependência do cliente:** o protocolo só funciona se o app guarda o token junto com a versão do conteúdo e o manda em cada checagem. A palestra diz que os clientes são "amigos" (00:09:02); o EC mostra o que acontece quando um esquece;
    - **o p95:** a palestra diz menos de 10 ms (00:17:22). É a média da semana na tabela 2 (9,46 ms); no pico diário da figura 4, o p95 chega a ~11 ms.
  - O que o artigo omite: grupos em ciclo (A dentro de B e B dentro de A). Ele só diz que segue ponteiros com segurança apesar da recursão funda (seção 5). O EC decide como parar.
- **Dificuldade:** avançado
- **Relação com outros ECs:**
  - O EC-08, Etapa 4, põe RBAC, ACL e ABAC numa função `authorize` dentro do app, e deixa de fora a autorização como serviço. Este EC tira as ACLs do app. Regras que dependem de contexto, como horário e IP, continuam no app: o Zanzibar só conhece relações entre objetos e usuários.
  - O token "pelo menos tão novo quanto" generaliza o read-your-writes do EC-10: serve para o usuário que escreveu e para qualquer um que veja o conteúdo depois.
  - O EC-19 e o EC-21 ordenam eventos com relógios lógicos. O artigo explica por que não servem aqui: parte dos "processos" são pessoas, e a causalidade passa por fora do sistema (seção 5).
  - O changelog gravado na mesma transação da tupla é o event store como fila do EC-29, e o watch é a assinatura catch-up de lá.
  - O cache distribuído usa o consistent hashing do EC-05 e a proteção contra stampede do EC-13. A duplicação com atraso e o orçamento de tempo continuam o EC-17. As cotas por cliente lembram o rate limit do EC-02.
  - O Spanner por baixo é consenso (EC-20) com relógios sincronizados. O laboratório usa um primário só, como fonte da ordem.
- **Conceitos de system design:** autorização como serviço, tupla de relação, namespace, conjunto de usuários (userset), regra de reescrita (union, intersection, exclusion, herança entre relações e entre objetos), checagem como expressão booleana avaliada em paralelo, grupos aninhados e em ciclo, falhar fechado, problema do novo inimigo, consistência externa, snapshot único por checagem, tuplas versionadas, token de consistência (zookie), checagem de mudança de conteúdo, atraso padrão, tempo seguro da réplica e heartbeat, checagens safe e recent, configuração num snapshot, cache com timestamp na chave, timestamps arredondados, tabela de travas, objeto quente, latência de cauda e duplicação com atraso, isolamento por cliente, índice de grupos (fecho transitivo) com camada incremental, watch e índice de busca que respeita ACLs

## Objetivo de aprendizado
Tirar a autorização de dentro de cada app e pô-la num serviço que todos usam, sem perder a consistência e sem pôr a latência no caminho de cada clique. Três lições:
- Um modelo simples basta para quase tudo: tuplas "objeto#relação@usuário" e algumas regras de reescrita. Grupos, herança de pasta e papéis cabem nele, e a regra muda num lugar só.
- Consistência em autorização é privacidade. Uma checagem com uma ACL velha mostra a Bob o que Alice escreveu depois de tirá-lo (00:07:42). Ler sempre do primário resolve, mas cruza o mundo a cada checagem. O token devolvido ao app e guardado com o conteúdo diz o quão nova a resposta precisa ser. Assim, quase todas as checagens usam a réplica local (00:16:56).
- Com dados normalizados e consistentes, o inimigo passa a ser o ponto quente: o grupo que aparece em milhões de ACLs e a busca que faz cem checagens por página. Cache com o timestamp na chave, deduplicação, duplicação com atraso e um índice dos grupos resolvem sem desnormalizar tudo.

## Contexto
A empresa do laboratório tem dois apps que compartilham objetos entre usuários e grupos:
- **documentos:** documentos dentro de pastas, e quem pode ler a pasta pode ler o que está nela;
- **fotos:** fotos em álbuns, que podem ser públicos.

Um documento pode embutir uma foto. Grupos (times, departamentos, a empresa) valem nos dois apps e podem conter outros grupos. Uma busca nos documentos mostra só o que o usuário pode ler.

Premissas:
- seed configurável: 100 mil usuários, 1 milhão de documentos, 200 mil fotos e 10 mil grupos, aninhados até 20 níveis, com alguns grupos enormes (a empresa inteira);
- Postgres para as tuplas: um primário na "região A" e réplicas assíncronas nas regiões B e C, com latência entre regiões injetada (40 a 150 ms) e atraso de replicação configurável;
- o serviço de autorização roda em vários processos (aclservers) por região;
- os apps são clientes do serviço e cooperam com o protocolo, a não ser nos testes que mostram o que acontece quando não cooperam;
- a autenticação é a do EC-08, ou um id de usuário no header.

## Requisitos funcionais
- [ ] RF-01 — Configurar namespaces (`doc`, `pasta`, `foto`, `album`, `grupo`) com relações e regras de reescrita, incluindo o usuário curinga para objetos públicos (00:05:20).
- [ ] RF-02 — Escrever tuplas (acrescentar e remover), com uma condição opcional sobre a tupla de trava do objeto (artigo, 2.4.2).
- [ ] RF-03 — Checar "o usuário U tem a relação R com o objeto O?", com token opcional. A resposta traz o token do snapshot usado.
- [ ] RF-04 — Ler tuplas por objeto, por relação ou por usuário, e expandir o conjunto efetivo de usuários de um objeto#relação.
- [ ] RF-05 — A checagem de mudança de conteúdo devolve um token que o app guarda junto com a versão do conteúdo.
- [ ] RF-06 — O novo inimigo, nos dois exemplos do artigo, nunca acontece quando o app coopera.
- [ ] RF-07 — Grupos aninhados de qualquer profundidade, inclusive em ciclo, terminam com resposta certa.
- [ ] RF-08 — (Etapa 5) Watch: as mudanças em ordem de timestamp, a partir de um token, com heartbeat para retomar.
- [ ] RF-09 — (Etapa 5) A busca de documentos devolve só os que o usuário pode ler, sem uma checagem por resultado.

## Requisitos não funcionais
- RNF-01 — Checagem "safe" (token com mais de 10 s, ou sem token): p95 até 10 ms e p99,9 até 100 ms na região local, os números do artigo (tabela 2 e figura 4).
- RNF-02 — Checagem "recent" (token recente): p95 até a latência até o primário mais 20 ms.
- RNF-03 — Falhar fechado: se o serviço não responde, os apps negam (00:04:07). A disponibilidade é medida por sondas que reexecutam pedidos amostrados, com limites de 5 s para safe e 15 s para recent (artigo, 4.3).
- RNF-04 — Zero violações do novo inimigo em 30 minutos de caos (atrasos de réplica, quedas de aclserver, mudanças de ACL e de conteúdo contínuas).
- RNF-05 — Um grupo referenciado por 100 mil documentos, sob uma rajada de buscas, não multiplica as leituras ao banco: elas ficam abaixo de um limite configurado.
- RNF-06 — Um cliente que estoura a cota não aumenta o p99 dos outros em mais de 10%.
- RNF-07 — Tudo mensurável:
  - checagens por segundo e latência por tipo (safe e recent);
  - leituras ao banco por checagem;
  - acertos de cache e da tabela de travas;
  - checagens servidas localmente e encaminhadas ao primário;
  - tempo seguro de cada réplica;
  - duplicações enviadas e vencidas;
  - violações achadas pelo verificador.

## Estimativas de capacidade
Os números do artigo (seção 4) justificam o desenho:
- **Leitura contra escrita:** checks, reads e expands somam ~13 milhões por segundo (4,2 milhões, 8,2 milhões e 760 mil) contra 25 mil escritas, ~500 para 1. Vale replicar tudo em todo lugar e pagar caro na escrita: o p50 da escrita é 127 ms, com 5 réplicas votantes a até 25 ms umas das outras (3.1.4 e tabela 2).
- **Tamanho:**
  - **tuplas:** 2 trilhões em ~100 TB dão ~50 bytes por tupla. Replicadas em mais de 30 lugares, são mais de 3 PB;
  - **namespaces:** a mediana tem ~15 mil tuplas, mas vai de dezenas a 1 trilhão. Por isso cada namespace configura a própria divisão em shards.
- **Servidores:** 10 milhões por segundo em mais de 10 mil servidores dão ~1.000 por servidor. Internamente, são 22 milhões de chamadas delegadas por segundo e 200 milhões de consultas ao cache.
- **A cauda na busca** (00:03:36): uma página com 100 resultados espera a pior de 100 checagens paralelas.
  - **no p99:** a chance de as 100 ficarem abaixo dele é 0,99¹⁰⁰ ≈ 37%. Em 63% das páginas, ao menos uma checagem está no p99 ou pior;
  - **no p99,9:** a mesma conta dá 0,999¹⁰⁰ ≈ 90%;
  - **conclusão:** o que importa para a página é a cauda da checagem, não a mediana. Daí a duplicação com atraso e o índice de grupos.
- **Safe contra recent** (artigo, 4.1):
  - **o limiar:** com heartbeats de replicação a cada 8 s, um token com mais de 10 s quase sempre já está na réplica local;
  - **a latência:** o p95 safe é 9,46 ms, e o recent, 60 ms;
  - **o volume:** as checagens safe são duas ordens de grandeza mais numerosas.
- **Disponibilidade:** 99,999% são ~1,3 minuto fora do ar por trimestre. O artigo diz menos de 2 minutos.
- **Cache:** os acertos parecem baixos. São 10% no delegado mais 12% pela tabela de travas, e 2% mais 3% no chamador. Mas eles evitam 500 mil chamadas internas por segundo concentradas nos mesmos objetos (4.4).
- **Leopard:**
  - **latência:** menos de 150 µs na mediana;
  - **custo da desnormalização:** uma tupla nova pode gerar dezenas de milhares de eventos no índice, como um grupo com 10 mil subgrupos entrando noutro.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| PUT | `/v1/namespaces/{nome}` | Configuração do namespace: relações e regras de reescrita |
| POST | `/v1/write` | Acrescenta e remove tuplas, com condição opcional sobre a tupla de trava. Devolve o token do commit |
| POST | `/v1/check` | `{ objeto, relacao, usuario, token? }` → `{ permitido, token }` |
| POST | `/v1/content-change-check` | Checagem no snapshot mais recente. Se permitida, devolve o token para o app guardar com a versão do conteúdo |
| POST | `/v1/read` | Tuplas por conjunto de chaves, num snapshot só |
| POST | `/v1/expand` | Árvore do conjunto efetivo de usuários de um objeto#relação |
| GET | `/v1/watch?namespaces=&desde=` | Mudanças em ordem de timestamp, com heartbeat (Etapa 5) |
| GET | `/docs/{id}`, `/fotos/{id}`, `/busca?q=` | Os apps, que chamam o serviço e guardam o token com cada versão |
| POST | `/admin/rede`, `/admin/replicacao` | Latência entre regiões, atraso e queda de réplicas |
| GET | `/metrics` | Os contadores do RNF-07 |

## Modelo de dados
- **tuplas:** namespace, objeto, relação, usuário (um id ou `objeto#relação`), criada em e removida em (timestamps de commit). Uma linha por versão, como no artigo (3.1.1), para avaliar em qualquer timestamp dentro da janela de coleta de lixo.
- **changelog:** timestamp e mudança, gravado na mesma transação da tupla (3.1.2).
- **configurações:** namespace, versão e conteúdo, com o próprio changelog (3.1.3).
- **heartbeat:** uma linha que o primário atualiza a cada H segundos. Na réplica, o tempo seguro é o timestamp do último commit ou heartbeat aplicado.
- **Token:** bytes opacos que codificam um timestamp de commit. É opaco para o app não escolher um timestamp qualquer (2.4).
- **Nos apps:** cada versão de documento ou foto guarda o token da checagem de mudança de conteúdo, na mesma escrita.
- **Índice de grupos** (Etapa 5): `grupo_para_grupo(ancestral, descendente)` e `membro_para_grupo(usuario, grupo)`, mais uma camada incremental `(tipo, conjunto, elemento, timestamp, removido)`.

Exemplo de configuração, como a figura 1 do artigo:

```
doc:
  dono
  editor = this ∪ dono
  leitor = this ∪ editor ∪ (pasta pai)#leitor
pasta:
  leitor = this ∪ (pasta pai)#leitor
grupo:
  membro = this
```

## Arquitetura alvo
```mermaid
flowchart LR
  subgraph A[Região A]
    D[App documentos] --> ZA[aclservers]
    F[App fotos] --> ZA
    ZA --> P[(Postgres primário<br/>tuplas versionadas<br/>+ changelog)]
  end
  subgraph B[Região B]
    DB[App documentos] --> ZB[aclservers]
    ZB --> RB[(Réplica B<br/>tempo seguro)]
  end
  P -.replicação assíncrona<br/>+ heartbeat.-> RB
  ZB -.recent: ida ao primário.-> P
  P -->|watch| L[Índice de grupos<br/>Etapa 5]
  P -->|watch| S[Índice de busca<br/>com ACL]
  ZA --> L
```

## Plano de implementação incremental

**Etapa 1 — Autorização dentro de cada app** (00:00:25 – 00:04:23; artigo, seção 1)
- Cada app tem as próprias tabelas de ACL e de grupos, e a função `authorize` do EC-08. Os grupos são copiados de um app para o outro por um job.
- Grupos aninhados e herança de pasta saem de consultas recursivas no SQL.
- **Mostrar:**
  - **semânticas diferentes:** o app de fotos trata "editor" como leitor, e o de documentos não. A mesma pessoa vê uma foto embutida num documento que não poderia abrir no app de fotos, ou o contrário (artigo, seção 1);
  - **grupos divergentes:** tirar alguém de um grupo vale num app e, até o job rodar, não no outro;
  - **o custo da recursão:** a latência da checagem com 1, 5 e 20 níveis de grupos e com grupos de 10, 1.000 e 100 mil membros;
  - **a busca:** filtrar 100 resultados com 100 consultas recursivas.

**Etapa 2 — Um serviço central de tuplas e regras** (00:04:32 – 00:07:15 e 00:11:24 – 00:13:27; artigo, 2.1, 2.3, 2.4 e 3.2.3)
- **O serviço, implementado à mão:** sem SpiceDB, OpenFGA ou Ory Keto, que são implementações abertas inspiradas no artigo.
  - tuplas e configurações de namespace no Postgres;
  - as APIs write, read, check e expand.
- **A checagem como expressão booleana** (3.2.3):
  - as regras de reescrita (`this`, `computed_userset`, `tuple_to_userset`, união, interseção e exclusão) viram uma árvore;
  - as folhas são avaliadas em paralelo, e quando uma decide o resultado da subárvore, as outras são canceladas.
- **Ciclos:** a avaliação guarda os pares objeto#relação já visitados e tem um limite de profundidade. Quando bate no limite, nega e registra.
- **Configuração consistente** (3.2.2): cada checagem usa uma versão só da configuração, inclusive nas subchecagens.
- **Escrita com trava** (2.4.2): dois administradores mudam a ACL do mesmo documento ao mesmo tempo. Sem a condição sobre a tupla de trava, um sobrescreve o outro. Com ela, um repete.
- **Os apps migram:** os dois apps passam a chamar o serviço, e as tabelas de ACL saem deles.
- **Desempenho do jeito comum:** as checagens leem da réplica da região, e os resultados intermediários (quem é membro de qual grupo) ficam num cache com TTL de 60 s.
- **Mostrar:**
  - os cenários da etapa anterior dão a mesma resposta nos dois apps;
  - **"editor também comenta":** é uma regra na configuração, que vale para 1 milhão de documentos sem escrever uma tupla (artigo, seções 1 e 4.5);
  - um ciclo de grupos não trava a checagem;
  - o expand mostra por que um usuário tem acesso.

**Etapa 3 — O novo inimigo e o token** (00:07:25 – 00:11:15 e 00:13:52 – 00:14:26; artigo, 2.2, 2.4.4, 3.1.1 e 3.2.1)
- **Mostrar os dois exemplos com o serviço da Etapa 2:**
  - **o exemplo B** (00:07:42): Alice tira Bob do documento, e Charlie acrescenta um parágrafo novo. Com a réplica atrasada 5 s, a checagem de Bob passa e ele lê o parágrafo;
  - **o exemplo A** (artigo, 2.2): Alice tira Bob da pasta, e Charlie move um documento novo para ela. O "pai = pasta" é lido atualizado, mas "Bob é leitor da pasta" vem do cache com TTL, e Bob lê o documento novo;
  - um verificador conta as violações: Bob lê uma versão de conteúdo criada depois da remoção dele.
- **A correção, em três partes:**
  - **timestamps de commit:** o primário dá a cada escrita um timestamp crescente, `max(relógio, último + 1)`, numa seção serializada. Com um primário só, a ordem dos commits respeita a causalidade. O Spanner faz o mesmo entre muitos servidores com o TrueTime (00:09:17);
  - **snapshot único:** as tuplas ficam versionadas, e cada checagem é avaliada num timestamp só, em todas as leituras e subchecagens. O timestamp entra na chave do cache;
  - **o token** (00:10:03): a checagem de mudança de conteúdo roda no snapshot mais recente e devolve um token maior que o de todas as mudanças de ACL anteriores. O app guarda o token com a versão do conteúdo e o manda em cada checagem daquela versão. O serviço avalia num snapshot pelo menos tão novo quanto o token.
- **Tempo seguro:** a réplica só responde num timestamp T se já aplicou tudo até T. O heartbeat do primário, a cada H segundos, faz o tempo seguro andar mesmo sem escritas. Se o token for mais novo que o tempo seguro, o aclserver espera até um limite ou encaminha ao primário: é a checagem "recent".
- **Atraso padrão:** sem token, a checagem usa agora menos D segundos (configurável), um snapshot que quase sempre já está na réplica (3.2.1).
- **Mostrar:**
  - os dois exemplos com zero violações em 10 mil rodadas;
  - **o app que não coopera:** um app que esquece de mandar o token volta a ter violações. O protocolo depende do cliente (00:09:02);
  - **safe contra recent:** a fração de checagens servidas localmente e a latência de cada tipo, com H = 1 s e 8 s e D = 0, 5 e 10 s.

**Etapa 4 — Latência de cauda e pontos quentes** (00:03:36 e 00:14:26 – 00:15:12; artigo, 3.2.5 – 3.2.7 e 4.4)
- **Cache distribuído:** os aclservers de uma região formam um cache, e a chave de encaminhamento é o id do objeto, por consistent hashing (EC-05). Uma checagem sobre um objeto e as subchecagens dele caem no mesmo servidor. Há cache no chamador e no chamado.
- **Timestamps arredondados** (3.2.5): o timestamp de avaliação é arredondado para cima, para 1 ou 10 s, respeitando o token. Checagens do mesmo segundo compartilham o cache. Um T no futuro faz a réplica esperar o tempo seguro passar dele.
- **Tabela de travas:** de várias checagens com a mesma chave ao mesmo tempo, só uma vai ao banco, e as outras esperam o resultado (o stampede do EC-13).
- **Objeto quente:** quando um objeto tem muitas leituras pendentes, o serviço lê e guarda todas as tuplas dele de uma vez.
- **Duplicação com atraso** (3.2.7): uma leitura ao banco que passa do p95 recente ganha uma cópia em outra réplica, e vale a primeira resposta.
- **Isolamento** (3.2.6): cada cliente tem uma cota de custo por segundo e um limite de chamadas pendentes. Também há um limite de leituras simultâneas por objeto.
- **Mostrar:**
  - **o grupo da empresa inteira** em 100 mil documentos, sob uma rajada de buscas de 100 resultados: leituras ao banco por segundo e p99 com e sem cache, com e sem a tabela de travas e com e sem o arredondamento;
  - **a cauda da página:** o p99 da página de busca com e sem duplicação nas leituras ao banco, com uma réplica que fica lenta de vez em quando;
  - **o erro da palestra:** duplicar as checagens entre aclservers também. O custo das checagens varia muito, e a cópia repete justamente as caras. Medir a carga e o p99;
  - **o cliente que exagera:** o app de fotos manda dez vezes a sua cota, e o p99 do app de documentos não se mexe;
  - **falhar fechado:** derrubar os aclservers de uma região faz os apps negarem. Medir a disponibilidade com as sondas do RNF-03.

**Etapa 5 — Grupos fundos e largos, watch e busca com ACL** (00:12:01 e 00:15:12; artigo, 2.4.3, 2.4.5, 3.1.2 e 3.2.4)
- **Watch** (2.4.3): o changelog, gravado na mesma transação das tuplas, vira um stream em ordem de timestamp a partir de um token. Cada resposta traz um token de heartbeat para retomar de onde parou. É a assinatura do EC-29.
- **Índice de grupos** (3.2.4):
  - `grupo_para_grupo(G)` é o fecho transitivo: todos os subgrupos de G, diretos ou não;
  - `membro_para_grupo(U)` são os grupos de que U é membro direto;
  - U é membro de G se a interseção dos dois não for vazia. Interseção de listas ordenadas, em memória;
  - o índice é construído a partir de um snapshot e mantido por uma camada incremental, que consome o watch. Uma consulta no timestamp T junta o índice base com as mudanças até T.
- **Busca com ACL** (2.4.5): um índice de busca dos documentos, alimentado pelo watch, guarda com cada documento os conjuntos que podem lê-lo. A busca filtra pelos grupos do usuário, que vêm do índice de grupos.
- **Mostrar:**
  - checagens em grupos com 20 níveis e com 10 mil subgrupos, pelo caminho de ponteiros da Etapa 2 e pelo índice: latência e leituras;
  - **o custo do índice:** quantos eventos uma tupla gera (pôr um grupo com 10 mil subgrupos dentro de outro) e o atraso da camada incremental nessa hora;
  - **consistência:** uma checagem com token pelo índice dá a mesma resposta que pelo caminho de ponteiros, no mesmo timestamp. Verificador em 100 mil checagens aleatórias;
  - **a busca:** o p99 de uma busca de 100 resultados contra 100 checagens, e nenhum documento sem permissão nos resultados.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa. A tabela 1 e a figura 1 do artigo e os dois exemplos do novo inimigo são testes dirigidos.
- [ ] Etapa 1: o `NOTES.md` traz a latência da checagem recursiva por profundidade e largura e os casos de semântica diferente entre os apps.
- [ ] Etapa 2: os dois apps respondem igual nos mesmos cenários. Um ciclo de grupos termina, e a escrita com trava não perde atualização.
- [ ] Etapa 3: os dois exemplos violam com o serviço da Etapa 2 e nunca violam com o token (RNF-04). O app que não manda o token viola. O `NOTES.md` traz a fração de safe e recent por H e D.
- [ ] Etapa 4: o grupo quente cumpre o RNF-05, e o cliente que exagera cumpre o RNF-06. O `NOTES.md` traz o p99 da página com e sem duplicação, e com a duplicação entre aclservers.
- [ ] Etapa 5: o índice e o caminho de ponteiros concordam em todas as checagens, e a busca nunca devolve documento proibido.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **Profundidade e largura:** p50 e p99 da checagem por níveis de grupo (1, 5, 20) e por membros (10, mil, 100 mil), na Etapa 1, na Etapa 2 e com o índice.
2. **Novo inimigo:** violações em 10 mil rodadas de cada exemplo, com réplica atrasada 0, 1 e 5 s, sem e com token, e com o app que não coopera.
3. **Safe e recent:** fração servida localmente e latência por tipo, com H = 1 e 8 s e D = 0, 5 e 10 s, e latência entre regiões de 40 e 150 ms.
4. **Arredondamento:** acertos de cache e leituras ao banco por segundo com o timestamp exato, arredondado para 1 s e para 10 s.
5. **Ponto quente:** leituras ao banco por segundo e p99 sob a rajada de buscas, ligando uma técnica por vez: cache, tabela de travas, pré-leitura do objeto quente.
6. **Cauda:** p99 da página de 100 checagens sem duplicação, com duplicação nas leituras ao banco e com duplicação também entre aclservers.
7. **Isolamento:** p99 do app de documentos com o app de fotos em 1, 5 e 10 vezes a cota.
8. **Índice incremental:** eventos por tupla e atraso da camada incremental ao mover grupos grandes.

## Perguntas para reflexão
- Por que o serviço tem de negar quando não sabe (00:04:07)? O que isso faz com a meta de disponibilidade?
- Por que o snapshot único basta para o exemplo A e não basta para o exemplo B?
- A checagem de mudança de conteúdo não precisa estar na mesma transação da escrita do conteúdo (artigo, 2.2). O que pode acontecer entre as duas, e por que isso não viola a causalidade?
- Por que um relógio de Lamport, como os do EC-19 e do EC-21, não resolve o novo inimigo (artigo, seção 5)?
- O token é opaco. O que daria errado se o app pudesse escolher o timestamp?
- O que muda no seu desenho se o primário estiver a 150 ms e um terço das checagens for recent?
- Por que duplicar uma leitura ao banco ajuda e duplicar uma checagem inteira atrapalha?
- O índice de grupos desnormaliza, e o resto do sistema evita desnormalizar (artigo, 3.2.5). Por que a exceção vale a pena aqui?
- Uma regra "só no horário comercial" ou "só da rede da empresa" cabe no modelo de tuplas? Onde ela fica?
- O Google Cloud IAM foi construído em cima do Zanzibar (artigo, seção 5). Como você escreveria papéis como os do EC-08 com tuplas e regras de reescrita?

## Fora de escopo
- Spanner e TrueTime: o laboratório usa um primário só como fonte da ordem (só discutir).
- Implantação em dezenas de regiões; aqui são três, com latência simulada.
- Autenticação (EC-08).
- Regras de contexto (horário, IP, atributos) e linguagens de política como a do OPA (só discutir).
- Escolha adaptativa do atraso padrão por teste estatístico (artigo, 3.2.1; só discutir).
- Auto-sharding com o Slicer, pipeline offline de dumps e coleta de lixo além de uma janela simples.
- Interface de administração de permissões.
- Transparência das mudanças para auditoria externa (pergunta em 00:19:42; só discutir).
