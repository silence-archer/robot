package com.silence.robot.sso.logout;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.silence.robot.sso.client.SsoClientDirectory;
import com.silence.robot.sso.client.SsoClientSettings;
import com.silence.robot.sso.config.SsoKeyConfiguration;
import com.silence.robot.sso.config.SsoProperties;
import com.silence.robot.sso.store.SsoStore;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SsoLogoutServiceTest {

    private static final String ISSUER = "http://localhost:18002";

    private static final String BACKCHANNEL_LOGOUT_EVENT =
            "http://schemas.openid.net/event/backchannel-logout";

    private final SsoStore store = mock(SsoStore.class);

    private final OAuth2AuthorizationService authorizationService = mock(OAuth2AuthorizationService.class);

    private final SsoClientDirectory clientDirectory = mock(SsoClientDirectory.class);

    private final RecordingHttpClient httpClient = new RecordingHttpClient();

    private final SsoProperties properties = testProperties();

    private final SsoKeyConfiguration keyConfiguration = new SsoKeyConfiguration();

    private final JWKSource<SecurityContext> jwkSource = keyConfiguration.jwkSource(properties);

    private final JwtEncoder encoder = keyConfiguration.jwtEncoder(jwkSource);

    private final JwtDecoder decoder = keyConfiguration.jwtDecoder(jwkSource);

    private final SsoLogoutTokenFactory tokenFactory = new SsoLogoutTokenFactory(encoder, properties);

    private final Executor directExecutor = Runnable::run;

    private SsoLogoutService service() {
        return service(httpClient);
    }

    private SsoLogoutService service(SsoLogoutHttpClient logoutHttpClient) {
        return new SsoLogoutService(store, authorizationService, clientDirectory, tokenFactory, logoutHttpClient,
                properties, directExecutor);
    }

    @Test
    void revokesSessionAuthorizationsDeletesStoreDataAndSendsTokenToEachSessionClient() throws Exception {
        RegisteredClient clientA = registeredClient("client-a", "http://localhost:9001/backchannel-a");
        RegisteredClient clientB = registeredClient("client-b", "http://localhost:9001/backchannel-b");
        OAuth2Authorization authorization1 = mock(OAuth2Authorization.class);
        OAuth2Authorization authorization2 = mock(OAuth2Authorization.class);
        when(store.findSessionAuthorizations("sid-1")).thenReturn(Set.of("auth-1", "auth-2"));
        when(authorizationService.findById("auth-1")).thenReturn(authorization1);
        when(authorizationService.findById("auth-2")).thenReturn(authorization2);
        when(store.findSessionClients("sid-1")).thenReturn(Set.of("client-a", "client-b"));
        when(clientDirectory.findByClientId("client-a")).thenReturn(Optional.of(clientA));
        when(clientDirectory.findByClientId("client-b")).thenReturn(Optional.of(clientB));

        service().logout("sid-1", "100000");

        verify(authorizationService).remove(authorization1);
        verify(authorizationService).remove(authorization2);
        verify(store).deleteSessionData("sid-1");
        assertEquals(2, httpClient.sent.size());
        Map<String, String> tokenByUri = httpClient.tokensByUri();
        assertToken(tokenByUri.get("http://localhost:9001/backchannel-a"), "client-a", "sid-1");
        assertToken(tokenByUri.get("http://localhost:9001/backchannel-b"), "client-b", "sid-1");
    }

    @Test
    void broadcastsToAllClientsWithBackchannelUriWhenSessionClientsEmpty() throws Exception {
        RegisteredClient clientA = registeredClient("client-a", "http://localhost:9001/backchannel-a");
        RegisteredClient clientWithoutUri = registeredClient("client-no-uri", null);
        RegisteredClient clientB = registeredClient("client-b", "http://localhost:9001/backchannel-b");
        when(store.findSessionAuthorizations("sid-2")).thenReturn(Set.of());
        when(store.findSessionClients("sid-2")).thenReturn(Set.of());
        when(clientDirectory.findAll()).thenReturn(List.of(clientA, clientWithoutUri, clientB));

        service().logout("sid-2", "100000");

        verify(store).deleteSessionData("sid-2");
        assertEquals(2, httpClient.sent.size());
        assertEquals(Set.of("http://localhost:9001/backchannel-a", "http://localhost:9001/backchannel-b"),
                httpClient.sentUris());
        Map<String, String> tokenByUri = httpClient.tokensByUri();
        assertToken(tokenByUri.get("http://localhost:9001/backchannel-a"), "client-a", "sid-2");
        assertToken(tokenByUri.get("http://localhost:9001/backchannel-b"), "client-b", "sid-2");
    }

    @Test
    void failingTargetDoesNotInterruptOtherNotificationsOrThrow() throws Exception {
        RegisteredClient clientA = registeredClient("client-a", "http://localhost:9001/backchannel-a");
        RegisteredClient clientB = registeredClient("client-b", "http://localhost:9001/backchannel-b");
        when(store.findSessionAuthorizations("sid-3")).thenReturn(Set.of());
        when(store.findSessionClients("sid-3")).thenReturn(Set.of("client-a", "client-b"));
        when(clientDirectory.findByClientId("client-a")).thenReturn(Optional.of(clientA));
        when(clientDirectory.findByClientId("client-b")).thenReturn(Optional.of(clientB));
        httpClient.failingUris.add("http://localhost:9001/backchannel-a");

        assertDoesNotThrow(() -> service().logout("sid-3", "100000"));

        assertEquals(2, httpClient.sent.size());
        assertEquals(Set.of("http://localhost:9001/backchannel-a", "http://localhost:9001/backchannel-b"),
                httpClient.sentUris());
        verify(store).deleteSessionData("sid-3");
    }

    @Test
    void deletesSessionDataAfterCollectingTargetsAndBeforeNotificationsSkippingClientsWithoutUri() throws Exception {
        RegisteredClient clientA = registeredClient("client-a", "http://localhost:9001/backchannel-a");
        RegisteredClient clientWithoutUri = registeredClient("client-no-uri", null);
        RegisteredClient clientB = registeredClient("client-b", "http://localhost:9001/backchannel-b");
        OAuth2Authorization authorization = mock(OAuth2Authorization.class);
        when(store.findSessionAuthorizations("sid-4")).thenReturn(Set.of("auth-4"));
        when(authorizationService.findById("auth-4")).thenReturn(authorization);
        when(store.findSessionClients("sid-4"))
                .thenReturn(new LinkedHashSet<>(List.of("client-a", "client-no-uri", "client-b")));
        when(clientDirectory.findByClientId("client-a")).thenReturn(Optional.of(clientA));
        when(clientDirectory.findByClientId("client-no-uri")).thenReturn(Optional.of(clientWithoutUri));
        when(clientDirectory.findByClientId("client-b")).thenReturn(Optional.of(clientB));
        SsoLogoutHttpClient httpClientMock = mock(SsoLogoutHttpClient.class);

        service(httpClientMock).logout("sid-4", "100000");

        InOrder order = inOrder(store, authorizationService, clientDirectory, httpClientMock);
        order.verify(store).findSessionAuthorizations("sid-4");
        order.verify(authorizationService).findById("auth-4");
        order.verify(authorizationService).remove(authorization);
        order.verify(store).findSessionClients("sid-4");
        order.verify(clientDirectory).findByClientId("client-a");
        order.verify(clientDirectory).findByClientId("client-no-uri");
        order.verify(clientDirectory).findByClientId("client-b");
        order.verify(store).deleteSessionData("sid-4");
        order.verify(httpClientMock).postLogoutToken(eq("http://localhost:9001/backchannel-a"), anyString());
        order.verify(httpClientMock).postLogoutToken(eq("http://localhost:9001/backchannel-b"), anyString());
        verify(httpClientMock, times(2)).postLogoutToken(anyString(), anyString());
    }

    @Test
    void deletesSessionDataEvenWhenNotificationFails() throws Exception {
        RegisteredClient clientA = registeredClient("client-a", "http://localhost:9001/backchannel-a");
        OAuth2Authorization authorization = mock(OAuth2Authorization.class);
        when(store.findSessionAuthorizations("sid-5")).thenReturn(Set.of("auth-5"));
        when(authorizationService.findById("auth-5")).thenReturn(authorization);
        when(store.findSessionClients("sid-5")).thenReturn(Set.of("client-a"));
        when(clientDirectory.findByClientId("client-a")).thenReturn(Optional.of(clientA));
        SsoLogoutHttpClient failingHttpClient = mock(SsoLogoutHttpClient.class);
        doThrow(new IOException("simulated failure")).when(failingHttpClient)
                .postLogoutToken(anyString(), anyString());

        assertDoesNotThrow(() -> service(failingHttpClient).logout("sid-5", "100000"));

        InOrder order = inOrder(store, failingHttpClient);
        order.verify(store).findSessionAuthorizations("sid-5");
        order.verify(store).findSessionClients("sid-5");
        order.verify(store).deleteSessionData("sid-5");
        order.verify(failingHttpClient).postLogoutToken(eq("http://localhost:9001/backchannel-a"), anyString());
        verify(authorizationService).remove(authorization);
    }

    @Test
    void nullSidAndRepeatedLogoutDoNotThrow() {
        assertDoesNotThrow(() -> service().logout(null, null));
        verifyNoInteractions(authorizationService);
        verify(store, never()).deleteSessionData(null);
        assertTrue(httpClient.sent.isEmpty());

        when(store.findSessionAuthorizations("sid-repeat")).thenReturn(Set.of());
        when(store.findSessionClients("sid-repeat")).thenReturn(Set.of());
        when(clientDirectory.findAll()).thenReturn(List.of());
        assertDoesNotThrow(() -> service().logout("sid-repeat", "100000"));
        assertDoesNotThrow(() -> service().logout("sid-repeat", "100000"));
        verify(store, org.mockito.Mockito.times(2)).deleteSessionData("sid-repeat");
    }

    @Test
    void unknownSidWithUnknownAuthorizationDoesNotFail() {
        when(store.findSessionAuthorizations("unknown-sid")).thenReturn(Set.of("missing-auth"));
        when(authorizationService.findById("missing-auth")).thenReturn(null);
        when(store.findSessionClients("unknown-sid")).thenReturn(Set.of());
        when(clientDirectory.findAll()).thenReturn(List.of());

        assertDoesNotThrow(() -> service().logout("unknown-sid", "100000"));

        verify(authorizationService, never()).remove(org.mockito.ArgumentMatchers.any());
        verify(store).deleteSessionData("unknown-sid");
    }

    private void assertToken(String tokenValue, String expectedClientId, String expectedSid) {
        assertNotNull(tokenValue);
        Jwt jwt = decoder.decode(tokenValue);
        assertEquals(ISSUER, jwt.getClaimAsString("iss"));
        assertEquals(List.of(expectedClientId), jwt.getAudience());
        assertEquals("100000", jwt.getSubject());
        assertEquals(expectedSid, jwt.getClaimAsString("sid"));
        Map<String, Object> events = jwt.getClaim("events");
        assertNotNull(events);
        assertTrue(events.containsKey(BACKCHANNEL_LOGOUT_EVENT), events.toString());
        assertFalse(jwt.getClaims().containsKey("nonce"));
    }

    private static RegisteredClient registeredClient(String clientId, String backchannelUri) {
        RegisteredClient.Builder builder = RegisteredClient.withId("id-" + clientId)
                .clientId(clientId)
                .clientSecret("secret")
                .clientAuthenticationMethod(
                        org.springframework.security.oauth2.core.ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(
                        org.springframework.security.oauth2.core.AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("http://localhost:9001/callback");
        Map<String, Object> settings = new HashMap<>();
        settings.put("settings.client.require-proof-key", true);
        settings.put("settings.client.require-authorization-consent", false);
        if (backchannelUri != null) {
            settings.put(SsoClientSettings.BACKCHANNEL_LOGOUT_URI, backchannelUri);
        }
        return builder.clientSettings(ClientSettings.withSettings(settings).build()).build();
    }

    private static SsoProperties testProperties() {
        SsoProperties properties = new SsoProperties();
        properties.setIssuer(ISSUER);
        properties.getKey().setKeyId("sso-key-1");
        properties.getKey().setPrivateKeyPath(resourcePath("sso/test-private.pem"));
        properties.getKey().setPublicKeyPath(resourcePath("sso/test-public.pem"));
        return properties;
    }

    private static String resourcePath(String name) {
        try {
            return Path.of(SsoLogoutServiceTest.class.getClassLoader().getResource(name).toURI()).toString();
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Failed to resolve test resource: " + name, e);
        }
    }

    private static final class RecordingHttpClient implements SsoLogoutHttpClient {

        private final List<SentNotification> sent = Collections.synchronizedList(new ArrayList<>());

        private final Set<String> failingUris = Collections.synchronizedSet(new java.util.HashSet<>());

        @Override
        public void postLogoutToken(String uri, String logoutToken) throws IOException {
            sent.add(new SentNotification(uri, logoutToken));
            if (failingUris.contains(uri)) {
                throw new IOException("simulated failure for " + uri);
            }
        }

        private Set<String> sentUris() {
            Set<String> uris = new java.util.HashSet<>();
            for (SentNotification notification : sent) {
                uris.add(notification.uri());
            }
            return uris;
        }

        private Map<String, String> tokensByUri() {
            Map<String, String> tokens = new HashMap<>();
            for (SentNotification notification : sent) {
                tokens.put(notification.uri(), notification.token());
            }
            return tokens;
        }
    }

    private record SentNotification(String uri, String token) {
    }
}
