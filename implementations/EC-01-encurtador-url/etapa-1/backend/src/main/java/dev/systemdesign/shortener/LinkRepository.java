package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Acesso à tabela {@code links}: um mapeamento chave-valor código → URL, sem joins.
 */
@Repository
class LinkRepository {

    private final JdbcClient jdbc;
    private final Counter redirectReads;
    private final Counter collisionCheckReads;

    LinkRepository(JdbcClient jdbc, MeterRegistry registry) {
        this.jdbc = jdbc;
        // db_reads_total é o número que o lab do curso observa: nesta etapa, cada redirect
        // é uma leitura no banco. A Etapa 3 põe um cache na frente e este contador para de subir.
        this.redirectReads = Counter.builder("db.reads")
                .description("SELECTs na tabela links")
                .tag("query", "redirect")
                .register(registry);
        this.collisionCheckReads = Counter.builder("db.reads")
                .description("SELECTs na tabela links")
                .tag("query", "collision_check")
                .register(registry);
    }

    long nextId() {
        return jdbc.sql("SELECT nextval('link_id_seq')").query(Long.class).single();
    }

    /**
     * Grava o par se o código ainda não existe. Devolve {@code false} em caso de colisão.
     *
     * <p>{@code ON CONFLICT DO NOTHING} verifica e grava numa única instrução atômica.
     * "SELECT para ver se o código existe, depois INSERT" deixaria uma janela entre os dois
     * passos em que outra requisição grava o mesmo código. Quem decide a unicidade é a
     * PRIMARY KEY, não o código Java.
     */
    boolean insertIfAbsent(String code, String longUrl) {
        int inserted = jdbc.sql("""
                        INSERT INTO links (code, long_url) VALUES (:code, :longUrl)
                        ON CONFLICT (code) DO NOTHING
                        """)
                .param("code", code)
                .param("longUrl", longUrl)
                .update();
        return inserted == 1;
    }

    /** Leitura do caminho de redirect. */
    Optional<String> findLongUrl(String code) {
        redirectReads.increment();
        return selectLongUrl(code);
    }

    /** Leitura feita depois de uma colisão, para saber se o código já aponta para a mesma URL. */
    Optional<String> findLongUrlAfterCollision(String code) {
        collisionCheckReads.increment();
        return selectLongUrl(code);
    }

    private Optional<String> selectLongUrl(String code) {
        return jdbc.sql("SELECT long_url FROM links WHERE code = :code")
                .param("code", code)
                .query(String.class)
                .optional();
    }
}
