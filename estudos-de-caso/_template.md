# EC-XX — <Nome do sistema>

- **Fonte:** [vídeo](<link com &t=segundos>) <início> – <fim>
- **Dificuldade:** iniciante | intermediário | avançado
- **Conceitos de system design:** <ex.: cache, rate limiting, sharding, filas>

## Objetivo de aprendizado
O que devo entender ao final deste EC (1–3 frases).

## Contexto
Descrição curta do problema, de quem usa o sistema e das premissas combinadas.

## Requisitos funcionais
- [ ] RF-01 — ...

## Requisitos não funcionais
- RNF-01 — Latência: ...
- RNF-02 — Durabilidade/consistência: ...

## Estimativas de capacidade
Só os números que mudam decisões (usuários, leituras/s, escritas/s, armazenamento).

## API
| Método | Rota | Descrição |
|--------|------|-----------|
| POST | `/...` | ... |

## Modelo de dados
Entidades, chaves e índices, com a justificativa da escolha do banco pelo padrão de acesso.

## Arquitetura alvo
```mermaid
flowchart LR
  A[Cliente] --> B[Serviço]
```

## Plano de implementação incremental
Cada etapa resolve um problema demonstrado na etapa anterior.

**Etapa 1 — MVP**
- ...

**Etapa 2 — ...**
- ...

## Critérios de aceite
- [ ] Testes cobrem os RFs da etapa.
- [ ] `NOTES.md` em cada etapa.

## Experimentos
1. ...

## Perguntas para reflexão
- ...

## Fora de escopo
- ...
