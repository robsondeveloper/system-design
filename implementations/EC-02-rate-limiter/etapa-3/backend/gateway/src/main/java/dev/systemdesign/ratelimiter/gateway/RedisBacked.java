package dev.systemdesign.ratelimiter.gateway;

import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Limiter com o estado no Redis. Conta as idas e voltas ao Redis por decisão: 1 com Lua, 3 no modo ingênuo. */
interface RedisBacked {

    long roundTrips();

    /**
     * Quantos clientes têm estado: as chaves do Redis, que só guarda as do limiter. DBSIZE é O(1);
     * contar com SCAN custaria uma varredura a cada raspagem do Prometheus.
     */
    static int dbSize(StringRedisTemplate redis) {
        try {
            Long size = redis.execute((RedisCallback<Long>) RedisConnection::dbSize);
            return size == null ? -1 : size.intValue();
        } catch (DataAccessException e) {
            return -1; // Redis fora: a métrica não derruba a raspagem
        }
    }
}
