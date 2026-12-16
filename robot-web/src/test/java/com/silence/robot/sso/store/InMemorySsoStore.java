package com.silence.robot.sso.store;

import com.silence.robot.sso.config.SsoProperties;
import org.springframework.util.Assert;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 测试用内存 {@link SsoStore} 实现，与 Redis 实现保持同一契约：
 * 绝对有效期始终由 {@code silence.sso.refresh.absolute-timeout} 决定，
 * issuedAt 键按写入时传入的保留 TTL 过期，过期后按键不存在处理（返回 false，后续写入可重建）。
 */
public class InMemorySsoStore implements SsoStore {

    private final SsoProperties properties;

    private final Map<String, String> captchas = new ConcurrentHashMap<>();

    private final Map<String, Set<String>> sessionClients = new ConcurrentHashMap<>();

    private final Map<String, Set<String>> sessionAuthorizations = new ConcurrentHashMap<>();

    private final Map<String, String> usedRefreshTokens = new ConcurrentHashMap<>();

    private final Map<String, IssuedAuthorization> issuedAuthorizations = new ConcurrentHashMap<>();

    public InMemorySsoStore(SsoProperties properties) {
        Assert.notNull(properties, "properties cannot be null");
        this.properties = properties;
    }

    @Override
    public void saveCaptcha(String captchaId, String answer, Duration ttl) {
        captchas.put(captchaId, answer);
    }

    @Override
    public boolean consumeCaptcha(String captchaId, String answer) {
        String stored = captchas.remove(captchaId);
        return stored != null && answer != null && stored.equalsIgnoreCase(answer);
    }

    @Override
    public void addSessionClient(String sidHash, String clientId, Duration ttl) {
        sessionClients.computeIfAbsent(sidHash, key -> ConcurrentHashMap.newKeySet()).add(clientId);
    }

    @Override
    public Set<String> findSessionClients(String sidHash) {
        Set<String> clients = sessionClients.get(sidHash);
        return clients == null ? Set.of() : Set.copyOf(clients);
    }

    @Override
    public void addSessionAuthorization(String sidHash, String authorizationId, Duration ttl) {
        sessionAuthorizations.computeIfAbsent(sidHash, key -> ConcurrentHashMap.newKeySet()).add(authorizationId);
    }

    @Override
    public Set<String> findSessionAuthorizations(String sidHash) {
        Set<String> authorizations = sessionAuthorizations.get(sidHash);
        return authorizations == null ? Set.of() : Set.copyOf(authorizations);
    }

    @Override
    public void deleteSessionData(String sidHash) {
        sessionClients.remove(sidHash);
        sessionAuthorizations.remove(sidHash);
    }

    @Override
    public void markRefreshTokenUsed(String refreshToken, String authorizationId, Duration ttl) {
        usedRefreshTokens.put(refreshToken, authorizationId);
    }

    @Override
    public Optional<String> findAuthorizationIdForUsedRefreshToken(String refreshToken) {
        return Optional.ofNullable(usedRefreshTokens.get(refreshToken));
    }

    @Override
    public void recordAuthorizationIssuedAt(String authorizationId, Instant issuedAt, Duration ttl) {
        IssuedAuthorization candidate = new IssuedAuthorization(issuedAt, ttl);
        issuedAuthorizations.compute(authorizationId, (key, existing) -> {
            if (existing == null || isRetentionElapsed(existing, issuedAt)) {
                return candidate;
            }
            return existing;
        });
    }

    @Override
    public boolean isAuthorizationExpired(String authorizationId, Instant now) {
        IssuedAuthorization issued = issuedAuthorizations.get(authorizationId);
        if (issued == null || isRetentionElapsed(issued, now)) {
            return false;
        }
        return now.isAfter(issued.issuedAt().plus(properties.getRefresh().getAbsoluteTimeout()));
    }

    private static boolean isRetentionElapsed(IssuedAuthorization issued, Instant now) {
        return now.isAfter(issued.issuedAt().plus(issued.retentionTtl()));
    }

    private record IssuedAuthorization(Instant issuedAt, Duration retentionTtl) {
    }
}
