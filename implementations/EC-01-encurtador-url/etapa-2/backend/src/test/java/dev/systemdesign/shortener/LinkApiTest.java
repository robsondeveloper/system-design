package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;

/** Configuração padrão: contador (sequence do Postgres) → Feistel → base62. */
@TestPropertySource(properties = "shortener.base-url=http://sho.rt/")
class LinkApiTest extends ApiTestSupport {

    // RF-01 e RF-03. Desde a Etapa 2 o código tem sempre 7 caracteres (o número embaralhado
    // cai em qualquer ponto de [0, 62⁷) e é completado com '0').
    @Test
    void createsAShortLinkWithSevenBase62Characters() {
        var link = createLink("https://example.com/" + UUID.randomUUID());

        assertThat(link.code()).matches("[0-9a-zA-Z]{7}");
        assertThat(link.shortUrl()).isEqualTo("http://sho.rt/" + link.code());
    }

    // RF-02
    @Test
    void redirectsToTheOriginalUrlWith302() {
        String longUrl = "https://example.com/articles/" + UUID.randomUUID() + "?utm_source=test";
        String code = createLink(longUrl).code();

        client.get().uri("/" + code)
                .exchange()
                .expectStatus().isFound()
                .expectHeader().location(longUrl);
    }

    @Test
    void unknownCodeReturns404() {
        // Com o embaralhamento, "ZZZZZZZ" é o código de algum número qualquer da sequence. A chance
        // de ele já existir é (links na tabela) / 62⁷, desprezível com os poucos links dos testes.
        client.get().uri("/ZZZZZZZ").exchange().expectStatus().isNotFound();
    }

    @Test
    void pathThatCannotBeACodeReturns404() {
        client.get().uri("/abcdefgh").exchange().expectStatus().isNotFound(); // 8 caracteres
        client.get().uri("/ab-cd").exchange().expectStatus().isNotFound();    // fora do base62
    }

    // RF-03: o código nunca se repete, nem para a mesma URL
    @Test
    void everyCreationGetsADistinctCode() {
        var codes = new HashSet<String>();
        for (int i = 0; i < 500; i++) {
            codes.add(createLink("https://example.com/same-url-every-time").code());
        }
        assertThat(codes).hasSize(500);
    }

    // RF-04, ataque do experimento 3: decodificar o código e somar ou subtrair 1.
    @Test
    void neighbouringNumbersAreNotLinks() {
        for (int i = 0; i < 20; i++) {
            long n = Base62.decode(createLink("https://example.com/" + UUID.randomUUID()).code());
            for (long neighbour : new long[] {n - 1, n + 1}) {
                String guess = Base62.encode(Math.floorMod(neighbour, Base62.CODE_SPACE), Base62.CODE_LENGTH);
                client.get().uri("/" + guess).exchange().expectStatus().isNotFound();
            }
        }
    }

    // RF-04, o ataque que quebra o embaralhamento afim: dois links meus em sequência revelam
    // o passo entre códigos consecutivos, e o código anterior ao meu seria "meu − passo".
    @Test
    void differenceBetweenConsecutiveCodesRevealsNothing() {
        String previous = createLink("https://example.com/victim/" + UUID.randomUUID()).code();
        long first = Base62.decode(createLink("https://example.com/" + UUID.randomUUID()).code());
        long second = Base62.decode(createLink("https://example.com/" + UUID.randomUUID()).code());
        long third = Base62.decode(createLink("https://example.com/" + UUID.randomUUID()).code());

        long step = Math.floorMod(second - first, Base62.CODE_SPACE);
        assertThat(Math.floorMod(third - second, Base62.CODE_SPACE)).isNotEqualTo(step);

        String guess = Base62.encode(Math.floorMod(first - step, Base62.CODE_SPACE), Base62.CODE_LENGTH);
        assertThat(guess).isNotEqualTo(previous);
        client.get().uri("/" + guess).exchange().expectStatus().isNotFound();
    }

    @Test
    void counterNeverRetries() {
        double retriesBefore = metric("code_generation_retries_total");
        for (int i = 0; i < 100; i++) {
            createLink("https://example.com/" + UUID.randomUUID());
        }
        assertThat(metric("code_generation_retries_total")).isEqualTo(retriesBefore);
    }

    // Lab do curso: sem cache, 200 cliques no mesmo link são 200 leituras no banco.
    // Na Etapa 3, com cache, o mesmo teste deve medir 1.
    @Test
    void everyRedirectReadsTheDatabase() {
        String code = createLink("https://example.com/" + UUID.randomUUID()).code();
        double readsBefore = metric("db_reads_total");

        for (int i = 0; i < 200; i++) {
            client.get().uri("/" + code).exchange().expectStatus().isFound();
        }

        assertThat(metric("db_reads_total") - readsBefore).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "not a url", "/relative/path", "ftp://example.com/file", "https://"})
    void rejectsInvalidUrls(String url) {
        client.post().uri("/api/links")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("url", url))
                .exchange()
                .expectStatus().isBadRequest();
    }

    @Test
    void rejectsMissingUrl() {
        client.post().uri("/api/links")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of())
                .exchange()
                .expectStatus().isBadRequest();
    }
}
