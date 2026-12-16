package com.silence.robot.sso;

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

import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import static com.silence.robot.sso.SsoRefreshTestSupport.ISSUER;
import static com.silence.robot.sso.SsoRefreshTestSupport.JSON;
import static com.silence.robot.sso.SsoRefreshTestSupport.requestRefreshToken;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(classes = SsoTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "silence.sso.session-store=memory",
                "silence.sso.issuer=http://localhost:18002",
                "silence.sso.session.cookie-secure=false"
        })
@ActiveProfiles("sso-test")
class SsoRefreshTokenIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Test
    void refreshRotatesRefreshTokenAndReplayingOldTokenRevokesWholeAuthorization() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        JsonNode initialTokens = SsoRefreshTestSupport.obtainTokens(client, "refresh-rotation");
        String oldRefreshToken = initialTokens.get("refresh_token").asString();
        assertFalse(oldRefreshToken.isBlank());

        HttpResponse<String> refreshResponse = requestRefreshToken(client, oldRefreshToken);
        assertEquals(200, refreshResponse.statusCode(), refreshResponse.body());
        JsonNode refreshedTokens = JSON.readTree(refreshResponse.body());
        String newRefreshToken = refreshedTokens.get("refresh_token").asString();
        String newAccessToken = refreshedTokens.get("access_token").asString();
        String newIdToken = refreshedTokens.get("id_token").asString();
        assertFalse(newRefreshToken.isBlank());
        assertNotEquals(oldRefreshToken, newRefreshToken);
        assertEquals("Bearer", refreshedTokens.get("token_type").asString());
        assertValidTokensWithAdminSubject(newAccessToken, newIdToken);

        HttpResponse<String> replayResponse = requestRefreshToken(client, oldRefreshToken);
        assertEquals(400, replayResponse.statusCode(), replayResponse.body());
        assertJsonContentType(replayResponse);
        assertEquals("no-store", replayResponse.headers().firstValue("Cache-Control").orElse(""));
        assertEquals("no-cache", replayResponse.headers().firstValue("Pragma").orElse(""));
        assertEquals("{\"error\":\"invalid_grant\"}", replayResponse.body());

        HttpResponse<String> revokedResponse = requestRefreshToken(client, newRefreshToken);
        assertEquals(400, revokedResponse.statusCode(), revokedResponse.body());
        assertJsonContentType(revokedResponse);
        assertEquals("invalid_grant", JSON.readTree(revokedResponse.body()).get("error").asString());
    }

    @Test
    void unknownRefreshTokenReturnsInvalidGrantWithoutRevokingOtherAuthorizations() throws Exception {
        SsoTestClient client = new SsoTestClient(port);
        JsonNode initialTokens = SsoRefreshTestSupport.obtainTokens(client, "unknown-refresh");
        String refreshToken = initialTokens.get("refresh_token").asString();
        assertFalse(refreshToken.isBlank());

        HttpResponse<String> unknownResponse =
                requestRefreshToken(client, "unknown-refresh-token-" + UUID.randomUUID());
        assertEquals(400, unknownResponse.statusCode(), unknownResponse.body());
        assertJsonContentType(unknownResponse);
        assertEquals("invalid_grant", JSON.readTree(unknownResponse.body()).get("error").asString());

        HttpResponse<String> refreshResponse = requestRefreshToken(client, refreshToken);
        assertEquals(200, refreshResponse.statusCode(), refreshResponse.body());
        JsonNode refreshedTokens = JSON.readTree(refreshResponse.body());
        assertNotEquals(refreshToken, refreshedTokens.get("refresh_token").asString());
        assertValidTokensWithAdminSubject(refreshedTokens.get("access_token").asString(),
                refreshedTokens.get("id_token").asString());
    }

    private void assertValidTokensWithAdminSubject(String accessToken, String idToken) {
        assertFalse(accessToken.isBlank());
        assertFalse(idToken.isBlank());
        for (Jwt jwt : List.of(jwtDecoder.decode(accessToken), jwtDecoder.decode(idToken))) {
            assertEquals(ISSUER, jwt.getClaimAsString("iss"));
            assertEquals(SsoTestConfiguration.ADMIN_ID, jwt.getClaimAsString("sub"));
            assertEquals(SsoTestConfiguration.ADMIN_USERNAME, jwt.getClaimAsString("preferred_username"));
            assertEquals(SsoTestConfiguration.ADMIN_NICKNAME, jwt.getClaimAsString("name"));
            assertEquals(SsoTestConfiguration.ADMIN_ROLE_NO, jwt.getClaimAsString("role_no"));
            assertNotNull(jwt.getIssuedAt());
        }
        assertTrue(jwtDecoder.decode(idToken).getClaimAsString("sid") != null);
    }

    private static void assertJsonContentType(HttpResponse<String> response) {
        String contentType = response.headers().firstValue("Content-Type").orElse("");
        assertTrue(contentType.startsWith("application/json"), contentType);
    }
}
