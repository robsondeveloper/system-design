package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * App inteiro numa porta aleatória, com Postgres em Testcontainers.
 *
 * <p>As classes de teste com a mesma configuração dividem o contexto e o banco, então cada
 * teste usa URLs próprias e mede métricas pela diferença antes/depois, nunca pelo valor absoluto.
 *
 * <p>{@code @AutoConfigureMetrics}: por padrão o Spring Boot desliga os exportadores de métricas
 * nos testes, e sem o registro do Prometheus o {@code /metrics} não existe. O GET cairia na
 * rota {@code /{code}} como o código "metrics" e voltaria 404.
 */
@AutoConfigureMetrics
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class ApiTestSupport {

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

    /** Soma todas as séries de uma métrica no /metrics, quaisquer que sejam os rótulos. */
    double metric(String name) {
        String body = client.get().uri("/metrics")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        assertThat(body).isNotNull();
        return body.lines()
                .filter(line -> line.startsWith(name + "{") || line.startsWith(name + " "))
                .mapToDouble(line -> Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1)))
                .sum();
    }
}
