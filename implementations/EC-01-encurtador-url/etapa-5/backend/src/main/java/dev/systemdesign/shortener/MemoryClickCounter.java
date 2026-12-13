package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Estratégia {@code memory} (padrão): soma os cliques num mapa da instância e grava a soma de cada
 * código no Postgres a cada {@code flush-interval}.
 *
 * <p>O link viral com 10.000 cliques em 5 s vira <b>uma</b> linha num {@code INSERT ... ON CONFLICT}
 * por instância, em vez de 10.000 {@code UPDATE}s. O redirect paga um {@code merge} num mapa em
 * memória, sem rede.
 *
 * <p><b>O que se perde.</b> Os cliques ainda no mapa quando a instância morre sem desligar direito
 * (SIGKILL, OOM, a máquina caindo): até um {@code flush-interval} de cliques daquela instância. No
 * desligamento normal, o {@link ClickFlusher} consolida antes de sair. Para um contador de cliques,
 * "quase todos" basta. Para cobrança por clique (anúncios), não: aí os cliques viram eventos num log
 * durável (Kafka), como no EC-23.
 */
final class MemoryClickCounter implements ClickCounter {

    private static final Logger log = LoggerFactory.getLogger(MemoryClickCounter.class);

    // ConcurrentHashMap<String, Long> com merge, e não LongAdder por código: o merge soma de forma
    // atômica por chave, e o remove do flush tira a chave e o valor juntos. Com LongAdder, um
    // clique que pegasse o adder logo antes de o flush removê-lo e somasse depois da leitura se
    // perderia. O custo é que o link viral disputa o lock de um bucket do mapa, o que leva
    // nanossegundos, contra a fila de milissegundos da linha no Postgres.
    private final ConcurrentHashMap<String, Long> pending = new ConcurrentHashMap<>();
    private final ClickStore store;
    private final Counter recorded;

    MemoryClickCounter(ClickStore store, Counter recorded, MeterRegistry registry) {
        this.store = store;
        this.recorded = recorded;
        Gauge.builder("clicks.pending", pending, m -> m.values().stream().mapToLong(Long::longValue).sum())
                .description("cliques somados na memória desta instância e ainda não gravados")
                .register(registry);
    }

    @Override
    public void record(String code) {
        recorded.increment();
        pending.merge(code, 1L, Long::sum);
    }

    @Override
    public void flush() {
        // Tira cada código do mapa com o valor (remove é atômico). Cliques que chegam durante o flush
        // criam uma entrada nova e ficam para a próxima rodada.
        var batch = new TreeMap<String, Long>();
        for (String code : pending.keySet()) {
            Long clicks = pending.remove(code);
            if (clicks != null) {
                batch.put(code, clicks);
            }
        }
        try {
            store.addAll(batch);
        } catch (RuntimeException e) {
            // Banco fora: devolve ao mapa e tenta na próxima rodada. Os cliques esperam na memória,
            // e o mapa cresce no máximo um item por link clicado no período.
            batch.forEach((code, clicks) -> pending.merge(code, clicks, Long::sum));
            log.warn("consolidação de {} códigos falhou; tento de novo na próxima rodada: {}", batch.size(), e.toString());
        }
    }
}
