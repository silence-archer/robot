package com.silence.robot.sso.web;

import com.silence.robot.sso.auth.SsoUserProfile;
import com.silence.robot.sso.auth.SsoUserProfileService;
import com.silence.robot.sso.logout.SsoLogoutService;
import com.silence.robot.sso.logout.SsoSessionIdHasher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.util.Assert;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 中心登出入口 {@code GET /sso/logout}：已认证且存在中心会话时吊销授权并异步通知客户端，
 * 使会话失效后始终以 302 跳转 {@code /sso/login?logout=1}（未认证或重复登出同样幂等返回）。
 */
@Controller
public class SsoLogoutController {

    public static final String LOGOUT_PATH = "/sso/logout";

    public static final String LOGOUT_SUCCESS_REDIRECT = "/sso/login?logout=1";

    private final SsoLogoutService logoutService;

    private final SsoUserProfileService userProfileService;

    private final SsoSessionIdHasher sessionIdHasher;

    public SsoLogoutController(SsoLogoutService logoutService, SsoUserProfileService userProfileService,
            SsoSessionIdHasher sessionIdHasher) {
        Assert.notNull(logoutService, "logoutService cannot be null");
        Assert.notNull(userProfileService, "userProfileService cannot be null");
        Assert.notNull(sessionIdHasher, "sessionIdHasher cannot be null");
        this.logoutService = logoutService;
        this.userProfileService = userProfileService;
        this.sessionIdHasher = sessionIdHasher;
    }

    @GetMapping(LOGOUT_PATH)
    public String logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (session != null && isAuthenticated(authentication)) {
            String sidHash = sessionIdHasher.hash(session.getId());
            SsoUserProfile profile = userProfileService.load(authentication.getName());
            String subject = profile != null ? profile.id() : null;
            logoutService.logout(sidHash, subject);
            try {
                session.invalidate();
            } catch (IllegalStateException ignored) {
                // 会话已被并发失效，继续跳转登出成功页
            }
            SecurityContextHolder.clearContext();
        }
        return "redirect:" + LOGOUT_SUCCESS_REDIRECT;
    }

    private static boolean isAuthenticated(Authentication authentication) {
        return authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken);
    }
}
