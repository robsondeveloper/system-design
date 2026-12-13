package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Critério de aceite da Etapa 2: 1.000 criações concorrentes geram 1.000 códigos distintos.
 * Configuração padrão (blocos de IDs + Feistel); divide o contexto com {@link LinkApiTest}.
 */
class ConcurrentCreationApiTest extends ApiTestSupport {

    @Test
    void thousandConcurrentCreationsGiveThousandDistinctCodes() {
        String prefix = "https://example.com/concurrent/" + UUID.randomUUID() + "/";
        double retriesBefore = metric("code_generation_retries_total");
        double dbCallsBefore = metric("id_counter_db_calls_total");

        var attempts = Concurrently.run(1_000, 50, i -> tryCreateLink(prefix + i));

        assertThat(attempts).allSatisfy(a -> assertThat(a.status()).isEqualTo(201));
        assertThat(attempts.stream().map(Attempt::code).distinct()).hasSize(1_000);
        // E nenhum retry: o contador em blocos não repetiu nenhum número, então a PRIMARY KEY nem precisou agir.
        assertThat(metric("code_generation_retries_total")).isEqualTo(retriesBefore);
        // Blocos de 10.000: 1.000 links custam no máximo uma ida ao contador (com a sequence, 1.000).
        assertThat(metric("id_counter_db_calls_total") - dbCallsBefore).isLessThanOrEqualTo(1);
    }
}
