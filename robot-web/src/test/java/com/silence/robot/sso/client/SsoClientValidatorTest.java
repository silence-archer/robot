package com.silence.robot.sso.client;

import com.silence.robot.sso.config.SsoProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.server.authorization.client.JdbcRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SsoClientValidatorTest {

    private EmbeddedDatabase database;

    private JdbcTemplate jdbcTemplate;

    private RegisteredClientRepository registeredClientRepository;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .setScriptEncoding("UTF-8")
                .addScript("db/sso/schema-h2.sql")
                .build();
        jdbcTemplate = new JdbcTemplate(database);
        registeredClientRepository = new JdbcRegisteredClientRepository(jdbcTemplate);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void validProductionHttpsClientPassesValidation() {
        registeredClientRepository.save(client("test-id", "test-client",
                "https://app-a.example.com/callback",
                "https://app-a.example.com/logged-out",
                "https://app-a.example.com/sso/backchannel-logout"));
        SsoClientValidator validator = validator("https://sso.example.com");

        assertDoesNotThrow(validator::validate);
    }

    @Test
    void emptyClientTablePassesValidation() {
        SsoClientValidator validator = validator("https://sso.example.com");

        assertDoesNotThrow(validator::validate);
    }

    @Test
    void duplicateClientIdFailsValidation() {
        registeredClientRepository.save(client("first-id", "duplicate-client",
                "https://app-a.example.com/callback", null, null));
        insertDuplicateClientRow("first-id", "second-id");
        SsoClientValidator validator = validator("https://sso.example.com");

        IllegalStateException exception = assertThrows(IllegalStateException.class, validator::validate);

        assertTrue(exception.getMessage().contains("duplicate client_id"), exception.getMessage());
        assertTrue(exception.getMessage().contains("duplicate-client"), exception.getMessage());
    }

    @Test
    void wildcardRedirectUriFailsValidation() {
        registeredClientRepository.save(client("test-id", "wildcard-client",
                "https://*.example.com/cb", null, null));
        SsoClientValidator validator = validator("https://sso.example.com");

        IllegalStateException exception = assertThrows(IllegalStateException.class, validator::validate);

        assertTrue(exception.getMessage().contains("wildcard-client"), exception.getMessage());
        assertTrue(exception.getMessage().contains("wildcard"), exception.getMessage());
    }

    @Test
    void nonHttpsRedirectUriFailsValidationForProductionIssuer() {
        registeredClientRepository.save(client("test-id", "http-client",
                "http://app-a.example.com/cb", null, null));
        SsoClientValidator validator = validator("https://sso.example.com");

        IllegalStateException exception = assertThrows(IllegalStateException.class, validator::validate);

        assertTrue(exception.getMessage().contains("http-client"), exception.getMessage());
        assertTrue(exception.getMessage().contains("https"), exception.getMessage());
    }

    @Test
    void nonHttpsBackchannelLogoutUriFailsValidationForProductionIssuer() {
        registeredClientRepository.save(client("test-id", "backchannel-client",
                "https://app-a.example.com/cb", null, "http://app-a.example.com/sso/backchannel-logout"));
        SsoClientValidator validator = validator("https://sso.example.com");

        IllegalStateException exception = assertThrows(IllegalStateException.class, validator::validate);

        assertTrue(exception.getMessage().contains("backchannel-client"), exception.getMessage());
        assertTrue(exception.getMessage().contains("https"), exception.getMessage());
    }

    @Test
    void localHttpUrisAreAllowedForLocalhostIssuer() {
        registeredClientRepository.save(client("test-id", "test-client",
                "http://localhost:18002/callback",
                "http://localhost:18002/logged-out",
                "http://localhost:18002/sso/backchannel-logout"));
        SsoClientValidator validator = validator("http://localhost:18002");

        assertDoesNotThrow(validator::validate);
    }

    @Test
    void clientWithoutRequireProofKeyFailsValidation() {
        RegisteredClient client = validGrantsAndScopes("test-id", "no-pkce-client",
                "https://app-a.example.com/callback")
                .clientSettings(ClientSettings.builder().requireProofKey(false).build())
                .build();
        registeredClientRepository.save(client);
        SsoClientValidator validator = validator("https://sso.example.com");

        IllegalStateException exception = assertThrows(IllegalStateException.class, validator::validate);

        assertTrue(exception.getMessage().contains("no-pkce-client"), exception.getMessage());
        assertTrue(exception.getMessage().contains("client_settings"), exception.getMessage());
        assertTrue(exception.getMessage().contains("require-proof-key"), exception.getMessage());
    }

    @Test
    void clientWithoutOpenidScopeFailsValidation() {
        RegisteredClient client = baseBuilder("test-id", "no-openid-client", "https://app-a.example.com/callback")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .scope("profile")
                .clientSettings(ClientSettings.builder().requireProofKey(true).build())
                .build();
        registeredClientRepository.save(client);
        SsoClientValidator validator = validator("https://sso.example.com");

        IllegalStateException exception = assertThrows(IllegalStateException.class, validator::validate);

        assertTrue(exception.getMessage().contains("no-openid-client"), exception.getMessage());
        assertTrue(exception.getMessage().contains("scopes"), exception.getMessage());
        assertTrue(exception.getMessage().contains("openid"), exception.getMessage());
    }

    @Test
    void clientWithoutAuthorizationCodeGrantFailsValidation() {
        RegisteredClient client = baseBuilder("test-id", "no-auth-code-client", "https://app-a.example.com/callback")
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .scope("openid")
                .clientSettings(ClientSettings.builder().requireProofKey(true).build())
                .build();
        registeredClientRepository.save(client);
        SsoClientValidator validator = validator("https://sso.example.com");

        IllegalStateException exception = assertThrows(IllegalStateException.class, validator::validate);

        assertTrue(exception.getMessage().contains("no-auth-code-client"), exception.getMessage());
        assertTrue(exception.getMessage().contains("authorization_grant_types"), exception.getMessage());
        assertTrue(exception.getMessage().contains("authorization_code"), exception.getMessage());
    }

    @Test
    void clientWithoutRefreshTokenGrantFailsValidation() {
        RegisteredClient client = baseBuilder("test-id", "no-refresh-client", "https://app-a.example.com/callback")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .scope("openid")
                .clientSettings(ClientSettings.builder().requireProofKey(true).build())
                .build();
        registeredClientRepository.save(client);
        SsoClientValidator validator = validator("https://sso.example.com");

        IllegalStateException exception = assertThrows(IllegalStateException.class, validator::validate);

        assertTrue(exception.getMessage().contains("no-refresh-client"), exception.getMessage());
        assertTrue(exception.getMessage().contains("authorization_grant_types"), exception.getMessage());
        assertTrue(exception.getMessage().contains("refresh_token"), exception.getMessage());
    }

    @Test
    void wildcardPostLogoutRedirectUriFailsValidation() {
        registeredClientRepository.save(client("test-id", "wildcard-post-logout-client",
                "https://app-a.example.com/callback",
                "https://*.example.com/logged-out", null));
        SsoClientValidator validator = validator("https://sso.example.com");

        IllegalStateException exception = assertThrows(IllegalStateException.class, validator::validate);

        assertTrue(exception.getMessage().contains("wildcard-post-logout-client"), exception.getMessage());
        assertTrue(exception.getMessage().contains("post_logout_redirect_uri"), exception.getMessage());
        assertTrue(exception.getMessage().contains("wildcard"), exception.getMessage());
    }

    @Test
    void wildcardBackchannelLogoutUriFailsValidation() {
        registeredClientRepository.save(client("test-id", "wildcard-backchannel-client",
                "https://app-a.example.com/callback", null,
                "https://*.example.com/sso/backchannel-logout"));
        SsoClientValidator validator = validator("https://sso.example.com");

        IllegalStateException exception = assertThrows(IllegalStateException.class, validator::validate);

        assertTrue(exception.getMessage().contains("wildcard-backchannel-client"), exception.getMessage());
        assertTrue(exception.getMessage().contains("backchannel_logout_uri"), exception.getMessage());
        assertTrue(exception.getMessage().contains("wildcard"), exception.getMessage());
    }

    @Test
    void nonHttpsPostLogoutRedirectUriFailsValidationForProductionIssuer() {
        registeredClientRepository.save(client("test-id", "http-post-logout-client",
                "https://app-a.example.com/callback",
                "http://app-a.example.com/logged-out", null));
        SsoClientValidator validator = validator("https://sso.example.com");

        IllegalStateException exception = assertThrows(IllegalStateException.class, validator::validate);

        assertTrue(exception.getMessage().contains("http-post-logout-client"), exception.getMessage());
        assertTrue(exception.getMessage().contains("post_logout_redirect_uri"), exception.getMessage());
        assertTrue(exception.getMessage().contains("https"), exception.getMessage());
    }

    @Test
    void httpsSchemeCheckIsCaseInsensitive() {
        registeredClientRepository.save(client("test-id", "uppercase-https-client",
                "HTTPS://app-a.example.com/callback",
                "HTTPS://app-a.example.com/logged-out",
                "HTTPS://app-a.example.com/sso/backchannel-logout"));
        SsoClientValidator validator = validator("https://sso.example.com");

        assertDoesNotThrow(validator::validate);
    }

    @Test
    void malformedBackchannelUriFailsValidationCleanly() {
        registeredClientRepository.save(client("test-id", "malformed-client",
                "https://app-a.example.com/callback", null, "https://[broken"));
        SsoClientValidator validator = validator("https://sso.example.com");

        IllegalStateException exception = assertThrows(IllegalStateException.class, validator::validate);

        assertTrue(exception.getMessage().contains("malformed-client"), exception.getMessage());
        assertTrue(exception.getMessage().contains("backchannel_logout_uri"), exception.getMessage());
        assertTrue(exception.getMessage().contains("https"), exception.getMessage());
    }

    @Test
    void localHttpUrisAreAllowedForLoopbackIssuer() {
        registeredClientRepository.save(client("test-id", "test-client",
                "http://127.0.0.1:18002/callback", null, null));
        SsoClientValidator validator = validator("http://127.0.0.1:18002");

        assertDoesNotThrow(validator::validate);
    }

    @Test
    void runDelegatesToValidate() {
        registeredClientRepository.save(client("first-id", "duplicate-client",
                "https://app-a.example.com/callback", null, null));
        insertDuplicateClientRow("first-id", "second-id");
        SsoClientValidator validator = validator("https://sso.example.com");

        assertThrows(IllegalStateException.class, () -> validator.run(new DefaultApplicationArguments()));
    }

    private void insertDuplicateClientRow(String sourceId, String duplicateId) {
        jdbcTemplate.update("INSERT INTO oauth2_registered_client (id, client_id, client_id_issued_at, "
                        + "client_secret, client_secret_expires_at, client_name, client_authentication_methods, "
                        + "authorization_grant_types, redirect_uris, post_logout_redirect_uris, scopes, "
                        + "client_settings, token_settings) SELECT ?, client_id, client_id_issued_at, "
                        + "client_secret, client_secret_expires_at, client_name, client_authentication_methods, "
                        + "authorization_grant_types, redirect_uris, post_logout_redirect_uris, scopes, "
                        + "client_settings, token_settings FROM oauth2_registered_client WHERE id = ?",
                duplicateId, sourceId);
    }

    private SsoClientValidator validator(String issuer) {
        SsoProperties properties = new SsoProperties();
        properties.setIssuer(issuer);
        return new SsoClientValidator(jdbcTemplate, registeredClientRepository, properties);
    }

    private static RegisteredClient client(String id, String clientId,
            String redirectUri, String postLogoutRedirectUri, String backchannelLogoutUri) {
        RegisteredClient.Builder builder = validGrantsAndScopes(id, clientId, redirectUri);
        if (postLogoutRedirectUri != null) {
            builder.postLogoutRedirectUri(postLogoutRedirectUri);
        }
        ClientSettings.Builder clientSettings = ClientSettings.builder().requireProofKey(true);
        if (backchannelLogoutUri != null) {
            clientSettings.setting(SsoClientSettings.BACKCHANNEL_LOGOUT_URI, backchannelLogoutUri);
        }
        return builder.clientSettings(clientSettings.build()).build();
    }

    private static RegisteredClient.Builder validGrantsAndScopes(String id, String clientId, String redirectUri) {
        return baseBuilder(id, clientId, redirectUri)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .scope("openid")
                .scope("profile");
    }

    private static RegisteredClient.Builder baseBuilder(String id, String clientId, String redirectUri) {
        return RegisteredClient.withId(id)
                .clientId(clientId)
                .clientSecret("{noop}test-secret")
                .clientName(clientId)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .redirectUri(redirectUri)
                .tokenSettings(TokenSettings.builder()
                        .accessTokenTimeToLive(Duration.ofMinutes(15))
                        .refreshTokenTimeToLive(Duration.ofHours(8))
                        .reuseRefreshTokens(false)
                        .authorizationCodeTimeToLive(Duration.ofMinutes(5))
                        .idTokenSignatureAlgorithm(SignatureAlgorithm.RS256)
                        .build());
    }
}
