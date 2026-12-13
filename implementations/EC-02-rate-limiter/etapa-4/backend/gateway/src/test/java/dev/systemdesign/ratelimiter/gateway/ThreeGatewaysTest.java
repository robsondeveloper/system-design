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
 * {@code create-link} ({@code POST /api/links}, 100/min), a mesma do {@code rules.yml}.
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
    void luaTokenBucketLetsExactlyTheCapacityThroughAcrossThreeGateways() {
        for (int i = 1; i <= 3; i++) {
            // Argumentos de linha de comando, e não .properties(): essas são só padrões, e o
            // rules.yml importado passaria por cima delas.
            gateways.add(new SpringApplicationBuilder(GatewayApplication.class).run(
                    "--server.port=0",
                    "--gateway.node-id=gateway-" + i,
                    "--gateway.upstream-url=" + StubUpstream.url(),
                    "--spring.data.redis.host=" + RedisSupport.host(),
                    "--spring.data.redis.port=" + RedisSupport.port(),
                    // 1.500 threads do Tomcat e 500 conexões na mesma JVM: com 50 ms, um comando
                    // atrasado pela máquina viraria fail-open, e o teste mediria a CPU, não a
                    // atomicidade. O Experimento 5 mede a rajada com os 50 ms de verdade.
                    "--spring.data.redis.timeout=2s",
                    "--gateway.rate-limit.rules[0].name=create-link",
                    "--gateway.rate-limit.rules[0].method=POST",
                    "--gateway.rate-limit.rules[0].path=/api/links",
                    "--gateway.rate-limit.rules[0].capacity=" + CAPACITY,
                    "--gateway.rate-limit.rules[0].refill-per-minute=0.00006",
                    "--gateway.rate-limit.rules[0].failure-mode=open"));
        }
        assertThat(burst("lua-tb")).isEqualTo(CAPACITY);
    }

    /** Dispara as 500 ao mesmo tempo, alternando os gateways; devolve quantas chegaram ao upstream. */
    private int burst(String user) {
        var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        String client = user + "-" + System.nanoTime(); // cliente novo a cada rodada: balde cheio
        int hitsBefore = StubUpstream.hits.get();
        var responses = new ArrayList<CompletableFuture<HttpResponse<Void>>>();
        for (int i = 0; i < REQUESTS; i++) {
            int port = port(gateways.get(i % gateways.size()));
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/links"))
                    .header("X-User-Id", client)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"url\":\"https://example.com\"}"))
                    .build();
            responses.add(http.sendAsync(request, HttpResponse.BodyHandlers.discarding()));
        }
        var statuses = responses.stream().map(CompletableFuture::join)
                .collect(Collectors.groupingBy(HttpResponse::statusCode, Collectors.counting()));
        assertThat(statuses.keySet()).as("toda resposta é 201 ou 429: %s", statuses).isSubsetOf(201, 429);
        long allowed = statuses.getOrDefault(201, 0L);
        assertThat(StubUpstream.hits.get() - hitsBefore).as("o que passou é o que chegou ao upstream").isEqualTo((int) allowed);
        return (int) allowed;
    }

    private static int port(ConfigurableApplicationContext context) {
        return Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
    }
}
