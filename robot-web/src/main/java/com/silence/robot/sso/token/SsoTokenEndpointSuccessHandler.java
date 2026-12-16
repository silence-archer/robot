package com.silence.robot.sso.token;

import com.silence.robot.sso.config.SsoProperties;
import com.silence.robot.sso.store.SsoStore;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2AccessTokenResponseAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;

/**
 * token 端点成功响应前记录刷新令牌轮换状态：将请求中的旧 refresh_token 标记为已使用（重放时触发整条授权吊销），
 * 并以授权首次签发时间（setIfAbsent）记录绝对有效期；随后委托 Spring Authorization Server 默认处理器输出响应。
 */
public class SsoTokenEndpointSuccessHandler implements AuthenticationSuccessHandler {

    private static final String REFRESH_TOKEN_PARAMETER = "refresh_token";

    private final SsoStore ssoStore;

    private final OAuth2AuthorizationService authorizationService;

    private final SsoProperties properties;

    private final OAuth2AccessTokenResponseAuthenticationSuccessHandler delegate =
            new OAuth2AccessTokenResponseAuthenticationSuccessHandler();

    public SsoTokenEndpointSuccessHandler(SsoStore ssoStore, OAuth2AuthorizationService authorizationService,
            SsoProperties properties) {
        Assert.notNull(ssoStore, "ssoStore cannot be null");
        Assert.notNull(authorizationService, "authorizationService cannot be null");
        Assert.notNull(properties, "properties cannot be null");
        this.ssoStore = ssoStore;
        this.authorizationService = authorizationService;
        this.properties = properties;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
            Authentication authentication) throws IOException, ServletException {
        recordRefreshTokenState(request, authentication);
        delegate.onAuthenticationSuccess(request, response, authentication);
    }

    private void recordRefreshTokenState(HttpServletRequest request, Authentication authentication) {
        if (!(authentication instanceof OAuth2AccessTokenAuthenticationToken accessTokenAuthentication)) {
            return;
        }
        OAuth2RefreshToken newRefreshToken = accessTokenAuthentication.getRefreshToken();
        if (newRefreshToken == null || !StringUtils.hasText(newRefreshToken.getTokenValue())) {
            return;
        }
        OAuth2Authorization authorization = authorizationService.findByToken(
                newRefreshToken.getTokenValue(), OAuth2TokenType.REFRESH_TOKEN);
        if (authorization == null) {
            return;
        }
        Duration ttl = properties.getRefresh().getAbsoluteTimeout();
        String usedRefreshToken = request.getParameter(REFRESH_TOKEN_PARAMETER);
        if (StringUtils.hasText(usedRefreshToken)) {
            ssoStore.markRefreshTokenUsed(usedRefreshToken, authorization.getId(), ttl);
        }
        ssoStore.recordAuthorizationIssuedAt(authorization.getId(), Instant.now(), ttl);
    }
}
