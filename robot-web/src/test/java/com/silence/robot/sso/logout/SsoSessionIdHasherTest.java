package com.silence.robot.sso.logout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class SsoSessionIdHasherTest {

    private final SsoSessionIdHasher hasher = new SsoSessionIdHasher();

    @Test
    void hashMatchesSha256Base64UrlWithoutPaddingForAsciiInput() {
        String hashed = hasher.hash("abc");

        assertEquals("ungWv48Bz-pBQUDeXa4iI7ADYaOWF3qctBD_YfIAFa0", hashed);
        assertEquals(43, hashed.length());
        assertFalse(hashed.contains("="), hashed);
        assertFalse(hashed.contains("+"), hashed);
        assertFalse(hashed.contains("/"), hashed);
    }

    @Test
    void hashIsDeterministicAndDistinctForDifferentSessionIds() {
        assertEquals(hasher.hash("session-1"), hasher.hash("session-1"));
        assertNotEquals(hasher.hash("session-1"), hasher.hash("session-2"));
    }
}
