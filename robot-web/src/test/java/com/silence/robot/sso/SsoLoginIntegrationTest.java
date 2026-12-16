package com.silence.robot.sso;

import com.silence.robot.sso.auth.SsoUserDetailsService;
import com.silence.robot.sso.auth.SsoUserProfile;
import com.silence.robot.sso.auth.SsoUserProfileService;
import com.silence.robot.sso.testsupport.SsoTestClient;
import com.silence.robot.sso.testsupport.SsoTestConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(classes = SsoTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "silence.sso.session-store=memory",
                "silence.sso.issuer=http://localhost:18002",
                "silence.sso.session.cookie-secure=false"
        })
@ActiveProfiles("sso-test")
class SsoLoginIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private SsoUserDetailsService userDetailsService;

    @Autowired
    private SsoUserProfileService userProfileService;

    @Test
    void userDetailsServiceUsesGenericMessageForUnknownUserAndLoadsAdmin() {
        UsernameNotFoundException error = assertThrows(UsernameNotFoundException.class,
                () -> userDetailsService.loadUserByUsername("ghost-user"));
        assertEquals("Bad credentials", error.getMessage());

        UserDetails admin = userDetailsService.loadUserByUsername(SsoTestConfiguration.ADMIN_USERNAME);
        assertEquals(SsoTestConfiguration.ADMIN_USERNAME, admin.getUsername());
        assertEquals(SsoTestConfiguration.ADMIN_PASSWORD_HASH, admin.getPassword());
        assertTrue(admin.getAuthorities().stream()
                .anyMatch(authority -> ("ROLE_" + SsoTestConfiguration.ADMIN_ROLE_NO)
                        .equals(authority.getAuthority())));
    }

    @Test
    void userProfileServiceLoadsAdminProfileAndReturnsNullForUnknownUser() {
        assertEquals(new SsoUserProfile(SsoTestConfiguration.ADMIN_ID, SsoTestConfiguration.ADMIN_USERNAME,
                        SsoTestConfiguration.ADMIN_NICKNAME, SsoTestConfiguration.ADMIN_ROLE_NO),
                userProfileService.load(SsoTestConfiguration.ADMIN_USERNAME));
        assertNull(userProfileService.load("ghost-user"));
        assertNull(userProfileService.load(null));
    }

    @Test
    void loginPageRendersCsrfHiddenFieldAndSetsSsoSessionCookie() throws Exception {
        SsoTestClient client = new SsoTestClient(port);

        HttpResponse<String> response = client.get("/sso/login");

        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").contains("text/html"),
                response.headers().firstValue("Content-Type").orElse(""));
        String html = response.body();
        assertTrue(html.contains("name=\"_csrf\""), html);
        assertTrue(html.contains("action=\"/sso/login\""), html);
        assertTrue(html.contains("method=\"post\""), html);
        assertTrue(html.contains("name=\"username\""), html);
        assertTrue(html.contains("name=\"password\""), html);
        assertTrue(html.contains("name=\"captchaId\""), html);
        assertTrue(html.contains("name=\"captchaCode\""), html);
        String token = SsoTestClient.extractCsrfToken(html);
        assertFalse(token.isBlank());
        assertTrue(html.contains("value=\"" + token + "\""), html);

        String setCookies = String.join("\n", response.headers().allValues("set-cookie"));
        assertTrue(setCookies.contains("SSO_SESSION="), setCookies);
        assertTrue(setCookies.contains("HttpOnly"), setCookies);
        assertTrue(setCookies.contains("SameSite=Lax"), setCookies);
        assertTrue(client.cookie("SSO_SESSION").isPresent());
    }

    @Test
    void captchaEndpointReturnsDataUrlAndIdWithoutAnswer() throws Exception {
        SsoTestClient client = new SsoTestClient(port);

        HttpResponse<String> response = client.loadCaptcha();

        assertEquals(200, response.statusCode());
        String captchaId = SsoTestClient.extractCaptchaId(response.body());
        assertFalse(captchaId.isBlank());
        assertEquals("data:image/png;base64," + SsoTestConfiguration.CAPTCHA_IMAGE,
                SsoTestClient.extractImageDataUrl(response.body()));
        assertFalse(response.body().contains(SsoTestConfiguration.CAPTCHA_ANSWER),
                response.body());
    }

    @Test
    void loginPostWithoutCsrfTokenIsRejectedAndDoesNotAuthenticate() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        String captchaId = client.loadCaptchaId();
        Map<String, String> form = loginForm(null, SsoTestConfiguration.ADMIN_USERNAME,
                SsoTestConfiguration.ADMIN_PASSWORD, captchaId, SsoTestConfiguration.CAPTCHA_ANSWER);

        HttpResponse<String> response = client.postForm("/sso/login", form);

        assertEquals(403, response.statusCode());
        HttpResponse<String> protectedResponse = client.get("/sso/protected");
        assertEquals(302, protectedResponse.statusCode());
        assertTrue(location(protectedResponse).endsWith("/sso/login"),
                location(protectedResponse));
        HttpResponse<String> loginPage = client.get("/sso/login");
        assertEquals(200, loginPage.statusCode());
        assertTrue(loginPage.body().contains("action=\"/sso/login\""), loginPage.body());
    }

    @Test
    void loginPostWithStaleCsrfTokenFromAnotherSessionIsRejected() throws Exception {
        SsoTestClient otherSession = new SsoTestClient(port);
        String staleCsrf = otherSession.loadLoginPageAndExtractCsrf();

        SsoTestClient client = new SsoTestClient(port);
        client.loadLoginPageAndExtractCsrf();
        String captchaId = client.loadCaptchaId();
        Map<String, String> form = loginForm(staleCsrf, SsoTestConfiguration.ADMIN_USERNAME,
                SsoTestConfiguration.ADMIN_PASSWORD, captchaId, SsoTestConfiguration.CAPTCHA_ANSWER);

        HttpResponse<String> response = client.postForm("/sso/login", form);

        assertEquals(403, response.statusCode());
        HttpResponse<String> protectedResponse = client.get("/sso/protected");
        assertEquals(302, protectedResponse.statusCode());
        assertTrue(location(protectedResponse).endsWith("/sso/login"),
                location(protectedResponse));
    }

    @Test
    void wrongCaptchaRedirectsToErrorAndCaptchaIsConsumedOnlyOnce() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        String csrf = client.loadLoginPageAndExtractCsrf();
        String captchaId = client.loadCaptchaId();

        HttpResponse<String> wrongCaptcha = client.postForm("/sso/login",
                loginForm(csrf, SsoTestConfiguration.ADMIN_USERNAME,
                        SsoTestConfiguration.ADMIN_PASSWORD, captchaId, "WXYZ"));
        assertEquals(302, wrongCaptcha.statusCode());
        assertEquals("/sso/login?error", redirectPath(wrongCaptcha));

        HttpResponse<String> retryWithConsumedCaptcha = client.postForm("/sso/login",
                loginForm(csrf, SsoTestConfiguration.ADMIN_USERNAME,
                        SsoTestConfiguration.ADMIN_PASSWORD, captchaId, SsoTestConfiguration.CAPTCHA_ANSWER));
        assertEquals(302, retryWithConsumedCaptcha.statusCode());
        assertEquals("/sso/login?error", redirectPath(retryWithConsumedCaptcha));
    }

    @Test
    void wrongPasswordConsumesCaptchaBeforeAuthentication() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        String csrf = client.loadLoginPageAndExtractCsrf();
        String captchaId = client.loadCaptchaId();

        HttpResponse<String> wrongPassword = client.postForm("/sso/login",
                loginForm(csrf, SsoTestConfiguration.ADMIN_USERNAME, "wrong-password",
                        captchaId, SsoTestConfiguration.CAPTCHA_ANSWER));
        assertEquals(302, wrongPassword.statusCode());
        assertEquals("/sso/login?error", redirectPath(wrongPassword));

        HttpResponse<String> retryWithConsumedCaptcha = client.postForm("/sso/login",
                loginForm(csrf, SsoTestConfiguration.ADMIN_USERNAME,
                        SsoTestConfiguration.ADMIN_PASSWORD, captchaId, SsoTestConfiguration.CAPTCHA_ANSWER));
        assertEquals(302, retryWithConsumedCaptcha.statusCode());
        assertEquals("/sso/login?error", redirectPath(retryWithConsumedCaptcha));
    }

    @Test
    void failedLoginResponsesAreIndistinguishable() throws Exception {
        LoginAttempt wrongPassword = attempt(SsoTestConfiguration.ADMIN_USERNAME, "wrong-password",
                SsoTestConfiguration.CAPTCHA_ANSWER);
        LoginAttempt unknownUser = attempt("ghost-user", SsoTestConfiguration.ADMIN_PASSWORD,
                SsoTestConfiguration.CAPTCHA_ANSWER);
        LoginAttempt wrongCaptcha = attempt(SsoTestConfiguration.ADMIN_USERNAME,
                SsoTestConfiguration.ADMIN_PASSWORD, "NOPE");

        for (LoginAttempt loginAttempt : List.of(wrongPassword, unknownUser, wrongCaptcha)) {
            assertEquals(302, loginAttempt.response().statusCode());
            assertEquals("/sso/login?error", redirectPath(loginAttempt.response()));
        }
        assertEquals(redirectPath(wrongPassword.response()), redirectPath(unknownUser.response()));
        assertEquals(redirectPath(wrongPassword.response()), redirectPath(wrongCaptcha.response()));

        String wrongPasswordPage = normalizedErrorPage(wrongPassword.client());
        String unknownUserPage = normalizedErrorPage(unknownUser.client());
        String wrongCaptchaPage = normalizedErrorPage(wrongCaptcha.client());
        for (String page : List.of(wrongPasswordPage, unknownUserPage, wrongCaptchaPage)) {
            assertTrue(page.contains("用户名、密码或验证码错误"), page);
            assertFalse(page.contains("ghost-user"), page);
            assertFalse(page.contains("不存在"), page);
        }
        assertEquals(wrongPasswordPage, unknownUserPage);
        assertEquals(wrongPasswordPage, wrongCaptchaPage);
    }

    @Test
    void successfulLoginRedirectsToSuccessAndIssuesNewSsoSessionCookie() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        String csrf = client.loadLoginPageAndExtractCsrf();
        String initialSessionId = client.cookie("SSO_SESSION").orElseThrow();
        String captchaId = client.loadCaptchaId();

        HttpResponse<String> response = client.postForm("/sso/login",
                loginForm(csrf, SsoTestConfiguration.ADMIN_USERNAME,
                        SsoTestConfiguration.ADMIN_PASSWORD, captchaId, SsoTestConfiguration.CAPTCHA_ANSWER));

        assertEquals(302, response.statusCode());
        assertEquals("/sso/login?success=1", redirectPath(response));
        String setCookies = String.join("\n", response.headers().allValues("set-cookie"));
        assertTrue(setCookies.contains("SSO_SESSION="), setCookies);
        assertTrue(setCookies.contains("HttpOnly"), setCookies);
        assertTrue(setCookies.contains("SameSite=Lax"), setCookies);
        String newSessionId = client.cookie("SSO_SESSION").orElseThrow();
        assertNotEquals(initialSessionId, newSessionId);

        HttpResponse<String> protectedResponse = client.get("/sso/protected");
        assertNotEquals(302, protectedResponse.statusCode());

        HttpResponse<String> successPage = client.get("/sso/login?success=1");
        assertEquals(200, successPage.statusCode());
        assertTrue(successPage.body().contains("登录成功"), successPage.body());
    }

    private LoginAttempt attempt(String username, String password, String captchaCode) throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        String csrf = client.loadLoginPageAndExtractCsrf();
        String captchaId = client.loadCaptchaId();
        HttpResponse<String> response = client.postForm("/sso/login",
                loginForm(csrf, username, password, captchaId, captchaCode));
        return new LoginAttempt(client, response);
    }

    private String normalizedErrorPage(SsoTestClient client) throws Exception {
        HttpResponse<String> response = client.get("/sso/login?error");
        assertEquals(200, response.statusCode());
        String body = response.body();
        String token = SsoTestClient.extractCsrfToken(body);
        return body.replace(token, "TOKEN");
    }

    private static Map<String, String> loginForm(String csrf, String username, String password,
            String captchaId, String captchaCode) {
        Map<String, String> form = new HashMap<>();
        if (csrf != null) {
            form.put("_csrf", csrf);
        }
        form.put("username", username);
        form.put("password", password);
        form.put("captchaId", captchaId);
        form.put("captchaCode", captchaCode);
        return form;
    }

    private static String location(HttpResponse<String> response) {
        return response.headers().firstValue("Location").orElse("");
    }

    private static String redirectPath(HttpResponse<String> response) {
        String location = location(response);
        URI uri = URI.create(location);
        return uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
    }

    private record LoginAttempt(SsoTestClient client, HttpResponse<String> response) {
    }
}
