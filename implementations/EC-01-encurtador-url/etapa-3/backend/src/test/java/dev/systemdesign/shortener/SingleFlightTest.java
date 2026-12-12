package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SingleFlightTest {

    // 50 threads pedem a mesma chave enquanto a carga está em andamento: uma carga só.
    @Test
    void concurrentLoadsOfTheSameKeyRunOnce() throws Exception {
        var loads = new AtomicInteger();
        var coalesced = new AtomicInteger();
        var flight = new SingleFlight<String, String>(coalesced::incrementAndGet);
        var release = new CountDownLatch(1);

        var waiters = Thread.ofVirtual().start(() -> {
            // Segura o líder até as outras 49 estarem esperando por ele.
            while (coalesced.get() < 49) {
                Thread.onSpinWait();
            }
            release.countDown();
        });
        List<String> results = Concurrently.run(50, 50, i -> flight.load("viral", () -> {
            loads.incrementAndGet();
            await(release);
            return "https://example.com/viral";
        }));
        waiters.join();

        assertThat(results).hasSize(50).containsOnly("https://example.com/viral");
        assertThat(loads).hasValue(1);
        assertThat(coalesced).hasValue(49);
        assertThat(flight.inFlight()).isZero();
    }

    @Test
    void differentKeysDoNotWaitForEachOther() {
        var loads = new AtomicInteger();
        var flight = new SingleFlight<Integer, Integer>(() -> { });

        List<Integer> results = Concurrently.run(100, 10, i -> flight.load(i, () -> {
            loads.incrementAndGet();
            return i * 2;
        }));

        assertThat(loads).hasValue(100);
        assertThat(results.get(21)).isEqualTo(42);
    }

    // Depois que a carga termina, a chave sai do mapa: a próxima chamada carrega de novo. O
    // single flight não é um cache; quem guarda o valor são as camadas do cache.
    @Test
    void sequentialLoadsAreNotCoalesced() {
        var loads = new AtomicInteger();
        var flight = new SingleFlight<String, Integer>(() -> { });

        flight.load("a", loads::incrementAndGet);
        flight.load("a", loads::incrementAndGet);

        assertThat(loads).hasValue(2);
    }

    // Um erro do banco chega a todos os que esperavam, e não fica guardado.
    @Test
    void aFailureReachesTheWaitersAndIsNotRemembered() {
        var flight = new SingleFlight<String, String>(() -> { });

        assertThatThrownBy(() -> flight.load("a", () -> {
            throw new IllegalStateException("banco fora");
        })).isInstanceOf(IllegalStateException.class).hasMessage("banco fora");

        assertThat(flight.load("a", () -> "ok")).isEqualTo("ok");
        assertThat(flight.inFlight()).isZero();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("as outras threads não chegaram");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
