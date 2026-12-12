package dev.systemdesign.shortener;

import java.math.BigInteger;

/**
 * Embaralhamento afim, o exemplo do curso: {@code f(n) = (n × P + K) mod M}, com M = 62⁷.
 *
 * <p><b>Por que é bijetora.</b> Se P é coprimo de M, P tem inverso modular P⁻¹, e
 * {@code f⁻¹(c) = (c − K) × P⁻¹ mod M} desfaz f. Como 62⁷ = 2⁷ × 31⁷, "coprimo" quer dizer
 * ímpar e não múltiplo de 31. O construtor recusa qualquer outro P: com um P par, por exemplo,
 * f juntaria dois números no mesmo código, e o contador voltaria a colidir.
 *
 * <p><b>Por que não basta.</b> f é linear: {@code f(n + 1) − f(n) = P} para todo n. Quem cria
 * dois links em sequência e subtrai os códigos descobre P sem saber nada do segredo, e daí em
 * diante {@code meu código − P, − 2P, ...} são os links dos vizinhos. Decodificar e somar 1
 * não funciona mais (RF-04 "de forma trivial"), mas o ataque diferencial funciona (experimento 3).
 * {@link FeistelScrambler} fecha esse buraco e é o padrão. Esta classe fica para o experimento.
 *
 * <p>Conta com {@link BigInteger} porque n × P passa de 2⁶³ (os dois chegam a 2⁴²). Custa
 * microssegundos, e só roda na criação, que é rara: o redirect procura o código direto.
 */
final class AffineScrambler implements IdScrambler {

    private final BigInteger domain;
    private final BigInteger multiplier;
    private final BigInteger offset;
    private final BigInteger inverse;

    AffineScrambler(long multiplier, long offset, long domain) {
        this.domain = BigInteger.valueOf(domain);
        this.multiplier = BigInteger.valueOf(multiplier);
        this.offset = BigInteger.valueOf(offset);
        if (multiplier < 2 || multiplier >= domain) {
            // P = 1 é só um deslocamento: o código + 1 continuaria sendo o próximo link.
            throw new IllegalArgumentException("o multiplicador P deve ficar entre 2 e " + (domain - 1) + ": " + multiplier);
        }
        if (!this.multiplier.gcd(this.domain).equals(BigInteger.ONE)) {
            throw new IllegalArgumentException("o multiplicador P = " + multiplier + " não é coprimo de " + domain
                    + " (para 62⁷: precisa ser ímpar e não múltiplo de 31). Sem isso f não é bijetora e códigos colidem");
        }
        if (offset < 0 || offset >= domain) {
            throw new IllegalArgumentException("o deslocamento K deve ficar entre 0 e " + (domain - 1) + ": " + offset);
        }
        this.inverse = this.multiplier.modInverse(this.domain);
    }

    @Override
    public long scramble(long id) {
        return BigInteger.valueOf(id).multiply(multiplier).add(offset).mod(domain).longValueExact();
    }

    @Override
    public long unscramble(long scrambled) {
        return BigInteger.valueOf(scrambled).subtract(offset).multiply(inverse).mod(domain).longValueExact();
    }
}
