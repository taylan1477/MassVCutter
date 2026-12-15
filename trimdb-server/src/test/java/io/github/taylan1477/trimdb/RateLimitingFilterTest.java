package io.github.taylan1477.trimdb;

import io.github.taylan1477.trimdb.security.RateLimitingFilter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

class RateLimitingFilterTest {

    @Test
    void blocksRequestsExceedingLimitAndReturnsRetryAfter() throws Exception {
        RateLimitingFilter filter = new RateLimitingFilter(true, 3, 2);

        for (int i = 0; i < 3; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/recipes");
            req.setRemoteAddr("10.0.0.1");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }

        MockHttpServletRequest blockedReq = new MockHttpServletRequest("GET", "/api/recipes");
        blockedReq.setRemoteAddr("10.0.0.1");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, new MockFilterChain());

        assertEquals(429, blockedRes.getStatus());
        assertNotNull(blockedRes.getHeader("Retry-After"));
        assertTrue(blockedRes.getContentAsString().contains("RATE_LIMITED"));
    }

    @Test
    void enforcesStricterWriteLimitAndExemptsHealthEndpoint() throws Exception {
        RateLimitingFilter filter = new RateLimitingFilter(true, 10, 1);

        MockHttpServletRequest firstWrite = new MockHttpServletRequest("POST", "/api/recipes");
        firstWrite.setRemoteAddr("10.0.0.2");
        MockHttpServletResponse firstRes = new MockHttpServletResponse();
        filter.doFilter(firstWrite, firstRes, new MockFilterChain());
        assertEquals(200, firstRes.getStatus());

        MockHttpServletRequest secondWrite = new MockHttpServletRequest("POST", "/api/recipes");
        secondWrite.setRemoteAddr("10.0.0.2");
        MockHttpServletResponse secondRes = new MockHttpServletResponse();
        filter.doFilter(secondWrite, secondRes, new MockFilterChain());
        assertEquals(429, secondRes.getStatus());

        for (int i = 0; i < 5; i++) {
            MockHttpServletRequest healthReq = new MockHttpServletRequest("GET", "/api/health");
            healthReq.setRemoteAddr("10.0.0.2");
            MockHttpServletResponse healthRes = new MockHttpServletResponse();
            filter.doFilter(healthReq, healthRes, new MockFilterChain());
            assertEquals(200, healthRes.getStatus());
        }
    }

    @Test
    void ignoresSpoofedXForwardedForWhenTrustProxyIsFalse() throws Exception {
        RateLimitingFilter filter = new RateLimitingFilter(true, 2, 2, false);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/recipes");
            req.setRemoteAddr("10.0.0.99");
            req.addHeader("X-Forwarded-For", "1.2.3." + i);
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }

        MockHttpServletRequest third = new MockHttpServletRequest("GET", "/api/recipes");
        third.setRemoteAddr("10.0.0.99");
        third.addHeader("X-Forwarded-For", "9.9.9.9");
        MockHttpServletResponse thirdRes = new MockHttpServletResponse();
        filter.doFilter(third, thirdRes, new MockFilterChain());
        assertEquals(429, thirdRes.getStatus());
    }

    @Test
    void usesRightmostForwardedIpWhenTrustProxyIsTrue() throws Exception {
        RateLimitingFilter filter = new RateLimitingFilter(true, 2, 2, true);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/recipes");
            req.setRemoteAddr("127.0.0.1");
            req.addHeader("X-Forwarded-For", "203.0.113." + i + ", 198.51.100.77");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }

        MockHttpServletRequest third = new MockHttpServletRequest("GET", "/api/recipes");
        third.setRemoteAddr("127.0.0.1");
        third.addHeader("X-Forwarded-For", "192.0.2.99, 198.51.100.77");
        MockHttpServletResponse thirdRes = new MockHttpServletResponse();
        filter.doFilter(third, thirdRes, new MockFilterChain());
        assertEquals(429, thirdRes.getStatus());
    }
}
