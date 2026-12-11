# Repositório de estudo de System Design

O objetivo deste repositório é **aprender** system design implementando os estudos de caso (ECs) em `estudos-de-caso/`. O código é um meio; o entendimento das decisões é o fim.

- `README.md` — índice com o status de cada EC e os fundamentos do curso.
- `estudos-de-caso/EC-XX-<slug>.md` — requisitos de um EC. Novos ECs seguem `estudos-de-caso/_template.md`.
- `implementations/EC-XX-<slug>/` — código, uma subpasta por etapa.

## Ao implementar um estudo de caso

- Leia o arquivo do EC inteiro antes de começar. A stack, as pastas e as portas estão em **Stack e estrutura**, abaixo.
- Implemente em `implementations/EC-XX-<slug>/` (mesmo slug do arquivo do EC), com uma subpasta por etapa (`etapa-1/`, `etapa-2/`, ...), para que as versões possam ser comparadas.
- Implemente **apenas a etapa pedida**. Não antecipe componentes de etapas futuras.
- Cada etapa precisa de:
  - `docker-compose.yml` que sobe tudo com `docker compose up`;
  - testes automatizados cobrindo os RFs da etapa;
  - script k6 em `load/` quando o EC pedir métricas;
  - `NOTES.md` com: o que foi feito, decisões tomadas, trade-offs, alternativas descartadas, como rodar os experimentos e os números medidos antes/depois da etapa.
- Prefira código simples e legível a abstrações. Comente o *porquê* das partes que ilustram um conceito de system design.
- Ao concluir, marque os RFs e critérios de aceite atendidos no arquivo do EC e atualize o status no índice do `README.md` (o status fica só lá).

## Convenções para todos os ECs

- **Escala de laboratório.** Os números de produção vêm do curso e justificam o design. A implementação usa escala reduzida e configurável (scripts de seed com parâmetros).
- **Serviços externos simulados.** Provedores de push, SMS, e-mail e storage são mocks locais com latência e falhas configuráveis.
- **Tudo mensurável.** Cada serviço expõe os contadores que os experimentos precisam (consultas ao banco, cache hits, tamanho de fila, etc.) via `/metrics` ou log estruturado.
- **Antes/depois.** Cada etapa resolve um problema demonstrado na anterior. O `NOTES.md` mostra a medição antes e depois.
- **Implementar, não importar.** Quando o conceito é o objeto de estudo (ex.: o algoritmo de rate limit), implemente-o em vez de usar uma biblioteca pronta.

## Stack e estrutura

- **Backend:** Java 25 e Spring Boot 4.2, com Maven (`mvnw` no projeto). Chamadas HTTP com `RestClient` e testes de API com `RestTestClient`: o `RestTemplate` e o `TestRestTemplate` estão obsoletos no 4.2.
- **Frontend:** Angular 22, só nos ECs com navegador no desenho: EC-06, EC-07, EC-08, EC-09, EC-12, EC-14 e EC-21. Nos outros, quem usa o sistema é o k6, um bot ou uma CLI, e não existe `frontend/`. Se outro EC parecer pedir uma tela, pergunte antes.
- **Testes:** JUnit 5 com Testcontainers (Postgres, Redis, Kafka de verdade). Fluxos de navegador com Playwright.
- **Carga:** k6, com uma fase de aquecimento descartada antes da medição. Sem ela, o antes/depois mede o JIT da JVM esquentando, não o design.
- **Métricas:** todo serviço expõe `/metrics` no formato do Prometheus. No Spring, mapeie o endpoint `prometheus` do Actuator para `/metrics` e registre os contadores do EC no `MeterRegistry`. Em Java puro, use o Micrometer sem Spring.
- **Docker:** Dockerfile em múltiplos estágios (build com `eclipse-temurin:25-jdk` ou Node, execução com `eclipse-temurin:25-jre` ou nginx), para `docker compose up` funcionar sem JDK nem Node instalados.

### Pastas

