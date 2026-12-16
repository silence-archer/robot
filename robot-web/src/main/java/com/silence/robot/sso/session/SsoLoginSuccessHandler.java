package com.silence.robot.sso.session;

import com.silence.robot.sso.web.SsoConstants;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;

import java.io.IOException;

/**
 * SSO 登录成功处理：记录绝对会话超时起点，并优先返回原保存请求（如 {@code /oauth2/authorize}），否则跳转默认成功页。
 */
public class SsoLoginSuccessHandler implements AuthenticationSuccessHandler {

    public static final String DEFAULT_SUCCESS_URL = "/sso/login?success=1";

    private final SavedRequestAwareAuthenticationSuccessHandler delegate;

    public SsoLoginSuccessHandler() {
        this.delegate = new SavedRequestAwareAuthenticationSuccessHandler();
        this.delegate.setDefaultTargetUrl(DEFAULT_SUCCESS_URL);
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
            Authentication authentication) throws ServletException, IOException {
        request.getSession(true).setAttribute(SsoConstants.LOGIN_TIME_ATTRIBUTE, System.currentTimeMillis());
        delegate.onAuthenticationSuccess(request, response, authentication);
    }
}
