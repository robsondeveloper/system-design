package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Estratégia {@code db}, o "antes": um UPDATE por clique, dentro do redirect. */
@TestPropertySource(properties = "shortener.clicks.strategy=db")
class DbClickCountApiTest extends ClickTestSupport {

    @Test
    void everyClickIsAWriteAndTheCountIsAlwaysUpToDate() {
        String code = createLink("https://example.com/viral/" + UUID.randomUUID()).code();
        double writesBefore = clickWrites();

        List<Integer> statuses = Concurrently.run(300, 50, i -> redirectStatus(code));

        assertThat(statuses).containsOnly(302);
        // Sem flush nenhum: o número está certo na hora, e custou 300 escritas na mesma linha.
        assertThat(statsClicks(code)).isEqualTo(300);
        assertThat(clickWrites() - writesBefore).isEqualTo(300);
    }
}
