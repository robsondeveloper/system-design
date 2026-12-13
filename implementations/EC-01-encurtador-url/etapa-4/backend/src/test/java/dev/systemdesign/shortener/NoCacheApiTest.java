package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** As duas camadas desligadas: o caminho de leitura da Etapa 2, o "antes" no mesmo build. */
@TestPropertySource(properties = {"shortener.cache.local-size=0", "shortener.cache.redis=false"})
class NoCacheApiTest extends ApiTestSupport {

    @Test
    void everyRedirectReadsTheDatabase() {
        String code = createLink("https://example.com/" + UUID.randomUUID()).code();
        double readsBefore = metric("db_reads_total", "query=redirect");

        for (int i = 0; i < 200; i++) {
            client.get().uri("/" + code).exchange().expectStatus().isFound();
        }

        assertThat(metric("db_reads_total", "query=redirect") - readsBefore).isEqualTo(200);
        assertThat(metric("cache_requests_total")).isZero();
    }
}
