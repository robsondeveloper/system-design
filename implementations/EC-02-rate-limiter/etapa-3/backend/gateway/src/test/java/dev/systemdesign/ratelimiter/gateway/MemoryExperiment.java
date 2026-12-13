package dev.systemdesign.ratelimiter.gateway;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Experimento 3 (versão em memória): quanto heap cada algoritmo ocupa com 100 mil clientes.
 * Não roda no "./mvnw test" normal:
 *
 * <pre>
 *   ./mvnw -q -pl gateway test -Dtest=MemoryExperiment -Dexperiment=memory -Dsurefire.failIfNoSpecifiedTests=false
 * </pre>
 *
 * Cada cliente faz {@code REQUESTS} requisições aceitas, espaçadas de 1 ms. Com 100 por
 * cliente é o pior caso do sliding log (o log cheio). A medida é o heap usado depois de GCs,
 * antes e depois de encher: aproximada, mas a diferença entre os algoritmos é de ordens de grandeza.
 */
@EnabledIfSystemProperty(named = "experiment", matches = "memory")
class MemoryExperiment {

    static final int CLIENTS = Integer.getInteger("clients", 100_000);
    static final int LIMIT = 100;

    @Test
    void heapPerAlgorithm() {
        for (int requests : new int[] {1, 10, LIMIT}) {
            System.out.printf("%n%,d clientes, %d requisições aceitas por cliente:%n", CLIENTS, requests);
            measure("fixed-window", requests, c -> new FixedWindowRateLimiter(LIMIT, Duration.ofSeconds(60), c));
            measure("sliding-log", requests, c -> new SlidingWindowLogRateLimiter(LIMIT, Duration.ofSeconds(60), c));
            measure("token-bucket", requests, c -> new TokenBucketRateLimiter(LIMIT, LIMIT / 60.0, c));
        }
    }

    private void measure(String name, int requests, Function<MutableClock, RateLimiter> factory) {
        var clock = new MutableClock(Instant.parse("2026-12-12T12:34:00Z"));
        // As chaves são criadas antes da medida: elas existem com qualquer algoritmo.
        var keys = new String[CLIENTS];
        for (int i = 0; i < CLIENTS; i++) keys[i] = "user:" + i;

        long before = usedHeapAfterGc();
        RateLimiter limiter = factory.apply(clock);
        for (int r = 0; r < requests; r++) {
            clock.advance(Duration.ofMillis(1));
            for (String key : keys) {
                if (!limiter.tryAcquire(key).allowed()) throw new IllegalStateException("rejeitou " + key);
            }
        }
        long after = usedHeapAfterGc();
        long perClient = (after - before) / CLIENTS;
        System.out.printf("  %-13s %,7.1f MB  ≈ %,5d bytes por cliente (fora a chave)  [%d no mapa]%n",
                name, (after - before) / 1e6, perClient, limiter.trackedClients());
    }

    private static long usedHeapAfterGc() {
        var memory = ManagementFactory.getMemoryMXBean();
        for (int i = 0; i < 5; i++) {
            System.gc();
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return memory.getHeapMemoryUsage().getUsed();
    }
}
