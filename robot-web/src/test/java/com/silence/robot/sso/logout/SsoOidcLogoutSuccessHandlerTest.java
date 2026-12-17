package com.silence.robot.sso.logout;

import com.silence.robot.sso.web.logout.SsoOidcLogoutSuccessHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcLogoutAuthenticationToken;
import org.springframework.security.web.authentication.logout.LogoutHandler;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class SsoOidcLogoutSuccessHandlerTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " ")
    void missingOrBlankPostLogoutRedirectUriRunsLogoutHandlerAndRedirectsToLoginCompletion(String uri)
            throws Exception {
        LogoutHandler logoutHandler = mock(LogoutHandler.class);
        SsoOidcLogoutSuccessHandler handler = new SsoOidcLogoutSuccessHandler(logoutHandler);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/connect/logout");
        MockHttpServletResponse response = new MockHttpServletResponse();
        OidcLogoutAuthenticationToken authentication = logoutAuthentication(uri, "state-1");

        handler.onAuthenticationSuccess(request, response, authentication);

        verify(logoutHandler).logout(request, response, authentication);
        assertEquals(302, response.getStatus());
        assertEquals("/sso/login?logout=1", response.getRedirectedUrl());
    }

    @Test
    void postLogoutRedirectUriPresentDelegatesToSasHandlerWithLogoutAndStateRedirect() throws Exception {
        LogoutHandler logoutHandler = mock(LogoutHandler.class);
        SsoOidcLogoutSuccessHandler handler = new SsoOidcLogoutSuccessHandler(logoutHandler);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/connect/logout");
        MockHttpServletResponse response = new MockHttpServletResponse();
        OidcLogoutAuthenticationToken authentication =
                logoutAuthentication("https://app.example.com/logged-out", "state-2");

        handler.onAuthenticationSuccess(request, response, authentication);

        verify(logoutHandler).logout(request, response, authentication);
        assertEquals(302, response.getStatus());
        assertEquals("https://app.example.com/logged-out?state=state-2", response.getRedirectedUrl());
    }

    private static OidcLogoutAuthenticationToken logoutAuthentication(String postLogoutRedirectUri, String state) {
        OidcIdToken idToken = OidcIdToken.withTokenValue("id-token")
                .claim("sub", "100000")
                .claim("sid", "sid-1")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        Authentication principal = new UsernamePasswordAuthenticationToken("admin", "n/a");
        return new OidcLogoutAuthenticationToken(idToken, principal, "sid-1", "test-client",
                postLogoutRedirectUri, state);
    }
}
