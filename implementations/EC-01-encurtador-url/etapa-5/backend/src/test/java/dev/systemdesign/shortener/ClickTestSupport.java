package dev.systemdesign.shortener;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * Contagem de cliques com o flush periódico desligado na prática (1 h): quem consolida é o teste,
 * chamando {@link ClickCounter#flush()}, e as contas de escritas no banco ficam exatas.
 */
@TestPropertySource(properties = "shortener.clicks.flush-interval=1h")
abstract class ClickTestSupport extends ApiTestSupport {

    @Autowired
    ClickCounter clicks;

    long statsClicks(String code) {
        var body = client.get().uri("/api/links/" + code + "/stats").exchange()
                .expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();
        var matcher = java.util.regex.Pattern.compile("\"clicks\":(\\d+)").matcher(String.valueOf(body));
        if (!matcher.find()) {
            throw new AssertionError("stats sem clicks: " + body);
        }
        return Long.parseLong(matcher.group(1));
    }

    double clickWrites() {
        return metric("db_writes_total", "query=clicks");
    }
}
