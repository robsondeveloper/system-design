package dev.systemdesign.ratelimiter.gateway;

import java.time.Duration;
import java.time.Instant;
import org.springframework.test.context.TestPropertySource;

/** Token bucket com capacidade 10 e 10/min: uma ficha a cada 6 s. */
@TestPropertySource(properties = "gateway.rate-limit.algorithm=token-bucket")
class TokenBucketApiTest extends GatewayApiTest {

    @Override
    String algorithm() {
        return "token-bucket";
    }

    @Override
    Instant expectedReset(int requests) {
        return now().plusSeconds(6L * requests); // cada ficha gasta leva 6 s para voltar
    }

    @Override
    Duration expectedRetryAfter() {
        return Duration.ofSeconds(6); // a próxima ficha
    }
}
