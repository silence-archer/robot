package com.silence.robot.sso.config;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.configuration.OAuth2AuthorizationServerConfiguration;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * 从外部 PEM 文件加载 RSA 签名密钥，并暴露 OIDC 所需的 JWKSource、JwtDecoder 与 JwtEncoder。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SsoProperties.class)
public class SsoKeyConfiguration {

    private static final String PRIVATE_KEY_PATH_PROPERTY = "silence.sso.key.private-key-path";

    private static final String PUBLIC_KEY_PATH_PROPERTY = "silence.sso.key.public-key-path";

    private static final String PRIVATE_KEY_BEGIN = "-----BEGIN PRIVATE KEY-----";

    private static final String PRIVATE_KEY_END = "-----END PRIVATE KEY-----";

    private static final String PUBLIC_KEY_BEGIN = "-----BEGIN PUBLIC KEY-----";

    private static final String PUBLIC_KEY_END = "-----END PUBLIC KEY-----";

    @Bean
    public JWKSource<SecurityContext> jwkSource(SsoProperties properties) {
        SsoProperties.Key keyProperties = properties.getKey();
        String keyId = keyProperties.getKeyId();
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalStateException("silence.sso.key.key-id must not be blank");
        }
        String privateKeyPath = keyProperties.getPrivateKeyPath();
        String publicKeyPath = keyProperties.getPublicKeyPath();
        RSAPrivateKey privateKey = loadPrivateKey(privateKeyPath);
        RSAPublicKey publicKey = loadPublicKey(publicKeyPath);
        if (!publicKey.getModulus().equals(privateKey.getModulus())) {
            throw new IllegalStateException("SSO RSA public key does not match private key: privateKeyPath="
                    + privateKeyPath + ", publicKeyPath=" + publicKeyPath);
        }
        RSAKey rsaKey = new RSAKey.Builder(publicKey)
                .privateKey(privateKey)
                .keyID(keyId)
                .build();
        return new ImmutableJWKSet<SecurityContext>(new JWKSet(rsaKey));
    }

    @Bean
    public JwtDecoder jwtDecoder(JWKSource<SecurityContext> jwkSource) {
        return OAuth2AuthorizationServerConfiguration.jwtDecoder(jwkSource);
    }

    @Bean
    public JwtEncoder jwtEncoder(JWKSource<SecurityContext> jwkSource) {
        return new NimbusJwtEncoder(jwkSource);
    }

    private static RSAPrivateKey loadPrivateKey(String path) {
        byte[] der = readPem(path, PRIVATE_KEY_PATH_PROPERTY, PRIVATE_KEY_BEGIN, PRIVATE_KEY_END);
        try {
            return (RSAPrivateKey) KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (GeneralSecurityException | ClassCastException e) {
            throw new IllegalStateException("Invalid RSA private key in " + path, e);
        }
    }

    private static RSAPublicKey loadPublicKey(String path) {
        byte[] der = readPem(path, PUBLIC_KEY_PATH_PROPERTY, PUBLIC_KEY_BEGIN, PUBLIC_KEY_END);
        try {
            return (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(der));
        } catch (GeneralSecurityException | ClassCastException e) {
            throw new IllegalStateException("Invalid RSA public key in " + path, e);
        }
    }

    private static byte[] readPem(String path, String propertyName, String beginMarker, String endMarker) {
        if (path == null || path.isBlank()) {
            throw new IllegalStateException(propertyName + " must not be blank");
        }
        Path file;
        try {
            file = Path.of(path);
        } catch (InvalidPathException e) {
            throw new IllegalStateException("Invalid path configured for " + propertyName + ": " + path, e);
        }
        if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
            throw new IllegalStateException("SSO key file is not readable for " + propertyName + ": " + path);
        }
        String pem;
        try {
            pem = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read SSO key file for " + propertyName + ": " + path, e);
        }
        int begin = pem.indexOf(beginMarker);
        int end = pem.indexOf(endMarker);
        if (begin < 0 || end < 0 || end <= begin) {
            throw new IllegalStateException("Invalid PEM content in " + path
                    + ": expected " + beginMarker + " and " + endMarker);
        }
        String base64 = pem.substring(begin + beginMarker.length(), end).replaceAll("\\s", "");
        if (base64.isEmpty()) {
            throw new IllegalStateException("Invalid PEM content in " + path + ": no key data");
        }
        try {
            return Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid PEM content in " + path + ": malformed Base64", e);
        }
    }
}
