package dev.systemdesign.shortener;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;

/**
 * O Redis com pouca memória e muitos links: o que a {@code maxmemory-policy} faz quando o cache
 * enche. A subclasse traz o Redis com a política a testar.
 *
 * <p>A carga é a de um link viral no meio de milhares de links que alguém clica uma vez: para cada
 * link frio, um clique no frio e um no quente. Os links entram direto na tabela, com URLs de ~1 kB
 * para encher os poucos MB do Redis com poucos milhares de chaves. O teste chama o
 * {@link LinkResolver} sem HTTP, e o LRU local fica desligado para todo clique chegar ao Redis.
 */
@Import(PostgresContainerConfiguration.class)
@TestPropertySource(properties = "shortener.cache.local-size=0")
abstract class RedisMemoryLimitTestSupport extends ApiClientSupport {

    static final String MAXMEMORY = "3mb"; // o Redis vazio já usa ~1,5 MB
    static final int COLD_LINKS = 3_000;   // ~3 MB de URLs: não cabem
    static final String HOT = "hot0001";
    static final String HOT_URL = "https://example.com/viral";

    @Autowired
    JdbcClient jdbc;

    @Autowired
    LinkResolver resolver;

    @Autowired
    MeterRegistry registry;

    @Autowired
    @Qualifier("redisContainer") // o PostgreSQLContainer também é um GenericContainer
    GenericContainer<?> redis;

    @BeforeEach
    void seed() {
        jdbc.sql("""
                INSERT INTO links (code, long_url)
                SELECT 'c' || lpad(i::text, 6, '0'), 'https://example.com/' || repeat('x', 1000) || '/' || i
                FROM generate_series(1, :n) AS i
                """).param("n", COLD_LINKS).update();
        jdbc.sql("INSERT INTO links (code, long_url) VALUES (:code, :url)")
                .param("code", HOT).param("url", HOT_URL).update();
    }

    static String coldCode(int i) {
        return "c%06d".formatted(i);
    }

    static String coldUrl(int i) {
        return "https://example.com/" + "x".repeat(1000) + "/" + i;
    }

    double dbReads() {
        return registry.get("db.reads").tag("query", "redirect").counter().count();
    }

    double cacheWrites(String result) {
        return registry.get("cache.writes").tag("result", result).counter().count();
    }

    Map<String, String> redisInfo() {
        return RedisContainers.info(redis);
    }

    boolean inRedis(String code) throws Exception {
        return redis.execInContainer("redis-cli", "EXISTS", "link:" + code).getStdout().strip().equals("1");
    }
}
