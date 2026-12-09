# Repositório de estudo de System Design

O objetivo deste repositório é **aprender** system design implementando os estudos de caso (ECs) em `estudos-de-caso/`. O código é um meio; o entendimento das decisões é o fim.

- `README.md` — índice com o status de cada EC e os fundamentos do curso.
- `estudos-de-caso/EC-XX-<slug>.md` — requisitos de um EC. Novos ECs seguem `estudos-de-caso/_template.md`.
- `implementations/EC-XX-<slug>/` — código, uma subpasta por etapa.

## Ao implementar um estudo de caso

- Leia o arquivo do EC inteiro antes de começar. Se a stack preferida (no `README.md`) não estiver definida, pergunte.
- Implemente em `implementations/EC-XX-<slug>/` (mesmo slug do arquivo do EC), com uma subpasta por etapa (`etapa-1/`, `etapa-2/`, ...), para que as versões possam ser comparadas.
- Implemente **apenas a etapa pedida**. Não antecipe componentes de etapas futuras.
- Cada etapa precisa de:
  - `docker-compose.yml` que sobe tudo com `docker compose up`;
  - testes automatizados cobrindo os RFs da etapa;
  - script de teste de carga simples (k6, wrk ou equivalente) quando o EC pedir métricas;
  - `NOTES.md` com: o que foi feito, decisões tomadas, trade-offs, alternativas descartadas, como rodar os experimentos e os números medidos antes/depois da etapa.
- Prefira código simples e legível a abstrações. Comente o *porquê* das partes que ilustram um conceito de system design.
- Ao concluir, marque os RFs e critérios de aceite atendidos no arquivo do EC e atualize o status no índice do `README.md` (o status fica só lá).

## Convenções para todos os ECs

- **Escala de laboratório.** Os números de produção vêm do curso e justificam o design. A implementação usa escala reduzida e configurável (scripts de seed com parâmetros).
- **Serviços externos simulados.** Provedores de push, SMS, e-mail e storage são mocks locais com latência e falhas configuráveis.
- **Tudo mensurável.** Cada serviço expõe os contadores que os experimentos precisam (consultas ao banco, cache hits, tamanho de fila, etc.) via `/metrics` ou log estruturado.
- **Antes/depois.** Cada etapa resolve um problema demonstrado na anterior. O `NOTES.md` mostra a medição antes e depois.
- **Implementar, não importar.** Quando o conceito é o objeto de estudo (ex.: o algoritmo de rate limit), implemente-o em vez de usar uma biblioteca pronta.
