-- SSO 客户端注册模板：为每个接入系统复制本段并替换 ${...} 占位符后执行。
-- ${CLIENT_ID}：客户端标识；${CLIENT_SECRET_BCRYPT}：以 {bcrypt} 开头的密钥哈希；
-- ${CLIENT_NAME}：显示名称；${REDIRECT_URI}/${POST_LOGOUT_REDIRECT_URI}/${BACKCHANNEL_LOGOUT_URI}：精确匹配的 HTTPS 地址（本地可用 http://localhost）。
INSERT INTO oauth2_registered_client (
    id,
    client_id,
    client_id_issued_at,
    client_secret,
    client_secret_expires_at,
    client_name,
    client_authentication_methods,
    authorization_grant_types,
    redirect_uris,
    post_logout_redirect_uris,
    scopes,
    client_settings,
    token_settings
) VALUES (
    '${CLIENT_ID}',
    '${CLIENT_ID}',
    CURRENT_TIMESTAMP,
    '${CLIENT_SECRET_BCRYPT}',
    NULL,
    '${CLIENT_NAME}',
    'client_secret_basic',
    'authorization_code,refresh_token',
    '${REDIRECT_URI}',
    '${POST_LOGOUT_REDIRECT_URI}',
    'openid,profile',
    '{"@class":"java.util.Collections$UnmodifiableMap","settings.client.require-proof-key":true,"settings.client.require-authorization-consent":false,"settings.client.backchannel-logout-uri":"${BACKCHANNEL_LOGOUT_URI}"}',
    '{"@class":"java.util.Collections$UnmodifiableMap","settings.token.reuse-refresh-tokens":false,"settings.token.x509-certificate-bound-access-tokens":false,"settings.token.id-token-signature-algorithm":["org.springframework.security.oauth2.jose.jws.SignatureAlgorithm","RS256"],"settings.token.access-token-time-to-live":["java.time.Duration","PT15M"],"settings.token.access-token-format":{"@class":"org.springframework.security.oauth2.server.authorization.settings.OAuth2TokenFormat","value":"self-contained"},"settings.token.refresh-token-time-to-live":["java.time.Duration","PT8H"],"settings.token.authorization-code-time-to-live":["java.time.Duration","PT5M"],"settings.token.device-code-time-to-live":["java.time.Duration","PT5M"]}'
);
