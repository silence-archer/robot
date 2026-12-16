package com.silence.robot.sso.filter;

import com.silence.robot.sso.store.SsoStore;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 仅在 {@code POST /sso/login} 前校验并一次性消费图形验证码，失败统一重定向到登录失败页。
 * <p>
 * 登录处理地址匹配复用 Spring Security 的 {@link PathPatternRequestMatcher}，与
 * {@code formLogin().loginProcessingUrl("/sso/login")} 语义完全一致：路径经解码并去除矩阵参数后比较，
 * 避免通过 {@code /sso/login;x=1} 或 {@code /sso/%6cogin} 等变体绕过验证码。
 */
public class CaptchaValidationFilter extends OncePerRequestFilter {

    private static final String LOGIN_PATH = "/sso/login";

    private static final RequestMatcher LOGIN_PROCESSING_REQUEST =
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, LOGIN_PATH);

    private static final String CAPTCHA_ID_PARAMETER = "captchaId";

    private static final String CAPTCHA_CODE_PARAMETER = "captchaCode";

    private static final String FAILURE_REDIRECT = "/sso/login?error";

    private final SsoStore ssoStore;

    public CaptchaValidationFilter(SsoStore ssoStore) {
        this.ssoStore = ssoStore;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !LOGIN_PROCESSING_REQUEST.matches(request);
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
}
