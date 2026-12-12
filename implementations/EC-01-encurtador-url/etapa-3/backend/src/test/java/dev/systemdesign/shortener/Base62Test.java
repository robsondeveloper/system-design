package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.Random;
import org.junit.jupiter.api.Test;

class Base62Test {

    @Test
    void encodesKnownValues() {
        assertThat(Base62.encode(0)).isEqualTo("0");
        assertThat(Base62.encode(9)).isEqualTo("9");
        assertThat(Base62.encode(10)).isEqualTo("a");
        assertThat(Base62.encode(61)).isEqualTo("Z");
        assertThat(Base62.encode(62)).isEqualTo("10");
        assertThat(Base62.encode(62 * 62 - 1)).isEqualTo("ZZ");
    }

    @Test
    void largestSevenCharacterNumberIsAllZs() {
        assertThat(Base62.MAX_7_CHARS).isEqualTo(3_521_614_606_207L);
        assertThat(Base62.encode(Base62.MAX_7_CHARS)).isEqualTo("ZZZZZZZ");
        assertThat(Base62.encode(Base62.MAX_7_CHARS + 1)).hasSize(8);
    }

    @Test
    void decodeIsTheInverseOfEncode() {
        var random = new Random(42);
        for (int i = 0; i < 10_000; i++) {
            long n = random.nextLong(Base62.MAX_7_CHARS + 1);
            assertThat(Base62.decode(Base62.encode(n))).isEqualTo(n);
        }
    }

    @Test
    void distinctNumbersGiveDistinctCodes() {
        // É a bijeção que transfere a unicidade do contador para o código.
        var codes = new HashSet<String>();
        for (long n = 0; n < 100_000; n++) {
            assertThat(codes.add(Base62.encode(n))).isTrue();
        }
    }

    @Test
    void fixedWidthPadsWithZero() {
        assertThat(Base62.encode(61, 4)).isEqualTo("000Z");
        assertThatThrownBy(() -> Base62.encode(62 * 62, 2)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void decodeAcceptsTheLeadingZerosOfFixedWidthCodes() {
        assertThat(Base62.encode(1, Base62.CODE_LENGTH)).isEqualTo("0000001");
        assertThat(Base62.decode("0000001")).isEqualTo(1);
    }

    @Test
    void rejectsCharactersOutsideTheAlphabet() {
        assertThatThrownBy(() -> Base62.decode("ab-c")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Base62.encode(-1)).isInstanceOf(IllegalArgumentException.class);
    }
}
