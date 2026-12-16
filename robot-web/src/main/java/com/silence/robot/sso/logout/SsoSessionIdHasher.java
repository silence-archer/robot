package com.silence.robot.sso.logout;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * 将原始中心会话 ID 哈希为 OIDC {@code sid}：SHA-256 后 Base64 URL 无填充编码，
 * 与 Spring Authorization Server 内部会话 ID 哈希算法保持一致。
 */
public class SsoSessionIdHasher {

    public String hash(String sessionId) {
        if (sessionId == null) {
            throw new IllegalArgumentException("sessionId cannot be null");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(sessionId.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm is not available", e);
        }
    }
}
