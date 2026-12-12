package dev.systemdesign.shortener;

/**
 * Conversão entre número e texto em base 62 ({@code 0-9a-zA-Z}).
 *
 * <p>Por que base 62: são os caracteres que cabem numa URL sem escape. Com 7 deles há
 * 62⁷ ≈ 3,5 trilhões de códigos, e o curso estima 3,6 bilhões de links em 10 anos.
 */
final class Base62 {

    static final String ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";

    /** Tamanho dos códigos do contador: o máximo do RF-03. */
    static final int CODE_LENGTH = 7;

    /** Quantos códigos de 7 caracteres existem: 62⁷. É o domínio do embaralhamento. */
    static final long CODE_SPACE = pow62(CODE_LENGTH);

    /** Maior número que cabe em 7 caracteres: 62⁷ − 1. É o MAXVALUE da sequence no banco. */
    static final long MAX_7_CHARS = CODE_SPACE - 1;

    private Base62() {
    }

    static String encode(long n) {
        if (n < 0) {
            throw new IllegalArgumentException("base62 só codifica números não negativos: " + n);
        }
        if (n == 0) {
            return "0";
        }
        var sb = new StringBuilder();
        while (n > 0) {
            sb.append(ALPHABET.charAt((int) (n % 62)));
            n /= 62;
        }
        return sb.reverse().toString();
    }

    /** Codifica com largura fixa, completando com '0' à esquerda (o "zero" do alfabeto). */
    static String encode(long n, int width) {
        String digits = encode(n);
        if (digits.length() > width) {
            throw new IllegalArgumentException(n + " não cabe em " + width + " caracteres base62");
        }
        return "0".repeat(width - digits.length()) + digits;
    }

    static long decode(String code) {
        long n = 0;
        for (char c : code.toCharArray()) {
            int digit = ALPHABET.indexOf(c);
            if (digit < 0) {
                throw new IllegalArgumentException("caractere fora do base62: '" + c + "'");
            }
            n = Math.addExact(Math.multiplyExact(n, 62), digit);
        }
        return n;
    }

    static long pow62(int exponent) {
        long result = 1;
        for (int i = 0; i < exponent; i++) {
            result = Math.multiplyExact(result, 62);
        }
        return result;
    }
}
