package com.silence.robot.sso.web.logout;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * RP-Initiated Logout 失败响应处理：授权记录已在首次登出时吊销，重复调用携带的 {@code id_token_hint}
 * 会被 SAS 判定为 {@code invalid_token}；当请求同时提供已注册的 {@code client_id} 与精确匹配的
 * {@code post_logout_redirect_uri} 时，按幂等登出返回 302 到该登出后跳转地址（保留 state），
 * 其余错误保持 SAS 默认的 400 错误响应，且绝不重定向到未注册地址。
 * 所有 {@code invalid_token} 请求都会记录 WARN 日志（包含 client_id 与 ID token 的非可逆指纹），
 * 便于发现因旧/被替换 ID token 导致登出被静默忽略的情况；日志绝不输出完整 token。
 */
public class SsoLogoutEndpointFailureHandler implements AuthenticationFailureHandler {

    private static final Logger logger = LoggerFactory.getLogger(SsoLogoutEndpointFailureHandler.class);

    private static final int ID_TOKEN_FINGERPRINT_BYTES = 6;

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
        String clientIdForLog = StringUtils.hasText(clientId) ? clientId : "<missing>";
        String fingerprint = fingerprint(idTokenHint);
        if (!StringUtils.hasText(idTokenHint) || !StringUtils.hasText(clientId)
                || !StringUtils.hasText(postLogoutRedirectUri)) {
            logger.warn("RP-initiated logout rejected with invalid_token (idempotent redirect skipped): "
                    + "client_id={}, id_token_hint_fingerprint={}, id_token_hint_present={}, "
                    + "post_logout_redirect_uri_present={}", clientIdForLog, fingerprint,
                    StringUtils.hasText(idTokenHint), StringUtils.hasText(postLogoutRedirectUri));
            return null;
        }
        RegisteredClient registeredClient = registeredClientRepository.findByClientId(clientId);
        if (registeredClient == null
                || !registeredClient.getPostLogoutRedirectUris().contains(postLogoutRedirectUri)) {
            logger.warn("RP-initiated logout rejected with invalid_token and unregistered redirect: "
                    + "client_id={}, id_token_hint_fingerprint={}, client_registered={}",
                    clientIdForLog, fingerprint, registeredClient != null);
            return null;
        }
        logger.warn("RP-initiated logout rejected with invalid_token but treated as idempotent repeat logout "
                + "(use the latest id_token as id_token_hint): client_id={}, id_token_hint_fingerprint={}",
                clientIdForLog, fingerprint);
        UriComponentsBuilder redirect = UriComponentsBuilder.fromUriString(postLogoutRedirectUri);
        String state = request.getParameter("state");
        if (StringUtils.hasText(state)) {
            redirect.queryParam("state", UriUtils.encode(state, StandardCharsets.UTF_8));
        }
        return redirect.build(true).toUriString();
    }

    private static String fingerprint(String idTokenHint) {
        if (!StringUtils.hasText(idTokenHint)) {
            return "absent";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(idTokenHint.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest, 0, ID_TOKEN_FINGERPRINT_BYTES)
                    + ":len=" + idTokenHint.length();
        } catch (NoSuchAlgorithmException e) {
            return "unavailable:len=" + idTokenHint.length();
        }
    }
}
