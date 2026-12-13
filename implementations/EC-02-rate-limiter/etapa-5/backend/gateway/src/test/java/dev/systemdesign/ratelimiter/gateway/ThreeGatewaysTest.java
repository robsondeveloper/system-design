package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Critério de aceite da Etapa 3, repetido como regressão: 500 requisições concorrentes do mesmo
 * cliente, capacidade 100, 3 gateways → exatamente 100 permitidas. Agora pela regra
 * {@code create-link} ({@code POST /api/links}, 100/min, every-request), a mesma do
 * {@code rules.yml}, e com o estado em dois shards do Redis.
 *
 * <p>E o contraste da Etapa 5: a mesma rajada numa regra {@code periodic}.
 *
 * <p>Três gateways de verdade, cada um com o seu contexto Spring e a sua porta, na mesma JVM. A
 * rajada é distribuída em round-robin, como o nginx faria. Eles dividem o Redis
 * ({@link RedisSupport}) e o upstream ({@link StubUpstream}).
 *
 * <p>Refill quase zero: o relógio é o de verdade, e assim nenhuma ficha entra durante a rajada.
 */
class ThreeGatewaysTest {

    static final int CAPACITY = 100;
    static final int REQUESTS = 500;

    final List<ConfigurableApplicationContext> gateways = new ArrayList<>();

    @AfterEach
    void stopGateways() {
        gateways.forEach(ConfigurableApplicationContext::close);
    }

    @Test
    void everyRequestRuleLetsExactlyTheCapacityThroughAcrossThreeGateways() {
        startGateways(
                "--gateway.rate-limit.rules[0].name=create-link",
                "--gateway.rate-limit.rules[0].method=POST",
                "--gateway.rate-limit.rules[0].path=/api/links",
                "--gateway.rate-limit.rules[0].capacity=" + CAPACITY,
                "--gateway.rate-limit.rules[0].refill-per-minute=0.00006",
                "--gateway.rate-limit.rules[0].failure-mode=open");
        assertThat(burst("lua-tb-" + System.nanoTime(), "POST", "/api/links")).isEqualTo(CAPACITY);
    }

    /**
     * Etapa 5, o trade-off medido de verdade: a mesma rajada numa regra {@code periodic} deixa
     * passar mais que a capacidade, até 3 × com 3 gateways, porque cada um gasta a sua cópia antes
     * do primeiro acerto. Depois do acerto, o excesso é dívida, e ninguém passa.
     */
    @Test
    void periodicRuleIsLooseBetweenSyncsAndChargesTheExcessAsDebt() throws Exception {
        startGateways(
                "--gateway.rate-limit.rules[0].name=read-link",
                "--gateway.rate-limit.rules[0].method=GET",
                "--gateway.rate-limit.rules[0].path=/api/links/{code}",
                "--gateway.rate-limit.rules[0].capacity=" + CAPACITY,
                "--gateway.rate-limit.rules[0].refill-per-minute=0.00006",
                "--gateway.rate-limit.rules[0].sync=periodic",
                "--gateway.rate-limit.rules[0].failure-mode=local");
        String client = "periodic-" + System.nanoTime();
        int allowed = burst(client, "GET", "/api/links/abc");
        assertThat(allowed).as("frouxo: mais que a capacidade, no máximo 3 ×").isBetween(CAPACITY, 3 * CAPACITY);

        Thread.sleep(1_000); // alguns acertos de 200 ms
        double tokens = Double.parseDouble((String) shardOf("user:" + client).opsForHash()
                .get(RedisTokenBucket.key("read-link", "user:" + client), "tokens"));
        // 100 - allowed, com teto de -100 para a dívida.
        assertThat(tokens).isEqualTo(Math.max(-CAPACITY, CAPACITY - allowed), org.assertj.core.data.Offset.offset(0.01));
        assertThat(burst(client, "GET", "/api/links/abc")).as("em dívida, ninguém passa").isZero();
    }

    private void startGateways(String... ruleArgs) {
        for (int i = 1; i <= 3; i++) {
            var args = new ArrayList<>(List.of(
                    "--server.port=0",
                    "--gateway.node-id=gateway-" + i,
                    "--gateway.upstream-url=" + StubUpstream.url(),
                    // Dois shards: o cliente mora em um só, e o script continua atômico.
                    "--gateway.redis.shards=" + RedisSupport.twoShards(),
                    // 1.500 threads do Tomcat e 500 conexões na mesma JVM: com 50 ms, um comando
                    // atrasado pela máquina viraria fail-open, e o teste mediria a CPU, não a
                    // atomicidade. O Experimento 5 mede a rajada com os 50 ms de verdade.
                    "--gateway.redis.timeout=2s"));
            // Argumentos de linha de comando, e não .properties(): essas são só padrões, e o
            // rules.yml importado passaria por cima delas.
            args.addAll(List.of(ruleArgs));
            gateways.add(new SpringApplicationBuilder(GatewayApplication.class).run(args.toArray(String[]::new)));
        }
    }

    private org.springframework.data.redis.core.StringRedisTemplate shardOf(String client) {
        return gateways.getFirst().getBean(RedisShards.class).shardFor(client).redis();
    }

    /** Dispara as 500 ao mesmo tempo, alternando os gateways; devolve quantas chegaram ao upstream. */
    private int burst(String client, String method, String path) {
        var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        int hitsBefore = StubUpstream.hits.get();
        var responses = new ArrayList<CompletableFuture<HttpResponse<Void>>>();
        for (int i = 0; i < REQUESTS; i++) {
            int port = port(gateways.get(i % gateways.size()));
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header("X-User-Id", client)
                    .header("Content-Type", "application/json")
                    .method(method, method.equals("POST")
                            ? HttpRequest.BodyPublishers.ofString("{\"url\":\"https://example.com\"}")
                            : HttpRequest.BodyPublishers.noBody())
                    .build();
            responses.add(http.sendAsync(request, HttpResponse.BodyHandlers.discarding()));
        }
        var statuses = responses.stream().map(CompletableFuture::join)
                .collect(Collectors.groupingBy(HttpResponse::statusCode, Collectors.counting()));
        assertThat(statuses.keySet()).as("toda resposta é 2xx ou 429: %s", statuses).isSubsetOf(200, 201, 429);
        long allowed = statuses.getOrDefault(200, 0L) + statuses.getOrDefault(201, 0L);
        assertThat(StubUpstream.hits.get() - hitsBefore).as("o que passou é o que chegou ao upstream").isEqualTo((int) allowed);
        return (int) allowed;
    }

    private static int port(ConfigurableApplicationContext context) {
        return Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
    }
}
