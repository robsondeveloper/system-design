package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import org.junit.jupiter.api.Test;

class HashCodeGeneratorTest {

    @Test
    void sameUrlAlwaysGivesSameCode() {
        var generator = new HashCodeGenerator(7);
        String url = "https://example.com/a/very/long/path?q=1";
        assertThat(generator.candidate(url, 0)).isEqualTo(generator.candidate(url, 0));
    }

    @Test
    void codeHasTheConfiguredLengthInBase62() {
        for (int length = 1; length <= 7; length++) {
            String code = new HashCodeGenerator(length).candidate("https://example.com/" + length, 0);
            assertThat(code).hasSize(length).matches("[0-9a-zA-Z]+");
        }
    }

    @Test
    void retryingWithASuffixChangesTheCode() {
        var generator = new HashCodeGenerator(7);
        var codes = new HashSet<String>();
        for (int attempt = 0; attempt < 10; attempt++) {
            codes.add(generator.candidate("https://example.com/x", attempt));
        }
        assertThat(codes).hasSize(10);
    }

    @Test
    void truncatedHashCollidesLongBeforeTheCodeSpaceIsFull() {
        // Paradoxo do aniversário: com 2 caracteres há 3.844 códigos, e 200 URLs distintas
        // já colidem várias vezes (esperado: ~200²/(2·3844) ≈ 5).
        var generator = new HashCodeGenerator(2);
        var codes = new HashSet<String>();
        int collisions = 0;
        for (int i = 0; i < 200; i++) {
            if (!codes.add(generator.candidate("https://example.com/" + i, 0))) {
                collisions++;
            }
        }
        assertThat(collisions).isPositive();
    }
}
