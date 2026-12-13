package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** RF-02: por conta quando há X-User-Id, por IP quando não há. */
class ClientIdentifierTest {

    @Test
    void loggedUserIsIdentifiedByAccount() {
        var request = request("10.0.0.1");
        request.addHeader("X-User-Id", "alice");
        assertThat(ClientIdentifier.identify(request)).isEqualTo("user:alice");
    }

    @Test
    void anonymousIsIdentifiedByIp() {
        assertThat(ClientIdentifier.identify(request("10.0.0.1"))).isEqualTo("ip:10.0.0.1");
        assertThat(ClientIdentifier.identify(request("10.0.0.2"))).isEqualTo("ip:10.0.0.2");
    }

    @Test
    void blankUserIdCountsAsAnonymous() {
        var request = request("10.0.0.1");
        request.addHeader("X-User-Id", "  ");
        assertThat(ClientIdentifier.identify(request)).isEqualTo("ip:10.0.0.1");
    }

    @Test
    void xForwardedForFromTheClientIsIgnored() {
        var request = request("10.0.0.1");
        request.addHeader("X-Forwarded-For", "1.2.3.4");
        assertThat(ClientIdentifier.identify(request)).isEqualTo("ip:10.0.0.1");
    }

    @Test
    void userAndIpNeverShareACounter() {
        var user = request("10.0.0.9");
        user.addHeader("X-User-Id", "10.0.0.1");
        assertThat(ClientIdentifier.identify(user)).isNotEqualTo(ClientIdentifier.identify(request("10.0.0.1")));
    }

    private static MockHttpServletRequest request(String remoteAddr) {
        var request = new MockHttpServletRequest("GET", "/api/links/abc");
        request.setRemoteAddr(remoteAddr);
        return request;
    }
}
