package com.silence.robot.sso.web.logout;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcLogoutAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.oidc.web.authentication.OidcLogoutAuthenticationSuccessHandler;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.security.web.RedirectStrategy;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.io.IOException;

/**
 * OIDC RP-Initiated Logout 成功处理器包装：校验通过后始终先执行 {@link LogoutHandler}
 * （清理中心会话、吊销授权并触发 Back-Channel Logout）；当请求提供了
 * {@code post_logout_redirect_uri} 时委托 SAS 默认处理器完成重定向与 {@code state} 附加，
 * 未提供或为空白时跳转到中心登出完成页 {@code /sso/login?logout=1}，而不是 SAS 默认的
 * {@code /}（该路径不在 SSO 过滤链内，会被旧 Shiro 链路拦截）。
 */
public class SsoOidcLogoutSuccessHandler implements AuthenticationSuccessHandler {

    public static final String LOGOUT_COMPLETION_REDIRECT_URI = "/sso/login?logout=1";

    private final LogoutHandler logoutHandler;

    private final OidcLogoutAuthenticationSuccessHandler delegate = new OidcLogoutAuthenticationSuccessHandler();

    private final RedirectStrategy redirectStrategy = new DefaultRedirectStrategy();

    public SsoOidcLogoutSuccessHandler(LogoutHandler logoutHandler) {
        Assert.notNull(logoutHandler, "logoutHandler cannot be null");
        this.logoutHandler = logoutHandler;
        this.delegate.setLogoutHandler(logoutHandler);
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
            Authentication authentication) throws IOException, ServletException {
        if (!(authentication instanceof OidcLogoutAuthenticationToken logoutAuthentication)) {
            delegate.onAuthenticationSuccess(request, response, authentication);
            return;
        }
        if (StringUtils.hasText(logoutAuthentication.getPostLogoutRedirectUri())) {
            delegate.onAuthenticationSuccess(request, response, authentication);
            return;
        }
        logoutHandler.logout(request, response, authentication);
        redirectStrategy.sendRedirect(request, response, LOGOUT_COMPLETION_REDIRECT_URI);
    }
}
