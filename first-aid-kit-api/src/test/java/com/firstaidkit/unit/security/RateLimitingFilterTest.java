package com.firstaidkit.unit.security;

import com.firstaidkit.infrastructure.security.RateLimitingFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitingFilterTest {

    private RateLimitingFilter filter;

    @BeforeEach
    void setUp() {
        filter = new RateLimitingFilter();
        ReflectionTestUtils.setField(filter, "requestsPerMinute", 3);
        ReflectionTestUtils.setField(filter, "rateLimitEnabled", true);
    }

    /**
     * The key used to be the first X-Forwarded-For value, which the client writes itself: a new value
     * per request meant a fresh bucket per request and no limit on login at all.
     */
    @Test
    void shouldNotLetAForgedForwardedForHeaderOpenAFreshBucket() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(login("203.0.113.7", "10.0.0." + i).getStatus()).isEqualTo(200);
        }

        assertThat(login("203.0.113.7", "10.0.0.99").getStatus()).isEqualTo(429);
    }

    /** One IPv6 household owns a whole /64: a new address from it is the same visitor. */
    @Test
    void shouldCountAnIpv6HouseholdAsOneClient() throws Exception {
        for (int i = 1; i <= 3; i++) {
            login("2a02:1234:abcd:1::" + i, null);
        }

        assertThat(login("2a02:1234:abcd:1::99", null).getStatus()).isEqualTo(429);
        assertThat(login("2a02:1234:abcd:2::1", null).getStatus()).isEqualTo(200);
    }

    @Test
    void shouldKeepSeparateBucketsForSeparateClients() throws Exception {
        for (int i = 0; i < 3; i++) {
            login("203.0.113.7", null);
        }

        assertThat(login("198.51.100.4", null).getStatus()).isEqualTo(200);
    }

    /** Matching the raw URI let a percent-encoded path reach login while counting nothing. */
    @Test
    void shouldCountAnEncodedPathAgainstTheEndpointItRoutesTo() throws Exception {
        for (int i = 0; i < 3; i++) {
            login("203.0.113.7", null);
        }

        MockHttpServletRequest encoded = request("/api/auth/%6Cogin", "203.0.113.7", null);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(encoded, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(429);
    }

    @Test
    void shouldLimitTokenRefreshToo() throws Exception {
        for (int i = 0; i < 3; i++) {
            send("/api/auth/refresh", "203.0.113.7");
        }

        assertThat(send("/api/auth/refresh", "203.0.113.7").getStatus()).isEqualTo(429);
    }

    @Test
    void shouldLeaveOtherEndpointsAlone() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(send("/api/drugs/search", "203.0.113.7").getStatus()).isEqualTo(200);
        }
    }

    private MockHttpServletResponse login(String cfIp, String forwardedFor) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request("/api/auth/login", cfIp, forwardedFor), response, new MockFilterChain());
        return response;
    }

    private MockHttpServletResponse send(String uri, String cfIp) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request(uri, cfIp, null), response, new MockFilterChain());
        return response;
    }

    private static MockHttpServletRequest request(String uri, String cfIp, String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setRemoteAddr("172.18.0.5");
        request.addHeader("CF-Connecting-IP", cfIp);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return request;
    }
}
