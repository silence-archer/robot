package com.silence.robot.sso.store;

import com.silence.robot.sso.config.SsoProperties;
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

    private static final Duration RETENTION_TTL = Duration.ofHours(24).plus(Duration.ofHours(24));

    private final SsoStore store = new InMemorySsoStore(new SsoProperties());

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

        store.recordAuthorizationIssuedAt("authorization-1", firstIssuedAt, RETENTION_TTL);
        store.recordAuthorizationIssuedAt("authorization-1", secondIssuedAt, RETENTION_TTL);

        assertFalse(store.isAuthorizationExpired("authorization-1", firstIssuedAt));
        assertFalse(store.isAuthorizationExpired("authorization-1", firstIssuedAt.plus(Duration.ofHours(24))));
        assertTrue(store.isAuthorizationExpired("authorization-1", firstIssuedAt.plus(Duration.ofHours(25))));
    }

    @Test
    void authorizationExpiryUsesConfiguredAbsoluteTimeoutWhileIssuedAtRetentionKeyExists() {
        SsoProperties properties = new SsoProperties();
        properties.getRefresh().setAbsoluteTimeout(Duration.ofHours(2));
        SsoStore configuredStore = new InMemorySsoStore(properties);
        Instant issuedAt = Instant.parse("2026-12-16T00:00:00Z");

        configuredStore.recordAuthorizationIssuedAt("authorization-2", issuedAt, Duration.ofHours(26));

        assertFalse(configuredStore.isAuthorizationExpired("authorization-2", issuedAt.plus(Duration.ofHours(2))));
        assertTrue(configuredStore.isAuthorizationExpired("authorization-2", issuedAt.plus(Duration.ofHours(3))));
    }

    @Test
    void expiredIssuedAtRetentionKeyBehavesLikeMissingKeyAndCanBeRecreated() {
        Instant issuedAt = Instant.parse("2026-12-16T00:00:00Z");
        store.recordAuthorizationIssuedAt("authorization-1", issuedAt, RETENTION_TTL);

        assertTrue(store.isAuthorizationExpired("authorization-1", issuedAt.plus(Duration.ofHours(25))));

        Instant afterRetention = issuedAt.plus(RETENTION_TTL).plusSeconds(1);
        assertFalse(store.isAuthorizationExpired("authorization-1", afterRetention));

        Instant reissuedAt = afterRetention.plusSeconds(10);
        store.recordAuthorizationIssuedAt("authorization-1", reissuedAt, RETENTION_TTL);
        assertFalse(store.isAuthorizationExpired("authorization-1", reissuedAt));
        assertTrue(store.isAuthorizationExpired("authorization-1", reissuedAt.plus(Duration.ofHours(25))));
    }

    @Test
    void isAuthorizationExpiredReturnsFalseWhenIssuedAtIsUnknown() {
        assertFalse(store.isAuthorizationExpired("unknown-authorization", Instant.now()));
    }
}
