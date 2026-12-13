package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;

/** Estratégia {@code redis}: HINCRBY por clique e consolidação do hash no Postgres. */
@TestPropertySource(properties = {"shortener.clicks.strategy=redis", "shortener.instance-id=test1"})
class RedisClickCountApiTest extends ClickTestSupport {

    @Autowired
    StringRedisTemplate redis;

    @Test
    void clicksWaitInRedisUntilTheyAreConsolidated() {
        String code = createLink("https://example.com/viral/" + UUID.randomUUID()).code();
        double writesBefore = clickWrites();

        List<Integer> statuses = Concurrently.run(300, 50, i -> redirectStatus(code));

        assertThat(statuses).containsOnly(302);
        assertThat(redis.opsForHash().get(RedisClickCounter.PENDING, code)).isEqualTo("300");
        assertThat(statsClicks(code)).isZero();

        clicks.flush();

        assertThat(statsClicks(code)).isEqualTo(300);
        assertThat(clickWrites() - writesBefore).isEqualTo(1);
        assertThat(redis.hasKey(RedisClickCounter.PENDING)).isFalse();
        assertThat(redis.hasKey("clicks:flushing:test1")).isFalse();
    }

    // Uma rodada que caiu depois do RENAME deixa o lote em clicks:flushing:<instância>. A próxima
    // grava esse lote primeiro: entrega pelo menos uma vez.
    @Test
    void aBatchLeftByAFailedRoundIsConsolidatedFirst() {
        String code = createLink("https://example.com/" + UUID.randomUUID()).code();
        redis.opsForHash().put("clicks:flushing:test1", code, "42");

        clicks.flush();

        assertThat(statsClicks(code)).isEqualTo(42);
        assertThat(redis.hasKey("clicks:flushing:test1")).isFalse();
    }
}
