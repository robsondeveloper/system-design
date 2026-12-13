package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * O contador ingênuo no app inteiro. Contexto próprio, com Postgres próprio.
 *
 * <p>O contador repete números, mas nenhum código repetido chega ao cliente: o INSERT com
 * {@code ON CONFLICT DO NOTHING} esbarra na PRIMARY KEY, e o serviço tenta de novo. O bug de
 * correção vira um custo (retries, idas a mais ao banco) e, se as tentativas acabarem, um 500.
 */
@TestPropertySource(properties = "shortener.counter=naive")
class NaiveCounterApiTest extends ApiTestSupport {

    @Test
    void primaryKeyTurnsRepeatedNumbersIntoRetries() {
        String prefix = "https://example.com/naive/" + UUID.randomUUID() + "/";
        double retriesBefore = metric("code_generation_retries_total");

        var attempts = Concurrently.run(1_000, 50, i -> tryCreateLink(prefix + i));

        var created = attempts.stream().filter(a -> a.status() == 201).map(Attempt::code).toList();
        double retries = metric("code_generation_retries_total") - retriesBefore;
        System.out.printf("contador ingênuo: %d de 1000 criados, %.0f retries (números repetidos)%n",
                created.size(), retries);

        assertThat(created).doesNotHaveDuplicates();
        assertThat(retries).isPositive();
    }
}
