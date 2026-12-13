package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Estratégia {@code db}: um {@code UPDATE} por clique, síncrono. O "antes" da etapa.
 *
 * <p>Correta e sempre em dia (o stats mostra o clique na hora), mas põe uma escrita no caminho de
 * cada leitura num sistema que é 1.000:1 de leituras. E todas as escritas do link viral disputam o
 * lock da mesma linha: elas entram em fila, uma de cada vez, e o p99 do redirect passa a ser o
 * tempo dessa fila.
 */
final class DbClickCounter implements ClickCounter {

    private static final Logger log = LoggerFactory.getLogger(DbClickCounter.class);

    private final ClickStore store;
    private final Counter recorded;
    private final Counter lost;

    DbClickCounter(ClickStore store, Counter recorded, Counter lost) {
        this.store = store;
        this.recorded = recorded;
        this.lost = lost;
    }

    @Override
    public void record(String code) {
        recorded.increment();
        try {
            store.addOne(code);
        } catch (RuntimeException e) {
            // O clique se perde, o redirect não: contar é "bom ter" (premissa do curso).
            lost.increment();
            log.warn("clique de {} não foi gravado: {}", code, e.toString());
        }
    }

    @Override
    public void flush() {
        // nada pendente: cada clique já foi gravado
    }
}
