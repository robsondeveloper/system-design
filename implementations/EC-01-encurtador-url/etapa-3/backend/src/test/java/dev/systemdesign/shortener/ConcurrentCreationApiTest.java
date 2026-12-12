package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Critério de aceite da Etapa 2: 1.000 criações concorrentes geram 1.000 códigos distintos.
 * Configuração padrão (sequence + Feistel); divide o contexto com {@link LinkApiTest}.
 */
class ConcurrentCreationApiTest extends ApiTestSupport {

    @Test
    void thousandConcurrentCreationsGiveThousandDistinctCodes() {
        String prefix = "https://example.com/concurrent/" + UUID.randomUUID() + "/";
        double retriesBefore = metric("code_generation_retries_total");

        var attempts = Concurrently.run(1_000, 50, i -> tryCreateLink(prefix + i));

        assertThat(attempts).allSatisfy(a -> assertThat(a.status()).isEqualTo(201));
        assertThat(attempts.stream().map(Attempt::code).distinct()).hasSize(1_000);
        // E nenhum retry: a sequence não repetiu nenhum número, então a PRIMARY KEY nem precisou agir.
        assertThat(metric("code_generation_retries_total")).isEqualTo(retriesBefore);
    }
}
