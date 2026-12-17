package com.silence.robot.sso.logout;

import com.silence.robot.sso.config.SsoProperties;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 生成 OIDC Back-Channel Logout Token：包含 {@code iss/aud/sub/sid/iat/exp/jti/events}，不含 {@code nonce}。
 */
public class SsoLogoutTokenFactory {

    public static final String BACKCHANNEL_LOGOUT_EVENT = "http://schemas.openid.net/event/backchannel-logout";

    private final JwtEncoder jwtEncoder;

    private final SsoProperties properties;

    public SsoLogoutTokenFactory(JwtEncoder jwtEncoder, SsoProperties properties) {
        Assert.notNull(jwtEncoder, "jwtEncoder cannot be null");
        Assert.notNull(properties, "properties cannot be null");
        this.jwtEncoder = jwtEncoder;
        this.properties = properties;
    }

    public String create(String subject, String sid, String clientId) {
        Assert.hasText(clientId, "clientId cannot be blank");
        Assert.isTrue(StringUtils.hasText(subject) || StringUtils.hasText(sid),
                "subject and sid cannot both be blank in a back-channel logout token");
        Instant issuedAt = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(properties.getIssuer())
                .audience(List.of(clientId))
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plus(properties.getLogout().getTokenValidity()))
                .id(UUID.randomUUID().toString())
                .claim("events", Map.of(BACKCHANNEL_LOGOUT_EVENT, Map.of()));
        if (StringUtils.hasText(subject)) {
            claims.subject(subject);
        }
        if (StringUtils.hasText(sid)) {
            claims.claim("sid", sid);
        }
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }
}
