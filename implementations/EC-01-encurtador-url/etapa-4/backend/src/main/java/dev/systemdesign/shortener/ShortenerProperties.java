package dev.systemdesign.shortener;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuração do encurtador. Valores padrão em {@code application.yml}; no compose, cada um
 * pode ser trocado por variável de ambiente (ex.: {@code SHORTENER_SCRAMBLER=affine}).
 *
 * @param baseUrl          prefixo do {@code short_url} devolvido ao cliente
 * @param codeStrategy     {@code counter} (padrão) ou {@code hash} (só para o experimento)
 * @param counter          de onde vem o número da estratégia counter: {@code block} (padrão desde
 *                         a Etapa 4), {@code sequence} (Etapas 1 a 3) ou uma das variantes do
 *                         experimento da race condition
 * @param idBlockSize      quantos números o contador {@code block} reserva por ida ao banco
 * @param instanceId       nome da instância, devolvido no header {@code X-Instance}
 * @param scrambler        como o número é embaralhado antes do base62: {@code feistel} (padrão),
 *                         {@code affine} (o exemplo do curso) ou {@code none} (Etapa 1)
 * @param affineMultiplier P do embaralhamento afim; precisa ser coprimo de 62⁷
 * @param affineOffset     K do embaralhamento afim
 * @param feistelKey       chave secreta do HMAC das rodadas do Feistel
 * @param hashLength       caracteres do código na estratégia hash; o experimento usa 4
 *                         para as colisões aparecerem com poucos links
 * @param maxAttempts      tentativas antes de desistir quando o código proposto já existe
 * @param redirectStatus   302 (padrão) ou 301, para o experimento 301 vs 302
 * @param cache            camadas do caminho de leitura (Etapa 3)
 */
@ConfigurationProperties("shortener")
record ShortenerProperties(
        String baseUrl,
        CodeStrategy codeStrategy,
        CounterType counter,
        int idBlockSize,
        String instanceId,
        ScramblerType scrambler,
        long affineMultiplier,
        long affineOffset,
        String feistelKey,
        int hashLength,
        int maxAttempts,
        int redirectStatus,
        Cache cache) {

    enum CodeStrategy { COUNTER, HASH }

    /** Na configuração, em minúsculas e com hífen: {@code update-returning}, {@code naive-transaction}. */
    enum CounterType { BLOCK, SEQUENCE, UPDATE_RETURNING, SELECT_FOR_UPDATE, NAIVE, NAIVE_TRANSACTION }

    enum ScramblerType { NONE, AFFINE, FEISTEL }

    /**
     * Cache do redirect. Desligar as camadas reproduz as etapas anteriores no mesmo build, para o
     * antes/depois: {@code local-size: 0} e {@code redis: false} é o caminho de leitura da Etapa 2.
     *
     * @param localSize quantos códigos o LRU em memória guarda; 0 desliga a camada
     * @param redis     consulta e preenche o Redis
     * @param coalesce  junta misses simultâneos do mesmo código numa só ida ao Redis e ao banco
     */
    record Cache(int localSize, boolean redis, boolean coalesce) {
        Cache {
            if (localSize < 0) {
                throw new IllegalArgumentException("shortener.cache.local-size não pode ser negativo: " + localSize);
            }
        }
    }

    ShortenerProperties {
        if (hashLength < 1 || hashLength > 7) {
            throw new IllegalArgumentException("shortener.hash-length deve ficar entre 1 e 7 (RF-03): " + hashLength);
        }
        if (idBlockSize < 1) {
            throw new IllegalArgumentException("shortener.id-block-size deve ser ao menos 1: " + idBlockSize);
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
