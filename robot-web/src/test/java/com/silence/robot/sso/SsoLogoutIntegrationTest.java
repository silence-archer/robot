package com.silence.robot.sso;

import com.silence.robot.sso.client.SsoClientSettings;
import com.silence.robot.sso.logout.SsoSessionIdHasher;
import com.silence.robot.sso.testsupport.SsoTestBackchannelReceiver;
import com.silence.robot.sso.testsupport.SsoTestClient;
import com.silence.robot.sso.testsupport.SsoTestConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.silence.robot.sso.SsoRefreshTestSupport.ISSUER;
import static com.silence.robot.sso.SsoRefreshTestSupport.JSON;
import static com.silence.robot.sso.SsoRefreshTestSupport.encode;
import static com.silence.robot.sso.SsoRefreshTestSupport.location;
import static com.silence.robot.sso.SsoRefreshTestSupport.redirectPath;
import static com.silence.robot.sso.SsoRefreshTestSupport.requestRefreshToken;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(classes = SsoTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "silence.sso.session-store=memory",
                "silence.sso.issuer=http://localhost:18002",
                "silence.sso.session.cookie-secure=false"
        })
@ActiveProfiles("sso-test")
class SsoLogoutIntegrationTest {

    private static final String POST_LOGOUT_REDIRECT_URI =
            SsoTestConfiguration.TEST_POST_LOGOUT_REDIRECT_URI;

    private static final String BACKCHANNEL_LOGOUT_EVENT =
            "http://schemas.openid.net/event/backchannel-logout";

    @LocalServerPort
    private int port;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private RegisteredClientRepository registeredClientRepository;

    private SsoTestBackchannelReceiver receiver;

    private RegisteredClient originalTestClient;

    @BeforeEach
    void startReceiverAndPointClientToIt() throws Exception {
        receiver = new SsoTestBackchannelReceiver();
        RegisteredClient existing = registeredClientRepository.findByClientId(SsoTestConfiguration.TEST_CLIENT_ID);
        assertNotNull(existing);
        originalTestClient = existing;
        Map<String, Object> settings = new HashMap<>(existing.getClientSettings().getSettings());
        settings.put(SsoClientSettings.BACKCHANNEL_LOGOUT_URI, receiver.uri());
        RegisteredClient updated = RegisteredClient.from(existing)
                .clientSettings(ClientSettings.withSettings(settings).build())
                .build();
        registeredClientRepository.save(updated);

        RegisteredClient persisted = registeredClientRepository.findByClientId(SsoTestConfiguration.TEST_CLIENT_ID);
        assertNotNull(persisted);
        assertEquals(receiver.uri(), SsoClientSettings.backchannelLogoutUri(persisted));
        assertEquals(existing.getClientSecret(), persisted.getClientSecret());
        assertEquals(existing.getRedirectUris(), persisted.getRedirectUris());
        assertEquals(existing.getPostLogoutRedirectUris(), persisted.getPostLogoutRedirectUris());
    }

    @AfterEach
    void restoreTestClientAndStopReceiver() {
        try {
            if (originalTestClient != null) {
                registeredClientRepository.save(originalTestClient);
                RegisteredClient restored =
                        registeredClientRepository.findByClientId(SsoTestConfiguration.TEST_CLIENT_ID);
                assertNotNull(restored);
                assertEquals(originalTestClient.getClientSettings().getSettings(),
                        restored.getClientSettings().getSettings());
            }
        } finally {
            if (receiver != null) {
                receiver.close();
            }
        }
    }

    @Test
    void rpInitiatedLogoutInvalidatesSessionRevokesAuthorizationAndSendsBackchannelLogoutToken() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        JsonNode tokens = SsoRefreshTestSupport.obtainTokens(client, "logout-flow");
        String idToken = tokens.get("id_token").asString();
        String refreshToken = tokens.get("refresh_token").asString();
        Jwt decodedIdToken = jwtDecoder.decode(idToken);
        String sid = decodedIdToken.getClaimAsString("sid");
        assertNotNull(sid);
        assertFalse(sid.isBlank());
        String rawCookie = client.cookie("SSO_SESSION").orElseThrow();
        String rawSessionId = new String(Base64.getDecoder().decode(rawCookie), StandardCharsets.UTF_8);
        assertEquals(new SsoSessionIdHasher().hash(rawSessionId), sid,
                "ID token sid must be the SHA-256 base64url hash of the raw SSO_SESSION id");

