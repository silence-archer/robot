package com.silence.robot.sso.filter;

import com.silence.robot.sso.store.SsoStore;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 仅在 {@code POST /sso/login} 前校验并一次性消费图形验证码，失败统一重定向到登录失败页。
 */
public class CaptchaValidationFilter extends OncePerRequestFilter {

    private static final String LOGIN_PATH = "/sso/login";

    private static final String CAPTCHA_ID_PARAMETER = "captchaId";

    private static final String CAPTCHA_CODE_PARAMETER = "captchaCode";

    private static final String FAILURE_REDIRECT = "/sso/login?error";

    private final SsoStore ssoStore;

    public CaptchaValidationFilter(SsoStore ssoStore) {
        this.ssoStore = ssoStore;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !("POST".equalsIgnoreCase(request.getMethod()) && LOGIN_PATH.equals(pathWithinApplication(request)));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String captchaId = request.getParameter(CAPTCHA_ID_PARAMETER);
        String captchaCode = request.getParameter(CAPTCHA_CODE_PARAMETER);
        boolean valid = StringUtils.hasText(captchaId) && ssoStore.consumeCaptcha(captchaId, captchaCode);
        if (!valid) {
            response.sendRedirect(request.getContextPath() + FAILURE_REDIRECT);
            return;
        }
        filterChain.doFilter(request, response);
    }

    private static String pathWithinApplication(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (StringUtils.hasText(contextPath) && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }
}
