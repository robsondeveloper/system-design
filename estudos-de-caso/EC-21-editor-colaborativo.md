# EC-21 — Editor colaborativo offline (tipo Google Docs) com CRDT

- **Fonte:** [vídeo 8](https://www.youtube.com/playlist?list=PLeKd45zvjcDFUEv_ohr_HdUFe97RItdiB), aulas do Martin Kleppmann. Cada link abre a aula no primeiro trecho citado:
  - [3.3 causalidade](https://www.youtube.com/watch?v=OKHIdpOAxto&t=85s): a resposta que chega antes da pergunta em 00:01:25, ordem causal em 00:15:19;
  - [4.1 tempo lógico](https://www.youtube.com/watch?v=x-D8iFU1d-o&t=151s): Lamport em 00:02:31, vetores em 00:11:57;
  - [4.2 ordens de broadcast](https://www.youtube.com/watch?v=A8oamrHf_cQ&t=330s): FIFO em 00:05:30, entrega a si mesmo em 00:06:33, a resposta fora de ordem no FIFO em 00:08:44, causal em 00:09:00, ordem total em 00:11:42, holdback em 00:14:19;
  - [4.3 algoritmos de broadcast](https://www.youtube.com/watch?v=77qpCahU3fo&t=109s): broadcast confiável ansioso em 00:01:49, n² mensagens em 00:02:47, gossip em 00:03:07, 30 nós em seis rodadas em 00:04:44, FIFO em 00:05:18, causal em 00:07:09;
  - [5.3 máquina de estados](https://www.youtube.com/watch?v=mlWOQuO55PE&t=451s): comutatividade com broadcasts mais fracos em 00:07:31, perda tolerada com idempotência em 00:09:48;
  - [7.3 consistência eventual](https://www.youtube.com/watch?v=9uCP3qHNbWw&t=132s): o calendário em 00:02:12, modo avião em 00:03:10, o título perdido em 00:04:30, consistência eventual forte em 00:08:02, nenhuma espera em 00:09:29;
  - [8.1 software colaborativo](https://www.youtube.com/watch?v=OqqliwwG0SM&t=134s): CRDT e OT em 00:02:14, o calendário mesclado em 00:02:50, mapa LWW por operação em 00:03:44, timestamps únicos em 00:05:46, a versão por estado em 00:10:17, as três propriedades do merge em 00:14:05, a troca entre as duas em 00:15:11, a demonstração do Google Docs em 00:17:17, índices em 00:19:42, divergência em 00:21:11, OT em 00:22:01, OT precisa de ordem total em 00:25:03, posições no lugar de índices em 00:26:06, precisão em 00:28:13, desempate em 00:30:15, broadcast causal para o delete em 00:34:26, eficiência como tema de pesquisa em 00:36:04.
- **Dificuldade:** avançado
- **Relação com outros ECs:**
  - O canal em tempo real do EC-07 (WebSocket, reconexão e retomada de onde parou) entra pronto.
  - O EC-12 (Etapa 3) sincroniza vários dispositivos e discute last-write-wins. Aqui o LWW vira um CRDT por campo, e o texto precisa de outra coisa.
  - O EC-19 (Etapa 4) termina com a união de carrinhos ressuscitando itens removidos. Os CRDTs daqui respondem a isso.
  - O OT da Etapa 3 depende de um servidor que ordena tudo: é o sequenciador do EC-20 (Etapa 1), com os mesmos limites.
- **Conceitos de system design:** offline-first, réplica no cliente, consistência eventual e eventual forte, convergência vs intenção do usuário, LWW por documento vs por campo, CRDT por operação e por estado, merge comutativo, associativo e idempotente, broadcast confiável (retransmissão e deduplicação), broadcast ansioso e gossip, ordem FIFO e causal, holdback, vetor de dependências, operação por índice, transformação operacional (OT) com servidor central, CRDT de texto com posições fracionárias, desempate pelo id do nó, aritmética de precisão arbitrária, entrelaçamento (interleaving), crescimento dos metadados, RGA (inserir depois de um id), tombstones e estabilidade causal

## Objetivo de aprendizado
Fazer duas pessoas editarem o mesmo documento, cada uma offline, e terminarem com o mesmo texto ao reconectar, sem perder nada do que as duas digitaram. Três lições:
- Convergir é fácil: o calendário da aula 7.3 converge jogando fora o título (00:04:30). O difícil é convergir preservando a intenção de cada um.
- Um índice não significa a mesma coisa em duas réplicas. Ou se transforma a operação (OT, que precisa de ordem total), ou se dá um id a cada caractere (CRDT, que se contenta com ordem causal) (aula 8.1, 00:26:06).
- O algoritmo mais simples que converge ainda pode produzir texto ilegível ou guardar mais metadados que texto. A aula termina dizendo que fazer isso de forma eficiente é tema de pesquisa (00:36:04).

## Contexto
Um editor de documentos de texto simples para um time pequeno, com metadados como os do evento de calendário da aula: título, data e hora, responsável. Cada cliente, no navegador ou simulado, tem a réplica inteira do documento e edita sem rede. Um servidor de sincronização guarda e retransmite as operações. A partir da Etapa 4, ele não entende o conteúdo.

Premissas:
- **clientes simulados:** um gerador de bots que digitam em rajadas (~5 caracteres por segundo), apagam, mudam o cursor de lugar e entram e saem do "modo avião". Um cliente web simples serve para ver o resultado;
- **rede injetável** entre cliente e servidor: perda, duplicação, reordenação e desconexão por N segundos;
- **uma operação por tecla**, como no Google Docs (aula 8.1, 00:19:42), sem formatação.

## Requisitos funcionais
- [ ] RF-01 — Editar o título, a data e o responsável do documento.
- [ ] RF-02 — Inserir e apagar caracteres no texto.
- [ ] RF-03 — Funciona offline. Ao reconectar, sincroniza nos dois sentidos sem ação do usuário.
- [ ] RF-04 — Convergência: duas réplicas que receberam as mesmas operações mostram o mesmo documento, qualquer que tenha sido a ordem de chegada (aula 7.3, 00:08:02).
- [ ] RF-05 — Nenhuma edição perdida: campos diferentes editados ao mesmo tempo sobrevivem os dois (aula 8.1, 00:02:50), e todo caractere inserido e não apagado aparece.
- [ ] RF-06 — Comentários em thread: uma resposta nunca aparece antes do comentário que ela responde (aula 3.3, 00:01:25).
- [ ] RF-07 — Um dispositivo novo baixa o documento e passa a editar.

## Requisitos não funcionais
- RNF-01 — Edição local sem esperar a rede: a tecla aparece em menos de 16 ms, o tempo de um quadro (aula 7.3, 00:09:29).
- RNF-02 — Convergência em menos de 1 s depois da reconexão, com 10 clientes no documento.
- RNF-03 — Metadados: menos de 32 bytes por caractere visível num documento de 100 mil caracteres (Etapa 5).
- RNF-04 — Tolera perda, duplicação e reordenação de mensagens.
- RNF-05 — Tudo mensurável: bytes por caractere, operações no holdback, tempo até convergir e divergências detectadas (hash do documento comparado entre réplicas).

## Estimativas de capacidade
- **Carga:** ~5 caracteres por segundo por pessoa digitando. Dez pessoas no mesmo documento são ~50 operações por segundo. O throughput não é o problema; o merge é.
- **Por operação vs por estado** (aula 8.1, 00:15:11): no mapa de 3 campos, uma operação tem ~50 bytes, e o estado inteiro, ~150. Num texto de 100 mil caracteres, o estado inteiro passa de 1 MB por mensagem. Ele serve para sincronizar quem volta do modo avião, não para mandar a cada tecla.
- **Posições em `float`** (aula 8.1, 00:28:13): digitando em sequência no mesmo lugar, cada caractere vai para o meio do intervalo entre o anterior e o próximo. Com `float64`, 53 caracteres em sequência esgotam a precisão, e o 54º colide com o vizinho.
- **Posições com precisão arbitrária:** o k-ésimo caractere digitado em sequência precisa de ~k bits. São ~6 MB de posições para 10 mil caracteres digitados em sequência (10 KB de texto) e ~625 MB para 100 mil. A aula só diz que os números "podem ficar bem grandes" (00:35:48).
- **Entrelaçamento** (aula 8.1, 00:30:15): A digita "hello" e B digita "world", offline, no mesmo lugar. Pelo algoritmo da aula, os dois documentos convergem para "hweolrllod". Cada letra de A empata em posição com uma letra de B, e o desempate pelo id do nó alterna as duas palavras.
- **Broadcast entre pares** (aula 4.3, 00:02:47): o broadcast confiável ansioso gera ~n² mensagens por operação, ~870 com 30 pares. O gossip com 3 destinos por nó chega aos 30 em ~6 rodadas (00:04:44), com ~3 mensagens por nó.
- **Vetor de dependências:** uma entrada por cliente que já editou o documento. Sem nenhum cuidado, um documento com 1.000 editores ao longo da vida leva 1.000 contadores em cada operação.

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| WS | `/docs/{id}/sync` | Mensagens: `ops` (lote de operações com origem, `seq` e dependências), `ack { origin, seq }` e `state` (o estado inteiro, para quem chega ou volta) |
| GET | `/docs/{id}/state` | Snapshot do documento |
| GET | `/docs/{id}/ops?since=<vetor>` | As operações que faltam a quem tem esse vetor (sincronização incremental) |
| POST | `/docs/{id}/comments` | Comentário ou resposta (`parent_id`) |
| POST | `/admin/net` | Perda, duplicação, atraso e desconexão por cliente |
| GET | `/metrics` | Os contadores do RNF-05 |

## Modelo de dados
- **Cliente** (IndexedDB no navegador, arquivo no cliente simulado):
  - as próprias operações, numeradas por `seq`, até o servidor confirmar;
  - o vetor `delivered` (quantas operações de cada origem já foram aplicadas) e o buffer de holdback (Etapa 4);
  - o estado do documento: o mapa LWW `campo → (timestamp de Lamport, id do cliente, valor)` e o texto, que muda a cada etapa (string, lista para o OT, conjunto `(posição, id do nó, caractere)` ou árvore do RGA).
- **Servidor:** um log de operações por documento, só de acréscimo e com `(origem, seq)` único, e um snapshot periódico para quem chega. Fora da Etapa 3, ele não interpreta as operações.

## Arquitetura alvo
```mermaid
flowchart LR
  A[Cliente A<br/>réplica local] <-->|operações| S[Servidor de sincronização<br/>guarda e retransmite]
  B[Cliente B<br/>réplica local] <-->|operações| S
  C[Cliente C<br/>modo avião] -.->|ao reconectar| S
  S --> L[(Log de operações<br/>por documento)]
  S --> SN[(Snapshot)]
  A -.->|gossip, opcional| B
```

## Plano de implementação incremental

**Etapa 1 — O documento inteiro com last-writer-wins** (aula 7.3, 00:02:01 – 00:04:48)
- Cada cliente guarda o documento inteiro (campos e texto) com o horário da última edição, pelo relógio do próprio cliente. Ao sincronizar, fica a versão mais nova.
- **Mostrar:**
  - o calendário da aula (00:03:10): offline, A muda a hora e B muda o título. Ao reconectar, uma das mudanças some (00:04:30);
  - no texto: A e B digitam 200 caracteres cada, offline, e um dos textos some inteiro. Medir a fração dos caracteres digitados que sobrevive com 2, 5 e 10 clientes;
  - um celular com o relógio 5 minutos atrasado perde todas as disputas, até as das edições que fez depois.

**Etapa 2 — Mapa LWW por campo e broadcast confiável** (aula 8.1, 00:03:26 – 00:16:59; aula 4.3, 00:00:01 – 00:05:12; aula 2.3, 00:06:12)
- **Campos como CRDT por operação** (aula 8.1, 00:03:44): cada edição gera `(campo, valor, timestamp)`, com timestamp de Lamport mais o id do cliente, para ser único (00:05:46). Quem recebe fica com o de maior timestamp. Aplicar é comutativo (00:09:25), e a ordem de chegada deixa de importar.
- **Broadcast confiável pelo servidor:** cada cliente numera as operações (`origem`, `seq`) e reenvia até receber o `ack`. Servidor e clientes descartam duplicatas. É a receita da aula 2.3 (00:06:12): link com perda, retry e deduplicação dão um link confiável.
- **Mostrar:** com 10% de perda e sem retransmissão, as réplicas divergem para sempre. Com o broadcast confiável, convergem.
- **A versão por estado** (aula 8.1, 00:10:17): cada mensagem leva o mapa inteiro, e o merge fica com o maior timestamp por campo. O merge é comutativo, associativo e idempotente (00:14:05), por isso tolera perda e duplicação sem a camada confiável (00:15:11). Testar com 30% de perda e medir os bytes por sincronização das duas versões.
- **Entre pares, sem servidor (opcional):** 30 clientes simulados.
  - broadcast ansioso (aula 4.3, 00:01:49), com o remetente morrendo no meio do envio. Contar as mensagens por operação (~n²);
  - gossip com 3 destinos (00:03:07): rodadas até todos receberem e mensagens por operação.
- O texto continua como uma string com LWW. É o problema da Etapa 3.

**Etapa 3 — Texto por índice e transformação operacional** (aula 8.1, 00:19:14 – 00:25:28)
- Operações `insert(i, c)` e `delete(i)`.
- **Mostrar:** aplicadas como chegam, as réplicas divergem: abcd contra abdc (00:21:11). Contar os documentos divergentes em 1.000 cenários aleatórios com dois clientes concorrentes.
- **OT com servidor central** (00:22:01), como no Google Docs:
  - o servidor define a ordem de todas as operações (00:25:03);
  - o cliente guarda as próprias operações ainda não confirmadas e transforma cada operação que chega do servidor contra elas;
  - a função de transformação cobre inserir com inserir (empate pelo id do cliente), inserir com apagar e apagar com apagar (no mesmo caractere, a segunda vira nada).
- Teste de propriedade com pares aleatórios: aplicar `a` e depois `T(b, a)` dá o mesmo documento que aplicar `b` e depois `T(a, b)`.
- **Mostrar o limite:**
  - sem servidor, três pares trocando operações direto divergem, porque essa propriedade só basta com uma ordem total;
  - um cliente que volta de 1 hora offline com 500 operações precisa transformar cada uma contra as do servidor. Medir o custo;
  - com o servidor fora, cada um edita sozinho, e ninguém converge até ele voltar.

**Etapa 4 — CRDT de texto com posições fracionárias e broadcast causal** (aula 8.1, 00:25:28 – 00:35:28; aula 4.2; aula 4.3, 00:05:12 – 00:09:39)
- O algoritmo da aula 8.1 (00:26:06): cada caractere é `(posição, id do nó, caractere)`. A posição é o ponto médio entre os vizinhos, e o id desempata posições iguais (00:30:15). O delete aponta `(posição, id)`, nunca um índice. As posições são frações de inteiros grandes (numerador e denominador), sem `float`.
- **Broadcast causal** (aula 4.3, 00:07:09): cada operação leva o vetor de dependências. O que chega antes das suas dependências fica no holdback (aula 4.2, 00:14:19) e só é entregue quando `deps ≤ delivered` (aula 4.3, 00:09:03).
- **Mostrar:**
  - com entrega confiável mas sem ordem, um delete que chega antes do insert do mesmo caractere não acha o caractere, e o caractere fica para sempre (aula 8.1, 00:34:26). Com o broadcast causal, isso não acontece;
  - nos comentários, com FIFO, a resposta de B aparece para C antes do comentário de A (aula 4.2, 00:08:44). Com o causal, nunca;
  - posições em `float64`: o teste digita 60 caracteres em sequência, e a colisão aparece no 54º;
  - entrelaçamento: o teste "hello" + "world" dá "hweolrllod";
  - metadados: bytes por caractere digitando 1 mil, 10 mil e 100 mil caracteres em sequência.

**Etapa 5 — Lista com ids: RGA** (além da aula; aula 8.1, 00:35:48)
- Cada caractere ganha um id `(contador de Lamport, id do cliente)`. Inserir é dizer "este id vem depois daquele". Entre os que vêm depois do mesmo vizinho, o de maior id fica primeiro. Apagar marca o caractere como apagado (tombstone) e o mantém na estrutura.
- **Medir contra a Etapa 4**, com a mesma carga:
  - bytes por caractere constantes, sem crescer com a digitação em sequência;
  - "hello" + "world" sai como "helloworld" ou "worldhello", sem entrelaçar.
- **Mostrar o que sobra:**
  - digitar de trás para frente (sempre no início) ainda entrelaça no RGA. O Fugue (Weidner e Kleppmann, 2023) evita os dois casos;
  - os tombstones crescem a cada caractere apagado. Medir a razão entre apagados e visíveis depois de uma sessão longa;
  - um tombstone só pode sumir quando todas as réplicas viram o delete (estabilidade causal). O servidor conhece os clientes e pode calcular isso, mas um cliente que nunca mais volta trava a coleta.
- **Comparar (opcional)** com Yjs e Automerge: bytes por caractere e tempo para carregar um documento de 100 mil caracteres. As bibliotecas entram só na comparação.

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa, com o servidor real do compose e clientes simulados.
- [ ] Etapa 1: o `NOTES.md` traz a fração de caracteres que sobrevive com 2, 5 e 10 clientes.
- [ ] Etapa 2: o cenário do calendário mantém a hora e o título. Com 10% de perda, as réplicas convergem com o broadcast confiável (versão por operação) e sem ele (versão por estado).
- [ ] Etapa 3: 1.000 cenários aleatórios com servidor terminam sem divergência, e o teste de propriedade da transformação passa em 10 mil pares.
- [ ] Etapa 4: 1.000 cenários aleatórios com 5 clientes, perda, duplicação e reordenação terminam com todos os documentos iguais e nenhum caractere perdido. Delete antes do insert não ressuscita o caractere, e nenhuma resposta aparece antes do seu comentário.
- [ ] Etapa 4: os testes de colisão do `float` e de entrelaçamento reproduzem os números das estimativas.
- [ ] Etapa 5: os mesmos 1.000 cenários passam, com menos de 32 bytes por caractere visível no documento de 100 mil caracteres e "hello" + "world" sem entrelaçar.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. **LWW do documento inteiro:** caracteres perdidos por número de clientes e por tempo offline.
2. **Por operação vs por estado:** bytes por sincronização e convergência com 0%, 10% e 30% de perda.
3. **Ansioso vs gossip (opcional):** mensagens por operação e rodadas até todos receberem, com 10, 30 e 100 pares.
4. **OT:** custo de transformar na volta depois de 1 minuto, 10 minutos e 1 hora offline.
5. **Holdback:** quantas operações ficam esperando, e por quanto tempo, com 0%, 10% e 50% de reordenação.
6. **Posições fracionárias:** bytes por caractere por padrão de digitação (em sequência, aleatório, sempre no início).
7. **Entrelaçamento:** Etapa 4 vs RGA, digitando para frente e para trás.
8. **Tombstones:** razão entre apagados e visíveis numa sessão de 1 hora com 30% de deletes, e quanto a coleta por estabilidade causal recupera.
9. **(Opcional) RGA vs Yjs vs Automerge.**

## Perguntas para reflexão
- O calendário da aula 7.3 convergiu. Por que isso não basta?
- Por que o mapa LWW por operação precisa de broadcast confiável, e a versão por estado não?
- OT precisa de ordem total, e o CRDT de texto só de ordem causal. O que isso muda para quem edita offline por uma semana?
- O algoritmo da aula garante consistência eventual forte e mesmo assim produz "hweolrllod". O que a definição de convergência deixa de fora?
- Por que o delete precisa de broadcast causal e o insert não?
- Quando é seguro apagar um tombstone? Num sistema sem servidor, quem sabe disso?
- Os comentários precisam de ordem causal, mas não de ordem total. O que mudaria se precisassem?
- Se o servidor central sempre existe, ainda vale usar CRDT em vez de OT?

## Fora de escopo
Formatação (negrito, listas) e documentos estruturados (CRDT de JSON), desfazer e refazer, cursores e presença em tempo real, permissões e compartilhamento (EC-08; entre pares e sem servidor, no EC-28), pares que mentem (EC-28), criptografia ponta a ponta, histórico de versões navegável, OT entre pares sem servidor e mover trechos grandes de texto.
