package com.silence.robot.sso;

import com.silence.robot.sso.store.SsoStore;
import com.silence.robot.sso.testsupport.SsoTestClient;
import com.silence.robot.sso.testsupport.SsoTestConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
class SsoAuthorizationFlowIntegrationTest {

    private static final String ISSUER = "http://localhost:18002";

    private static final String REDIRECT_URI = SsoTestConfiguration.TEST_REDIRECT_URI;

    private static final String CODE_VERIFIER = "test-code-verifier-0123456789abcdefghijklmnopqrstuvwxyz";

    private static final String BASIC_AUTHORIZATION = "Basic dGVzdC1jbGllbnQ6dGVzdC1zZWNyZXQ=";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    private int port;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private SsoStore ssoStore;

    @Test
    void discoveryDocumentAndJwksExposeConfiguredIssuerAndRsaKey() throws Exception {
        SsoTestClient client = new SsoTestClient(port);

        HttpResponse<String> discovery = client.get("/.well-known/openid-configuration");
        assertEquals(200, discovery.statusCode(), discovery.body());
        JsonNode document = JSON.readTree(discovery.body());
        assertEquals(ISSUER, document.get("issuer").asString());
        assertEquals(ISSUER + "/oauth2/authorize", document.get("authorization_endpoint").asString());
        assertEquals(ISSUER + "/oauth2/token", document.get("token_endpoint").asString());
        assertEquals(ISSUER + "/oauth2/jwks", document.get("jwks_uri").asString());
        assertEquals(ISSUER + "/userinfo", document.get("userinfo_endpoint").asString());
        assertEquals(ISSUER + "/connect/logout", document.get("end_session_endpoint").asString());

        HttpResponse<String> jwks = client.get("/oauth2/jwks");
        assertEquals(200, jwks.statusCode(), jwks.body());
        JsonNode keys = JSON.readTree(jwks.body()).get("keys");
        assertNotNull(keys);
        assertTrue(keys.size() > 0);
        JsonNode key = keys.get(0);
        assertEquals("sso-key-1", key.get("kid").asString());
        assertEquals("RSA", key.get("kty").asString());
    }

    @Test
    void unauthenticatedAuthorizeRedirectsToSsoLogin() throws Exception {
        SsoTestClient client = new SsoTestClient(port);

        HttpResponse<String> response = client.get(
                authorizePath(REDIRECT_URI, "s1", codeChallenge(CODE_VERIFIER), "S256"),
                Map.of("Accept", "text/html"));

        assertEquals(302, response.statusCode(), response.body());
        assertEquals("/sso/login", redirectPath(response));
    }

    @Test
    void loginSavedRequestReturnsToAuthorizeAndRedirectsWithCodeAndState() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        String authorizePath = authorizePath(REDIRECT_URI, "s1", codeChallenge(CODE_VERIFIER), "S256");

        HttpResponse<String> initial = client.get(authorizePath, Map.of("Accept", "text/html"));
        assertEquals(302, initial.statusCode(), initial.body());
        assertEquals("/sso/login", redirectPath(initial));

        HttpResponse<String> loginPage = client.get("/sso/login");
        assertEquals(200, loginPage.statusCode(), loginPage.body());
        String csrf = SsoTestClient.extractCsrfToken(loginPage.body());
        String captchaId = client.loadCaptchaId();
        HttpResponse<String> login = client.postForm("/sso/login", loginForm(csrf, captchaId));
        assertEquals(302, login.statusCode(), login.body());
        String savedRequestLocation = location(login);
        assertTrue(savedRequestLocation.contains("/oauth2/authorize"), savedRequestLocation);

