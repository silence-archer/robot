package com.silence.robot.sso.web;

import com.silence.robot.filter.MyFilter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class MyFilterCorsTest {

    private static final String EVIL_ORIGIN = "https://evil.example";

    @Test
    void nonSsoPathReflectsOriginWithCredentials() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/protected");
        request.addHeader("Origin", EVIL_ORIGIN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        new MyFilter().doFilter(request, response, chain);

        assertEquals(EVIL_ORIGIN, response.getHeader("Access-Control-Allow-Origin"));
        assertEquals("true", response.getHeader("Access-Control-Allow-Credentials"));
    }

    @Test
    void ssoPathGetsNoCorsHeaders() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/oauth2/authorize");
        request.addHeader("Origin", EVIL_ORIGIN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        new MyFilter().doFilter(request, response, chain);

        assertNull(response.getHeader("Access-Control-Allow-Origin"));
        assertNull(response.getHeader("Access-Control-Allow-Credentials"));
    }

    @Test
    void publicMetadataPathAllowsAnyOriginWithoutCredentials() throws Exception {
        for (String uri : new String[]{"/.well-known/openid-configuration", "/oauth2/jwks"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
            request.addHeader("Origin", EVIL_ORIGIN);
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();

            new MyFilter().doFilter(request, response, chain);

            assertEquals("*", response.getHeader("Access-Control-Allow-Origin"));
            assertEquals("GET, OPTIONS", response.getHeader("Access-Control-Allow-Methods"));
            assertNull(response.getHeader("Access-Control-Allow-Credentials"));
        }
    }

    @Test
    void ssoOptionsRequestReturnsForbiddenWithoutCorsHeaders() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("OPTIONS", "/oauth2/authorize");
        request.addHeader("Origin", EVIL_ORIGIN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        new MyFilter().doFilter(request, response, chain);

        assertEquals(403, response.getStatus());
        assertNull(response.getHeader("Access-Control-Allow-Origin"));
        assertNull(response.getHeader("Access-Control-Allow-Credentials"));
        assertNull(chain.getRequest());
    }
}
