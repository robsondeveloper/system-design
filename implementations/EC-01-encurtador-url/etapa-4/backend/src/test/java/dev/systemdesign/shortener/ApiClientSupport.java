package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.util.Arrays;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * App inteiro numa porta aleatória. Os containers vêm da subclasse: {@link ApiTestSupport} usa o
 * Postgres e o Redis compartilhados, e os testes que param ou enchem o Redis trazem um só deles.
 *
 * <p>{@code @AutoConfigureMetrics}: por padrão o Spring Boot desliga os exportadores de métricas
 * nos testes, e sem o registro do Prometheus o {@code /metrics} não existe. O GET cairia na
 * rota {@code /{code}} como o código "metrics" e voltaria 404.
 */
@AutoConfigureMetrics
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class ApiClientSupport {

    @LocalServerPort
    int port;

    RestTestClient client;

    @BeforeEach
    void setUpClient() {
        // Cliente que não segue redirects: o teste quer ver o 302 e o Location,
        // não a página de destino.
        var http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        client = RestTestClient.bindToServer(new JdkClientHttpRequestFactory(http))
                .baseUrl("http://localhost:" + port)
                .build();
    }

    LinkController.CreateLinkResponse createLink(String url) {
        var response = client.post().uri("/api/links")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("url", url))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(LinkController.CreateLinkResponse.class)
                .returnResult()
                .getResponseBody();
        assertThat(response).isNotNull();
        return response;
    }

    /** GET num código, sem seguir o redirect. */
    int redirectStatus(String code) {
        return client.get().uri("/" + code).exchange().returnResult(Void.class).getStatus().value();
    }

    /** Resultado de um POST sem asserções: o status e, se veio 201, o código. */
    record Attempt(int status, String code) {
    }

    private static final Pattern CODE = Pattern.compile("\"code\"\\s*:\\s*\"([0-9a-zA-Z]+)\"");

    /** POST que não falha o teste: nos testes de concorrência, quem decide o que conferir é o teste. */
    Attempt tryCreateLink(String url) {
        var result = client.post().uri("/api/links")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("url", url))
                .exchange()
                .returnResult(String.class);
        int status = result.getStatus().value();
        var matcher = CODE.matcher(String.valueOf(result.getResponseBody()));
        return new Attempt(status, status == 201 && matcher.find() ? matcher.group(1) : null);
    }

    /**
     * Soma as séries de uma métrica no /metrics que têm todos os rótulos pedidos.
     * Ex.: {@code metric("cache_requests_total", "layer=redis", "result=hit")}. Sem rótulos, soma todas.
     */
    double metric(String name, String... labels) {
        String body = client.get().uri("/metrics")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        assertThat(body).isNotNull();
        return body.lines()
                .filter(line -> line.startsWith(name + "{") || line.startsWith(name + " "))
                .filter(line -> Arrays.stream(labels)
                        .map(label -> label.replaceFirst("=(.*)", "=\"$1\""))
                        .allMatch(line::contains))
                .mapToDouble(line -> Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1)))
                .sum();
    }
}
