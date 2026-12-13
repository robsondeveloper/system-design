package dev.systemdesign.ratelimiter.gateway;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding window log: guarda o instante de cada requisição aceita e conta as dos últimos
 * 60 s, medidos a partir de agora, e não do minuto do relógio. Não existe "virada": a janela
 * anda junto com o tempo, então em <b>qualquer</b> intervalo de 60 s passam no máximo
 * {@code limit} requisições. A borda da Etapa 1 some.
 *
 * <p>O preço é a memória: até {@code limit} instantes por cliente, em vez de dois números.
 * Com limite 100 são 100 × 8 bytes = 800 bytes de dados por cliente ativo, e o número cresce
 * com o limite. No Redis (sorted set), o EC estima ~2,5 KB.
 *
 * <p>Só as aceitas entram no log. A variante que registra também as rejeitadas pune quem
 * insiste (o cliente que não para de bater nunca volta a passar), mas a memória deixa de ter
 * teto: o log do abusador de 1M/hora teria 17 mil entradas.
 */
final class SlidingWindowLogRateLimiter implements RateLimiter {

    private final ConcurrentHashMap<String, TimestampLog> logs = new ConcurrentHashMap<>();
    private final int limit;
    private final long windowMillis;
    private final Clock clock;

    SlidingWindowLogRateLimiter(int limit, Duration window, Clock clock) {
        this.limit = limit;
        this.windowMillis = window.toMillis();
        this.clock = clock;
    }

    @Override
    public Decision tryAcquire(String clientKey) {
        long now = clock.millis();
        // Um instante t está na janela se t > now − window. O resto sai do log.
        long cutoff = now - windowMillis;

        // Um array de uma posição leva a decisão para fora do compute(), que só devolve o log.
        var decision = new Decision[1];
        logs.compute(clientKey, (key, log) -> {
            if (log == null) {
                log = new TimestampLog();
            }
            log.dropUpTo(cutoff);
            boolean allowed = log.size() < limit;
            if (allowed) {
                log.add(now);
            }
            // O próximo lugar abre quando o mais antigo sai da janela; o limite inteiro volta
            // quando o mais novo sai.
            long nextAllowedAt = allowed ? now : log.oldest() + windowMillis;
            long fullAt = log.newest() + windowMillis;
            decision[0] = Decision.of(allowed, limit, limit - log.size(), fullAt, now, nextAllowedAt);
            return log;
        });
        return decision[0];
    }

    @Override
    public int evictExpired() {
        long cutoff = clock.millis() - windowMillis;
        int before = logs.size();
        // Log cujo instante mais novo já saiu da janela equivale a não ter log.
        logs.values().removeIf(log -> log.size() == 0 || log.newest() <= cutoff);
        return before - logs.size();
    }

    @Override
    public int trackedClients() {
        return logs.size();
    }

    /**
     * Fila de instantes em ordem crescente, num {@code long[]} circular que cresce sob demanda.
     * Um {@code ArrayDeque<Long>} faria o mesmo com ~3× a memória: cada {@code Long} é um
     * objeto de 16 bytes mais a referência, contra 8 bytes por posição aqui.
     */
    static final class TimestampLog {
        private long[] items = new long[4];
        private int head;
        private int size;

        int size() {
            return size;
        }

        long oldest() {
            return items[head];
        }

        long newest() {
            return items[(head + size - 1) % items.length];
        }

        void add(long timestamp) {
            if (size == items.length) {
                grow();
            }
            items[(head + size) % items.length] = timestamp;
            size++;
        }

        /** Remove os instantes {@code <= cutoff}. Como a fila é crescente, eles estão na frente. */
        void dropUpTo(long cutoff) {
            while (size > 0 && items[head] <= cutoff) {
                head = (head + 1) % items.length;
                size--;
            }
        }

        private void grow() {
            var bigger = new long[items.length * 2];
            for (int i = 0; i < size; i++) {
                bigger[i] = items[(head + i) % items.length];
            }
            items = bigger;
            head = 0;
        }
    }
}
