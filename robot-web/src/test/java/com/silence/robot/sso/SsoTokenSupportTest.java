package com.silence.robot.sso;

import com.silence.robot.sso.config.SsoProperties;
import com.silence.robot.sso.filter.SsoRefreshTokenFilter;
import com.silence.robot.sso.store.InMemorySsoStore;
import com.silence.robot.sso.store.SsoStore;
import com.silence.robot.sso.testsupport.SsoTestConfiguration;
import com.silence.robot.sso.web.config.SsoSecurityConfiguration;
import com.silence.robot.sso.web.token.SsoTokenEndpointSuccessHandler;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SsoTokenSupportTest {

    private static final Duration ABSOLUTE_TIMEOUT = Duration.ofHours(24);

    private static final Duration RETENTION_TTL = ABSOLUTE_TIMEOUT.plus(Duration.ofHours(24));

    @Test
    void refreshTokenFilterRegisteredForTokenEndpointAtOrderMinus150() {
        SsoSecurityConfiguration configuration = new SsoSecurityConfiguration();

        FilterRegistrationBean<SsoRefreshTokenFilter> registration = configuration.ssoRefreshTokenFilter(
                new InMemorySsoStore(new SsoProperties()), mock(OAuth2AuthorizationService.class),
                new SsoProperties());

        assertEquals(Set.of("/oauth2/token"), registration.getUrlPatterns());
        assertEquals(-150, registration.getOrder());
        assertInstanceOf(SsoRefreshTokenFilter.class, registration.getFilter());
    }

    @Test
    void replayOfUsedRefreshTokenRevokesAuthorizationAndWritesExactInvalidGrant() throws Exception {
        SsoStore store = new InMemorySsoStore(new SsoProperties());
        store.markRefreshTokenUsed("old-refresh", "auth-1", RETENTION_TTL);
        OAuth2AuthorizationService authorizationService = mock(OAuth2AuthorizationService.class);
        OAuth2Authorization authorization = mock(OAuth2Authorization.class);
        when(authorizationService.findById("auth-1")).thenReturn(authorization);
        SsoRefreshTokenFilter filter =
                new SsoRefreshTokenFilter(store, authorizationService, new SsoProperties());
        MockHttpServletRequest request = refreshTokenRequest("old-refresh");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainInvoked = new AtomicBoolean();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> chainInvoked.set(true));

        assertEquals(400, response.getStatus());
        assertTrue(response.getContentType().startsWith(MediaType.APPLICATION_JSON_VALUE),
                response.getContentType());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertEquals("no-cache", response.getHeader("Pragma"));
        assertEquals("{\"error\":\"invalid_grant\"}", response.getContentAsString());
        verify(authorizationService).remove(authorization);
        assertFalse(chainInvoked.get());
    }

    @Test
    void expiredAuthorizationIsRevokedAndRejectedWithExactInvalidGrant() throws Exception {
        SsoStore store = new InMemorySsoStore(new SsoProperties());
        store.recordAuthorizationIssuedAt("auth-1",
                Instant.now().minus(ABSOLUTE_TIMEOUT).minusSeconds(1), RETENTION_TTL);
        OAuth2AuthorizationService authorizationService = mock(OAuth2AuthorizationService.class);
        OAuth2Authorization authorization = mock(OAuth2Authorization.class);
        when(authorization.getId()).thenReturn("auth-1");
        when(authorizationService.findByToken("refresh-1", OAuth2TokenType.REFRESH_TOKEN))
                .thenReturn(authorization);
        SsoRefreshTokenFilter filter =
                new SsoRefreshTokenFilter(store, authorizationService, new SsoProperties());
        MockHttpServletRequest request = refreshTokenRequest("refresh-1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainInvoked = new AtomicBoolean();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> chainInvoked.set(true));

        assertEquals(400, response.getStatus());
        assertTrue(response.getContentType().startsWith(MediaType.APPLICATION_JSON_VALUE),
                response.getContentType());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertEquals("no-cache", response.getHeader("Pragma"));
        assertEquals("{\"error\":\"invalid_grant\"}", response.getContentAsString());
        verify(authorizationService).remove(authorization);
        assertFalse(chainInvoked.get());
    }

    @Test
    void activeAuthorizationContinuesFilterChain() throws Exception {
        SsoStore store = new InMemorySsoStore(new SsoProperties());
        store.recordAuthorizationIssuedAt("auth-1", Instant.now(), RETENTION_TTL);
        OAuth2AuthorizationService authorizationService = mock(OAuth2AuthorizationService.class);
        OAuth2Authorization authorization = mock(OAuth2Authorization.class);
        when(authorization.getId()).thenReturn("auth-1");
        when(authorizationService.findByToken("refresh-1", OAuth2TokenType.REFRESH_TOKEN))
                .thenReturn(authorization);
        SsoRefreshTokenFilter filter =
                new SsoRefreshTokenFilter(store, authorizationService, new SsoProperties());
        MockHttpServletRequest request = refreshTokenRequest("refresh-1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainInvoked = new AtomicBoolean();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> chainInvoked.set(true));

        assertTrue(chainInvoked.get());
        verify(authorizationService, never()).remove(any());
    }

    @Test
    void unknownRefreshTokenAndOtherRequestsContinueFilterChain() throws Exception {
        SsoStore store = new InMemorySsoStore(new SsoProperties());
        OAuth2AuthorizationService authorizationService = mock(OAuth2AuthorizationService.class);
        when(authorizationService.findByToken(anyString(), any())).thenReturn(null);
        SsoRefreshTokenFilter filter =
                new SsoRefreshTokenFilter(store, authorizationService, new SsoProperties());

        AtomicBoolean refreshChainInvoked = new AtomicBoolean();
        filter.doFilter(refreshTokenRequest("unknown-token"), new MockHttpServletResponse(),
                (servletRequest, servletResponse) -> refreshChainInvoked.set(true));
        assertTrue(refreshChainInvoked.get());

        MockHttpServletRequest authCodeRequest = new MockHttpServletRequest("POST", "/oauth2/token");
        authCodeRequest.setContentType(MediaType.APPLICATION_FORM_URLENCODED_VALUE);
        authCodeRequest.addParameter("grant_type", "authorization_code");
        AtomicBoolean authCodeChainInvoked = new AtomicBoolean();
        filter.doFilter(authCodeRequest, new MockHttpServletResponse(),
                (servletRequest, servletResponse) -> authCodeChainInvoked.set(true));
        assertTrue(authCodeChainInvoked.get());

        MockHttpServletRequest getRequest = new MockHttpServletRequest("GET", "/oauth2/token");
        AtomicBoolean getChainInvoked = new AtomicBoolean();
        filter.doFilter(getRequest, new MockHttpServletResponse(),
                (servletRequest, servletResponse) -> getChainInvoked.set(true));
        assertTrue(getChainInvoked.get());
    }

    @Test
    void refreshGrantRecordsUsedOldTokenAndIssuedAtThenWritesResponse() throws Exception {
        SsoStore store = mock(SsoStore.class);
        OAuth2AuthorizationService authorizationService = mock(OAuth2AuthorizationService.class);
        OAuth2Authorization authorization = mock(OAuth2Authorization.class);
        when(authorization.getId()).thenReturn("auth-1");
        when(authorizationService.findByToken("new-refresh", OAuth2TokenType.REFRESH_TOKEN))
                .thenReturn(authorization);
        SsoProperties properties = new SsoProperties();
        SsoTokenEndpointSuccessHandler handler =
                new SsoTokenEndpointSuccessHandler(store, authorizationService, properties);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/token");
        request.addParameter("refresh_token", "old-refresh");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(request, response, tokenAuthentication("new-refresh"));

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"refresh_token\":\"new-refresh\""),
                response.getContentAsString());
        verify(store).markRefreshTokenUsed("old-refresh", "auth-1", RETENTION_TTL);
        verify(store).recordAuthorizationIssuedAt(eq("auth-1"), any(Instant.class), eq(RETENTION_TTL));
    }

    @Test
    void authorizationCodeGrantRecordsIssuedAtWithoutMarkingUsedToken() throws Exception {
        SsoStore store = mock(SsoStore.class);
        OAuth2AuthorizationService authorizationService = mock(OAuth2AuthorizationService.class);
        OAuth2Authorization authorization = mock(OAuth2Authorization.class);
        when(authorization.getId()).thenReturn("auth-2");
        when(authorizationService.findByToken("new-refresh", OAuth2TokenType.REFRESH_TOKEN))
                .thenReturn(authorization);
        SsoProperties properties = new SsoProperties();
        SsoTokenEndpointSuccessHandler handler =
                new SsoTokenEndpointSuccessHandler(store, authorizationService, properties);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(request, response, tokenAuthentication("new-refresh"));

        assertEquals(200, response.getStatus());
        verify(store, never()).markRefreshTokenUsed(anyString(), anyString(), any());
        verify(store).recordAuthorizationIssuedAt(eq("auth-2"), any(Instant.class), eq(RETENTION_TTL));
    }

    @Test
    void retentionTtlIsDerivedFromConfiguredAbsoluteTimeoutPlusGrace() throws Exception {
        SsoStore store = mock(SsoStore.class);
        OAuth2AuthorizationService authorizationService = mock(OAuth2AuthorizationService.class);
        OAuth2Authorization authorization = mock(OAuth2Authorization.class);
        when(authorization.getId()).thenReturn("auth-3");
        when(authorizationService.findByToken("new-refresh", OAuth2TokenType.REFRESH_TOKEN))
                .thenReturn(authorization);
        SsoProperties properties = new SsoProperties();
        Duration configuredAbsoluteTimeout = Duration.ofHours(2);
        properties.getRefresh().setAbsoluteTimeout(configuredAbsoluteTimeout);
        SsoTokenEndpointSuccessHandler handler =
                new SsoTokenEndpointSuccessHandler(store, authorizationService, properties);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/token");
        request.addParameter("refresh_token", "old-refresh");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(request, response, tokenAuthentication("new-refresh"));

        Duration expectedRetentionTtl = configuredAbsoluteTimeout.plus(Duration.ofHours(24));
        assertTrue(expectedRetentionTtl.compareTo(configuredAbsoluteTimeout) > 0);
        verify(store).markRefreshTokenUsed("old-refresh", "auth-3", expectedRetentionTtl);
        verify(store).recordAuthorizationIssuedAt(eq("auth-3"), any(Instant.class), eq(expectedRetentionTtl));
    }

    @Test
    void retentionTtlOutlivesRegisteredClientRefreshTokenIdleTtl() {
        Duration retentionTtl = new SsoProperties().getRefresh().getAbsoluteTimeout().plus(Duration.ofHours(24));
        Duration refreshTokenIdleTtl = SsoTestConfiguration.TEST_REFRESH_TOKEN_TTL;

        assertTrue(retentionTtl.compareTo(refreshTokenIdleTtl) > 0,
                "retention TTL " + retentionTtl + " must exceed refresh token idle TTL " + refreshTokenIdleTtl);
    }

    @Test
    void responseWithoutRefreshTokenDelegatesWithoutTouchingStoreOrAuthorizationService() throws Exception {
        SsoStore store = mock(SsoStore.class);
        OAuth2AuthorizationService authorizationService = mock(OAuth2AuthorizationService.class);
        SsoProperties properties = new SsoProperties();
        SsoTokenEndpointSuccessHandler handler =
                new SsoTokenEndpointSuccessHandler(store, authorizationService, properties);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(request, response, tokenAuthentication(null));

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"access_token\":\"access-token\""),
                response.getContentAsString());
        verifyNoInteractions(store);
        verifyNoInteractions(authorizationService);
    }

    @Test
    void missingAuthorizationForNewRefreshTokenStillDelegatesResponse() throws Exception {
        SsoStore store = mock(SsoStore.class);
        OAuth2AuthorizationService authorizationService = mock(OAuth2AuthorizationService.class);
        when(authorizationService.findByToken(eq("new-refresh"), eq(OAuth2TokenType.REFRESH_TOKEN)))
                .thenReturn(null);
        SsoProperties properties = new SsoProperties();
        SsoTokenEndpointSuccessHandler handler =
                new SsoTokenEndpointSuccessHandler(store, authorizationService, properties);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/token");
        request.addParameter("refresh_token", "old-refresh");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(request, response, tokenAuthentication("new-refresh"));

        assertEquals(200, response.getStatus());
        verifyNoInteractions(store);
    }

    private static MockHttpServletRequest refreshTokenRequest(String refreshToken) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/token");
        request.setContentType(MediaType.APPLICATION_FORM_URLENCODED_VALUE);
        request.addParameter("grant_type", "refresh_token");
        request.addParameter("refresh_token", refreshToken);
        return request;
    }

    private static OAuth2AccessTokenAuthenticationToken tokenAuthentication(String refreshToken) {
        RegisteredClient client = RegisteredClient.withId("registered-client-id")
                .clientId("test-client")
                .clientSecret("test-secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .redirectUri("http://localhost:18002/callback")
                .scope("openid")
                .build();
        Instant now = Instant.now();
        OAuth2AccessToken accessToken = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                "access-token", now, now.plusSeconds(900), Set.of("openid"));
        OAuth2RefreshToken refresh = refreshToken == null ? null
                : new OAuth2RefreshToken(refreshToken, now);
        return new OAuth2AccessTokenAuthenticationToken(client,
                new UsernamePasswordAuthenticationToken("admin", "n/a"), accessToken, refresh, Map.of());
    }
}
