package com.silence.robot.sso.token;

import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcUserInfoAuthenticationContext;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 从已授权 ID token 提取用户基础声明用于 {@code /userinfo}，仅返回 sub/preferred_username/name/role_no。
 */
public class SsoUserInfoMapper implements Function<OidcUserInfoAuthenticationContext, OidcUserInfo> {

    private static final List<String> PROFILE_CLAIMS =
            List.of("sub", "preferred_username", "name", "role_no");

    @Override
    public OidcUserInfo apply(OidcUserInfoAuthenticationContext context) {
        OAuth2Authorization authorization = context.getAuthorization();
        if (authorization == null) {
            throw new OAuth2AuthenticationException("invalid_token");
        }
        OAuth2Authorization.Token<OidcIdToken> idToken = authorization.getToken(OidcIdToken.class);
        if (idToken == null) {
            throw new OAuth2AuthenticationException("invalid_token");
        }
        Map<String, Object> idTokenClaims = idToken.getToken().getClaims();
        Map<String, Object> claims = new LinkedHashMap<>();
        for (String claimName : PROFILE_CLAIMS) {
            Object value = idTokenClaims.get(claimName);
            if (value != null) {
                claims.put(claimName, value);
            }
        }
        return new OidcUserInfo(claims);
    }
}
