package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** O formato do valor no Redis e a regra do TTL, sem Redis. */
class RedisLinkCacheTest {

    static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");
    static final Duration MAX = Duration.ofHours(1);

    @Test
    void encodesAndDecodesEveryState() {
        var forever = new Link("https://example.com/a?b=c&d=e#f", null, false);
        var expiring = new Link("https://example.com/x", NOW.plusSeconds(90), false);
        var disabled = expiring.asDisabled();

        assertThat(RedisLinkCache.encode(forever)).isEqualTo("A - https://example.com/a?b=c&d=e#f");
        assertThat(RedisLinkCache.encode(disabled)).startsWith("D " + NOW.plusSeconds(90).toEpochMilli() + " ");
        for (Link link : new Link[] {forever, expiring, disabled}) {
            assertThat(RedisLinkCache.decode(RedisLinkCache.encode(link))).isEqualTo(link);
        }
    }

    // "O TTL do cache não pode passar da expiração."
    @Test
    void ttlNeverOutlivesTheExpiration() {
        assertThat(RedisLinkCache.ttl(new Link("u", NOW.plusSeconds(90), false), NOW, MAX)).isEqualTo(Duration.ofSeconds(90));
        assertThat(RedisLinkCache.ttl(new Link("u", NOW.plus(Duration.ofDays(30)), false), NOW, MAX)).isEqualTo(MAX);
        assertThat(RedisLinkCache.ttl(new Link("u", null, false), NOW, MAX)).isEqualTo(MAX);
    }

    // Expirado e desativado não mudam mais: a marca fica o TTL máximo e poupa o banco.
    @Test
    void goneLinksKeepTheMaximumTtl() {
        assertThat(RedisLinkCache.ttl(new Link("u", NOW.minusSeconds(1), false), NOW, MAX)).isEqualTo(MAX);
        assertThat(RedisLinkCache.ttl(new Link("u", NOW.plusSeconds(90), true), NOW, MAX)).isEqualTo(MAX);
    }

    @Test
    void stateIsComputedAtReadTime() {
        var link = new Link("u", NOW.plusSeconds(10), false);
        assertThat(link.state(NOW)).isEqualTo(Link.State.ACTIVE);
        assertThat(link.state(NOW.plusSeconds(10))).isEqualTo(Link.State.EXPIRED); // vence no instante exato
        assertThat(link.asDisabled().state(NOW)).isEqualTo(Link.State.DISABLED);
    }
}
