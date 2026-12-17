package com.silence.robot.sso.web.logout;

import com.silence.robot.sso.logout.SsoLogoutService;
import com.silence.robot.sso.logout.SsoSessionIdHasher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcLogoutAuthenticationToken;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * RP-Initiated Logout 处理器：优先从 {@link OidcLogoutAuthenticationToken} 携带的 ID token 中读取
 * {@code sid}/{@code sub}（即使中心会话已不存在也能完成登出），缺少 sid 时回退到当前会话 ID 的哈希，
 * 调用 {@link SsoLogoutService} 后清理安全上下文并失效当前会话。
 */
public class SsoLogoutHandler implements LogoutHandler {

    private final SsoLogoutService logoutService;

    private final SsoSessionIdHasher sessionIdHasher;

    private final SecurityContextLogoutHandler securityContextLogoutHandler =
            new SecurityContextLogoutHandler();

    public SsoLogoutHandler(SsoLogoutService logoutService, SsoSessionIdHasher sessionIdHasher) {
        Assert.notNull(logoutService, "logoutService cannot be null");
        Assert.notNull(sessionIdHasher, "sessionIdHasher cannot be null");
        this.logoutService = logoutService;
        this.sessionIdHasher = sessionIdHasher;
    }

    @Override
    public void logout(HttpServletRequest request, HttpServletResponse response,
            @Nullable Authentication authentication) {
        String sid = null;
        String subject = null;
        if (authentication instanceof OidcLogoutAuthenticationToken logoutAuthentication) {
            OidcIdToken idToken = logoutAuthentication.getIdToken();
            if (idToken != null) {
                sid = idToken.getClaimAsString("sid");
                subject = idToken.getClaimAsString("sub");
            }
        }
        if (!StringUtils.hasText(sid)) {
            HttpSession session = request.getSession(false);
            if (session != null) {
                sid = sessionIdHasher.hash(session.getId());
            }
        }
        logoutService.logout(StringUtils.hasText(sid) ? sid : null,
                StringUtils.hasText(subject) ? subject : null);
        securityContextLogoutHandler.logout(request, response, authentication);
    }
}
