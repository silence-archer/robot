package com.silence.robot.sso.logout;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.silence.robot.sso.config.SsoKeyConfiguration;
import com.silence.robot.sso.config.SsoProperties;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SsoLogoutTokenFactoryTest {

    private static final String ISSUER = "http://localhost:18002";

    private static final String BACKCHANNEL_LOGOUT_EVENT =
            "http://schemas.openid.net/event/backchannel-logout";

    @Test
    void createsSignedBackchannelLogoutTokenWithRequiredClaimsAndNoNonce() {
        SsoProperties properties = testProperties();
        SsoKeyConfiguration keyConfiguration = new SsoKeyConfiguration();
        JWKSource<SecurityContext> jwkSource = keyConfiguration.jwkSource(properties);
        JwtEncoder encoder = keyConfiguration.jwtEncoder(jwkSource);
        JwtDecoder decoder = keyConfiguration.jwtDecoder(jwkSource);
        SsoLogoutTokenFactory factory = new SsoLogoutTokenFactory(encoder, properties);

        String token = factory.create("100000", "sid-hash-1", "test-client");

        assertNotNull(token);
        Jwt jwt = decoder.decode(token);
        assertEquals(ISSUER, jwt.getClaimAsString("iss"));
        assertEquals(List.of("test-client"), jwt.getAudience());
        assertEquals("100000", jwt.getSubject());
        assertEquals("sid-hash-1", jwt.getClaimAsString("sid"));
        assertNotNull(jwt.getId());
        assertFalse(jwt.getId().isBlank());
        assertNotNull(jwt.getIssuedAt());
        assertNotNull(jwt.getExpiresAt());
        assertEquals(Duration.ofSeconds(120), Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()));
        Map<String, Object> events = jwt.getClaim("events");
        assertNotNull(events);
        assertTrue(events.containsKey(BACKCHANNEL_LOGOUT_EVENT), events.toString());
        assertEquals(Map.of(), events.get(BACKCHANNEL_LOGOUT_EVENT));
        assertNull(jwt.getClaim("nonce"));
        assertFalse(jwt.getClaims().containsKey("nonce"));
    }

    @Test
    void createsDistinctJtiForEachToken() {
        SsoProperties properties = testProperties();
        SsoKeyConfiguration keyConfiguration = new SsoKeyConfiguration();
        JWKSource<SecurityContext> jwkSource = keyConfiguration.jwkSource(properties);
        JwtEncoder encoder = keyConfiguration.jwtEncoder(jwkSource);
        JwtDecoder decoder = keyConfiguration.jwtDecoder(jwkSource);
        SsoLogoutTokenFactory factory = new SsoLogoutTokenFactory(encoder, properties);

        String firstToken = factory.create("100000", "sid-1", "test-client");
        String secondToken = factory.create("100000", "sid-1", "test-client");

        Jwt first = decoder.decode(firstToken);
        Jwt second = decoder.decode(secondToken);
        assertNotEquals(first.getId(), second.getId());
        assertEquals(List.of("test-client"), first.getAudience());
        assertEquals(List.of("test-client"), second.getAudience());
        assertTrue(Duration.between(first.getIssuedAt(), first.getExpiresAt()).toSeconds() == 120L);
    }

    @Test
    void expiryUsesConfiguredLogoutTokenValidity() {
        SsoProperties properties = testProperties();
        properties.getLogout().setTokenValidity(Duration.ofSeconds(45));
        SsoKeyConfiguration keyConfiguration = new SsoKeyConfiguration();
        JWKSource<SecurityContext> jwkSource = keyConfiguration.jwkSource(properties);
        JwtEncoder encoder = keyConfiguration.jwtEncoder(jwkSource);
        JwtDecoder decoder = keyConfiguration.jwtDecoder(jwkSource);
        SsoLogoutTokenFactory factory = new SsoLogoutTokenFactory(encoder, properties);

        Jwt jwt = decoder.decode(factory.create("100000", "sid-1", "test-client"));

        Instant issuedAt = jwt.getIssuedAt();
        Instant expiresAt = jwt.getExpiresAt();
        assertEquals(Duration.ofSeconds(45), Duration.between(issuedAt, expiresAt));
    }

    @Test
    void rejectsTokenWhenSubjectAndSidAreBothBlank() {
        SsoProperties properties = testProperties();
        SsoKeyConfiguration keyConfiguration = new SsoKeyConfiguration();
        JWKSource<SecurityContext> jwkSource = keyConfiguration.jwkSource(properties);
        JwtEncoder encoder = keyConfiguration.jwtEncoder(jwkSource);
        SsoLogoutTokenFactory factory = new SsoLogoutTokenFactory(encoder, properties);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> factory.create(" ", null, "test-client"));

        assertTrue(exception.getMessage().contains("subject and sid"), exception.getMessage());
    }

    @Test
    void acceptsTokenWhenOnlySubjectOrOnlySidIsPresent() {
        SsoProperties properties = testProperties();
        SsoKeyConfiguration keyConfiguration = new SsoKeyConfiguration();
        JWKSource<SecurityContext> jwkSource = keyConfiguration.jwkSource(properties);
        JwtEncoder encoder = keyConfiguration.jwtEncoder(jwkSource);
        JwtDecoder decoder = keyConfiguration.jwtDecoder(jwkSource);
        SsoLogoutTokenFactory factory = new SsoLogoutTokenFactory(encoder, properties);

        Jwt subjectOnly = decoder.decode(factory.create("100000", null, "test-client"));
        assertEquals("100000", subjectOnly.getSubject());
        assertFalse(subjectOnly.getClaims().containsKey("sid"));
        Jwt sidOnly = decoder.decode(factory.create(" ", "sid-only", "test-client"));
        assertNull(sidOnly.getSubject());
        assertEquals("sid-only", sidOnly.getClaimAsString("sid"));
        assertDoesNotThrow(() -> factory.create("100000", "", "test-client"));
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
            return Path.of(SsoLogoutTokenFactoryTest.class.getClassLoader().getResource(name).toURI()).toString();
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Failed to resolve test resource: " + name, e);
        }
    }
}