        HttpResponse<String> logout = requestRpInitiatedLogout(client, idToken, "logout-state");

        assertEquals(302, logout.statusCode(), logout.body());
        String logoutLocation = location(logout);
        assertTrue(logoutLocation.startsWith(POST_LOGOUT_REDIRECT_URI), logoutLocation);

        SsoTestBackchannelReceiver.ReceivedRequest received = receiver.awaitRequest(1, 5000);
        assertEquals("POST", received.method());
        assertEquals("/sso/backchannel-logout", received.path());
        assertTrue(received.contentType().startsWith("application/x-www-form-urlencoded"),
                received.contentType());
        String logoutToken = received.logoutToken();
        assertNotNull(logoutToken);
        assertFalse(logoutToken.isBlank());

        Jwt decodedLogoutToken = jwtDecoder.decode(logoutToken);
        assertEquals(ISSUER, decodedLogoutToken.getClaimAsString("iss"));
        assertEquals(List.of(SsoTestConfiguration.TEST_CLIENT_ID), decodedLogoutToken.getAudience());
        assertEquals(SsoTestConfiguration.ADMIN_ID, decodedLogoutToken.getClaimAsString("sub"));
        assertEquals(sid, decodedLogoutToken.getClaimAsString("sid"));
        assertNotNull(decodedLogoutToken.getId());
        assertNull(decodedLogoutToken.getClaim("nonce"));
        Map<String, Object> events = decodedLogoutToken.getClaim("events");
        assertNotNull(events);
        assertTrue(events.containsKey(BACKCHANNEL_LOGOUT_EVENT), events.toString());
        assertEquals(Duration.ofSeconds(120), Duration.between(decodedLogoutToken.getIssuedAt(),
                decodedLogoutToken.getExpiresAt()));

        HttpResponse<String> authorizeAfterLogout = client.get(
                SsoRefreshTestSupport.authorizePath("after-logout",
                        SsoRefreshTestSupport.codeChallenge(SsoRefreshTestSupport.CODE_VERIFIER), "S256"),
                Map.of("Accept", "text/html"));
        assertEquals(302, authorizeAfterLogout.statusCode(), authorizeAfterLogout.body());
        assertEquals("/sso/login", redirectPath(authorizeAfterLogout));

