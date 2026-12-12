package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AffineScramblerTest {

    static final long M = Base62.CODE_SPACE;
    static final long P = 2_176_477_521_915L;
    static final long K = 67_317_589_936L;

    final AffineScrambler scrambler = new AffineScrambler(P, K, M);

    @Test
    void isABijectionOnASmallDomain() {
        // 62² = 3.844 números: dá para conferir todos. 1001 = 7 × 11 × 13 é coprimo de 62².
        long domain = 62 * 62;
        var small = new AffineScrambler(1001, 17, domain);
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
            assertThat(scrambler.unscramble(scrambler.scramble(n))).isEqualTo(n);
        }
        assertThat(scrambler.unscramble(scrambler.scramble(0))).isZero();
        assertThat(scrambler.unscramble(scrambler.scramble(M - 1))).isEqualTo(M - 1);
    }

    // 62⁷ = 2⁷ × 31⁷: um P par ou múltiplo de 31 não tem inverso, e f deixa de ser bijetora.
    @ParameterizedTest
    @ValueSource(longs = {2, 62, 1_000_000, 31, 93, 31L * 31 * 31})
    void rejectsMultipliersThatShareAFactorWithTheCodeSpace(long multiplier) {
        assertThatThrownBy(() -> new AffineScrambler(multiplier, K, M))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("coprimo");
    }

    @Test
    void rejectsMultiplierOneBecauseItIsJustAShift() {
        assertThatThrownBy(() -> new AffineScrambler(1, K, M)).isInstanceOf(IllegalArgumentException.class);
    }

    // RF-04 contra o ataque trivial: decodificar e somar 1 não dá o próximo link.
    @Test
    void nextCodeIsNotTheCodePlusOne() {
        for (long n = 0; n < 1_000; n++) {
            assertThat(scrambler.scramble(n + 1)).isNotEqualTo(scrambler.scramble(n) + 1);
        }
    }

    // A fraqueza: f(n + 1) − f(n) = P. Dois códigos consecutivos entregam o segredo.
    @Test
    void twoConsecutiveCodesLeakTheMultiplierAndTheNeighbours() {
        long mine = scrambler.scramble(1_000);
        long mineAgain = scrambler.scramble(1_001);

        long leaked = Math.floorMod(mineAgain - mine, M);

        assertThat(leaked).isEqualTo(P);
        // Sem saber K nem o número 1.000, o atacante calcula o código do vizinho anterior.
        assertThat(Math.floorMod(mine - leaked, M)).isEqualTo(scrambler.scramble(999));
        assertThat(Math.floorMod(mine - 2 * leaked, M)).isEqualTo(scrambler.scramble(998));
    }
}
