package com.silence.robot.sso.store;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

/**
 * SSO 验证码、会话关联与刷新令牌状态存储。
 */
public interface SsoStore {

    void saveCaptcha(String captchaId, String answer, Duration ttl);

    /**
     * 一次性消费验证码，比较忽略大小写；无论答案是否正确都会删除该 captchaId。
     */
    boolean consumeCaptcha(String captchaId, String answer);

    void addSessionClient(String sidHash, String clientId, Duration ttl);

    Set<String> findSessionClients(String sidHash);

    void addSessionAuthorization(String sidHash, String authorizationId, Duration ttl);

    Set<String> findSessionAuthorizations(String sidHash);

    void deleteSessionData(String sidHash);

    void markRefreshTokenUsed(String refreshToken, String authorizationId, Duration ttl);

    Optional<String> findAuthorizationIdForUsedRefreshToken(String refreshToken);

    /**
     * 记录授权首次签发时间，已存在时不覆盖（setIfAbsent 语义）。
     */
    void recordAuthorizationIssuedAt(String authorizationId, Instant issuedAt, Duration ttl);

    /**
     * 当授权签发时间键不存在时返回 false（由 SAS refresh token 过期兜底）。
     */
    boolean isAuthorizationExpired(String authorizationId, Instant now);
}
