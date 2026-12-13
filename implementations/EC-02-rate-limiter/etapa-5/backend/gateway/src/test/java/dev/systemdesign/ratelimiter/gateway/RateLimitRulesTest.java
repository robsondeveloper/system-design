package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.systemdesign.ratelimiter.gateway.GatewayProperties.RateLimit;
import dev.systemdesign.ratelimiter.gateway.GatewayProperties.RuleProperties;
import dev.systemdesign.ratelimiter.gateway.RateLimitRule.FailureMode;
import dev.systemdesign.ratelimiter.gateway.RateLimitRule.Sync;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;

/** RF-06: qual regra vale para cada rota, e as regras inválidas recusadas na partida. */
class RateLimitRulesTest {

    static final RuleProperties DEFAULT = new RuleProperties(null, null, null, 100, null, null, FailureMode.OPEN);

    final RateLimitRules rules = new RateLimitRules(new RateLimit(null, DEFAULT, List.of(
            new RuleProperties("login", "POST", "/api/login", 5, null, null, FailureMode.CLOSED),
            new RuleProperties("create-link", "post", "/api/links", 100, null, null, FailureMode.OPEN),
            new RuleProperties("read-link", "GET", "/api/links/{code}", 10_000, null, null, FailureMode.OPEN),
            new RuleProperties("admin", null, "/admin/**", 10, 1.0, null, FailureMode.CLOSED))));

    @Test
    void ruleIsChosenByMethodAndPath() {
        assertThat(match(HttpMethod.POST, "/api/login")).isEqualTo("login");
        assertThat(match(HttpMethod.POST, "/api/links")).isEqualTo("create-link");
        assertThat(match(HttpMethod.GET, "/api/links/abc")).isEqualTo("read-link");
    }

    @Test
    void whatMatchesNoRuleFallsToTheDefault() {
        assertThat(match(HttpMethod.GET, "/api/login")).isEqualTo("default");       // outro método
        assertThat(match(HttpMethod.GET, "/api/links")).isEqualTo("default");
        assertThat(match(HttpMethod.GET, "/api/links/abc/stats")).isEqualTo("default"); // {code} é um segmento só
        assertThat(match(HttpMethod.GET, "/status/404")).isEqualTo("default");
    }

    @Test
    void ruleWithoutMethodMatchesAnyMethod() {
        assertThat(match(HttpMethod.GET, "/admin/users/1")).isEqualTo("admin");
        assertThat(match(HttpMethod.DELETE, "/admin")).isEqualTo("admin");
    }

    @Test
    void firstMatchingRuleWins() {
        var generalFirst = new RateLimitRules(new RateLimit(null, DEFAULT, List.of(
                new RuleProperties("api", null, "/api/**", 1000, null, null, FailureMode.OPEN),
                new RuleProperties("login", "POST", "/api/login", 5, null, null, FailureMode.CLOSED))));
        // Como num firewall: a regra genérica antes da específica a esconde.
        assertThat(generalFirst.match(HttpMethod.POST, "/api/login").name()).isEqualTo("api");
    }

    @Test
    void refillPerMinuteDefaultsToTheCapacity() {
        var login = rules.match(HttpMethod.POST, "/api/login");
        assertThat(login.capacity()).isEqualTo(5);
        assertThat(login.refillPerSecond()).isEqualTo(5 / 60.0);
        assertThat(login.failureMode()).isEqualTo(FailureMode.CLOSED);
        var admin = rules.match(HttpMethod.GET, "/admin");
        assertThat(admin.refillPerSecond()).isEqualTo(1 / 60.0); // 10 de rajada, 1 por minuto
    }

    @Test
    void invalidRulesAreRejectedAtStartup() {
        assertThatThrownBy(() -> rulesWith(new RuleProperties("x", null, "/x", 0, null, null, FailureMode.OPEN)))
                .hasMessageContaining("capacity");
        assertThatThrownBy(() -> rulesWith(new RuleProperties("x", null, "/x", 5, null, null, null)))
                .hasMessageContaining("failure-mode");
        assertThatThrownBy(() -> rulesWith(new RuleProperties("x", null, "/x", 5, 0.0, null, FailureMode.OPEN)))
                .hasMessageContaining("refill-per-minute");
        assertThatThrownBy(() -> rulesWith(new RuleProperties("Login Rule", null, "/x", 5, null, null, FailureMode.OPEN)))
                .hasMessageContaining("name");
        assertThatThrownBy(() -> rulesWith(new RuleProperties("default", null, "/x", 5, null, null, FailureMode.OPEN)))
                .hasMessageContaining("reservado");
        assertThatThrownBy(() -> rulesWith(
                new RuleProperties("x", null, "/x", 5, null, null, FailureMode.OPEN),
                new RuleProperties("x", null, "/y", 5, null, null, FailureMode.OPEN)))
                .hasMessageContaining("repetido");
        assertThatThrownBy(() -> new RateLimit(null, null, List.of())).hasMessageContaining("default-rule");
    }

