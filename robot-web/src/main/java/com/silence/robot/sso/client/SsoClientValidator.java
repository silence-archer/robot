package com.silence.robot.sso.client;

import com.silence.robot.sso.config.SsoProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Collection;
import java.util.List;

/**
 * 启动时校验 OAuth2 客户端配置：禁止重复 client_id、通配符 URI，以及非本地 issuer 下的非 HTTPS 地址。
 */
@Component
public class SsoClientValidator implements ApplicationRunner {

    private final JdbcTemplate ssoJdbcTemplate;

    private final RegisteredClientRepository registeredClientRepository;

    private final SsoProperties properties;

    public SsoClientValidator(@Qualifier("ssoJdbcTemplate") JdbcTemplate ssoJdbcTemplate,
            RegisteredClientRepository registeredClientRepository, SsoProperties properties) {
        this.ssoJdbcTemplate = ssoJdbcTemplate;
        this.registeredClientRepository = registeredClientRepository;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        validate();
    }

    public void validate() {
        validateNoDuplicateClientId();
        boolean requireHttps = !isLocalIssuer(properties.getIssuer());
        List<String> ids = ssoJdbcTemplate.queryForList("SELECT id FROM oauth2_registered_client", String.class);
        for (String id : ids) {
            RegisteredClient client = registeredClientRepository.findById(id);
            if (client == null) {
                continue;
            }
            validateUris(client, "redirect_uri", client.getRedirectUris(), requireHttps);
            validateUris(client, "post_logout_redirect_uri", client.getPostLogoutRedirectUris(), requireHttps);
            String backchannelLogoutUri = SsoClientSettings.backchannelLogoutUri(client);
            if (backchannelLogoutUri != null && !backchannelLogoutUri.isBlank()) {
                validateUri(client, "backchannel_logout_uri", backchannelLogoutUri, requireHttps);
            }
        }
    }

    private void validateNoDuplicateClientId() {
        List<String> duplicates = ssoJdbcTemplate.queryForList(
                "SELECT client_id FROM oauth2_registered_client GROUP BY client_id HAVING COUNT(*) > 1",
                String.class);
        if (!duplicates.isEmpty()) {
            throw new IllegalStateException("Invalid SSO client configuration: duplicate client_id found: "
                    + duplicates);
        }
    }

    private void validateUris(RegisteredClient client, String uriType, Collection<String> uris,
            boolean requireHttps) {
        for (String uri : uris) {
            validateUri(client, uriType, uri, requireHttps);
        }
    }

    private void validateUri(RegisteredClient client, String uriType, String uri, boolean requireHttps) {
        if (uri.contains("*")) {
            throw new IllegalStateException("Invalid SSO client configuration for client_id '"
                    + client.getClientId() + "': " + uriType + " must not contain wildcard: " + uri);
        }
        if (requireHttps && !uri.startsWith("https://")) {
            throw new IllegalStateException("Invalid SSO client configuration for client_id '"
                    + client.getClientId() + "': " + uriType + " must use https when issuer is not local: "
                    + uri);
        }
    }

    private static boolean isLocalIssuer(String issuer) {
        if (issuer == null || issuer.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(issuer);
            String host = uri.getHost();
            return "http".equalsIgnoreCase(uri.getScheme())
                    && ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
