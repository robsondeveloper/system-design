package dev.systemdesign.shortener;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Embaralhamento com rede de Feistel e chave secreta. É o padrão da Etapa 2.
 *
 * <p><b>Por que existe.</b> O afim do curso ({@link AffineScrambler}) é bijetor, mas linear:
 * dois códigos consecutivos entregam o multiplicador, e a enumeração volta. Aqui a diferença
 * entre códigos consecutivos não tem padrão: cada código parece um número sorteado, e saber
 * vários códigos não ajuda a calcular os outros sem a chave.
 *
 * <p><b>Como funciona.</b> O número (42 bits, porque 62⁷ &lt; 2⁴²) é cortado em duas metades
 * de 21 bits, L e R. Cada rodada faz {@code (L, R) → (R, L xor F(R))}, onde F é um HMAC-SHA256
 * da metade com a chave secreta. Qualquer que seja F, a rodada é desfeita por
 * {@code (L, R) = (R' xor F(L'), L')}. Por isso a rede é bijetora mesmo com uma F que não tem
 * inversa, e uma F imprevisível deixa a saída imprevisível.
 *
 * <p><b>Cycle walking.</b> A rede embaralha [0, 2⁴²), que é ~1,25 vez maior que [0, 62⁷).
 * Quando o resultado cai fora dos 7 caracteres, aplica de novo até cair dentro (média de 1,25
 * aplicações). Continua bijetor: a permutação é feita de ciclos, e cada número válido leva ao
 * próximo número válido do seu ciclo. O passeio sempre termina, porque o ciclo volta ao número
 * de partida, e dois números válidos nunca chegam ao mesmo resultado.
 *
 * <p>É a ideia da criptografia que preserva formato do NIST, simplificada para estudo. O FF1
 * também é uma Feistel de 10 rodadas, com AES, e em vez do cycle walking soma módulo 62ᵏ em
 * cada metade. Em produção, use FF1 de uma biblioteca auditada: o conceito aqui é o
 * embaralhamento, não a cifra.
 */
final class FeistelScrambler implements IdScrambler {

    static final int ROUNDS = 10;
    private static final String HMAC = "HmacSHA256";

    private final long domain;
    private final int halfBits;
    private final long halfMask;
    private final SecretKeySpec key;

    FeistelScrambler(String secret, long domain) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("a chave do Feistel é obrigatória: sem segredo, qualquer um refaz a permutação");
        }
        if (domain < 2) {
            throw new IllegalArgumentException("o domínio precisa de ao menos 2 números: " + domain);
        }
        this.domain = domain;
        int bits = 64 - Long.numberOfLeadingZeros(domain - 1); // 42 para 62⁷
        this.halfBits = (bits + 1) / 2;                         // 21: as duas metades têm o mesmo tamanho
        this.halfMask = (1L << halfBits) - 1;
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC);
    }

    @Override
    public long scramble(long id) {
        checkInDomain(id);
        long x = id;
        do {
            x = encrypt(x);
        } while (x >= domain); // cycle walking
        return x;
    }

    @Override
    public long unscramble(long scrambled) {
        checkInDomain(scrambled);
        long x = scrambled;
        do {
            x = decrypt(x);
        } while (x >= domain);
        return x;
    }

    private long encrypt(long x) {
        long left = x >>> halfBits;
        long right = x & halfMask;
        for (int round = 0; round < ROUNDS; round++) {
            long next = left ^ roundFunction(round, right);
            left = right;
            right = next;
        }
        return (left << halfBits) | right;
    }

    /** As mesmas rodadas de trás para frente: cada uma desfaz a correspondente de {@link #encrypt}. */
    private long decrypt(long x) {
        long left = x >>> halfBits;
        long right = x & halfMask;
        for (int round = ROUNDS - 1; round >= 0; round--) {
            long previous = right ^ roundFunction(round, left);
            right = left;
            left = previous;
        }
        return (left << halfBits) | right;
    }

    /** F(rodada, metade) = primeiros bits de HMAC-SHA256(chave, rodada ‖ metade). */
    private long roundFunction(int round, long half) {
        try {
            // Mac não é thread-safe. Criar um por chamada custa microssegundos, e isto só roda
            // na criação de links (~12/s em produção).
            Mac mac = Mac.getInstance(HMAC);
            mac.init(key);
            byte[] digest = mac.doFinal(ByteBuffer.allocate(Integer.BYTES + Long.BYTES).putInt(round).putLong(half).array());
            return ByteBuffer.wrap(digest).getLong() & halfMask;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("toda JVM tem HmacSHA256", e);
        }
    }

    private void checkInDomain(long n) {
        if (n < 0 || n >= domain) {
            throw new IllegalArgumentException(n + " está fora do domínio [0, " + domain + ")");
        }
    }
}