    // Etapa 5
    @Test
    void syncDefaultsToEveryRequestAsInStage4() {
        assertThat(rules.match(HttpMethod.POST, "/api/login").sync()).isEqualTo(Sync.EVERY_REQUEST);
        var periodic = rulesWith(new RuleProperties("read", "GET", "/r", 100, null, Sync.PERIODIC, FailureMode.LOCAL));
        assertThat(periodic.match(HttpMethod.GET, "/r").sync()).isEqualTo(Sync.PERIODIC);
    }

    /** O modo de falha local só existe onde há balde local, e o balde local decide de qualquer jeito. */
    @Test
    void localFailureModeGoesWithPeriodicSyncAndOnlyWithIt() {
        assertThatThrownBy(() -> rulesWith(new RuleProperties("x", null, "/x", 5, null, Sync.PERIODIC, FailureMode.OPEN)))
                .hasMessageContaining("local");
        assertThatThrownBy(() -> rulesWith(new RuleProperties("x", null, "/x", 5, null, Sync.PERIODIC, FailureMode.CLOSED)))
                .hasMessageContaining("local");
        assertThatThrownBy(() -> rulesWith(new RuleProperties("x", null, "/x", 5, null, null, FailureMode.LOCAL)))
                .hasMessageContaining("local");
        assertThatThrownBy(() -> rulesWith(new RuleProperties("x", null, "/x", 5, null, Sync.EVERY_REQUEST, FailureMode.LOCAL)))
                .hasMessageContaining("local");
    }

    /** O rules.yml que vai no jar e no compose: as regras do EC (login 5, criar 100, ler 10.000). */
    @Test
    void shippedRulesFileHasTheCourseRules() throws Exception {
        var env = new StandardEnvironment();
        new YamlPropertySourceLoader().load("rules", new ClassPathResource("rules.yml"))
                .forEach(env.getPropertySources()::addFirst);
        var shipped = new RateLimitRules(Binder.get(env).bind("gateway.rate-limit", RateLimit.class).get());

        var login = shipped.match(HttpMethod.POST, "/api/login");
        assertThat(login.capacity()).isEqualTo(5);
        assertThat(login.failureMode()).isEqualTo(FailureMode.CLOSED);
        assertThat(shipped.match(HttpMethod.POST, "/api/links").capacity()).isEqualTo(100);
        assertThat(shipped.match(HttpMethod.GET, "/api/links/abc").capacity()).isEqualTo(10_000);
        // Etapa 5: só a leitura, o limite grande, é decidida no gateway.
        assertThat(login.sync()).isEqualTo(Sync.EVERY_REQUEST);
        assertThat(shipped.match(HttpMethod.POST, "/api/links").sync()).isEqualTo(Sync.EVERY_REQUEST);
        assertThat(shipped.match(HttpMethod.GET, "/api/links/abc").sync()).isEqualTo(Sync.PERIODIC);
        assertThat(shipped.match(HttpMethod.GET, "/api/links/abc").failureMode()).isEqualTo(FailureMode.LOCAL);
        assertThat(shipped.match(HttpMethod.GET, "/qualquer").sync()).isEqualTo(Sync.EVERY_REQUEST);
        assertThat(shipped.match(HttpMethod.GET, "/qualquer").name()).isEqualTo("default");
        assertThat(shipped.match(HttpMethod.GET, "/qualquer").capacity()).isEqualTo(100);
    }

    private String match(HttpMethod method, String path) {
        return rules.match(method, path).name();
    }

    private static RateLimitRules rulesWith(RuleProperties... rules) {
        return new RateLimitRules(new RateLimit(null, DEFAULT, List.of(rules)));
    }
}
