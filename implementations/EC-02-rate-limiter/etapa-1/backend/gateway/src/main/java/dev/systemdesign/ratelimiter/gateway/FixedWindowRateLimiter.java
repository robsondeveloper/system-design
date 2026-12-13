package dev.systemdesign.ratelimiter.gateway;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fixed window em memória: um contador por cliente, zerado quando o relógio entra numa janela
 * nova. Com janela de 60 s, as janelas são os minutos do relógio (12:34:00–12:34:59, ...).
 *
 * <p>Estado por cliente: o início da janela e o contador, ~50 bytes de dados (a estimativa do EC).
 * Na JVM, com a chave String, o registro e a entrada do mapa, fica perto de 150 a 200 bytes.
 *
 * <p>Dois limites conhecidos desta versão, que as próximas etapas resolvem:
 * <ul>
 *   <li><b>Borda da janela</b> (Etapa 2): o contador zera de uma vez. Quem manda {@code limit}
 *       requisições no fim de uma janela e {@code limit} no começo da seguinte consegue
 *       2 × {@code limit} em poucos milissegundos.</li>
 *   <li><b>Estado local</b> (Etapa 3): o mapa vive na memória desta JVM. Com N gateways, cada um
 *       conta só o que passou por ele, e o cliente consegue até N × {@code limit}.</li>
 * </ul>
 */
final class FixedWindowRateLimiter {

    /** Resultado de uma tentativa, com o que os headers {@code X-RateLimit-*} precisam. */
    record Decision(boolean allowed, int limit, int remaining, long resetEpochSeconds, long retryAfterSeconds) {}

    private record Window(long startMillis, int count) {}

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final int limit;
    private final long windowMillis;
    private final Clock clock;

    FixedWindowRateLimiter(int limit, Duration window, Clock clock) {
        this.limit = limit;
        this.windowMillis = window.toMillis();
        this.clock = clock;
    }

    Decision tryAcquire(String clientKey) {
        long now = clock.millis();
        long windowStart = windowStart(now);

        // O "ler o contador, comparar com o limite e incrementar" precisa ser uma operação só.
        // Com get() seguido de put(), duas threads leriam 99, as duas passariam e as duas
        // gravariam 100: o limite vazaria. O compute() do ConcurrentHashMap trava a entrada
        // da chave enquanto a função roda, então as threads desta JVM se enfileiram.
        // É a mesma ideia do script Lua da Etapa 3, só que lá o estado é compartilhado
        // entre gateways, e aqui não.
        Window window = windows.compute(clientKey, (key, current) ->
                current == null || current.startMillis() != windowStart
                        ? new Window(windowStart, 1)                       // janela nova: zera
                        : new Window(windowStart, current.count() + 1));

        // As tentativas rejeitadas também incrementam: assim uma única operação atômica decide
        // e conta. O contador passa do limite, mas o que importa é "count <= limit".
        boolean allowed = window.count() <= limit;
        long resetMillis = windowStart + windowMillis;
        return new Decision(
                allowed,
                limit,
                Math.max(0, limit - window.count()),
                Math.ceilDiv(resetMillis, 1000),
                // Retry-After é em segundos inteiros; arredonda para cima, senão o cliente que
                // obedece volta 0,4 s antes da janela virar e leva outro 429.
                Math.max(1, Math.ceilDiv(resetMillis - now, 1000)));
    }

    /**
     * Remove as janelas que já acabaram. Sem isso o mapa guardaria para sempre cada cliente que
     * passou um dia pelo gateway. A remoção condicional ({@code remove(key, value)} por baixo do
     * {@code removeIf}) não apaga uma entrada que outra thread acabou de renovar.
     */
    int evictExpired() {
        long current = windowStart(clock.millis());
        int before = windows.size();
        windows.values().removeIf(w -> w.startMillis() < current);
        return before - windows.size();
    }

    int trackedClients() {
        return windows.size();
    }

    /** Janelas alinhadas ao relógio: o início é o múltiplo de {@code windowMillis} mais recente. */
    private long windowStart(long nowMillis) {
        return nowMillis - Math.floorMod(nowMillis, windowMillis);
    }
}
