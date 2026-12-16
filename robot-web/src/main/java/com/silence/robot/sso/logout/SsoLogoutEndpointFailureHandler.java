package com.silence.robot.sso.logout;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.security.web.RedirectStrategy;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;

/**
 * RP-Initiated Logout 失败响应处理：授权记录已在首次登出时吊销，重复调用携带的 {@code id_token_hint}
 * 会被 SAS 判定为 {@code invalid_token}；当请求同时提供已注册的 {@code client_id} 与精确匹配的
 * {@code post_logout_redirect_uri} 时，按幂等登出返回 302 到该登出后跳转地址（保留 state），
 * 其余错误保持 SAS 默认的 400 错误响应，且绝不重定向到未注册地址。
 */
public class SsoLogoutEndpointFailureHandler implements AuthenticationFailureHandler {

    private final RegisteredClientRepository registeredClientRepository;

    private final RedirectStrategy redirectStrategy = new DefaultRedirectStrategy();

    public SsoLogoutEndpointFailureHandler(RegisteredClientRepository registeredClientRepository) {
        Assert.notNull(registeredClientRepository, "registeredClientRepository cannot be null");
        this.registeredClientRepository = registeredClientRepository;
    }

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException exception) throws IOException, ServletException {
        String redirectUri = resolveIdempotentRedirectUri(request, exception);
        if (redirectUri != null) {
            redirectStrategy.sendRedirect(request, response, redirectUri);
            return;
        }
        if (exception instanceof OAuth2AuthenticationException oauth2Exception) {
            response.sendError(HttpStatus.BAD_REQUEST.value(), oauth2Exception.getError().toString());
            return;
        }
        response.sendError(HttpStatus.BAD_REQUEST.value(), exception.getMessage());
    }

    private String resolveIdempotentRedirectUri(HttpServletRequest request, AuthenticationException exception) {
        if (!(exception instanceof OAuth2AuthenticationException oauth2Exception)
                || !"invalid_token".equals(oauth2Exception.getError().getErrorCode())) {
            return null;
        }
        String idTokenHint = request.getParameter("id_token_hint");
        String clientId = request.getParameter("client_id");
        String postLogoutRedirectUri = request.getParameter("post_logout_redirect_uri");
        if (!StringUtils.hasText(idTokenHint) || !StringUtils.hasText(clientId)
                || !StringUtils.hasText(postLogoutRedirectUri)) {
            return null;
        }
        RegisteredClient registeredClient = registeredClientRepository.findByClientId(clientId);
        if (registeredClient == null
                || !registeredClient.getPostLogoutRedirectUris().contains(postLogoutRedirectUri)) {
            return null;
        }
        UriComponentsBuilder redirect = UriComponentsBuilder.fromUriString(postLogoutRedirectUri);
        String state = request.getParameter("state");
        if (StringUtils.hasText(state)) {
            redirect.queryParam("state", state);
        }
        return redirect.build().encode().toUriString();
    }
}
