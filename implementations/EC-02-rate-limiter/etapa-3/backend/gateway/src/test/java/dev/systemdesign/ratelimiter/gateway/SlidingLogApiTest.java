package dev.systemdesign.ratelimiter.gateway;

import java.time.Duration;
import java.time.Instant;
import org.springframework.test.context.TestPropertySource;

/** Sliding log: cada requisição sai da janela 60 s depois de entrar. */
@TestPropertySource(properties = {"gateway.rate-limit.algorithm=sliding-log", "gateway.rate-limit.store=memory"})
class SlidingLogApiTest extends GatewayApiTest {

    @Override
    String store() {
        return "memory";
    }

    @Override
    String algorithm() {
        return "sliding-log";
    }

    @Override
    Instant expectedReset(int requests) {
        return now().plusSeconds(60); // quando a mais nova sair
    }

    @Override
    Duration expectedRetryAfter() {
        return Duration.ofSeconds(60); // quando a mais antiga sair; aqui todas são do mesmo instante
    }
}