        HttpResponse<String> refreshAfterLogout = requestRefreshToken(client, refreshToken);
        assertEquals(400, refreshAfterLogout.statusCode(), refreshAfterLogout.body());
        assertEquals("invalid_grant", JSON.readTree(refreshAfterLogout.body()).get("error").asString());
    }

    @Test
    void logoutWithLatestIdTokenAfterRefreshInvalidatesSessionRevokesAuthorizationAndNotifiesBackchannel()
            throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        JsonNode initialTokens = SsoRefreshTestSupport.obtainTokens(client, "logout-after-refresh");
        String loginIdToken = initialTokens.get("id_token").asString();
        String loginRefreshToken = initialTokens.get("refresh_token").asString();
        String sid = jwtDecoder.decode(loginIdToken).getClaimAsString("sid");
        assertNotNull(sid);
        assertFalse(sid.isBlank());

        HttpResponse<String> refresh = requestRefreshToken(client, loginRefreshToken);
        assertEquals(200, refresh.statusCode(), refresh.body());
        JsonNode refreshedTokens = JSON.readTree(refresh.body());
        String latestIdToken = refreshedTokens.get("id_token").asString();
        String latestRefreshToken = refreshedTokens.get("refresh_token").asString();
        assertFalse(latestIdToken.isBlank());
        assertNotEquals(loginIdToken, latestIdToken);
        assertNotEquals(loginRefreshToken, latestRefreshToken);
        assertEquals(sid, jwtDecoder.decode(latestIdToken).getClaimAsString("sid"),
                "refreshed ID token must keep the same session sid");
        assertTrue(receiver.requests().isEmpty(), "refresh itself must not trigger backchannel logout");

        HttpResponse<String> logout = requestRpInitiatedLogout(client, latestIdToken, "after-refresh-state");

        assertEquals(302, logout.statusCode(), logout.body());
        assertEquals(POST_LOGOUT_REDIRECT_URI + "?state=after-refresh-state", location(logout));

        SsoTestBackchannelReceiver.ReceivedRequest received = receiver.awaitRequest(1, 5000);
        Jwt logoutToken = jwtDecoder.decode(received.logoutToken());
        assertEquals(ISSUER, logoutToken.getClaimAsString("iss"));
        assertEquals(List.of(SsoTestConfiguration.TEST_CLIENT_ID), logoutToken.getAudience());
        assertEquals(SsoTestConfiguration.ADMIN_ID, logoutToken.getClaimAsString("sub"));
        assertEquals(sid, logoutToken.getClaimAsString("sid"));

        HttpResponse<String> refreshAfterLogout = requestRefreshToken(client, latestRefreshToken);
        assertEquals(400, refreshAfterLogout.statusCode(), refreshAfterLogout.body());
        assertEquals("invalid_grant", JSON.readTree(refreshAfterLogout.body()).get("error").asString());

        HttpResponse<String> authorizeAfterLogout = client.get(
                SsoRefreshTestSupport.authorizePath("after-refresh-logout",
                        SsoRefreshTestSupport.codeChallenge(SsoRefreshTestSupport.CODE_VERIFIER), "S256"),
                Map.of("Accept", "text/html"));
        assertEquals(302, authorizeAfterLogout.statusCode(), authorizeAfterLogout.body());
        assertEquals("/sso/login", redirectPath(authorizeAfterLogout));
    }

    @Test
    void logoutWithSupersededIdTokenUsesIdempotentFallbackWithoutRevokingOrNotifying() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        JsonNode initialTokens = SsoRefreshTestSupport.obtainTokens(client, "logout-superseded-id-token");
        String loginIdToken = initialTokens.get("id_token").asString();
        String loginRefreshToken = initialTokens.get("refresh_token").asString();

        HttpResponse<String> refresh = requestRefreshToken(client, loginRefreshToken);
        assertEquals(200, refresh.statusCode(), refresh.body());
        JsonNode refreshedTokens = JSON.readTree(refresh.body());
        String latestIdToken = refreshedTokens.get("id_token").asString();
        String latestRefreshToken = refreshedTokens.get("refresh_token").asString();
        assertNotEquals(loginIdToken, latestIdToken);

        HttpResponse<String> logout = requestRpInitiatedLogout(client, loginIdToken, "superseded-state");

        assertEquals(302, logout.statusCode(), logout.body());
        assertEquals(POST_LOGOUT_REDIRECT_URI + "?state=superseded-state", location(logout),
                "superseded id_token must fall back to exact registered post_logout_redirect_uri with state");
        assertTrue(receiver.requests().isEmpty(),
                "superseded id_token logout must not trigger back-channel notification: " + receiver.requests());

        HttpResponse<String> refreshWithLatest = requestRefreshToken(client, latestRefreshToken);
        assertEquals(200, refreshWithLatest.statusCode(),
                "superseded id_token logout must not revoke the active authorization: " + refreshWithLatest.body());
        assertFalse(JSON.readTree(refreshWithLatest.body()).get("refresh_token").asString().isBlank());

        HttpResponse<String> authorizeAfterSupersededLogout = client.get(
                SsoRefreshTestSupport.authorizePath("after-superseded-logout",
                        SsoRefreshTestSupport.codeChallenge(SsoRefreshTestSupport.CODE_VERIFIER), "S256"),
                Map.of("Accept", "text/html"));
        assertEquals(302, authorizeAfterSupersededLogout.statusCode(), authorizeAfterSupersededLogout.body());
        assertTrue(location(authorizeAfterSupersededLogout).startsWith(SsoTestConfiguration.TEST_REDIRECT_URI + "?"),
                "superseded id_token logout must not invalidate the central session: "
                        + location(authorizeAfterSupersededLogout));
    }

    @Test
    void logoutWithoutPostLogoutRedirectUriRedirectsToLoginCompletionAndRevokesAndNotifies() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        JsonNode tokens = SsoRefreshTestSupport.obtainTokens(client, "logout-without-redirect");
        String idToken = tokens.get("id_token").asString();
        String refreshToken = tokens.get("refresh_token").asString();
        String sid = jwtDecoder.decode(idToken).getClaimAsString("sid");

        String path = "/connect/logout?id_token_hint=" + encode(idToken)
                + "&client_id=" + encode(SsoTestConfiguration.TEST_CLIENT_ID);
        HttpResponse<String> logout = client.get(path, Map.of("Accept", "text/html"));

        assertEquals(302, logout.statusCode(), logout.body());
        assertEquals("/sso/login?logout=1", redirectPath(logout));

        SsoTestBackchannelReceiver.ReceivedRequest received = receiver.awaitRequest(1, 5000);
        Jwt logoutToken = jwtDecoder.decode(received.logoutToken());
        assertEquals(List.of(SsoTestConfiguration.TEST_CLIENT_ID), logoutToken.getAudience());
        assertEquals(SsoTestConfiguration.ADMIN_ID, logoutToken.getClaimAsString("sub"));
        assertEquals(sid, logoutToken.getClaimAsString("sid"));

        HttpResponse<String> refreshAfterLogout = requestRefreshToken(client, refreshToken);
        assertEquals(400, refreshAfterLogout.statusCode(), refreshAfterLogout.body());
        assertEquals("invalid_grant", JSON.readTree(refreshAfterLogout.body()).get("error").asString());

        HttpResponse<String> authorizeAfterLogout = client.get(
                SsoRefreshTestSupport.authorizePath("after-no-redirect-logout",
                        SsoRefreshTestSupport.codeChallenge(SsoRefreshTestSupport.CODE_VERIFIER), "S256"),
                Map.of("Accept", "text/html"));
        assertEquals(302, authorizeAfterLogout.statusCode(), authorizeAfterLogout.body());
        assertEquals("/sso/login", redirectPath(authorizeAfterLogout));

        HttpResponse<String> completionPage = client.get("/sso/login?logout=1");
        assertEquals(200, completionPage.statusCode(), completionPage.body());
        assertTrue(completionPage.body().contains("已退出登录"), completionPage.body());
    }

    @Test
    void repeatedRpInitiatedLogoutIsIdempotentAndRedirectsToRegisteredPostLogoutUri() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        JsonNode tokens = SsoRefreshTestSupport.obtainTokens(client, "logout-repeat");
        String idToken = tokens.get("id_token").asString();

        HttpResponse<String> first = requestRpInitiatedLogout(client, idToken, "first");
        assertEquals(302, first.statusCode(), first.body());
        assertTrue(location(first).startsWith(POST_LOGOUT_REDIRECT_URI), location(first));

        HttpResponse<String> second = requestRpInitiatedLogout(client, idToken, "second");
        assertEquals(302, second.statusCode(),
                "expected idempotent redirect from failure handler, got " + second.statusCode()
                        + " body=" + second.body());
        assertEquals(POST_LOGOUT_REDIRECT_URI + "?state=second", location(second),
                "idempotent logout must redirect to the exact registered post_logout_redirect_uri with state");
    }

    @Test
    void externalPostLogoutRedirectUriIsRejectedWithoutRedirectingToAttacker() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        JsonNode tokens = SsoRefreshTestSupport.obtainTokens(client, "logout-external-redirect");
        String idToken = tokens.get("id_token").asString();

        HttpResponse<String> logout = requestRpInitiatedLogout(client, idToken,
                "https://attacker.example/", "attack-state");

        assertEquals(400, logout.statusCode(), logout.body());
        assertFalse(logout.statusCode() == 302, "must not redirect to external post_logout_redirect_uri");
        String logoutLocation = location(logout);
        assertFalse(logoutLocation.contains("attacker.example"),
                "Location leaks attacker domain: " + logoutLocation);
        assertTrue(logoutLocation.isBlank(), "failed logout must not set Location: " + logoutLocation);

        HttpResponse<String> authorizeAfterRejectedLogout = client.get(
                SsoRefreshTestSupport.authorizePath("after-rejected-logout",
                        SsoRefreshTestSupport.codeChallenge(SsoRefreshTestSupport.CODE_VERIFIER), "S256"),
                Map.of("Accept", "text/html"));
        assertEquals(302, authorizeAfterRejectedLogout.statusCode(), authorizeAfterRejectedLogout.body());
        assertTrue(location(authorizeAfterRejectedLogout).startsWith(SsoTestConfiguration.TEST_REDIRECT_URI + "?"),
                "rejected logout must not invalidate the central session: "
                        + location(authorizeAfterRejectedLogout));
    }

    @Test
    void unregisteredPostLogoutRedirectUriIsRejectedEvenWithValidIdTokenHint() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        JsonNode tokens = SsoRefreshTestSupport.obtainTokens(client, "logout-unregistered-redirect");
        String idToken = tokens.get("id_token").asString();

        HttpResponse<String> logout = requestRpInitiatedLogout(client, idToken,
                "http://localhost:18002/not-registered", "unregistered-state");

        assertEquals(400, logout.statusCode(), logout.body());
        String logoutLocation = location(logout);
        assertTrue(logoutLocation.isBlank(), "failed logout must not set Location: " + logoutLocation);
        assertTrue(receiver.requests().isEmpty(),
                "rejected logout must not notify backchannel endpoints: " + receiver.requests());
    }

    @Test
    void backchannelFailureDoesNotBlockOrAlterLogoutResponse() throws Exception {
        receiver.setResponseStatus(500);
        SsoTestClient client = new SsoTestClient(port);
        JsonNode tokens = SsoRefreshTestSupport.obtainTokens(client, "logout-failure");
        String idToken = tokens.get("id_token").asString();
        String refreshToken = tokens.get("refresh_token").asString();

        long started = System.nanoTime();
        HttpResponse<String> logout = requestRpInitiatedLogout(client, idToken, "failure-state");
        long elapsedMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();

        assertEquals(302, logout.statusCode(), logout.body());
        assertTrue(location(logout).startsWith(POST_LOGOUT_REDIRECT_URI), location(logout));
        assertTrue(elapsedMillis < 3000, "logout response took " + elapsedMillis + "ms");

        SsoTestBackchannelReceiver.ReceivedRequest received = receiver.awaitRequest(1, 5000);
        assertNotNull(received.logoutToken());

        HttpResponse<String> refreshAfterLogout = requestRefreshToken(client, refreshToken);
        assertEquals(400, refreshAfterLogout.statusCode(), refreshAfterLogout.body());
        assertEquals("invalid_grant", JSON.readTree(refreshAfterLogout.body()).get("error").asString());
    }

    @Test
    void authenticatedSsoLogoutRevokesAuthorizationAndRedirectsToLogin() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        JsonNode tokens = SsoRefreshTestSupport.obtainTokens(client, "logout-controller");
        String refreshToken = tokens.get("refresh_token").asString();
        Jwt decodedIdToken = jwtDecoder.decode(tokens.get("id_token").asString());
        String sid = decodedIdToken.getClaimAsString("sid");

        HttpResponse<String> logout = client.get("/sso/logout");

        assertEquals(302, logout.statusCode(), logout.body());
        assertEquals("/sso/login?logout=1", redirectPath(logout));
        SsoTestBackchannelReceiver.ReceivedRequest received = receiver.awaitRequest(1, 5000);
        Jwt logoutToken = jwtDecoder.decode(received.logoutToken());
        assertEquals(sid, logoutToken.getClaimAsString("sid"));
        assertEquals(List.of(SsoTestConfiguration.TEST_CLIENT_ID), logoutToken.getAudience());

        HttpResponse<String> authorizeAfterLogout = client.get(
                SsoRefreshTestSupport.authorizePath("controller-logout",
                        SsoRefreshTestSupport.codeChallenge(SsoRefreshTestSupport.CODE_VERIFIER), "S256"),
                Map.of("Accept", "text/html"));
        assertEquals(302, authorizeAfterLogout.statusCode(), authorizeAfterLogout.body());
        assertEquals("/sso/login", redirectPath(authorizeAfterLogout));

        HttpResponse<String> refreshAfterLogout = requestRefreshToken(client, refreshToken);
        assertEquals(400, refreshAfterLogout.statusCode(), refreshAfterLogout.body());
        assertEquals("invalid_grant", JSON.readTree(refreshAfterLogout.body()).get("error").asString());
    }

    @Test
    void unauthenticatedSsoLogoutRedirectsToLoginWithLogoutFlag() throws Exception {
        SsoTestClient client = new SsoTestClient(port);

        HttpResponse<String> logout = client.get("/sso/logout");

        assertEquals(302, logout.statusCode(), logout.body());
        assertEquals("/sso/login?logout=1", redirectPath(logout));
    }

    private HttpResponse<String> requestRpInitiatedLogout(SsoTestClient client, String idToken, String state)
            throws Exception {
        return requestRpInitiatedLogout(client, idToken, POST_LOGOUT_REDIRECT_URI, state);
    }

    private HttpResponse<String> requestRpInitiatedLogout(SsoTestClient client, String idToken,
            String postLogoutRedirectUri, String state) throws Exception {
        String path = "/connect/logout?id_token_hint=" + encode(idToken)
                + "&client_id=" + encode(SsoTestConfiguration.TEST_CLIENT_ID)
                + "&post_logout_redirect_uri=" + encode(postLogoutRedirectUri)
                + "&state=" + encode(state);
        return client.get(path, Map.of("Accept", "text/html"));
    }
}
