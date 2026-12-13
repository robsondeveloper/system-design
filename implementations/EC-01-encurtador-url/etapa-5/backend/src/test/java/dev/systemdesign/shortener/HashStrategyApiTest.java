package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Estratégia hash com só 2 caracteres (3.844 códigos), para as colisões aparecerem com
 * poucas centenas de links. Este contexto tem um Postgres próprio, com a tabela vazia.
 */
@TestPropertySource(properties = {"shortener.code-strategy=hash", "shortener.hash-length=2"})
class HashStrategyApiTest extends ApiTestSupport {

    @Test
    void collisionsAreRetriedAndCodesStayUnique() {
        double retriesBefore = metric("code_generation_retries_total");

        var codes = new HashSet<String>();
        for (int i = 0; i < 500; i++) {
            String code = createLink("https://example.com/page/" + i).code();
            assertThat(code).hasSize(2);
            codes.add(code);
        }

        assertThat(codes).hasSize(500);
        // Esperado: ~500²/(2·3844) ≈ 32 colisões, todas resolvidas com retry.
        assertThat(metric("code_generation_retries_total") - retriesBefore).isPositive();
    }

    @Test
    void sameUrlGetsTheSameCode() {
        String first = createLink("https://example.com/dedup").code();
        String second = createLink("https://example.com/dedup").code();

        assertThat(second).isEqualTo(first);
    }

    @Test
    void hashCodesRedirectLikeAnyOther() {
        String code = createLink("https://example.com/hash-redirect").code();

        client.get().uri("/" + code)
                .exchange()
                .expectStatus().isFound()
                .expectHeader().location("https://example.com/hash-redirect");
    }
}
