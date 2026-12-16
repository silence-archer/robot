package com.silence.robot.sso.filter;

import com.silence.robot.sso.config.SsoProperties;
import com.silence.robot.sso.web.SsoConstants;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SsoSessionExpiryFilterTest {

    private final SsoProperties properties = new SsoProperties();

    private final SsoSessionExpiryFilter filter = new SsoSessionExpiryFilter(properties);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void sessionWithinAbsoluteTimeoutIsNotInvalidatedAndChainContinues() throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SsoConstants.LOGIN_TIME_ATTRIBUTE, Instant.now().minus(Duration.ofHours(23)));
        MockHttpServletRequest request = requestWithSession(session);
        AtomicBoolean chainInvoked = new AtomicBoolean();

        filter.doFilter(request, new MockHttpServletResponse(), trackingChain(chainInvoked));

        assertFalse(session.isInvalid());
        assertTrue(chainInvoked.get());
    }

    @Test
    void sessionOlderThanAbsoluteTimeoutIsInvalidatedAndSecurityContextCleared() throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SsoConstants.LOGIN_TIME_ATTRIBUTE, Instant.now().minus(Duration.ofHours(25)));
        MockHttpServletRequest request = requestWithSession(session);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("admin", "n/a", List.of()));
        AtomicBoolean chainInvoked = new AtomicBoolean();

        filter.doFilter(request, new MockHttpServletResponse(), trackingChain(chainInvoked));

        assertTrue(session.isInvalid());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertTrue(chainInvoked.get());
    }

    @Test
    void numericLoginTimeOlderThanAbsoluteTimeoutIsInvalidated() throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SsoConstants.LOGIN_TIME_ATTRIBUTE,
                System.currentTimeMillis() - Duration.ofHours(25).toMillis());
        MockHttpServletRequest request = requestWithSession(session);
        AtomicBoolean chainInvoked = new AtomicBoolean();

        filter.doFilter(request, new MockHttpServletResponse(), trackingChain(chainInvoked));

        assertTrue(session.isInvalid());
        assertTrue(chainInvoked.get());
    }

    @Test
    void requestWithoutSessionContinuesChainWithoutError() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sso/login");
        AtomicBoolean chainInvoked = new AtomicBoolean();

        filter.doFilter(request, new MockHttpServletResponse(), trackingChain(chainInvoked));

        assertTrue(chainInvoked.get());
    }

    @Test
    void sessionWithoutLoginTimeContinuesChainWithoutInvalidation() throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("other", "value");
        MockHttpServletRequest request = requestWithSession(session);
        AtomicBoolean chainInvoked = new AtomicBoolean();

        filter.doFilter(request, new MockHttpServletResponse(), trackingChain(chainInvoked));

        assertFalse(session.isInvalid());
        assertTrue(chainInvoked.get());
    }

    private static MockHttpServletRequest requestWithSession(MockHttpSession session) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sso/login");
        request.setSession(session);
        return request;
    }

    private static FilterChain trackingChain(AtomicBoolean chainInvoked) {
        return (request, response) -> chainInvoked.set(true);
    }
}
