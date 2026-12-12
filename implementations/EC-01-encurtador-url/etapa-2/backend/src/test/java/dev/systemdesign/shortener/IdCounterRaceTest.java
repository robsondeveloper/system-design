package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import dev.systemdesign.shortener.ShortenerProperties.CounterType;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Experimento 4 como teste: as variantes do contador chamadas de 50 threads ao mesmo tempo,
 * direto no banco, sem HTTP no meio. Divide o contexto (e o Postgres) com {@link LinkApiTest}.
 */
class IdCounterRaceTest extends ApiTestSupport {

    static final int CALLS = 500;
    static final int THREADS = 50;

    @Autowired
    IdCounters counters;

    @ParameterizedTest
    @EnumSource(names = {"SEQUENCE", "UPDATE_RETURNING", "SELECT_FOR_UPDATE"})
    void atomicCountersNeverRepeatANumber(CounterType type) {
        List<Long> ids = Concurrently.run(CALLS, THREADS, i -> counters.of(type).next());

        assertThat(new HashSet<>(ids)).hasSize(CALLS);
    }

    @ParameterizedTest
    @EnumSource(names = {"NAIVE", "NAIVE_TRANSACTION"})
    void naiveCountersRepeatNumbersUnderConcurrency(CounterType type) {
        List<Long> ids = Concurrently.run(CALLS, THREADS, i -> counters.of(type).next());

        int repeated = CALLS - new HashSet<>(ids).size();
        System.out.printf("%s: %d chamadas concorrentes, %d números repetidos%n", type, CALLS, repeated);
        assertThat(repeated).isPositive();
    }

    // Por que o bug escapa: sem concorrência, o contador ingênuo é indistinguível do correto.
    @Test
    void naiveCounterPassesASequentialTest() {
        IdCounter naive = counters.of(CounterType.NAIVE);
        long first = naive.next();
        for (int i = 1; i < 100; i++) {
            assertThat(naive.next()).isEqualTo(first + i);
        }
    }
}
