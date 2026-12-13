package dev.systemdesign.ratelimiter.gateway;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Upstream de mentira (o HttpServer do JDK): devolve um eco do que recebeu, e /status/{n}
 * responde com n. Conta as requisições que recebe: é o que mostra que o excesso é barrado no
 * gateway e nunca chega ao upstream. Um só para a JVM inteira; morre com ela.
 */
final class StubUpstream {

    static final AtomicInteger hits = new AtomicInteger();
    private static final HttpServer server = start();

    private StubUpstream() {}

    static String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    private static HttpServer start() {
        try {
            // Fila de conexões de 1.000 e uma thread virtual por requisição: as rajadas de 500 do
            // ThreeGatewaysTest abrem centenas de conexões de uma vez. Com a fila padrão (50), o
            // excesso seria recusado e o gateway responderia 502.
            var server = HttpServer.create(new InetSocketAddress("localhost", 0), 1_000);
            server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/", exchange -> {
                hits.incrementAndGet();
                String path = exchange.getRequestURI().getRawPath();
                String query = exchange.getRequestURI().getRawQuery();
                int status = path.startsWith("/status/")
                        ? Integer.parseInt(path.substring("/status/".length()))
                        : "POST".equals(exchange.getRequestMethod()) ? 201 : 200;
                String echo = String.join("\n",
                        "method=" + exchange.getRequestMethod(),
                        "uri=" + path + (query == null ? "" : "?" + query),
                        "body=" + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
                        "user=" + exchange.getRequestHeaders().getFirst("X-User-Id"),
                        "forwarded-for=" + exchange.getRequestHeaders().getFirst("X-Forwarded-For"));
                byte[] bytes = echo.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("X-Upstream", "stub");
                exchange.getResponseHeaders().add("Content-Type", "text/plain");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
