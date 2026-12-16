package com.silence.robot.sso;

import com.silence.robot.sso.testsupport.SsoTestClient;
import com.silence.robot.sso.testsupport.SsoTestConfiguration;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 刷新令牌集成测试共用的登录、授权码与 token 端点请求辅助方法。
 */
final class SsoRefreshTestSupport {

    static final String ISSUER = "http://localhost:18002";

    static final String REDIRECT_URI = SsoTestConfiguration.TEST_REDIRECT_URI;

    static final String CODE_VERIFIER = "test-code-verifier-0123456789abcdefghijklmnopqrstuvwxyz";

    static final String BASIC_AUTHORIZATION = "Basic dGVzdC1jbGllbnQ6dGVzdC1zZWNyZXQ=";

    static final JsonMapper JSON = JsonMapper.builder().build();

    private SsoRefreshTestSupport() {
    }

    static JsonNode obtainTokens(SsoTestClient client, String state) throws Exception {
        String code = loginAndObtainCode(client, state);
        HttpResponse<String> tokenResponse = requestAuthorizationCodeTokens(client, code);
        assertEquals(200, tokenResponse.statusCode(), tokenResponse.body());
        return JSON.readTree(tokenResponse.body());
    }

    static HttpResponse<String> requestAuthorizationCodeTokens(SsoTestClient client, String code)
            throws Exception {
        Map<String, String> form = new HashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("redirect_uri", REDIRECT_URI);
        form.put("code_verifier", CODE_VERIFIER);
        return client.postForm("/oauth2/token", form, Map.of("Authorization", BASIC_AUTHORIZATION));
    }

    static HttpResponse<String> requestRefreshToken(SsoTestClient client, String refreshToken)
            throws Exception {
        Map<String, String> form = new HashMap<>();
        form.put("grant_type", "refresh_token");
        form.put("refresh_token", refreshToken);
        return client.postForm("/oauth2/token", form, Map.of("Authorization", BASIC_AUTHORIZATION));
    }

    static String loginAndObtainCode(SsoTestClient client, String state) throws Exception {
        String authorizePath = authorizePath(state, codeChallenge(CODE_VERIFIER), "S256");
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

    static Map<String, String> loginForm(String csrf, String captchaId) {
        Map<String, String> form = new HashMap<>();
        form.put("_csrf", csrf);
        form.put("username", SsoTestConfiguration.ADMIN_USERNAME);
        form.put("password", SsoTestConfiguration.ADMIN_PASSWORD);
        form.put("captchaId", captchaId);
        form.put("captchaCode", SsoTestConfiguration.CAPTCHA_ANSWER);
        return form;
    }

    static String authorizePath(String state, String codeChallenge, String codeChallengeMethod) {
        StringBuilder path = new StringBuilder("/oauth2/authorize?response_type=code")
                .append("&client_id=").append(encode(SsoTestConfiguration.TEST_CLIENT_ID))
                .append("&redirect_uri=").append(encode(REDIRECT_URI))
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

    static String codeChallenge(String codeVerifier) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    static Map<String, String> parseQuery(String rawQuery) {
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

    static String location(HttpResponse<String> response) {
        return response.headers().firstValue("Location").orElse("");
    }

    static String redirectPath(HttpResponse<String> response) {
        URI uri = URI.create(location(response));
        return uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
    }

    static String pathAndQuery(String absoluteUrl) {
        URI uri = URI.create(absoluteUrl);
        String path = uri.getRawPath();
        return uri.getRawQuery() == null ? path : path + "?" + uri.getRawQuery();
    }
}
