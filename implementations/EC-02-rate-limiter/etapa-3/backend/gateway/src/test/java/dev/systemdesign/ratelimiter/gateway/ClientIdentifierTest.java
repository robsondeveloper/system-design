package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** RF-02: por conta quando há X-User-Id, por IP quando não há; X-Forwarded-For só de proxy confiável. */
class ClientIdentifierTest {

    // Sem proxy confiável: o gateway é a borda (Etapas 1 e 2).
    final ClientIdentifier edge = new ClientIdentifier(List.of());
    // Atrás do nginx (10.202.3.10), como no docker-compose.yml.
    final ClientIdentifier behindLb = new ClientIdentifier(List.of("10.202.3.10"));

    @Test
    void loggedUserIsIdentifiedByAccount() {
        var request = request("10.0.0.1");
        request.addHeader("X-User-Id", "alice");
        assertThat(edge.identify(request)).isEqualTo("user:alice");
    }

    @Test
    void anonymousIsIdentifiedByIp() {
        assertThat(edge.identify(request("10.0.0.1"))).isEqualTo("ip:10.0.0.1");
        assertThat(edge.identify(request("10.0.0.2"))).isEqualTo("ip:10.0.0.2");
    }

    @Test
    void blankUserIdCountsAsAnonymous() {
        var request = request("10.0.0.1");
        request.addHeader("X-User-Id", "  ");
        assertThat(edge.identify(request)).isEqualTo("ip:10.0.0.1");
    }

    @Test
    void userAndIpNeverShareACounter() {
        var user = request("10.0.0.9");
        user.addHeader("X-User-Id", "10.0.0.1");
        assertThat(edge.identify(user)).isNotEqualTo(edge.identify(request("10.0.0.1")));
    }

    @Test
    void xForwardedForFromAnUntrustedConnectionIsIgnored() {
        var request = request("10.0.0.1");
        request.addHeader("X-Forwarded-For", "1.2.3.4");
        assertThat(edge.identify(request)).isEqualTo("ip:10.0.0.1");
        assertThat(behindLb.identify(request)).isEqualTo("ip:10.0.0.1"); // 10.0.0.1 não é o nginx
    }

    /** Sem ler o header, todos os anônimos atrás do nginx dividiriam o contador do IP dele. */
    @Test
    void behindTheLoadBalancerTheClientIpComesFromXForwardedFor() {
        var request = request("10.202.3.10");
        request.addHeader("X-Forwarded-For", "203.0.113.7");
        assertThat(behindLb.identify(request)).isEqualTo("ip:203.0.113.7");
        assertThat(edge.identify(request)).isEqualTo("ip:10.202.3.10"); // o problema, sem a config
    }

    /**
     * Um proxy que acrescenta ao header (em vez de substituir) entrega "o que o cliente mandou,
     * IP real". Lendo da direita, o primeiro não confiável é o cliente; o forjado à esquerda fica fora.
     */
    @Test
    void forgedEntriesLeftOfTheRealClientAreIgnored() {
        var request = request("10.202.3.10");
        request.addHeader("X-Forwarded-For", "6.6.6.6, 203.0.113.7");
        assertThat(behindLb.clientIp(request)).isEqualTo("203.0.113.7");
    }

    @Test
    void chainsOfTrustedProxiesAreSkipped() {
        var twoHops = new ClientIdentifier(List.of("10.202.3.0/24", "192.168.0.0/16"));
        var request = request("10.202.3.10");
        request.addHeader("X-Forwarded-For", "203.0.113.7, 192.168.1.20");
        assertThat(twoHops.clientIp(request)).isEqualTo("203.0.113.7");
    }

    @Test
    void garbageInTheHeaderFallsBackToTheLastTrustedHop() {
        var request = request("10.202.3.10");
        request.addHeader("X-Forwarded-For", "evil.example.com");
        assertThat(behindLb.clientIp(request)).isEqualTo("10.202.3.10");
    }

    @Test
    void ipv6IsNormalized() {
        assertThat(edge.clientIp(request("0:0:0:0:0:0:0:1"))).isEqualTo(edge.clientIp(request("::1")));
    }

    @Test
    void cidrRanges() {
        var range = ClientIdentifier.IpRange.parse("10.202.3.0/24");
        assertThat(range.contains(java.net.InetAddress.ofLiteral("10.202.3.255"))).isTrue();
        assertThat(range.contains(java.net.InetAddress.ofLiteral("10.202.4.1"))).isFalse();
        assertThat(range.contains(java.net.InetAddress.ofLiteral("::1"))).isFalse();
        assertThatThrownBy(() -> ClientIdentifier.IpRange.parse("10.0.0.0/33")).isInstanceOf(IllegalArgumentException.class);
    }

    private static MockHttpServletRequest request(String remoteAddr) {
        var request = new MockHttpServletRequest("GET", "/api/links/abc");
        request.setRemoteAddr(remoteAddr);
        return request;
    }
}
