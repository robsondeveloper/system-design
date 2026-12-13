package dev.systemdesign.ratelimiter.gateway;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fixed window: um contador por cliente, zerado quando o relógio entra numa janela nova. Com
 * janela de 60 s, as janelas são os minutos do relógio (12:34:00–12:34:59, ...).
 *
 * <p>Estado por cliente: o início da janela e o contador (dois números). O defeito é a borda:
 * o contador zera de uma vez, e quem manda {@code limit} requisições no fim de uma janela e
 * {@code limit} no começo da seguinte consegue 2 × {@code limit} em menos de um segundo.
 */
final class FixedWindowRateLimiter implements RateLimiter {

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

    @Override
    public Decision tryAcquire(String clientKey) {
        long now = clock.millis();
        long windowStart = windowStart(now);

        // compute(): ler, comparar e incrementar numa operação só, travando a chave.
        // As tentativas rejeitadas também incrementam: a decisão é "count <= limit".
        Window window = windows.compute(clientKey, (key, current) ->
                current == null || current.startMillis() != windowStart
                        ? new Window(windowStart, 1)
                        : new Window(windowStart, current.count() + 1));

        long windowEnd = windowStart + windowMillis;
        // Aqui as três respostas coincidem: tudo volta na virada da janela.
        return Decision.of(window.count() <= limit, limit, Math.max(0, limit - window.count()),
                windowEnd, now, windowEnd);
    }

    @Override
    public int evictExpired() {
        long current = windowStart(clock.millis());
        int before = windows.size();
        windows.values().removeIf(w -> w.startMillis() < current);
        return before - windows.size();
    }

    @Override
    public int trackedClients() {
        return windows.size();
    }

    private long windowStart(long nowMillis) {
        return nowMillis - Math.floorMod(nowMillis, windowMillis);
    }
}
