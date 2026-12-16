package com.silence.robot.sso.store;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SsoStoreContractTest {

    private static final Duration LONG_TTL = Duration.ofHours(24);

    private final SsoStore store = new InMemorySsoStore();

    @Test
    void consumeCaptchaIsCaseInsensitiveAndOneTime() {
        store.saveCaptcha("captcha-1", "ABCD", Duration.ofSeconds(60));

        assertTrue(store.consumeCaptcha("captcha-1", "abcd"));
        assertFalse(store.consumeCaptcha("captcha-1", "abcd"));
    }

    @Test
    void consumeCaptchaWithWrongAnswerReturnsFalseAndConsumesId() {
        store.saveCaptcha("captcha-2", "ABCD", Duration.ofSeconds(60));

        assertFalse(store.consumeCaptcha("captcha-2", "WXYZ"));
        assertFalse(store.consumeCaptcha("captcha-2", "ABCD"));
    }

    @Test
    void consumeCaptchaWithUnknownIdReturnsFalse() {
        assertFalse(store.consumeCaptcha("missing-captcha", "ABCD"));
    }

    @Test
    void sessionClientsAndAuthorizationsAreIndependentPerSidAndDeletedIndependently() {
        store.addSessionClient("sid-a", "client-1", LONG_TTL);
        store.addSessionClient("sid-a", "client-2", LONG_TTL);
        store.addSessionClient("sid-b", "client-3", LONG_TTL);
        store.addSessionAuthorization("sid-a", "authorization-1", LONG_TTL);
        store.addSessionAuthorization("sid-b", "authorization-2", LONG_TTL);

        assertEquals(Set.of("client-1", "client-2"), store.findSessionClients("sid-a"));
        assertEquals(Set.of("client-3"), store.findSessionClients("sid-b"));
        assertEquals(Set.of("authorization-1"), store.findSessionAuthorizations("sid-a"));
        assertEquals(Set.of("authorization-2"), store.findSessionAuthorizations("sid-b"));

        store.deleteSessionData("sid-a");

        assertEquals(Set.of(), store.findSessionClients("sid-a"));
        assertEquals(Set.of(), store.findSessionAuthorizations("sid-a"));
        assertEquals(Set.of("client-3"), store.findSessionClients("sid-b"));
        assertEquals(Set.of("authorization-2"), store.findSessionAuthorizations("sid-b"));
    }

    @Test
    void markRefreshTokenUsedCanBeFoundByToken() {
        store.markRefreshTokenUsed("refresh-token-1", "authorization-1", LONG_TTL);

        assertEquals(Optional.of("authorization-1"),
                store.findAuthorizationIdForUsedRefreshToken("refresh-token-1"));
        assertEquals(Optional.empty(), store.findAuthorizationIdForUsedRefreshToken("refresh-token-2"));
    }

    @Test
    void recordAuthorizationIssuedAtDoesNotOverwriteFirstIssuedAt() {
        Instant firstIssuedAt = Instant.parse("2026-12-16T00:00:00Z");
        Instant secondIssuedAt = firstIssuedAt.plus(Duration.ofHours(10));

        store.recordAuthorizationIssuedAt("authorization-1", firstIssuedAt, LONG_TTL);
        store.recordAuthorizationIssuedAt("authorization-1", secondIssuedAt, LONG_TTL);

        assertFalse(store.isAuthorizationExpired("authorization-1", firstIssuedAt));
        assertFalse(store.isAuthorizationExpired("authorization-1", firstIssuedAt.plus(LONG_TTL).minusSeconds(1)));
        assertTrue(store.isAuthorizationExpired("authorization-1", firstIssuedAt.plus(Duration.ofHours(25))));
    }

    @Test
    void isAuthorizationExpiredReturnsFalseWhenIssuedAtIsUnknown() {
        assertFalse(store.isAuthorizationExpired("unknown-authorization", Instant.now()));
    }
}
