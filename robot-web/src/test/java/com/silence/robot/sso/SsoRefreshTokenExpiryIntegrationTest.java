package com.silence.robot.sso;

import com.silence.robot.sso.testsupport.SsoTestClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpResponse;

import static com.silence.robot.sso.SsoRefreshTestSupport.JSON;
import static com.silence.robot.sso.SsoRefreshTestSupport.requestRefreshToken;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(classes = SsoTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "silence.sso.session-store=memory",
                "silence.sso.issuer=http://localhost:18002",
                "silence.sso.session.cookie-secure=false",
                "silence.sso.refresh.absolute-timeout=0s"
        })
@ActiveProfiles("sso-test")
class SsoRefreshTokenExpiryIntegrationTest {

    @LocalServerPort
    private int port;

    @Test
    void refreshRejectedWithExactInvalidGrantOnceAuthorizationExceedsAbsoluteTimeout() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        JsonNode initialTokens = SsoRefreshTestSupport.obtainTokens(client, "refresh-expired");
        String refreshToken = initialTokens.get("refresh_token").asString();
        assertFalse(refreshToken.isBlank());

        HttpResponse<String> expiredResponse = requestRefreshToken(client, refreshToken);
        assertEquals(400, expiredResponse.statusCode(), expiredResponse.body());
        String contentType = expiredResponse.headers().firstValue("Content-Type").orElse("");
        assertTrue(contentType.startsWith("application/json"), contentType);
        assertEquals("{\"error\":\"invalid_grant\"}", expiredResponse.body());

        HttpResponse<String> retryResponse = requestRefreshToken(client, refreshToken);
        assertEquals(400, retryResponse.statusCode(), retryResponse.body());
        assertEquals("invalid_grant", JSON.readTree(retryResponse.body()).get("error").asString());
    }
}
