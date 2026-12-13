package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/** O contador em blocos com um contador central em memória, sem banco. */
class BlockIdCounterTest {

    /** Contador central de mentira: soma o tamanho do bloco e devolve o último número. */
    static final class FakeCentral implements BlockIdCounter.BlockSource {
        final AtomicLong value = new AtomicLong();
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public long reserve(int size) {
            calls.incrementAndGet();
            return value.addAndGet(size);
        }
    }

    @Test
    void handsOutTheBlockInOrderAndReservesTheNextOneWhenItEnds() {
        var central = new FakeCentral();
        var counter = new BlockIdCounter(central, 3, new SimpleMeterRegistry());

        assertThat(LongStream.generate(counter::next).limit(7).toArray()).containsExactly(1, 2, 3, 4, 5, 6, 7);
        assertThat(central.calls).hasValue(3); // [1,3], [4,6], [7,9]
        assertThat(counter.remaining()).isEqualTo(2);
    }

    @Test
    void goesToTheCentralCounterOncePerBlock() {
        var central = new FakeCentral();
        var registry = new SimpleMeterRegistry();
        var counter = new BlockIdCounter(central, 10_000, registry);

        for (int i = 0; i < 25_000; i++) {
            counter.next();
        }

        assertThat(central.calls).hasValue(3);
        assertThat(registry.get("id.block.reservations").counter().count()).isEqualTo(3);
        assertThat(registry.get("id.block.remaining").gauge().value()).isEqualTo(5_000);
    }

    // Duas instâncias dividindo o contador central: blocos disjuntos.
    @Test
    void twoInstancesGetDisjointBlocks() {
        var central = new FakeCentral();
        var a = new BlockIdCounter(central, 100, new SimpleMeterRegistry());
        var b = new BlockIdCounter(central, 100, new SimpleMeterRegistry());

        assertThat(a.next()).isEqualTo(1);
        assertThat(b.next()).isEqualTo(101);
        assertThat(a.next()).isEqualTo(2);
        assertThat(b.next()).isEqualTo(102);
    }

    // O critério de aceite da Etapa 4, sem banco: a instância "reinicia" no meio de um bloco.
    @Test
    void restartSkipsTheRestOfTheBlockAndNeverRepeats() {
        var central = new FakeCentral();
        var beforeRestart = new BlockIdCounter(central, 100, new SimpleMeterRegistry());
        for (int i = 0; i < 30; i++) {
            beforeRestart.next(); // 1..30; 31..100 só existiam na memória dessa instância
        }

        var afterRestart = new BlockIdCounter(central, 100, new SimpleMeterRegistry());

        assertThat(afterRestart.next()).isEqualTo(101); // lacuna de 70 números, nenhuma repetição
    }

    @Test
    void concurrentCallsNeverGetTheSameNumber() {
        var counter = new BlockIdCounter(new FakeCentral(), 7, new SimpleMeterRegistry());

        var ids = Concurrently.run(10_000, 32, i -> counter.next());

        assertThat(ids).doesNotHaveDuplicates();
        assertThat(ids).allSatisfy(id -> assertThat(id).isBetween(1L, 10_000L + 7));
    }

    @Test
    void aFailedReservationLeavesTheCounterUsable() {
        var central = new FakeCentral();
        var failNext = new java.util.concurrent.atomic.AtomicBoolean(true);
        var counter = new BlockIdCounter(size -> {
            if (failNext.getAndSet(false)) {
                throw new IllegalStateException("banco fora");
            }
            return central.reserve(size);
        }, 10, new SimpleMeterRegistry());

        assertThatThrownBy(counter::next).hasMessage("banco fora");
        assertThat(counter.next()).isEqualTo(1);
    }

    @Test
    void rejectsEmptyBlocks() {
        assertThatThrownBy(() -> new BlockIdCounter(new FakeCentral(), 0, new SimpleMeterRegistry()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
