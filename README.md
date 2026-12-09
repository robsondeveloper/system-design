# Estudos de Caso — System Design

Repositório para praticar system design implementando sistemas reais, um estudo de caso (EC) por vez.
Cada EC fica em seu próprio arquivo em `estudos-de-caso/` e foi escrito para ser entregue a um code agent: requisitos objetivos, etapas incrementais e critérios de aceite verificáveis.

- **Fontes:**
  - Vídeo 1 (EC-01 a EC-04): [System Design Interview Prep for Beginners (Full Course)](https://www.youtube.com/watch?v=oz5c88cO5P8) — YouTube, ~2h45
  - Vídeo 2 (EC-05 a EC-09): [System Design Course – APIs, Databases, Caching, CDNs, Load Balancing & Production Infra](https://www.youtube.com/watch?v=C842vFY5kRo) — freeCodeCamp, ~2h05. Apesar do título, cobre escala e load balancing, design de APIs, protocolos, autenticação, autorização e segurança. Cache, CDN e bancos em profundidade ficam para outras partes do curso, fora deste vídeo.
  - Vídeo 3 (EC-10 a EC-12): [Design Software Systems Like a Senior Engineer – Complete Course](https://www.youtube.com/watch?v=soTfFFIQQ8U) — freeCodeCamp, ~3h17. Abre com um framework de entrevista (resumido em Fundamentos) e depois desenha três sistemas do zero: streaming de música, reserva de hotel e mensageiro.
  - Vídeo 4 (EC-13): [System Design for Beginners (2026)](https://www.youtube.com/watch?v=SE2KF-vxvS0) — KodeKloud, ~1h25. Um único app de fotos cresce de um servidor até réplicas e shards, e cada componente entra quando um problema pede. Traz labs próprios (load balancer, índice, cache, réplica), que o EC-13 transforma em etapas.
- **Stack preferida:** _a definir depois de fechar a lista completa de estudos de caso_ (se vazio, o agent deve perguntar antes de começar)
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
```

---

## Índice

O status fica só aqui. Legenda: ⬜ não iniciado · 🟨 em andamento · ✅ concluído

### Trilha 1 — estudos de caso (vídeo 1)

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-01](estudos-de-caso/EC-01-encurtador-url.md) | Encurtador de URL | IDs únicos, base62, cache-aside, hot key, 301 vs 302 | Iniciante | ⬜ |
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

### Próximos candidatos

O vídeo 1 cita estes problemas como variações dos mesmos padrões, mas não os resolve:
- **Venda de ingressos (tipo Ticketmaster):** reserva de assento com lock e timer que libera o assento. O lock e a reserva pendente com expiração já estão no EC-11 (Etapas 2 e 3). Falta o pico extremo: milhares de pessoas no mesmo evento no mesmo segundo (fila virtual).
- **Matching de motoristas (tipo Uber):** o mesmo motorista nunca vai para dois passageiros.

O vídeo 3 só cita:
- **Multirregião:** roteamento por latência, cache e busca por região com um primário único para escrita (hotel, 01:51:27), e uma pilha completa por região (mensageiro, 03:04:29).

O vídeo 4 promete para mais adiante no curso:
- **Separar o monólito em serviços:** tirar do monólito do EC-13 o pedaço que justificar (o upload com as miniaturas, por exemplo) para escalá-lo sozinho (00:19:33, 00:21:07), e medir o que a rede entre serviços passa a custar (00:20:15).

O banco sem ponto único de falha, que o vídeo 2 adiava, entrou no EC-13 (Etapa 5: failover e backup).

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

### Padrões que se repetem

| Padrão | Problema que resolve | Onde aparece |
|--------|----------------------|--------------|
| Cache-aside | Leituras repetidas de dados que mudam pouco | EC-01, EC-04, EC-11, EC-13 |
| Invalidação + TTL de segurança | Cache servindo dado velho, ou dado de privacidade velho | EC-10, EC-11, EC-13 |
| Proteção contra stampede (lock, jitter, renovação antecipada) | Chave quente expira e todos vão ao banco ao mesmo tempo | EC-13 |
| Estado compartilhado + operação atômica | Contagem correta com vários servidores | EC-01, EC-02 |
| Lock de linha ou update condicional | Verificar e depois gravar sem corrida (double booking) | EC-11 |
| Fila durável + workers | Aceitar agora, processar depois, absorver picos | EC-03, EC-04, EC-12 |
| Gravação em lote | Throughput de escrita muito acima de um insert por vez | EC-12 |
| Idempotência | Entrega at-least-once sem efeito duplicado | EC-03, EC-04, EC-06, EC-07, EC-11, EC-12 |
| Outbox | Evitar escrita dupla (banco + fila) inconsistente | EC-03, EC-04 |
| CDC (ler o log do banco) | Manter outro armazenamento em sincronia sem escrita dupla | EC-11 |
| Fan-out | Um evento entregue a muitos destinos | EC-03, EC-04, EC-07, EC-12 |
| Health check + redundância | Tirar do caminho o que caiu e não depender de uma peça só | EC-05, EC-07, EC-12, EC-13 |
| Failover + backup com PITR | O primário morre; um `DELETE` errado chega a todas as réplicas | EC-13 |
| Caminho degradado | A peça rápida caiu; seguir mais devagar pelo caminho durável | EC-01, EC-02, EC-12 |
| App sem estado (estado no Redis/banco) | Escalar horizontalmente sem perder sessão ou carrinho | EC-05, EC-07, EC-08, EC-10, EC-12, EC-13 |
| Object storage + URL assinada | Arquivo grande fora do banco e fora do servidor de aplicação | EC-10, EC-12, EC-13 |
| CDN | Conteúdo pesado e popular servido perto do usuário | EC-10 |
| Índice a partir da consulta lenta | Leitura que varre a tabela inteira; cada índice a mais custa escrita | EC-10, EC-13 |
| Réplicas de leitura + read-your-writes | Escalar leitura sem esconder do usuário a própria escrita | EC-10, EC-13 |
| Banco de busca separado | Busca textual, geográfica e por relevância sem pesar no banco transacional | EC-11 |
| Sharding (chave de partição) | Dividir dados e escrita entre bancos | EC-11, EC-12, EC-13 |
| Consistent hashing | Adicionar um nó sem remapear quase tudo | EC-05, EC-11, EC-13 |
| Paginação por cursor | Listas grandes que mudam durante a leitura | EC-04, EC-06, EC-12, EC-13 |
| Estado no servidor vs token autocontido | Revogar fácil vs não consultar nada | EC-08 |
| Defesa em camadas | Nenhuma proteção sozinha basta | EC-09 |
