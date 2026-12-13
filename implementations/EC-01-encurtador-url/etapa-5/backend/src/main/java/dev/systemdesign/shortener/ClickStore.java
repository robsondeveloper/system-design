package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.SortedMap;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A tabela {@code link_clicks}: onde os cliques ficam de verdade, seja qual for a estratégia.
 *
 * <p>{@code db_writes_total{query="clicks"}} conta as instruções, e {@code clicks_persisted_total}
 * os cliques que elas gravaram. A razão entre os dois é o quanto a estratégia agrupa.
 */
final class ClickStore {

    private final JdbcTemplate jdbc;
    private final Counter writes;
    private final Counter persisted;

    ClickStore(JdbcTemplate jdbc, MeterRegistry registry) {
        this.jdbc = jdbc;
        this.writes = Counter.builder("db.writes")
                .description("instruções de escrita no Postgres")
                .tag("query", "clicks")
                .register(registry);
        this.persisted = Counter.builder("clicks.persisted")
                .description("cliques gravados no Postgres")
                .register(registry);
    }

    /** Um clique, uma instrução: a estratégia db. */
    void addOne(String code) {
        writes.increment();
        jdbc.update("""
                INSERT INTO link_clicks (code, clicks) VALUES (?, 1)
                ON CONFLICT (code) DO UPDATE SET clicks = link_clicks.clicks + 1, updated_at = now()
                """, code);
        persisted.increment();
    }

    /**
     * Muitos códigos numa instrução só: um commit para o lote inteiro, em vez de um por código.
     *
     * <p><b>O mapa é ordenado de propósito.</b> A instrução trava as linhas na ordem em que as
     * processa. Duas instâncias consolidando ao mesmo tempo os mesmos códigos em ordens diferentes
     * (A trava x e espera y; B trava y e espera x) dariam deadlock, e o Postgres mataria uma delas.
     * Na mesma ordem, a segunda só espera a primeira terminar.
     */
    void addAll(SortedMap<String, Long> clicksByCode) {
        if (clicksByCode.isEmpty()) {
            return;
        }
        String[] codes = clicksByCode.keySet().toArray(String[]::new);
        Long[] counts = clicksByCode.values().toArray(Long[]::new);
        writes.increment();
        jdbc.update("""
                INSERT INTO link_clicks (code, clicks)
                SELECT * FROM unnest(?::varchar[], ?::bigint[])
                ON CONFLICT (code) DO UPDATE SET clicks = link_clicks.clicks + EXCLUDED.clicks, updated_at = now()
                """, ps -> {
            ps.setArray(1, ps.getConnection().createArrayOf("varchar", codes));
            ps.setArray(2, ps.getConnection().createArrayOf("bigint", counts));
        });
        persisted.increment(clicksByCode.values().stream().mapToLong(Long::longValue).sum());
    }
}
