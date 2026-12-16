package com.silence.robot.sso.filter;

import com.silence.robot.sso.config.SsoProperties;
import com.silence.robot.sso.store.SsoStore;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.Optional;

/**
 * 在 token 端点的 refresh_token 授权请求进入 Spring Security 前拦截已使用令牌与超出绝对有效期的授权：
 * 删除整条授权记录并返回固定的 {@code 400 application/json {"error":"invalid_grant"}}。
 */
public class SsoRefreshTokenFilter extends OncePerRequestFilter {

    private static final String TOKEN_ENDPOINT_PATH = "/oauth2/token";

    private static final RequestMatcher TOKEN_REQUEST =
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, TOKEN_ENDPOINT_PATH);

    private static final String GRANT_TYPE_PARAMETER = "grant_type";

    private static final String REFRESH_TOKEN_GRANT_TYPE = "refresh_token";

    private static final String REFRESH_TOKEN_PARAMETER = "refresh_token";

    private static final String INVALID_GRANT_BODY = "{\"error\":\"invalid_grant\"}";

    private final SsoStore ssoStore;

    private final OAuth2AuthorizationService authorizationService;

    public SsoRefreshTokenFilter(SsoStore ssoStore, OAuth2AuthorizationService authorizationService,
            SsoProperties properties) {
        Assert.notNull(ssoStore, "ssoStore cannot be null");
        Assert.notNull(authorizationService, "authorizationService cannot be null");
        this.ssoStore = ssoStore;
        this.authorizationService = authorizationService;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !TOKEN_REQUEST.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (!REFRESH_TOKEN_GRANT_TYPE.equals(request.getParameter(GRANT_TYPE_PARAMETER))) {
            filterChain.doFilter(request, response);
            return;
        }
        String refreshToken = request.getParameter(REFRESH_TOKEN_PARAMETER);
        if (!StringUtils.hasText(refreshToken)) {
            filterChain.doFilter(request, response);
            return;
        }
        Optional<String> usedAuthorizationId = ssoStore.findAuthorizationIdForUsedRefreshToken(refreshToken);
        if (usedAuthorizationId.isPresent()) {
            removeAuthorization(usedAuthorizationId.get());
            writeInvalidGrant(response);
            return;
        }
        OAuth2Authorization authorization =
                authorizationService.findByToken(refreshToken, OAuth2TokenType.REFRESH_TOKEN);
        if (authorization != null && ssoStore.isAuthorizationExpired(authorization.getId(), Instant.now())) {
            authorizationService.remove(authorization);
            writeInvalidGrant(response);
            return;
        }
        filterChain.doFilter(request, response);
    }

    private void removeAuthorization(String authorizationId) {
        OAuth2Authorization authorization = authorizationService.findById(authorizationId);
        if (authorization != null) {
            authorizationService.remove(authorization);
        }
    }

    private static void writeInvalidGrant(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        response.setContentType("application/json");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        response.getWriter().write(INVALID_GRANT_BODY);
    }
}
