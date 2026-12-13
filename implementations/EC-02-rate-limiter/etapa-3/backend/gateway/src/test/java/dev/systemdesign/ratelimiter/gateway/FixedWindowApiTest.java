package dev.systemdesign.ratelimiter.gateway;

import java.time.Duration;
import java.time.Instant;
import org.springframework.test.context.TestPropertySource;

/** Fixed window: tudo volta na virada do minuto. */
@TestPropertySource(properties = {"gateway.rate-limit.algorithm=fixed-window", "gateway.rate-limit.store=memory"})
class FixedWindowApiTest extends GatewayApiTest {

    @Override
    String store() {
        return "memory";
    }

    @Override
    String algorithm() {
        return "fixed-window";
    }

    @Override
    Instant expectedReset(int requests) {
        return windowStart.plusSeconds(60);
    }

    @Override
    Duration expectedRetryAfter() {
        return Duration.ofSeconds(45); // 12:xx:15 → faltam 45 s para a virada
    }
}