```
implementations/EC-XX-<slug>/
  etapa-N/
    docker-compose.yml
    NOTES.md
    backend/     projeto Maven: pom.xml, mvnw, Dockerfile, src/
    frontend/    só nos ECs com navegador (lista acima)
    load/        scripts k6
```

- Serviços com código diferente (ex.: EC-03, EC-16, EC-18, EC-22): `backend/` é um projeto Maven com um módulo por serviço.
- Nós iguais (réplicas, Raft, gossip, PBFT): uma imagem e N containers, diferenciados por variável de ambiente (`NODE_ID`, `PEERS`).

### Spring para o encanamento, não para o conceito

O Spring cuida de HTTP, injeção de dependência, JDBC, configuração e métricas. O conceito que o EC estuda é implementado à mão, e o Spring Cloud fica fora, salvo se o EC pedir. Onde o atalho existe:

| EC | Não usar | Por quê |
|----|----------|---------|
| EC-01, EC-13 | `@Cacheable`, Spring Session | o cache-aside e a sessão compartilhada são o conceito |
| EC-02 | `RedisRateLimiter` do Spring Cloud Gateway | é o token bucket com script Lua que o EC pede |
| EC-05 | Spring Cloud LoadBalancer | o balanceador é o EC |
| EC-08 | Spring Security e Spring Authorization Server | sessões, JWT e OAuth são à mão; do Spring Security, só o `spring-security-crypto` para o hash de senha |
| EC-09 | Spring Security e `CorsRegistry` | CSRF, CORS, CSP e o WAF são as defesas estudadas |
| EC-17 | Resilience4j | breaker, bulkhead, retry e timeout são o EC |

Primitivas de criptografia (HMAC, hash de senha, TLS) vêm do JDK ou de biblioteca. Formatos e fluxos (JWT, OAuth, OIDC) são implementados à mão quando o EC pede.

### JVM em ECs com muitos nós

- Os nós de replicação, consenso e gossip (EC-19, EC-20, EC-22, EC-25, EC-26, EC-27, EC-34) são Java puro, sem Spring. Cada nó é uma função pura com rede em volta, e o EC-25 fala UDP.
- Limite a memória de cada container (`mem_limit` e `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75`) para os 20 nós do EC-25 caberem no Docker Desktop.

### Frontend

- O nginx do container serve o Angular e repassa `/api` ao backend: mesma origem, sem CORS.
- O EC-09 é a exceção. A página vulnerável `/products/{id}` é HTML gerado pelo backend, porque o Angular escapa a saída e esconderia o XSS. O front-end legítimo fica numa origem diferente de propósito, para o CORS existir.

### Portas

- Dentro da rede do compose, cada serviço usa a porta padrão (`postgres:5432`, `redis:6379`, backend em `8080`).
- No host, a porta é `1` + número do EC com dois dígitos + os dois últimos dígitos da porta padrão. A faixa fica entre 10100 e 13599, abaixo das portas efêmeras do macOS (49152 em diante).

  | Serviço | Porta no container | Sufixo | No host, para o EC-07 |
  |---------|--------------------|--------|-----------------------|
  | Entrada: backend único, ou o load balancer/gateway na frente de vários | 8080 | 80 | 10780 |
  | Instâncias do backend expostas diretamente | 8080 | 81–89 | 10781, 10782, ... |
  | Frontend (nginx) | 80 | 42, do 4200 do `ng serve` | 10742 |
  | Postgres (réplicas seguem em 33, 34, ...) | 5432 | 32 | 10732 |
  | Redis | 6379 | 79 | 10779 |
  | Kafka | 9092 | 92 | 10792 |
  | Prometheus | 9090 | 90 | 10790 |
  | Grafana | 3000 | 30 | 10730 |

- Se dois serviços caírem no mesmo sufixo, o segundo usa o próximo livre, com um comentário no compose.
- Publique no host só o que se acessa de fora: a entrada do sistema, o frontend, o Prometheus e o Grafana, e o banco para inspeção. Nós internos ficam sem porta no host.
- As etapas de um EC usam as mesmas portas e rodam uma de cada vez (`docker compose down` entre elas).
