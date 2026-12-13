package dev.systemdesign.ratelimiter.gateway;

/**
 * O que o {@link RateLimitFilter} precisa de um algoritmo. As três implementações em memória
 * (abaixo) guardam o estado num mapa do gateway; {@link RedisLuaRateLimiter} guarda o dos três
 * algoritmos no Redis, compartilhado entre os gateways, e {@link RedisNaiveTokenBucketRateLimiter}
 * mostra o que dá errado quando o compartilhamento não é atômico.
 *
 * <ul>
 *   <li>{@link FixedWindowRateLimiter}: um contador por minuto do relógio (Etapa 1).</li>
 *   <li>{@link SlidingWindowLogRateLimiter}: os instantes das requisições aceitas nos últimos
 *       60 s. Exato, mas guarda até {@code limit} números por cliente.</li>
 *   <li>{@link TokenBucketRateLimiter}: um balde de fichas que enche a uma taxa constante.
 *       Dois números por cliente, e rajada e taxa sustentada configuráveis em separado.</li>
 * </ul>
 */
interface RateLimiter {

    /**
     * Conta a requisição do cliente e diz se ela passa. Na memória, atômico para as threads desta
     * JVM; com Lua, para todos os gateways; no modo ingênuo, para ninguém.
     */
    Decision tryAcquire(String clientKey);

    /** Apaga o estado dos clientes que voltaram ao ponto de partida, para o mapa não crescer para sempre. */
    int evictExpired();

    int trackedClients();

    /**
     * Resultado de uma tentativa, com o que os headers precisam. O significado é o mesmo nos
     * três algoritmos, para o cliente não precisar saber qual está rodando:
     *
     * @param limit             quantas requisições cabem de uma vez (o limite, ou a capacidade do balde)
     * @param remaining         quantas ainda cabem agora, sem esperar
     * @param resetEpochSeconds quando {@code remaining} volta a ser {@code limit}, se o cliente parar
     * @param retryAfterSeconds quanto esperar até a próxima requisição passar (usado no 429)
     */
    record Decision(boolean allowed, int limit, int remaining, long resetEpochSeconds, long retryAfterSeconds) {

        /** Monta a decisão a partir de instantes em milissegundos, com o arredondamento certo. */
        static Decision of(boolean allowed, int limit, int remaining, long fullAtMillis, long nowMillis, long nextAllowedAtMillis) {
            return new Decision(
                    allowed,
                    limit,
                    remaining,
                    Math.ceilDiv(fullAtMillis, 1000),
                    // Retry-After é em segundos inteiros: arredonda para cima, senão o cliente que
                    // obedece volta uma fração de segundo cedo e leva outro 429. Nunca é 0.
                    Math.max(1, Math.ceilDiv(nextAllowedAtMillis - nowMillis, 1000)));
        }
    }
}