        HttpResponse<String> authorize = client.get(pathAndQuery(savedRequestLocation),
                Map.of("Accept", "text/html"));
        assertEquals(302, authorize.statusCode(), authorize.body());
        String callback = location(authorize);
        assertTrue(callback.startsWith(REDIRECT_URI + "?"), callback);
        Map<String, String> query = parseQuery(URI.create(callback).getRawQuery());
        assertNotNull(query.get("code"));
        assertFalse(query.get("code").isBlank());
        assertEquals("s1", query.get("state"));
    }

    @Test
    void authorizationCodeExchangeIssuesJwtTokensWithProfileClaimsAndSessionLinkage() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        String code = loginAndObtainCode(client, "s1", CODE_VERIFIER);

        HttpResponse<String> tokenResponse = requestTokens(client, code, CODE_VERIFIER);
        assertEquals(200, tokenResponse.statusCode(), tokenResponse.body());
        JsonNode tokens = JSON.readTree(tokenResponse.body());
        String accessToken = tokens.get("access_token").asString();
        String refreshToken = tokens.get("refresh_token").asString();
        String idToken = tokens.get("id_token").asString();
        assertFalse(accessToken.isBlank());
        assertFalse(refreshToken.isBlank());
        assertFalse(idToken.isBlank());
        assertEquals("Bearer", tokens.get("token_type").asString());
        assertEquals(900, tokens.get("expires_in").asInt());

        Jwt decodedIdToken = jwtDecoder.decode(idToken);
        Jwt decodedAccessToken = jwtDecoder.decode(accessToken);
        for (Jwt jwt : List.of(decodedIdToken, decodedAccessToken)) {
            assertEquals(ISSUER, jwt.getClaimAsString("iss"));
            assertEquals(SsoTestConfiguration.ADMIN_ID, jwt.getClaimAsString("sub"));
            assertEquals(SsoTestConfiguration.ADMIN_USERNAME, jwt.getClaimAsString("preferred_username"));
            assertEquals(SsoTestConfiguration.ADMIN_NICKNAME, jwt.getClaimAsString("name"));
            assertEquals(SsoTestConfiguration.ADMIN_ROLE_NO, jwt.getClaimAsString("role_no"));
        }
        String sid = decodedIdToken.getClaimAsString("sid");
        assertNotNull(sid);
        assertFalse(sid.isBlank());
        assertTrue(ssoStore.findSessionClients(sid).contains(SsoTestConfiguration.TEST_CLIENT_ID),
                "session clients for sid " + sid);
        assertFalse(ssoStore.findSessionAuthorizations(sid).isEmpty(),
                "session authorizations for sid " + sid);
    }

    @Test
    void userInfoReturnsSameProfileClaimsWithoutSensitiveFields() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        String accessToken = obtainTokens(client, "s2", CODE_VERIFIER).get("access_token").asString();

        HttpResponse<String> response = client.get("/userinfo",
                Map.of("Authorization", "Bearer " + accessToken));

        assertEquals(200, response.statusCode(), response.body());
        JsonNode info = JSON.readTree(response.body());
        assertEquals(SsoTestConfiguration.ADMIN_ID, info.get("sub").asString());
        assertEquals(SsoTestConfiguration.ADMIN_USERNAME, info.get("preferred_username").asString());
        assertEquals(SsoTestConfiguration.ADMIN_NICKNAME, info.get("name").asString());
        assertEquals(SsoTestConfiguration.ADMIN_ROLE_NO, info.get("role_no").asString());
        assertFalse(info.has("password"), response.body());
        assertFalse(info.has("ipAddr"), response.body());
        assertFalse(info.has("ip_addr"), response.body());
        assertFalse(response.body().contains("password"), response.body());
        assertFalse(response.body().contains("ipAddr"), response.body());
        assertFalse(response.body().contains("ip_addr"), response.body());
    }

    @Test
    void authorizeRejectsUnregisteredRedirectUriWithoutRedirectingToExternalHost() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        login(client);

        HttpResponse<String> response = client.get(
                authorizePath("http://evil.example/cb", "evil", codeChallenge(CODE_VERIFIER), "S256"),
                Map.of("Accept", "text/html"));

        assertEquals(400, response.statusCode(), response.body());
        String location = location(response);
        assertFalse(location.contains("evil.example"), location);
        assertFalse(location.contains("code="), location);
    }

    @Test
    void authorizeRejectsMissingOrNonS256PkceWithoutIssuingCode() throws Exception {
        SsoTestClient client = new SsoTestClient(port);

        HttpResponse<String> missingPkce = client.get(
                authorizePath(REDIRECT_URI, "no-pkce", null, null),
                Map.of("Accept", "text/html"));
        assertPkceRejected(missingPkce, "no-pkce");

        HttpResponse<String> plainPkce = client.get(
                authorizePath(REDIRECT_URI, "plain-pkce", CODE_VERIFIER, "plain"),
                Map.of("Accept", "text/html"));
        assertPkceRejected(plainPkce, "plain-pkce");
    }

    private void assertPkceRejected(HttpResponse<String> response, String expectedState) {
        assertEquals(302, response.statusCode(), response.body());
        String location = location(response);
        assertTrue(location.startsWith(REDIRECT_URI + "?"), location);
        assertFalse(location.contains("code="), location);
        Map<String, String> query = parseQuery(URI.create(location).getRawQuery());
        assertEquals("invalid_request", query.get("error"), query.toString());
        assertEquals(expectedState, query.get("state"), query.toString());
        assertNull(query.get("code"));
    }

    private String loginAndObtainCode(SsoTestClient client, String state, String codeVerifier)
            throws Exception {
        String authorizePath = authorizePath(REDIRECT_URI, state, codeChallenge(codeVerifier), "S256");
        HttpResponse<String> initial = client.get(authorizePath, Map.of("Accept", "text/html"));
        assertEquals(302, initial.statusCode(), initial.body());
        assertEquals("/sso/login", redirectPath(initial));

        HttpResponse<String> loginPage = client.get("/sso/login");
        assertEquals(200, loginPage.statusCode(), loginPage.body());
        String csrf = SsoTestClient.extractCsrfToken(loginPage.body());
        String captchaId = client.loadCaptchaId();
        HttpResponse<String> login = client.postForm("/sso/login", loginForm(csrf, captchaId));
        assertEquals(302, login.statusCode(), login.body());
        String savedRequestLocation = location(login);
        assertTrue(savedRequestLocation.contains("/oauth2/authorize"), savedRequestLocation);

        HttpResponse<String> authorize = client.get(pathAndQuery(savedRequestLocation),
                Map.of("Accept", "text/html"));
        assertEquals(302, authorize.statusCode(), authorize.body());
        String callback = location(authorize);
        assertTrue(callback.startsWith(REDIRECT_URI + "?"), callback);
        Map<String, String> query = parseQuery(URI.create(callback).getRawQuery());
        assertEquals(state, query.get("state"), query.toString());
        String code = query.get("code");
        assertNotNull(code, callback);
        assertFalse(code.isBlank(), callback);
        return code;
    }

    private void login(SsoTestClient client) throws Exception {
        HttpResponse<String> loginPage = client.get("/sso/login");
        assertEquals(200, loginPage.statusCode(), loginPage.body());
        String csrf = SsoTestClient.extractCsrfToken(loginPage.body());
        String captchaId = client.loadCaptchaId();
        HttpResponse<String> login = client.postForm("/sso/login", loginForm(csrf, captchaId));
        assertEquals(302, login.statusCode(), login.body());
        assertEquals("/sso/login?success=1", redirectPath(login));
    }

    private JsonNode obtainTokens(SsoTestClient client, String state, String codeVerifier) throws Exception {
        String code = loginAndObtainCode(client, state, codeVerifier);
        HttpResponse<String> tokenResponse = requestTokens(client, code, codeVerifier);
        assertEquals(200, tokenResponse.statusCode(), tokenResponse.body());
        return JSON.readTree(tokenResponse.body());
    }

    private HttpResponse<String> requestTokens(SsoTestClient client, String code, String codeVerifier)
            throws Exception {
        Map<String, String> form = new HashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("redirect_uri", REDIRECT_URI);
        form.put("code_verifier", codeVerifier);
        return client.postForm("/oauth2/token", form, Map.of("Authorization", BASIC_AUTHORIZATION));
    }

    private static Map<String, String> loginForm(String csrf, String captchaId) {
        Map<String, String> form = new HashMap<>();
        form.put("_csrf", csrf);
        form.put("username", SsoTestConfiguration.ADMIN_USERNAME);
        form.put("password", SsoTestConfiguration.ADMIN_PASSWORD);
        form.put("captchaId", captchaId);
        form.put("captchaCode", SsoTestConfiguration.CAPTCHA_ANSWER);
        return form;
    }

    private static String authorizePath(String redirectUri, String state, String codeChallenge,
            String codeChallengeMethod) {
        StringBuilder path = new StringBuilder("/oauth2/authorize?response_type=code")
                .append("&client_id=").append(encode(SsoTestConfiguration.TEST_CLIENT_ID))
                .append("&redirect_uri=").append(encode(redirectUri))
                .append("&scope=").append(encode("openid profile"))
                .append("&state=").append(encode(state));
        if (codeChallenge != null) {
            path.append("&code_challenge=").append(encode(codeChallenge));
        }
        if (codeChallengeMethod != null) {
            path.append("&code_challenge_method=").append(encode(codeChallengeMethod));
        }
        return path.toString();
    }

    private static String codeChallenge(String codeVerifier) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> parameters = new HashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return parameters;
        }
        for (String pair : rawQuery.split("&")) {
            int separator = pair.indexOf('=');
            String key = separator >= 0 ? pair.substring(0, separator) : pair;
            String value = separator >= 0 ? pair.substring(separator + 1) : "";
            parameters.put(URLDecoder.decode(key, StandardCharsets.UTF_8),
                    URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return parameters;
    }

    private static String location(HttpResponse<String> response) {
        return response.headers().firstValue("Location").orElse("");
    }

    private static String redirectPath(HttpResponse<String> response) {
        URI uri = URI.create(location(response));
        return uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
    }

    private static String pathAndQuery(String absoluteUrl) {
        URI uri = URI.create(absoluteUrl);
        String path = uri.getRawPath();
        return uri.getRawQuery() == null ? path : path + "?" + uri.getRawQuery();
    }
}
