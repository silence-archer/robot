package com.silence.robot.sso.store;

import com.silence.robot.sso.config.SsoProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 基于 SSO 专用 Redis 的 {@link SsoStore} 实现，所有 SSO 键统一由此管理。
 */
public class RedisSsoStore implements SsoStore {

    private static final String CAPTCHA_KEY_PREFIX = "sso:captcha:";

    private static final String SESSION_KEY_PREFIX = "sso:session:";

    private static final String SESSION_CLIENTS_SUFFIX = ":clients";

    private static final String SESSION_AUTHORIZATIONS_SUFFIX = ":authorizations";

    private static final String USED_REFRESH_TOKEN_KEY_PREFIX = "sso:refresh:used:";

    private static final String ISSUED_AUTHORIZATION_KEY_PREFIX = "sso:refresh:issued:";

    private static final String CONSUME_CAPTCHA_SCRIPT_TEXT = """
            local value = redis.call('GET', KEYS[1])
            if value then
                redis.call('DEL', KEYS[1])
            end
            return value
            """;

    private static final RedisScript<String> CONSUME_CAPTCHA_SCRIPT =
            new DefaultRedisScript<>(CONSUME_CAPTCHA_SCRIPT_TEXT, String.class);

    private final StringRedisTemplate redisTemplate;

    private final SsoProperties properties;

    public RedisSsoStore(StringRedisTemplate redisTemplate, SsoProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    @Override
    public void saveCaptcha(String captchaId, String answer, Duration ttl) {
        redisTemplate.opsForValue().set(captchaKey(captchaId), answer, ttl);
    }

    @Override
    public boolean consumeCaptcha(String captchaId, String answer) {
        String storedAnswer = redisTemplate.execute(CONSUME_CAPTCHA_SCRIPT, List.of(captchaKey(captchaId)));
        return storedAnswer != null && answer != null && storedAnswer.equalsIgnoreCase(answer);
    }

    @Override
    public void addSessionClient(String sidHash, String clientId, Duration ttl) {
        String key = sessionClientsKey(sidHash);
        redisTemplate.opsForSet().add(key, clientId);
        redisTemplate.expire(key, properties.getSession().getAbsoluteTimeout());
    }

    @Override
    public Set<String> findSessionClients(String sidHash) {
        Set<String> clients = redisTemplate.opsForSet().members(sessionClientsKey(sidHash));
        return clients == null ? Set.of() : clients;
    }

    @Override
    public void addSessionAuthorization(String sidHash, String authorizationId, Duration ttl) {
        String key = sessionAuthorizationsKey(sidHash);
        redisTemplate.opsForSet().add(key, authorizationId);
        redisTemplate.expire(key, properties.getSession().getAbsoluteTimeout());
    }

    @Override
    public Set<String> findSessionAuthorizations(String sidHash) {
        Set<String> authorizations = redisTemplate.opsForSet().members(sessionAuthorizationsKey(sidHash));
        return authorizations == null ? Set.of() : authorizations;
    }

    @Override
    public void deleteSessionData(String sidHash) {
        redisTemplate.delete(List.of(sessionClientsKey(sidHash), sessionAuthorizationsKey(sidHash)));
    }

    @Override
    public void markRefreshTokenUsed(String refreshToken, String authorizationId, Duration ttl) {
        redisTemplate.opsForValue().set(usedRefreshTokenKey(refreshToken), authorizationId, ttl);
    }

    @Override
    public Optional<String> findAuthorizationIdForUsedRefreshToken(String refreshToken) {
        return Optional.ofNullable(redisTemplate.opsForValue().get(usedRefreshTokenKey(refreshToken)));
    }

    @Override
    public void recordAuthorizationIssuedAt(String authorizationId, Instant issuedAt, Duration ttl) {
        redisTemplate.opsForValue().setIfAbsent(
                issuedAuthorizationKey(authorizationId),
                String.valueOf(issuedAt.toEpochMilli()),
                properties.getRefresh().getAbsoluteTimeout());
    }

    @Override
    public boolean isAuthorizationExpired(String authorizationId, Instant now) {
        String issuedAtMillis = redisTemplate.opsForValue().get(issuedAuthorizationKey(authorizationId));
        if (issuedAtMillis == null) {
            return false;
        }
        Instant issuedAt = Instant.ofEpochMilli(Long.parseLong(issuedAtMillis));
        return now.isAfter(issuedAt.plus(properties.getRefresh().getAbsoluteTimeout()));
    }

    private static String captchaKey(String captchaId) {
        return CAPTCHA_KEY_PREFIX + captchaId;
    }

    private static String sessionClientsKey(String sidHash) {
        return SESSION_KEY_PREFIX + sidHash + SESSION_CLIENTS_SUFFIX;
    }

    private static String sessionAuthorizationsKey(String sidHash) {
        return SESSION_KEY_PREFIX + sidHash + SESSION_AUTHORIZATIONS_SUFFIX;
    }

    private static String usedRefreshTokenKey(String refreshToken) {
        return USED_REFRESH_TOKEN_KEY_PREFIX + sha256Base64Url(refreshToken);
    }

    private static String issuedAuthorizationKey(String authorizationId) {
        return ISSUED_AUTHORIZATION_KEY_PREFIX + authorizationId;
    }

    private static String sha256Base64Url(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm is not available", e);
        }
    }
}
