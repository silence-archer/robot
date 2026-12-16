package com.silence.robot.sso.store;

import com.silence.robot.sso.config.SsoProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisSsoStoreTest {

    private StringRedisTemplate redisTemplate;

    private ValueOperations<String, String> valueOperations;

    private SetOperations<String, String> setOperations;

    private SsoProperties properties;

    private RedisSsoStore store;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        setOperations = mock(SetOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(redisTemplate.opsForSet()).thenReturn(setOperations);
        properties = new SsoProperties();
        store = new RedisSsoStore(redisTemplate, properties);
    }

    @Test
    void saveCaptchaUsesExactKeyAndGivenTtl() {
        store.saveCaptcha("captcha-1", "ABCD", Duration.ofSeconds(60));

        verify(valueOperations).set("sso:captcha:captcha-1", "ABCD", Duration.ofSeconds(60));
    }

    @Test
    void consumeCaptchaUsesAtomicGetAndDeleteScriptAndComparesIgnoringCase() {
        stubCaptchaScriptResult("ABCD");

        assertTrue(store.consumeCaptcha("captcha-1", "abcd"));

        ArgumentCaptor<RedisScript<String>> scriptCaptor = scriptCaptor();
        verify(redisTemplate).execute(scriptCaptor.capture(), eq(List.of("sso:captcha:captcha-1")));
        String script = scriptCaptor.getValue().getScriptAsString().toUpperCase();
        assertTrue(script.contains("GET"), "captcha script must read the stored answer");
        assertTrue(script.contains("DEL"), "captcha script must delete the captcha key atomically");
    }

    @Test
    void consumeCaptchaReturnsFalseForWrongAnswerButStillConsumes() {
        stubCaptchaScriptResult("ABCD");

        assertFalse(store.consumeCaptcha("captcha-1", "WXYZ"));

        verify(redisTemplate).execute(anyScript(), eq(List.of("sso:captcha:captcha-1")));
    }

    @Test
    void consumeCaptchaReturnsFalseWhenIdIsMissingOrAlreadyConsumed() {
        when(redisTemplate.execute(RedisSsoStoreTest.<String>anyScript(), anyList()))
                .thenReturn("ABCD")
                .thenReturn(null);

        assertTrue(store.consumeCaptcha("captcha-1", "ABCD"));
        assertFalse(store.consumeCaptcha("captcha-1", "ABCD"));
        verify(redisTemplate, times(2)).execute(anyScript(), eq(List.of("sso:captcha:captcha-1")));
    }

    @Test
    void addSessionClientUsesExactKeyAndGivenTtlRatherThanConfiguredTimeout() {
        properties.getSession().setAbsoluteTimeout(Duration.ofHours(24));
        Duration ttl = Duration.ofHours(3);

        store.addSessionClient("sid-1", "client-1", ttl);

        verify(setOperations).add("sso:session:sid-1:clients", "client-1");
        verify(redisTemplate).expire("sso:session:sid-1:clients", ttl);
        verify(redisTemplate, times(0)).expire("sso:session:sid-1:clients", Duration.ofHours(24));
    }

    @Test
    void addSessionAuthorizationUsesExactKeyAndGivenTtlRatherThanConfiguredTimeout() {
        properties.getSession().setAbsoluteTimeout(Duration.ofHours(24));
        Duration ttl = Duration.ofHours(3);

        store.addSessionAuthorization("sid-1", "authorization-1", ttl);

        verify(setOperations).add("sso:session:sid-1:authorizations", "authorization-1");
        verify(redisTemplate).expire("sso:session:sid-1:authorizations", ttl);
        verify(redisTemplate, times(0)).expire("sso:session:sid-1:authorizations", Duration.ofHours(24));
    }

    @Test
    void findSessionClientsReadsExactKeyAndHandlesMissingSet() {
        when(setOperations.members("sso:session:sid-1:clients")).thenReturn(Set.of("client-1", "client-2"));
        when(setOperations.members("sso:session:sid-2:clients")).thenReturn(null);

        assertEquals(Set.of("client-1", "client-2"), store.findSessionClients("sid-1"));
        assertTrue(store.findSessionClients("sid-2").isEmpty());
        verify(setOperations).members("sso:session:sid-1:clients");
        verify(setOperations).members("sso:session:sid-2:clients");
    }

    @Test
    void findSessionAuthorizationsReadsExactKeyAndHandlesMissingSet() {
        when(setOperations.members("sso:session:sid-1:authorizations")).thenReturn(Set.of("authorization-1"));

        assertEquals(Set.of("authorization-1"), store.findSessionAuthorizations("sid-1"));
        assertTrue(store.findSessionAuthorizations("sid-2").isEmpty());
        verify(setOperations).members("sso:session:sid-1:authorizations");
    }

    @Test
    void deleteSessionDataDeletesBothSessionKeys() {
        store.deleteSessionData("sid-1");

        verify(redisTemplate).delete(List.of(
                "sso:session:sid-1:clients",
                "sso:session:sid-1:authorizations"));
    }

    @Test
    void markRefreshTokenUsedHashesTokenWithSha256Base64UrlAndUsesGivenTtl() throws Exception {
        String token = "refresh-token-1";
        Duration ttl = Duration.ofHours(24);

        store.markRefreshTokenUsed(token, "authorization-1", ttl);

        String expectedKey = "sso:refresh:used:" + sha256Base64Url(token);
        assertFalse(expectedKey.contains(token), "used refresh token key must not contain plaintext token");
        assertFalse(expectedKey.substring("sso:refresh:used:".length()).contains("="),
                "base64url digest must not be padded");
        verify(valueOperations).set(expectedKey, "authorization-1", ttl);
    }

    @Test
    void markRefreshTokenUsedProducesSameKeyForSameToken() throws Exception {
        String token = "same-refresh-token";
        Duration ttl = Duration.ofHours(24);

        store.markRefreshTokenUsed(token, "authorization-1", ttl);
        store.markRefreshTokenUsed(token, "authorization-2", ttl);

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOperations, times(2)).set(keyCaptor.capture(), anyString(), eq(ttl));
        assertEquals(Set.of("sso:refresh:used:" + sha256Base64Url(token)),
                new HashSet<>(keyCaptor.getAllValues()));
    }

    @Test
    void findAuthorizationIdForUsedRefreshTokenReadsHashedKey() throws Exception {
        String token = "refresh-token-1";
        String expectedKey = "sso:refresh:used:" + sha256Base64Url(token);
        when(valueOperations.get(expectedKey)).thenReturn("authorization-1");

        assertEquals(Optional.of("authorization-1"), store.findAuthorizationIdForUsedRefreshToken(token));
        verify(valueOperations).get(expectedKey);
    }

    @Test
    void findAuthorizationIdForUsedRefreshTokenReturnsEmptyWhenUnknown() throws Exception {
        String token = "unknown-refresh-token";
        when(valueOperations.get("sso:refresh:used:" + sha256Base64Url(token))).thenReturn(null);

        assertTrue(store.findAuthorizationIdForUsedRefreshToken(token).isEmpty());
    }

    @Test
    void recordAuthorizationIssuedAtUsesSetIfAbsentWithEpochMilliAndGivenTtl() {
        properties.getRefresh().setAbsoluteTimeout(Duration.ofHours(24));
        Instant issuedAt = Instant.parse("2026-12-16T08:00:00Z");
        Duration ttl = Duration.ofHours(12);

        store.recordAuthorizationIssuedAt("authorization-1", issuedAt, ttl);

        verify(valueOperations).setIfAbsent(
                "sso:refresh:issued:authorization-1",
                String.valueOf(issuedAt.toEpochMilli()),
                ttl);
        verify(valueOperations, times(0)).setIfAbsent(
                "sso:refresh:issued:authorization-1",
                String.valueOf(issuedAt.toEpochMilli()),
                Duration.ofHours(24));
    }

    @Test
    void isAuthorizationExpiredReturnsFalseWhenIssuedAtKeyIsMissing() {
        when(valueOperations.get("sso:refresh:issued:authorization-missing")).thenReturn(null);

        assertFalse(store.isAuthorizationExpired("authorization-missing",
                Instant.parse("2026-12-20T00:00:00Z")));
    }

    @Test
    void isAuthorizationExpiredReturnsFalseWhenIssuedAtValueIsMalformed() {
        when(valueOperations.get("sso:refresh:issued:authorization-1")).thenReturn("not-a-number");

        assertFalse(store.isAuthorizationExpired("authorization-1",
                Instant.parse("2026-12-20T00:00:00Z")));
    }

    @Test
    void isAuthorizationExpiredComparesNowAgainstIssuedAtPlusRefreshAbsoluteTimeout() {
        properties.getRefresh().setAbsoluteTimeout(Duration.ofHours(24));
        Instant issuedAt = Instant.parse("2026-12-16T00:00:00Z");
        when(valueOperations.get("sso:refresh:issued:authorization-1"))
                .thenReturn(String.valueOf(issuedAt.toEpochMilli()));

        assertFalse(store.isAuthorizationExpired("authorization-1", issuedAt));
        assertFalse(store.isAuthorizationExpired("authorization-1", issuedAt.plus(Duration.ofHours(24))));
        assertTrue(store.isAuthorizationExpired("authorization-1",
                issuedAt.plus(Duration.ofHours(24)).plusSeconds(1)));
    }

    @Test
    void isAuthorizationExpiredUsesConfiguredTimeoutWithRetentionTtlLongerThanAbsoluteWindow() {
        Duration absoluteTimeout = Duration.ofHours(2);
        properties.getRefresh().setAbsoluteTimeout(absoluteTimeout);
        Duration retentionTtl = absoluteTimeout.plus(Duration.ofHours(24));
        Instant issuedAt = Instant.parse("2026-12-16T00:00:00Z");
        when(valueOperations.get("sso:refresh:issued:authorization-1"))
                .thenReturn(String.valueOf(issuedAt.toEpochMilli()));

        store.recordAuthorizationIssuedAt("authorization-1", issuedAt, retentionTtl);

        assertTrue(retentionTtl.compareTo(absoluteTimeout) > 0,
                "retention TTL must outlive the absolute expiry window");
        verify(valueOperations).setIfAbsent(
                "sso:refresh:issued:authorization-1",
                String.valueOf(issuedAt.toEpochMilli()),
                retentionTtl);
        assertFalse(store.isAuthorizationExpired("authorization-1", issuedAt.plus(absoluteTimeout)));
        assertTrue(store.isAuthorizationExpired("authorization-1",
                issuedAt.plus(absoluteTimeout).plusSeconds(1)));
    }

    @SuppressWarnings("unchecked")
    private void stubCaptchaScriptResult(String result) {
        when(redisTemplate.execute(anyScript(), anyList())).thenReturn(result);
    }

    @SuppressWarnings("unchecked")
    private static <T> RedisScript<T> anyScript() {
        return any();
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<RedisScript<String>> scriptCaptor() {
        return ArgumentCaptor.forClass(RedisScript.class);
    }

    private static String sha256Base64Url(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }
}
