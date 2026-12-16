package com.silence.robot.sso.auth;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SsoPasswordEncoderTest {

    private static final String ADMIN_SHIR0_HASH =
            "$shiro1$SHA-256$500000$hBsG+l2sDpYTExn0tcrC7g==$MQcHC5zwPCN6TVkcZHkp+GCbh+3qIDnnkweUzQ6gO+U=";

    private final SsoPasswordEncoder encoder = new SsoPasswordEncoder();

    @Test
    void matchesAdminShiroHash() {
        assertTrue(encoder.matches("123456", ADMIN_SHIR0_HASH));
        assertFalse(encoder.matches("wrong-password", ADMIN_SHIR0_HASH));
    }

    @Test
    void matchesBcryptPrefixedHash() {
        String bcryptHash = "{bcrypt}" + new BCryptPasswordEncoder().encode("secret");

        assertTrue(encoder.matches("secret", bcryptHash));
        assertFalse(encoder.matches("other", bcryptHash));
    }

    @Test
    void matchesNoopPrefixedHash() {
        assertTrue(encoder.matches("plain", "{noop}plain"));
        assertFalse(encoder.matches("plain", "{noop}different"));
        assertFalse(encoder.matches("plain", "plain"));
    }

    @Test
    void invalidOrUnknownHashesReturnFalseWithoutThrowing() {
        assertFalse(encoder.matches("123456", null));
        assertFalse(encoder.matches("123456", ""));
        assertFalse(encoder.matches("123456", "not-a-hash"));
        assertFalse(encoder.matches("123456", "$shiro1$garbage"));
        assertFalse(encoder.matches("123456", "{unknown}value"));
        assertFalse(encoder.matches("123456", "{bcrypt}not-a-bcrypt-hash"));
        assertFalse(encoder.matches(null, ADMIN_SHIR0_HASH));
        assertFalse(encoder.matches(null, "{noop}plain"));
    }
}
