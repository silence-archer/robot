package com.silence.robot.sso.store;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 测试用内存 {@link SsoStore} 实现，与 Redis 实现保持同一契约。
 */
public class InMemorySsoStore implements SsoStore {

    private final Map<String, String> captchas = new ConcurrentHashMap<>();

    private final Map<String, Set<String>> sessionClients = new ConcurrentHashMap<>();

    private final Map<String, Set<String>> sessionAuthorizations = new ConcurrentHashMap<>();

    private final Map<String, String> usedRefreshTokens = new ConcurrentHashMap<>();

    private final Map<String, IssuedAuthorization> issuedAuthorizations = new ConcurrentHashMap<>();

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
        issuedAuthorizations.putIfAbsent(authorizationId, new IssuedAuthorization(issuedAt, ttl));
    }

    @Override
    public boolean isAuthorizationExpired(String authorizationId, Instant now) {
        IssuedAuthorization issued = issuedAuthorizations.get(authorizationId);
        if (issued == null) {
            return false;
        }
        return now.isAfter(issued.issuedAt().plus(issued.absoluteTimeout()));
    }

    private record IssuedAuthorization(Instant issuedAt, Duration absoluteTimeout) {
    }
}
