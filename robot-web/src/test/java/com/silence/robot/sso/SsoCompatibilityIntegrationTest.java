package com.silence.robot.sso;

import com.silence.robot.domain.UserInfo;
import com.silence.robot.exception.ExceptionCode;
import com.silence.robot.listener.JwtSessionListener;
import com.silence.robot.sso.config.ShiroCompatibilityTestConfiguration;
import com.silence.robot.sso.testsupport.SsoTestClient;
import com.silence.robot.sso.testsupport.SsoTestConfiguration;
import com.silence.robot.utils.JwtUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SSO 与旧 Shiro/JWT 链路的兼容性回归测试：旧接口保持 AUTH_ERROR 挑战格式与 JWT 放行，
 * 旧验证码接口不依赖 {@code SSO_SESSION}，SSO 端点不会被 Shiro 拦截且不创建 Tomcat 会话。
 */
@SpringBootTest(classes = {SsoTestApplication.class, ShiroCompatibilityTestConfiguration.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "silence.sso.session-store=memory",
                "silence.sso.issuer=http://localhost:18002",
                "silence.sso.session.cookie-secure=false",
                "silence.interceptor.allowCookie=false",
                "silence.interceptor.paths[0]=/login",
                "silence.interceptor.paths[1]=/verifyCode",
                "silence.interceptor.paths[2]=/mock",
                "silence.interceptor.paths[3]=/mock/*",
                "silence.interceptor.paths[4]=/signature/*",
                "silence.interceptor.paths[5]=/loan306",
                "silence.interceptor.paths[6]=/loan306/**",
                "silence.interceptor.paths[7]=/.well-known/agent-card.json",
                "silence.interceptor.paths[8]=/card",
                "silence.interceptor.paths[9]=/websocket/**",
                "silence.interceptor.paths[10]=/sso/**",
                "silence.interceptor.paths[11]=/oauth2/**",
                "silence.interceptor.paths[12]=/connect/**",
                "silence.interceptor.paths[13]=/userinfo",
                "silence.interceptor.paths[14]=/.well-known/**"
        })
@ActiveProfiles("sso-test")
class SsoCompatibilityIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String CODE_VERIFIER = "compatibility-test-code-verifier-0123456789abcdef";

    private static final String LEGACY_USER_ID = "100000";

    @LocalServerPort
    private int port;

    @AfterEach
    void clearLegacyJwtSession() {
        JwtSessionListener.removeUserInfo(LEGACY_USER_ID);
    }

    @Test
    void protectedEndpointWithoutTokenReturnsLegacyAuthErrorJson() throws Exception {
        SsoTestClient client = new SsoTestClient(port);

        HttpResponse<String> response = client.get("/protected/ping");

        assertEquals(200, response.statusCode(), response.body());
        JsonNode body = JSON.readTree(response.body());
        assertEquals(ExceptionCode.AUTH_ERROR.getCode(), body.get("code").asInt(), response.body());
        assertEquals(ExceptionCode.AUTH_ERROR.getMsg(), body.get("msg").asString(), response.body());
        assertFalse(response.body().contains("\"pong\""), response.body());
    }

    @Test
    void protectedEndpointWithValidLegacyJwtHeaderReturnsOk() throws Exception {
        UserInfo userInfo = new UserInfo();
        userInfo.setId(LEGACY_USER_ID);
        userInfo.setUsername(SsoTestConfiguration.ADMIN_USERNAME);
        userInfo.setNickname(SsoTestConfiguration.ADMIN_NICKNAME);
        userInfo.setRoleNo(SsoTestConfiguration.ADMIN_ROLE_NO);
        String token = JwtUtils.createToken(userInfo);
        JwtSessionListener.putToken(LEGACY_USER_ID, token);

        SsoTestClient client = new SsoTestClient(port);
        HttpResponse<String> response = client.get("/protected/ping", Map.of("token", token));

        assertEquals(200, response.statusCode(), response.body());
        JsonNode body = JSON.readTree(response.body());
        assertTrue(body.get("pong").asBoolean(), response.body());
        assertEquals(token, response.headers().firstValue("token").orElse(null),
                "legacy JWT interceptor should echo (or refresh) the token header");
    }

    @Test
    void legacyVerifyCodeEndpointIsNotBlockedAndDoesNotUseSsoSession() throws Exception {
        SsoTestClient client = new SsoTestClient(port);

        HttpResponse<String> response = client.get("/verifyCode");

        assertEquals(200, response.statusCode(), response.body());
        assertFalse(response.statusCode() == 403, response.body());
        assertTrue(response.body().contains("imageCode"), response.body());
        String setCookies = String.join("\n", response.headers().allValues("set-cookie"));
        assertFalse(setCookies.contains("SSO_SESSION"), setCookies);
        assertTrue(client.cookie("SSO_SESSION").isEmpty());
    }

    @Test
    void unauthenticatedAuthorizeRedirectsToSsoLoginInsteadOfShiroAuthError() throws Exception {
        SsoTestClient client = new SsoTestClient(port);

        HttpResponse<String> response = client.get(authorizePath(),
                Map.of("Accept", "text/html"));

        assertEquals(302, response.statusCode(), response.body());
        assertEquals("/sso/login", redirectPath(response));
        assertFalse(response.body().contains(ExceptionCode.AUTH_ERROR.getMsg()), response.body());
        assertFalse(response.body().contains("\"code\":100004"), response.body());
    }

    @Test
    void ssoLoginIgnoresLegacyJsessionIdAndOnlyIssuesSsoSessionCookie() throws Exception {
        SsoTestClient client = new SsoTestClient(port);

        HttpResponse<String> response = client.get("/sso/login",
                Map.of("Cookie", "JSESSIONID=legacy-tomcat-session-id"));

        assertEquals(200, response.statusCode(), response.body());
        String setCookies = String.join("\n", response.headers().allValues("set-cookie"));
        assertTrue(setCookies.contains("SSO_SESSION="), setCookies);
        assertTrue(setCookies.contains("HttpOnly"), setCookies);
        assertTrue(setCookies.contains("SameSite=Lax"), setCookies);
        assertFalse(setCookies.contains("JSESSIONID"), setCookies);
        assertTrue(client.cookie("SSO_SESSION").isPresent());
        assertTrue(client.cookie("JSESSIONID").isEmpty());
        String csrf = SsoTestClient.extractCsrfToken(response.body());
        assertNotNull(csrf);
        assertFalse(csrf.isBlank());

        HttpResponse<String> second = client.get("/sso/login");
        assertEquals(200, second.statusCode(), second.body());
        String secondSetCookies = String.join("\n", second.headers().allValues("set-cookie"));
        assertFalse(secondSetCookies.contains("JSESSIONID"), secondSetCookies);
    }

    private static String authorizePath() throws Exception {
        return "/oauth2/authorize?response_type=code"
                + "&client_id=" + encode(SsoTestConfiguration.TEST_CLIENT_ID)
                + "&redirect_uri=" + encode(SsoTestConfiguration.TEST_REDIRECT_URI)
                + "&scope=" + encode("openid profile")
                + "&state=" + encode("compat-state")
                + "&code_challenge=" + encode(codeChallenge(CODE_VERIFIER))
                + "&code_challenge_method=S256";
    }

    private static String codeChallenge(String codeVerifier) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String redirectPath(HttpResponse<String> response) {
        String location = response.headers().firstValue("Location").orElse("");
        URI uri = URI.create(location);
        return uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
    }
}
