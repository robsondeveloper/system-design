package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FeistelScramblerTest {

    static final long M = Base62.CODE_SPACE;
    static final String KEY = "chave-so-de-teste";

    final FeistelScrambler scrambler = new FeistelScrambler(KEY, M);

    // Domínios pequenos para conferir todos os números. 1.000 e 3.844 = 62² cabem em 10 e 12 bits;
    // 5.000 e 10.007 (primo) têm número ímpar de bits, e o cycle walking anda mais.
    @ParameterizedTest
    @ValueSource(longs = {1_000, 3_844, 5_000, 10_007})
    void isABijectionOnSmallDomains(long domain) {
        var small = new FeistelScrambler(KEY, domain);
        var seen = new HashSet<Long>();
        for (long n = 0; n < domain; n++) {
            long c = small.scramble(n);
            assertThat(c).isBetween(0L, domain - 1);
            assertThat(seen.add(c)).as("dois números caíram em %d", c).isTrue();
            assertThat(small.unscramble(c)).isEqualTo(n);
        }
    }

    @Test
    void unscrambleUndoesScrambleAcrossTheCodeSpace() {
        var random = new Random(42);
        for (int i = 0; i < 10_000; i++) {
            long n = random.nextLong(M);
            long c = scrambler.scramble(n);
            assertThat(c).isBetween(0L, M - 1);
            assertThat(scrambler.unscramble(c)).isEqualTo(n);
        }
        assertThat(scrambler.unscramble(scrambler.scramble(0))).isZero();
        assertThat(scrambler.unscramble(scrambler.scramble(M - 1))).isEqualTo(M - 1);
    }

    @Test
    void consecutiveIdsGiveDistinctCodes() {
        // O que o contador entrega: números consecutivos. Nenhum par pode colidir.
        var codes = new HashSet<Long>();
        for (long n = 1; n <= 100_000; n++) {
            assertThat(codes.add(scrambler.scramble(n))).isTrue();
        }
    }

    // O ataque que quebra o afim: a diferença entre códigos consecutivos. Aqui ela não se repete.
    @Test
    void differenceBetweenConsecutiveCodesHasNoPattern() {
        var differences = new HashSet<Long>();
        for (long n = 0; n < 1_000; n++) {
            differences.add(Math.floorMod(scrambler.scramble(n + 1) - scrambler.scramble(n), M));
        }
        assertThat(differences).hasSize(1_000);
    }

    @Test
    void anotherKeyGivesAnotherPermutation() {
        var other = new FeistelScrambler("outra-chave", M);
        int equal = 0;
        for (long n = 0; n < 1_000; n++) {
            if (scrambler.scramble(n) == other.scramble(n)) {
                equal++;
            }
        }
        assertThat(equal).isZero();
    }

    @Test
    void rejectsMissingKeyAndNumbersOutsideTheDomain() {
        assertThatThrownBy(() -> new FeistelScrambler(" ", M)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> scrambler.scramble(M)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> scrambler.scramble(-1)).isInstanceOf(IllegalArgumentException.class);
    }
}
