package dev.systemdesign.shortener;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Hash da URL truncado em N caracteres base62. Existe só para o experimento comparativo.
 *
 * <p>Truncar o hash joga 2²⁵⁶ valores possíveis em 62ᴺ códigos, então duas URLs diferentes
 * podem cair no mesmo código. A chance de colisão a cada criação é (links na tabela) / 62ᴺ:
 * cresce com a tabela. É por isso que o hashing piora com o tempo e o contador não.
 * Na colisão, o serviço chama de novo com {@code attempt + 1}, e a URL ganha um sufixo
 * que muda o hash.
 *
 * <p>Vantagem que o contador não tem: a mesma URL sempre gera o mesmo código, o que dá
 * deduplicação de graça (ver {@link LinkService#create}).
 */
class HashCodeGenerator implements CodeGenerator {

    private final int length;
    private final long codeSpace;

    HashCodeGenerator(int length) {
        this.length = length;
        this.codeSpace = Base62.pow62(length);
    }

    @Override
    public String candidate(String longUrl, int attempt) {
        String input = attempt == 0 ? longUrl : longUrl + "#" + attempt;
        long hash = ByteBuffer.wrap(sha256(input)).getLong(); // primeiros 8 bytes do digest

        // O curso fala em "primeiros N caracteres do hash". Usamos hash mod 62ᴺ, que são os
        // N dígitos base62 menos significativos: o efeito é o mesmo (N caracteres do hash),
        // mas com distribuição uniforme. O primeiro dígito de um número grande é enviesado.
        long n = Long.remainderUnsigned(hash, codeSpace);
        return Base62.encode(n, length);
    }

    private static byte[] sha256(String input) {
        try {
            // MessageDigest não é thread-safe; criar um por chamada é barato.
            return MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("toda JVM tem SHA-256", e);
        }
    }
}
