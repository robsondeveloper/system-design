package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Blocos reservados no Postgres de verdade ({@link IdCounters#reserveBlock}).
 *
 * <p>Cada {@link BlockIdCounter} criado aqui faz o papel de uma instância do app. "Reiniciar" é
 * jogar fora o objeto (e o bloco que estava na memória dele) e criar outro.
 */
class BlockAllocationTest extends ApiTestSupport {

    @Autowired
    IdCounters counters;

    @Autowired
    JdbcClient jdbc;

    BlockIdCounter instance(int blockSize) {
        return new BlockIdCounter(counters::reserveBlock, blockSize, new SimpleMeterRegistry());
    }

    // Critério de aceite da Etapa 4: reiniciar uma instância não gera código repetido.
    @Test
    void restartingAnInstanceNeverRepeatsANumber() {
        var seen = new HashSet<Long>();
        long centralBefore = central();
        var instance = instance(50);
        for (int restart = 0; restart < 5; restart++) {
            for (int i = 0; i < 20; i++) {
                assertThat(seen.add(instance.next())).as("número repetido depois de %d restarts", restart).isTrue();
            }
            instance = instance(50); // restart: os 30 números que sobravam do bloco se perdem
        }
        assertThat(seen).hasSize(100);
        // A lacuna é o preço: 100 números usados, 250 consumidos do contador central.
        assertThat(central() - centralBefore).isEqualTo(5 * 50);
    }

    // Duas instâncias reservando blocos pequenos ao mesmo tempo, com várias threads cada:
    // a reserva atômica impede blocos sobrepostos.
    @Test
    void twoInstancesInParallelNeverShareANumber() {
        var app1 = instance(10);
        var app2 = instance(10);

        var ids = Concurrently.run(4_000, 40, i -> (i % 2 == 0 ? app1 : app2).next());

        assertThat(ids).doesNotHaveDuplicates();
    }

    // As reservas de várias instâncias ao mesmo tempo, direto no banco: blocos contíguos e disjuntos.
    @Test
    void concurrentReservationsGetContiguousDisjointBlocks() {
        int size = 1_000;
        List<Long> ends = new ArrayList<>(Concurrently.run(200, 20, i -> counters.reserveBlock(size)));
        ends.sort(null);
        for (int i = 1; i < ends.size(); i++) {
            assertThat(ends.get(i) - ends.get(i - 1)).as("blocos vizinhos").isGreaterThanOrEqualTo(size);
        }
    }

    private long central() {
        return jdbc.sql("SELECT value FROM counters WHERE name = 'links'").query(Long.class).single();
    }
}
