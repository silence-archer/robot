package com.silence.robot.sso.logout;

import com.silence.robot.sso.client.SsoClientDirectory;
import com.silence.robot.sso.client.SsoClientSettings;
import com.silence.robot.sso.config.SsoProperties;
import com.silence.robot.sso.store.SsoStore;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * 单点登出核心服务：同步吊销会话关联的授权记录、收集目标客户端并异步并行发送 Back-Channel Logout Token，
 * 最后清理会话关联数据；任何单个目标失败只记录日志，不影响其他目标与浏览器登出响应。
 */
public class SsoLogoutService {

    private static final Logger logger = LoggerFactory.getLogger(SsoLogoutService.class);

    private final SsoStore ssoStore;

    private final OAuth2AuthorizationService authorizationService;

    private final SsoClientDirectory clientDirectory;

    private final SsoLogoutTokenFactory logoutTokenFactory;

    private final SsoLogoutHttpClient logoutHttpClient;

    private final Executor logoutExecutor;

    public SsoLogoutService(SsoStore ssoStore, OAuth2AuthorizationService authorizationService,
            SsoClientDirectory clientDirectory, SsoLogoutTokenFactory logoutTokenFactory,
            SsoLogoutHttpClient logoutHttpClient, SsoProperties properties,
            @Qualifier("ssoLogoutExecutor") Executor logoutExecutor) {
        Assert.notNull(ssoStore, "ssoStore cannot be null");
        Assert.notNull(authorizationService, "authorizationService cannot be null");
        Assert.notNull(clientDirectory, "clientDirectory cannot be null");
        Assert.notNull(logoutTokenFactory, "logoutTokenFactory cannot be null");
        Assert.notNull(logoutHttpClient, "logoutHttpClient cannot be null");
        Assert.notNull(properties, "properties cannot be null");
        Assert.notNull(logoutExecutor, "logoutExecutor cannot be null");
        this.ssoStore = ssoStore;
        this.authorizationService = authorizationService;
        this.clientDirectory = clientDirectory;
        this.logoutTokenFactory = logoutTokenFactory;
        this.logoutHttpClient = logoutHttpClient;
        this.logoutExecutor = logoutExecutor;
    }

    public void logout(@Nullable String sidHash, @Nullable String subject) {
        boolean hasSid = StringUtils.hasText(sidHash);
        boolean hasSubject = StringUtils.hasText(subject);
        if (!hasSid && !hasSubject) {
            return;
        }
        if (hasSid) {
            revokeAuthorizations(sidHash);
        }
        List<LogoutTarget> targets = resolveTargets(hasSid ? sidHash : null);
        if (hasSid) {
            ssoStore.deleteSessionData(sidHash);
        }
        for (LogoutTarget target : targets) {
            scheduleNotification(target, hasSid ? sidHash : null, hasSubject ? subject : null);
        }
    }

    private void revokeAuthorizations(String sidHash) {
        Set<String> authorizationIds = ssoStore.findSessionAuthorizations(sidHash);
        if (authorizationIds == null || authorizationIds.isEmpty()) {
            return;
        }
        for (String authorizationId : authorizationIds) {
            try {
                OAuth2Authorization authorization = authorizationService.findById(authorizationId);
                if (authorization != null) {
                    authorizationService.remove(authorization);
                }
            } catch (RuntimeException e) {
                logger.error("Failed to revoke SSO authorization for session sid={} authorizationId={}",
                        sidHash, authorizationId, e);
            }
        }
    }

    private List<LogoutTarget> resolveTargets(@Nullable String sidHash) {
        List<LogoutTarget> targets = new ArrayList<>();
        Set<String> sessionClientIds = sidHash != null ? ssoStore.findSessionClients(sidHash) : null;
        if (sessionClientIds != null && !sessionClientIds.isEmpty()) {
            for (String clientId : sessionClientIds) {
                clientDirectory.findByClientId(clientId)
                        .ifPresent(client -> addTargetIfBackchannelConfigured(targets, client));
            }
        } else {
            for (RegisteredClient client : clientDirectory.findAll()) {
                addTargetIfBackchannelConfigured(targets, client);
            }
        }
        return targets;
    }

    private static void addTargetIfBackchannelConfigured(List<LogoutTarget> targets, RegisteredClient client) {
        String backchannelUri = SsoClientSettings.backchannelLogoutUri(client);
        if (StringUtils.hasText(backchannelUri)) {
            targets.add(new LogoutTarget(client.getClientId(), backchannelUri));
        }
    }

    private void scheduleNotification(LogoutTarget target, @Nullable String sidHash, @Nullable String subject) {
        try {
            CompletableFuture.runAsync(() -> notifyTarget(target, sidHash, subject), logoutExecutor);
        } catch (RuntimeException e) {
            logger.error("Failed to schedule back-channel logout notification for clientId={} uri={}",
                    target.clientId(), target.uri(), e);
        }
    }

    private void notifyTarget(LogoutTarget target, @Nullable String sidHash, @Nullable String subject) {
        try {
            String logoutToken = logoutTokenFactory.create(subject, sidHash, target.clientId());
            logoutHttpClient.postLogoutToken(target.uri(), logoutToken);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.error("Back-channel logout notification interrupted for clientId={} uri={}",
                    target.clientId(), target.uri());
        } catch (Exception e) {
            logger.error("Back-channel logout notification failed for clientId={} uri={}",
                    target.clientId(), target.uri(), e);
        }
    }

    private record LogoutTarget(String clientId, String uri) {
    }
}
