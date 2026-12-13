package dev.systemdesign.ratelimiter.gateway;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Token bucket: cada cliente tem um balde com até {@code capacity} fichas. Cada requisição gasta
 * uma; sem ficha, 429. O balde enche sozinho a {@code refillPerSecond} fichas por segundo.
 *
 * <p>Dois botões separados, que os outros algoritmos amarram num só:
 * <ul>
 *   <li>{@code capacity}: a maior rajada aceita (quem ficou parado pode gastar tudo de uma vez);</li>
 *   <li>{@code refillPerSecond}: a taxa sustentada (quem não para fica limitado a ela).</li>
 * </ul>
 * Com capacidade 100 e 100/60 ≈ 1,67 ficha/s, o cliente faz uma rajada de 100 e depois ~1,67
 * por segundo: 100 por minuto no longo prazo, como os outros, mas sem a borda da janela fixa.
 * A rajada é limitada pela capacidade, e não depende de onde caiu a virada do minuto.
 *
 * <p>Refill contínuo e preguiçoso: não há timer enchendo baldes. Cada requisição calcula quantas
 * fichas entraram desde a última vez: {@code tokens = min(capacity, tokens + decorrido × taxa)}.
 * Estado por cliente: dois números (fichas e instante do último refill).
 */
final class TokenBucketRateLimiter implements RateLimiter {

    private record Bucket(double tokens, long lastRefillMillis) {}

    // As fichas são double e o refill soma frações (1/6.000 de ficha por ms a 10/min). Somas
    // assim acumulam erro de arredondamento: 0,99999999 em vez de 1. A tolerância evita que o
    // cliente leve um 429 por causa da nona casa decimal.
    private static final double EPSILON = 1e-9;

    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final int capacity;
    private final double refillPerMilli;
    private final Clock clock;

    TokenBucketRateLimiter(int capacity, double refillPerSecond, Clock clock) {
        this.capacity = capacity;
        this.refillPerMilli = refillPerSecond / 1000.0;
        this.clock = clock;
    }

    @Override
    public Decision tryAcquire(String clientKey) {
        long now = clock.millis();
        var decision = new Decision[1];
        buckets.compute(clientKey, (key, bucket) -> {
            // Cliente novo começa com o balde cheio: não tem por que esperar.
            double tokens = bucket == null ? capacity : refill(bucket, now);
            boolean allowed = tokens >= 1 - EPSILON;
            if (allowed) {
                tokens = Math.max(0, tokens - 1);
            }
            // Sem ficha, a próxima chega em (1 − fichas) / taxa. O balde enche em (cap − fichas) / taxa.
            long nextAllowedAt = allowed ? now : now + millisToGain(1 - tokens);
            long fullAt = now + millisToGain(capacity - tokens);
            decision[0] = Decision.of(allowed, capacity, (int) Math.floor(tokens + EPSILON), fullAt, now, nextAllowedAt);
            return new Bucket(tokens, now);
        });
        return decision[0];
    }

    @Override
    public int evictExpired() {
        long now = clock.millis();
        int before = buckets.size();
        // Um balde que já teria enchido é igual a balde nenhum: o cliente novo começa cheio.
        // Por isso dá para apagá-lo sem mudar nenhuma decisão futura.
        buckets.values().removeIf(b -> refill(b, now) >= capacity - EPSILON);
        return before - buckets.size();
    }

    @Override
    public int trackedClients() {
        return buckets.size();
    }

    private double refill(Bucket bucket, long now) {
        long elapsed = Math.max(0, now - bucket.lastRefillMillis());
        return Math.min(capacity, bucket.tokens() + elapsed * refillPerMilli);
    }

    private long millisToGain(double tokens) {
        // A mesma tolerância: 1 / (10/60.000) dá 6000,0000000001, e o ceil faria disso 6001 ms.
        return (long) Math.ceil(tokens / refillPerMilli - 1e-6);
    }
}
