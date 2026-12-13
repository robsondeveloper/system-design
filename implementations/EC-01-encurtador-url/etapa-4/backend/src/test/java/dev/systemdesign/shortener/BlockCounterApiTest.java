package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * O app inteiro com blocos pequenos (100), para ver as reservas acontecendo com poucos links.
 * Contexto e Postgres próprios.
 */
@TestPropertySource(properties = {"shortener.counter=block", "shortener.id-block-size=100"})
class BlockCounterApiTest extends ApiTestSupport {

    @Test
    void reservesOneBlockPerHundredLinks() {
        double before = metric("id_block_reservations_total");
        double dbCallsBefore = metric("id_counter_db_calls_total");
        double remaining = metric("id_block_remaining");
        String prefix = "https://example.com/block/" + UUID.randomUUID() + "/";

        var attempts = Concurrently.run(1_000, 50, i -> tryCreateLink(prefix + i));

        assertThat(attempts).allSatisfy(a -> assertThat(a.status()).isEqualTo(201));
        assertThat(attempts.stream().map(Attempt::code).distinct()).hasSize(1_000);
        // 1.000 links, dos quais "remaining" saem do bloco que já estava aberto: 10 reservas,
        // contra 1.000 idas ao contador com a sequence.
        double expected = Math.ceil((1_000 - remaining) / 100);
        assertThat(metric("id_block_reservations_total") - before).isEqualTo(expected);
        assertThat(metric("id_counter_db_calls_total") - dbCallsBefore).isEqualTo(expected);
    }

    @Test
    void configurationIsVisibleInTheMetrics() {
        assertThat(metric("shortener_config", "counter=block", "id_block_size=100")).isEqualTo(1);
    }

    @Test
    void everyResponseSaysWhichInstanceAnswered() {
        client.get().uri("/health").exchange().expectHeader().valueEquals("X-Instance", "local");
    }
}
