package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Acesso à tabela {@code links}: um mapeamento chave-valor código → URL, sem joins.
 */
@Repository
class LinkRepository {

    /** O que {@code GET /api/links/{code}/stats} devolve. */
    record Stats(String code, String longUrl, Instant createdAt, Instant expiresAt, boolean disabled, long clicks) {
    }

    private final JdbcClient jdbc;
    private final Counter redirectReads;
    private final Counter collisionCheckReads;

    LinkRepository(JdbcClient jdbc, MeterRegistry registry) {
        this.jdbc = jdbc;
        // db_reads_total é o número que o lab do curso observa. Na Etapa 1, cada redirect era uma
        // leitura no banco. Desde a Etapa 3 só os misses do cache chegam aqui.
        this.redirectReads = Counter.builder("db.reads")
                .description("SELECTs na tabela links")
                .tag("query", "redirect")
                .register(registry);
        this.collisionCheckReads = Counter.builder("db.reads")
                .description("SELECTs na tabela links")
                .tag("query", "collision_check")
                .register(registry);
    }

    /**
     * Grava o link se o código ainda não existe. Devolve {@code false} em caso de colisão.
     *
     * <p>{@code ON CONFLICT DO NOTHING} verifica e grava numa única instrução atômica.
     * "SELECT para ver se o código existe, depois INSERT" deixaria uma janela entre os dois
     * passos em que outra requisição grava o mesmo código. Quem decide a unicidade é a
     * PRIMARY KEY, não o código Java.
     */
    boolean insertIfAbsent(String code, String longUrl, Instant expiresAt) {
        int inserted = jdbc.sql("""
                        INSERT INTO links (code, long_url, expires_at) VALUES (:code, :longUrl, :expiresAt)
                        ON CONFLICT (code) DO NOTHING
                        """)
                .param("code", code)
                .param("longUrl", longUrl)
                .param("expiresAt", timestamp(expiresAt))
                .update();
        return inserted == 1;
    }

    /** Leitura do caminho de redirect, quando nenhuma camada do cache tinha o código. */
    Optional<Link> findLink(String code) {
        redirectReads.increment();
        return jdbc.sql("SELECT long_url, expires_at, disabled FROM links WHERE code = :code")
                .param("code", code)
                .query(LinkRepository::link)
                .optional();
    }

    /**
     * Leitura feita depois de uma colisão, para saber se o código já aponta para a mesma URL
     * (e com a mesma expiração: um link que expira não é o mesmo que um que não expira).
     */
    Optional<Link> findLinkAfterCollision(String code) {
        collisionCheckReads.increment();
        return jdbc.sql("SELECT long_url, expires_at, disabled FROM links WHERE code = :code")
                .param("code", code)
                .query(LinkRepository::link)
                .optional();
    }

    /**
     * Marca o link como desativado e devolve como ele ficou, ou vazio se o código não existe.
     *
     * <p>Idempotente: desativar duas vezes dá o mesmo resultado. O {@code RETURNING} traz a URL e a
     * expiração na mesma ida ao banco, para gravar no Redis a marca de desativado completa.
     */
    Optional<Link> disable(String code) {
        return jdbc.sql("""
                        UPDATE links SET disabled = true WHERE code = :code
                        RETURNING long_url, expires_at, disabled
                        """)
                .param("code", code)
                .query(LinkRepository::link)
                .optional();
    }

    Optional<Stats> stats(String code) {
        // LEFT JOIN: um link que ninguém clicou (ou cujos cliques ainda não foram consolidados) não
        // tem linha em link_clicks.
        return jdbc.sql("""
                        SELECT l.code, l.long_url, l.created_at, l.expires_at, l.disabled,
                               coalesce(c.clicks, 0) AS clicks
                        FROM links l LEFT JOIN link_clicks c ON c.code = l.code
                        WHERE l.code = :code
                        """)
                .param("code", code)
                .query((rs, row) -> new Stats(
                        rs.getString("code"),
                        rs.getString("long_url"),
                        rs.getTimestamp("created_at").toInstant(),
                        instant(rs.getTimestamp("expires_at")),
                        rs.getBoolean("disabled"),
                        rs.getLong("clicks")))
                .optional();
    }

    private static Link link(ResultSet rs, int row) throws SQLException {
        return new Link(rs.getString("long_url"), instant(rs.getTimestamp("expires_at")), rs.getBoolean("disabled"));
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}
