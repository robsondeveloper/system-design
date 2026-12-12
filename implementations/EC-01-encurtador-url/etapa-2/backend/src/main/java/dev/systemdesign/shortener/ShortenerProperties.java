package dev.systemdesign.shortener;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuração do encurtador. Valores padrão em {@code application.yml}; no compose, cada um
 * pode ser trocado por variável de ambiente (ex.: {@code SHORTENER_SCRAMBLER=affine}).
 *
 * @param baseUrl          prefixo do {@code short_url} devolvido ao cliente
 * @param codeStrategy     {@code counter} (padrão) ou {@code hash} (só para o experimento)
 * @param counter          de onde vem o número da estratégia counter: {@code sequence} (padrão)
 *                         ou uma das variantes do experimento da race condition
 * @param scrambler        como o número é embaralhado antes do base62: {@code feistel} (padrão),
 *                         {@code affine} (o exemplo do curso) ou {@code none} (Etapa 1)
 * @param affineMultiplier P do embaralhamento afim; precisa ser coprimo de 62⁷
 * @param affineOffset     K do embaralhamento afim
 * @param feistelKey       chave secreta do HMAC das rodadas do Feistel
 * @param hashLength       caracteres do código na estratégia hash; o experimento usa 4
 *                         para as colisões aparecerem com poucos links
 * @param maxAttempts      tentativas antes de desistir quando o código proposto já existe
 * @param redirectStatus   302 (padrão) ou 301, para o experimento 301 vs 302
 */
@ConfigurationProperties("shortener")
record ShortenerProperties(
        String baseUrl,
        CodeStrategy codeStrategy,
        CounterType counter,
        ScramblerType scrambler,
        long affineMultiplier,
        long affineOffset,
        String feistelKey,
        int hashLength,
        int maxAttempts,
        int redirectStatus) {

    enum CodeStrategy { COUNTER, HASH }

    /** Na configuração, em minúsculas e com hífen: {@code update-returning}, {@code naive-transaction}. */
    enum CounterType { SEQUENCE, UPDATE_RETURNING, SELECT_FOR_UPDATE, NAIVE, NAIVE_TRANSACTION }

    enum ScramblerType { NONE, AFFINE, FEISTEL }

    ShortenerProperties {
        if (hashLength < 1 || hashLength > 7) {
            throw new IllegalArgumentException("shortener.hash-length deve ficar entre 1 e 7 (RF-03): " + hashLength);
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("shortener.max-attempts deve ser ao menos 1: " + maxAttempts);
        }
        if (redirectStatus != 301 && redirectStatus != 302) {
            throw new IllegalArgumentException("shortener.redirect-status deve ser 301 ou 302: " + redirectStatus);
        }
        baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
