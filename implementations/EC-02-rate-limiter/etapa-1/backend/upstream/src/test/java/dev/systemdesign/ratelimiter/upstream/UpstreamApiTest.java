package dev.systemdesign.ratelimiter.upstream;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/** As três rotas do upstream fictício e o contador que os experimentos leem. */
@AutoConfigureMetrics
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UpstreamApiTest {

    @LocalServerPort
    int port;

    RestTestClient client;

    @BeforeEach
    void setUp() {
        client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void loginReturnsAToken() {
        client.post().uri("/api/login").contentType(MediaType.APPLICATION_JSON)
                .body("{\"username\":\"alice\",\"password\":\"s3cret\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.token").isNotEmpty();
    }

    @Test
    void loginWithoutPasswordIsRejected() {
        client.post().uri("/api/login").contentType(MediaType.APPLICATION_JSON)
                .body("{\"username\":\"alice\",\"password\":\"\"}")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void createdLinkCanBeRead() {
        String code = client.post().uri("/api/links").contentType(MediaType.APPLICATION_JSON)
                .body("{\"url\":\"https://example.com\"}")
                .exchange()
                .expectStatus().isCreated()
                .expectBody(UpstreamController.Link.class).returnResult().getResponseBody().code();

        client.get().uri("/api/links/" + code).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.url").isEqualTo("https://example.com");
    }

    @Test
    void unknownLinkIs404() {
        client.get().uri("/api/links/does-not-exist").exchange().expectStatus().isNotFound();
    }

    @Test
    void countsRequestsPerRoute() {
        client.get().uri("/api/links/x").exchange();
        String metrics = client.get().uri("/metrics").exchange()
                .expectBody(String.class).returnResult().getResponseBody();
        assertThat(metrics).contains("upstream_requests_total{route=\"get_link\"}");
    }
}
