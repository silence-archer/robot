package com.silence.robot.sso.token;

import com.silence.robot.sso.auth.SsoUserProfile;
import com.silence.robot.sso.auth.SsoUserProfileService;
import com.silence.robot.sso.config.SsoProperties;
import com.silence.robot.sso.store.SsoStore;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;

import java.time.Duration;

/**
 * 为 ID token 与 access token 写入 TUser 基础资料声明；ID token 带会话 sid 时记录会话与客户端/授权关联。
 */
public class SsoTokenCustomizer implements OAuth2TokenCustomizer<JwtEncodingContext> {

    private final SsoUserProfileService userProfileService;

    private final SsoStore ssoStore;

    private final SsoProperties properties;

    public SsoTokenCustomizer(SsoUserProfileService userProfileService, SsoStore ssoStore,
            SsoProperties properties) {
        this.userProfileService = userProfileService;
        this.ssoStore = ssoStore;
        this.properties = properties;
    }

    @Override
    public void customize(JwtEncodingContext context) {
        OAuth2TokenType tokenType = context.getTokenType();
        boolean idToken = isIdToken(tokenType);
        boolean accessToken = OAuth2TokenType.ACCESS_TOKEN.equals(tokenType);
        if (!idToken && !accessToken) {
            return;
        }
        SsoUserProfile profile = userProfileService.load(context.getPrincipal().getName());
        if (profile != null) {
            context.getClaims()
                    .claim("sub", profile.id())
                    .claim("preferred_username", profile.username())
                    .claim("name", profile.nickname())
                    .claim("role_no", profile.roleNo());
        }
        if (!idToken) {
            return;
        }
        SessionInformation sessionInformation = context.get(SessionInformation.class);
        if (sessionInformation == null) {
            return;
        }
        String sid = sessionInformation.getSessionId();
        context.getClaims().claim("sid", sid);
        OAuth2Authorization authorization = context.getAuthorization();
        RegisteredClient registeredClient = context.getRegisteredClient();
        if (authorization == null || registeredClient == null) {
            return;
        }
        Duration sessionTtl = properties.getSession().getAbsoluteTimeout();
        ssoStore.addSessionClient(sid, registeredClient.getClientId(), sessionTtl);
        ssoStore.addSessionAuthorization(sid, authorization.getId(), sessionTtl);
    }

    private static boolean isIdToken(OAuth2TokenType tokenType) {
        return tokenType != null && OidcParameterNames.ID_TOKEN.equals(tokenType.getValue());
    }
}
