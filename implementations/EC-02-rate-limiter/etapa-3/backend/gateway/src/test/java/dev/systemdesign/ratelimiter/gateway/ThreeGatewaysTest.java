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
 * Critério de aceite da Etapa 3: 500 requisições concorrentes do mesmo cliente, capacidade 100,
 * 3 gateways → exatamente 100 permitidas.
 *
 * <p>Três gateways de verdade, cada um com o seu contexto Spring e a sua porta, na mesma JVM. A
 * rajada é distribuída em round-robin, como o nginx faria. Eles dividem o Redis
 * ({@link RedisSupport}) e o upstream ({@link StubUpstream}).
 *
 * <p>O token bucket roda com refill quase zero: o relógio é o de verdade, e assim nenhuma ficha
 * entra durante a rajada. O "exatamente" do critério fica exato.
 */
class ThreeGatewaysTest {

    static final int CAPACITY = 100;
    static final int REQUESTS = 500;

    final List<ConfigurableApplicationContext> gateways = new ArrayList<>();

    @AfterEach
    void stopGateways() {
        gateways.forEach(ConfigurableApplicationContext::close);
    }

    /** O critério de aceite, com o script Lua: o limite vale por cliente, não por gateway. */
    @Test
    void luaTokenBucketLetsExactlyTheCapacityThroughAcrossThreeGateways() {
        startGateways("redis-lua", "token-bucket");
        assertThat(burst("lua-tb")).isEqualTo(CAPACITY);
    }

    @Test
    void luaSlidingLogLetsExactlyTheLimitThroughAcrossThreeGateways() {
        startGateways("redis-lua", "sliding-log");
        assertThat(burst("lua-sl")).isEqualTo(CAPACITY);
    }

    /**
     * O antes (Experimento 4): estado em memória, cada gateway conta só o que passou por ele.
     * Cada um recebe ~167 e deixa passar 100: o cliente consegue 3 × o limite.
     */
    @Test
    void inMemoryStateLetsThreeTimesTheLimitThrough() {
        startGateways("memory", "token-bucket");
        assertThat(burst("memory-tb")).isEqualTo(3 * CAPACITY);
    }

    private void startGateways(String store, String algorithm) {
        for (int i = 1; i <= 3; i++) {
            // Argumentos de linha de comando, e não .properties(): essas são só padrões, e o
            // application.yml passaria por cima delas.
            gateways.add(new SpringApplicationBuilder(GatewayApplication.class).run(
                    "--server.port=0",
                    "--gateway.node-id=gateway-" + i,
                    "--gateway.upstream-url=" + StubUpstream.url(),
                    "--spring.data.redis.host=" + RedisSupport.host(),
                    "--spring.data.redis.port=" + RedisSupport.port(),
                    "--gateway.rate-limit.store=" + store,
                    "--gateway.rate-limit.algorithm=" + algorithm,
                    "--gateway.rate-limit.limit=" + CAPACITY,
                    "--gateway.rate-limit.token-bucket.refill-per-second=0.000001"));
        }
    }

    /** Dispara as 500 ao mesmo tempo, alternando os gateways; devolve quantas chegaram ao upstream. */
    private int burst(String user) {
        var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        String client = user + "-" + System.nanoTime(); // cliente novo a cada rodada: balde cheio
        int hitsBefore = StubUpstream.hits.get();
        var responses = new ArrayList<CompletableFuture<HttpResponse<Void>>>();
        for (int i = 0; i < REQUESTS; i++) {
            int port = port(gateways.get(i % gateways.size()));
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/links/abc"))
                    .header("X-User-Id", client)
                    .build();
            responses.add(http.sendAsync(request, HttpResponse.BodyHandlers.discarding()));
        }
        var statuses = responses.stream().map(CompletableFuture::join)
                .collect(Collectors.groupingBy(HttpResponse::statusCode, Collectors.counting()));
        assertThat(statuses.keySet()).as("toda resposta é 200 ou 429: %s", statuses).isSubsetOf(200, 429);
        long allowed = statuses.getOrDefault(200, 0L);
        assertThat(StubUpstream.hits.get() - hitsBefore).as("o que passou é o que chegou ao upstream").isEqualTo((int) allowed);
        return (int) allowed;
    }

    private static int port(ConfigurableApplicationContext context) {
        return Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
    }
}
