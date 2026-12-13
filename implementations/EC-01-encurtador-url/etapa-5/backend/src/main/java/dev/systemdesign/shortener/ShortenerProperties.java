package dev.systemdesign.shortener;

import java.time.Duration;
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
 * @param clicks           contagem de cliques (Etapa 5)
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
        Cache cache,
        Clicks clicks) {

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
     * @param localTtl  quanto tempo uma cópia fica no LRU local (Etapa 5): o pior caso de um link
     *                  desativado ainda redirecionar numa instância que perdeu o aviso
     * @param redisTtl  TTL máximo das chaves no Redis (Etapa 5); nunca passa da expiração do link
     * @param broadcastInvalidation avisa as outras instâncias pelo pub/sub do Redis quando um link
     *                  é desativado; false = cada instância só esquece pelo local-ttl
     */
    record Cache(int localSize, boolean redis, boolean coalesce, Duration localTtl, Duration redisTtl,
            boolean broadcastInvalidation) {
        Cache {
            if (localSize < 0) {
                throw new IllegalArgumentException("shortener.cache.local-size não pode ser negativo: " + localSize);
            }
            if (localTtl.isNegative() || localTtl.isZero() || redisTtl.isNegative() || redisTtl.isZero()) {
                throw new IllegalArgumentException("shortener.cache.local-ttl e redis-ttl devem ser positivos");
            }
        }
    }

    enum ClickStrategy { NONE, DB, REDIS, MEMORY }

    /**
     * @param strategy      onde o +1 de cada clique acontece (ver {@link ClickCounter})
     * @param flushInterval de quanto em quanto tempo as estratégias redis e memory gravam no Postgres
     */
    record Clicks(ClickStrategy strategy, Duration flushInterval) {
        Clicks {
            if (flushInterval.isNegative() || flushInterval.isZero()) {
                throw new IllegalArgumentException("shortener.clicks.flush-interval deve ser positivo: " + flushInterval);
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
