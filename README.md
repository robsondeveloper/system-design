# Estudos de Caso — System Design

Repositório para praticar system design implementando sistemas reais, um estudo de caso (EC) por vez.
Cada EC fica em seu próprio arquivo em `estudos-de-caso/` e foi escrito para ser entregue a um code agent: requisitos objetivos, etapas incrementais e critérios de aceite verificáveis.

- **Fonte:** [System Design Interview Prep for Beginners (Full Course)](https://www.youtube.com/watch?v=oz5c88cO5P8) — YouTube, ~2h45
- **Stack preferida:** _a definir depois de fechar a lista completa de estudos de caso_ (se vazio, o agent deve perguntar antes de começar)
- **Infra local:** Docker + docker-compose

---

## Como usar

1. Leia a seção **Fundamentos** abaixo uma vez.
2. Escolha um EC no índice (siga a ordem: a dificuldade cresce e os conceitos se acumulam).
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

| ID | Sistema | Conceitos principais | Dificuldade | Status |
|----|---------|----------------------|-------------|--------|
| [EC-01](estudos-de-caso/EC-01-encurtador-url.md) | Encurtador de URL | IDs únicos, base62, cache-aside, hot key, 301 vs 302 | Iniciante | ⬜ |
| [EC-02](estudos-de-caso/EC-02-rate-limiter.md) | Rate limiter | token bucket, janelas, estado compartilhado, operação atômica, fail-open/closed | Iniciante/intermediário | ⬜ |
| [EC-03](estudos-de-caso/EC-03-notificacoes.md) | Sistema de notificações | processamento assíncrono, filas, fan-out, backoff, DLQ, idempotência, outbox | Intermediário | ⬜ |
| [EC-04](estudos-de-caso/EC-04-news-feed.md) | News feed | fan-out on read vs on write, cache de feed, outbox, modelo híbrido | Intermediário/avançado | ⬜ |

### Próximos candidatos

O curso cita estes problemas como variações dos mesmos padrões, mas não os resolve neste vídeo:
- **Venda de ingressos (tipo Ticketmaster):** reserva de assento com lock e timer que libera o assento.
- **Matching de motoristas (tipo Uber):** o mesmo motorista nunca vai para dois passageiros.

---

## Fundamentos

### Framework de 6 passos (vídeo 00:05)

1. **Esclarecer requisitos** (~5 min) — transformar "desenhe o Instagram" em algo concreto.
2. **Estimativas (back-of-the-envelope)** — só os números que mudam decisões (ex.: proporção leitura/escrita).
3. **API** (~5 min) — as chamadas revelam o que o sistema precisa armazenar.
4. **Design de alto nível** (10–15 min) — caixas simples que atendem aos requisitos. A versão simples precisa funcionar.
5. **Deep dives** (10–15 min) — 1 ou 2 componentes onde o problema é realmente difícil.
6. **Gargalos e escala** (~5 min) — o que quebra primeiro? O que não pode ser perdido?

### Como fazer boas perguntas (vídeo 00:08)

Antes de perguntar, pense: **a resposta muda meu design?** Se não muda, declare a premissa e siga.
Quatro perguntas que levam longe:
- Quantos usuários e qual a taxa de crescimento?
- O sistema tem mais leitura ou mais escrita?
- Que dado não podemos perder?
- Qual deve ser a latência das ações importantes?

Evite "SQL ou NoSQL?" (a decisão é sua, com base no padrão de acesso) e "precisa ser escalável?" (a resposta não informa nada).
Erro mais comum: fazer a pergunta certa e depois ignorar a resposta (ex.: 10 mil usuários e um design multi-região).

### Padrões que se repetem

| Padrão | Problema que resolve | Onde aparece |
|--------|----------------------|--------------|
| Cache-aside | Leituras repetidas de dados que mudam pouco | EC-01, EC-04 |
| Estado compartilhado + operação atômica | Contagem correta com vários servidores | EC-01, EC-02 |
| Fila durável + workers | Aceitar agora, processar depois, absorver picos | EC-03, EC-04 |
| Idempotência | Entrega at-least-once sem efeito duplicado | EC-03, EC-04 |
| Outbox | Evitar escrita dupla (banco + fila) inconsistente | EC-03, EC-04 |
| Fan-out | Um evento entregue a muitos destinos | EC-03, EC-04 |
