package com.silence.robot.sso.config;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SsoKeyConfigurationTest {

    private static final String KEY_ID = "sso-key-1";

    private final SsoKeyConfiguration configuration = new SsoKeyConfiguration();

    @Test
    void jwkSourceSignsAndDecodesRs256TokenWithConfiguredKeyId() {
        SsoProperties properties = testProperties();

        JWKSource<SecurityContext> jwkSource = configuration.jwkSource(properties);
        JwtEncoder encoder = configuration.jwtEncoder(jwkSource);
        JwtDecoder decoder = configuration.jwtDecoder(jwkSource);

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject("100000")
                .claim("role_no", "roleNo0001")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        Jwt encoded = encoder.encode(JwtEncoderParameters.from(claims));
        Jwt decoded = decoder.decode(encoded.getTokenValue());

        assertEquals(KEY_ID, decoded.getHeaders().get("kid"));
        assertEquals("RS256", decoded.getHeaders().get("alg"));
        assertEquals("100000", decoded.getSubject());
        assertEquals("roleNo0001", decoded.getClaimAsString("role_no"));
    }

    @Test
    void missingPrivateKeyFileFailsWithPath(@TempDir Path tempDir) {
        SsoProperties properties = testProperties();
        Path missing = tempDir.resolve("missing-private.pem");
        properties.getKey().setPrivateKeyPath(missing.toString());

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> configuration.jwkSource(properties));

        assertTrue(exception.getMessage().contains(missing.toString()), exception.getMessage());
    }

    @Test
    void missingPublicKeyFileFailsWithPath(@TempDir Path tempDir) {
        SsoProperties properties = testProperties();
        Path missing = tempDir.resolve("missing-public.pem");
        properties.getKey().setPublicKeyPath(missing.toString());

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> configuration.jwkSource(properties));

        assertTrue(exception.getMessage().contains(missing.toString()), exception.getMessage());
    }

    @Test
    void blankPrivateKeyPathFailsWithPropertyName() {
        SsoProperties properties = testProperties();
        properties.getKey().setPrivateKeyPath(" ");

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> configuration.jwkSource(properties));

        assertTrue(exception.getMessage().contains("silence.sso.key.private-key-path"), exception.getMessage());
    }

    @Test
    void malformedPrivateKeyFailsWithPath(@TempDir Path tempDir) throws Exception {
        Path malformed = tempDir.resolve("malformed-private.pem");
        Files.writeString(malformed, "not a pem key", StandardCharsets.UTF_8);
        SsoProperties properties = testProperties();
        properties.getKey().setPrivateKeyPath(malformed.toString());

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> configuration.jwkSource(properties));

        assertTrue(exception.getMessage().contains(malformed.toString()), exception.getMessage());
    }

    @Test
    void blankKeyIdFailsWithPropertyName() {
        SsoProperties properties = testProperties();
        properties.getKey().setKeyId("");

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> configuration.jwkSource(properties));

        assertTrue(exception.getMessage().contains("silence.sso.key.key-id"), exception.getMessage());
    }

    private static SsoProperties testProperties() {
        SsoProperties properties = new SsoProperties();
        properties.getKey().setKeyId(KEY_ID);
        properties.getKey().setPrivateKeyPath(resourcePath("sso/test-private.pem"));
        properties.getKey().setPublicKeyPath(resourcePath("sso/test-public.pem"));
        return properties;
    }

    private static String resourcePath(String name) {
        try {
            return Path.of(SsoKeyConfigurationTest.class.getClassLoader().getResource(name).toURI()).toString();
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Failed to resolve test resource: " + name, e);
        }
    }
}
