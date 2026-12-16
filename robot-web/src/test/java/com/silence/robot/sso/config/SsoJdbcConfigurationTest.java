package com.silence.robot.sso.config;

import com.silence.robot.sso.client.SsoClientDirectory;
import com.silence.robot.sso.client.SsoClientSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.yaml.snakeyaml.Yaml;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SsoJdbcConfigurationTest {

    private static final String BACKCHANNEL_LOGOUT_URI = "https://app-a.example.com/sso/backchannel-logout";

    private final SsoJdbcConfiguration configuration = new SsoJdbcConfiguration();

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
        jdbcTemplate = configuration.ssoJdbcTemplate(database);
        registeredClientRepository = configuration.registeredClientRepository(jdbcTemplate);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void savesAndFindsRegisteredClientWithBackchannelLogoutUri() {
        registeredClientRepository.save(testClient("test-id", "test-client"));

        RegisteredClient found = registeredClientRepository.findByClientId("test-client");

        assertNotNull(found);
        assertEquals("test-id", found.getId());
        assertEquals("test-client", found.getClientId());
        assertEquals(Set.of("https://app-a.example.com/callback"), found.getRedirectUris());
        assertEquals(Set.of("https://app-a.example.com/logged-out"), found.getPostLogoutRedirectUris());
        assertEquals(BACKCHANNEL_LOGOUT_URI, SsoClientSettings.backchannelLogoutUri(found));
        assertTrue(found.getClientSettings().isRequireProofKey());
        assertEquals(Duration.ofMinutes(15), found.getTokenSettings().getAccessTokenTimeToLive());
        assertEquals(Duration.ofHours(8), found.getTokenSettings().getRefreshTokenTimeToLive());
        assertFalse(found.getTokenSettings().isReuseRefreshTokens());
        assertEquals(Duration.ofMinutes(5), found.getTokenSettings().getAuthorizationCodeTimeToLive());
        assertEquals(SignatureAlgorithm.RS256, found.getTokenSettings().getIdTokenSignatureAlgorithm());
    }

    @Test
    void authorizationServiceSavesFindsAndRemovesAuthorization() {
        registeredClientRepository.save(testClient("test-id", "test-client"));
        RegisteredClient registeredClient = registeredClientRepository.findById("test-id");
        assertNotNull(registeredClient);
        OAuth2AuthorizationService authorizationService =
                configuration.authorizationService(jdbcTemplate, registeredClientRepository);

        OAuth2Authorization authorization = OAuth2Authorization.withRegisteredClient(registeredClient)
                .id("authorization-id")
                .principalName("100000")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizedScopes(Set.of("openid", "profile"))
                .build();

        authorizationService.save(authorization);
        OAuth2Authorization found = authorizationService.findById("authorization-id");
        assertNotNull(found);
        assertEquals("test-id", found.getRegisteredClientId());
        assertEquals("100000", found.getPrincipalName());

        authorizationService.remove(found);
        assertNull(authorizationService.findById("authorization-id"));
    }

    @Test
    void authorizationConsentServiceSavesFindsAndRemovesConsent() {
        registeredClientRepository.save(testClient("test-id", "test-client"));
        OAuth2AuthorizationConsentService consentService =
                configuration.authorizationConsentService(jdbcTemplate, registeredClientRepository);

        OAuth2AuthorizationConsent consent = OAuth2AuthorizationConsent.withId("test-id", "100000")
                .scope("openid")
                .scope("profile")
                .build();

        consentService.save(consent);
        OAuth2AuthorizationConsent found = consentService.findById("test-id", "100000");
        assertNotNull(found);
        assertEquals(Set.of("openid", "profile"), found.getScopes());

        consentService.remove(found);
        assertNull(consentService.findById("test-id", "100000"));
    }

    @Test
    void clientDirectoryFindsAllAndByClientId() {
        registeredClientRepository.save(testClient("test-id", "test-client"));
        SsoClientDirectory directory = new SsoClientDirectory(jdbcTemplate, registeredClientRepository);

        assertEquals(1, directory.findAll().size());
        assertEquals("test-id", directory.findAll().get(0).getId());
        assertTrue(directory.findByClientId("test-client").isPresent());
        assertTrue(directory.findByClientId("missing-client").isEmpty());
    }

    @Test
    void authorizationServerSettingsUsesConfiguredIssuer() {
        SsoProperties properties = new SsoProperties();
        properties.setIssuer("https://sso.example.com");

        AuthorizationServerSettings settings = configuration.authorizationServerSettings(properties);

        assertEquals("https://sso.example.com", settings.getIssuer());
    }

    @Test
    @SuppressWarnings("unchecked")
    void applicationMysqlDatasourceUrlsIncludeRequiredTimeInstantParameters() throws Exception {
        String yaml = new ClassPathResource("application-mysql.yml").getContentAsString(StandardCharsets.UTF_8);
        Map<String, Object> root = new Yaml().load(yaml);
        Map<String, Object> spring = (Map<String, Object>) root.get("spring");
        Map<String, Object> datasource = (Map<String, Object>) spring.get("datasource");
        Map<String, Object> write = (Map<String, Object>) datasource.get("write");
        Map<String, Object> read = (Map<String, Object>) datasource.get("read");
        String requiredParams =
                "?preserveInstants=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true";

        assertEquals("jdbc:mysql://local.silence.com:3307/robot" + requiredParams, write.get("url"));
        assertEquals("jdbc:mysql://local.silence.com:3308/robot" + requiredParams, read.get("url"));
    }

    @Test
    void seedClientTemplateCreatesUsableClient() throws Exception {
        String template = new ClassPathResource("db/sso/seed-client-template.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        String insert = template.replace("${CLIENT_ID}", "seed-client")
                .replace("${CLIENT_SECRET_BCRYPT}", "$2a$10$placeholder-bcrypt-hash")
                .replace("${CLIENT_NAME}", "种子客户端")
                .replace("${REDIRECT_URI}", "https://seed.example.com/callback")
                .replace("${POST_LOGOUT_REDIRECT_URI}", "https://seed.example.com/logged-out")
                .replace("${BACKCHANNEL_LOGOUT_URI}", "https://seed.example.com/sso/backchannel-logout");
        String insertWithoutComments = insert.lines()
                .filter(line -> !line.startsWith("--"))
                .reduce("", (left, right) -> left + right + "\n");

        jdbcTemplate.update(insertWithoutComments);

        RegisteredClient found = registeredClientRepository.findByClientId("seed-client");
        assertNotNull(found);
        assertEquals("种子客户端", found.getClientName());
        assertEquals(Set.of("https://seed.example.com/callback"), found.getRedirectUris());
        assertEquals(Set.of("https://seed.example.com/logged-out"), found.getPostLogoutRedirectUris());
        assertEquals("https://seed.example.com/sso/backchannel-logout",
                SsoClientSettings.backchannelLogoutUri(found));
        assertTrue(found.getClientSettings().isRequireProofKey());
        assertEquals(Duration.ofMinutes(15), found.getTokenSettings().getAccessTokenTimeToLive());
        assertEquals(Duration.ofHours(8), found.getTokenSettings().getRefreshTokenTimeToLive());
        assertFalse(found.getTokenSettings().isReuseRefreshTokens());
        assertEquals(Duration.ofMinutes(5), found.getTokenSettings().getAuthorizationCodeTimeToLive());
        assertEquals(SignatureAlgorithm.RS256, found.getTokenSettings().getIdTokenSignatureAlgorithm());
    }

    private static RegisteredClient testClient(String id, String clientId) {
        return RegisteredClient.withId(id)
                .clientId(clientId)
                .clientSecret("{noop}test-secret")
                .clientName("测试客户端")
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .redirectUri("https://app-a.example.com/callback")
                .postLogoutRedirectUri("https://app-a.example.com/logged-out")
                .scope("openid")
                .scope("profile")
                .clientSettings(ClientSettings.builder()
                        .requireProofKey(true)
                        .setting(SsoClientSettings.BACKCHANNEL_LOGOUT_URI, BACKCHANNEL_LOGOUT_URI)
                        .build())
                .tokenSettings(TokenSettings.builder()
                        .accessTokenTimeToLive(Duration.ofMinutes(15))
                        .refreshTokenTimeToLive(Duration.ofHours(8))
                        .reuseRefreshTokens(false)
                        .authorizationCodeTimeToLive(Duration.ofMinutes(5))
                        .idTokenSignatureAlgorithm(SignatureAlgorithm.RS256)
                        .build())
                .build();
    }
}
