package com.silence.robot.sso.filter;

import com.silence.robot.sso.config.SsoProperties;
import com.silence.robot.sso.web.SsoConstants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;

/**
 * 仅作用于 SSO 路径的绝对会话超时过滤器：登录时间早于 {@code now - absoluteTimeout} 时使会话失效并清空安全上下文。
 */
public class SsoSessionExpiryFilter extends OncePerRequestFilter {

    private final SsoProperties properties;

    public SsoSessionExpiryFilter(SsoProperties properties) {
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        if (session != null) {
            Instant loginTime = loginTime(session);
            if (loginTime != null
                    && loginTime.isBefore(Instant.now().minus(properties.getSession().getAbsoluteTimeout()))) {
                try {
                    session.invalidate();
                } catch (IllegalStateException ignored) {
                    // 会话已被并发失效，继续由后续 Spring Security 处理
                }
                SecurityContextHolder.clearContext();
            }
        }
        filterChain.doFilter(request, response);
    }

    private static Instant loginTime(HttpSession session) {
        try {
            return toInstant(session.getAttribute(SsoConstants.LOGIN_TIME_ATTRIBUTE));
        } catch (IllegalStateException e) {
            return null;
        }
    }

    private static Instant toInstant(Object value) {
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof Number epochMillis) {
            return Instant.ofEpochMilli(epochMillis.longValue());
        }
        return null;
    }
}
