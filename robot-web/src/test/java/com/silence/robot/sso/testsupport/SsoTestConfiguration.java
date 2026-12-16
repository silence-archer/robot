package com.silence.robot.sso.testsupport;

import com.silence.robot.domain.UserInfo;
import com.silence.robot.mapper.TUserMapper;
import com.silence.robot.model.TUser;
import com.silence.robot.service.ImageService;
import com.silence.robot.sso.client.SsoClientSettings;
import com.silence.robot.sso.config.SsoProperties;
import com.silence.robot.sso.store.InMemorySsoStore;
import com.silence.robot.sso.store.SsoStore;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.OAuth2TokenFormat;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.session.MapSessionRepository;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SSO 测试应用上下文配置：提供 H2 写库、mock 用户查询、固定验证码的 ImageService、内存 SsoStore 与会话仓库。
 */
@TestConfiguration(proxyBeanMethods = false)
public class SsoTestConfiguration {

    public static final String ADMIN_ID = "100000";

    public static final String ADMIN_USERNAME = "admin";

    public static final String ADMIN_PASSWORD = "123456";

    public static final String ADMIN_NICKNAME = "管理员";

    public static final String ADMIN_ROLE_NO = "roleNo0001";

    public static final String ADMIN_PASSWORD_HASH =
            "$shiro1$SHA-256$500000$hBsG+l2sDpYTExn0tcrC7g==$MQcHC5zwPCN6TVkcZHkp+GCbh+3qIDnnkweUzQ6gO+U=";

    public static final String CAPTCHA_ANSWER = "ABCD";

    public static final String CAPTCHA_IMAGE = "PNG";

    public static final String TEST_CLIENT_ID = "test-client";

    public static final String TEST_CLIENT_SECRET = "test-secret";

    public static final String TEST_REDIRECT_URI = "http://localhost:18002/callback";

    public static final String TEST_POST_LOGOUT_REDIRECT_URI = "http://localhost:18002/logged-out";

    public static final String TEST_BACKCHANNEL_LOGOUT_URI = "http://localhost:18002/backchannel-logout";

    public static final Duration TEST_REFRESH_TOKEN_TTL = Duration.ofHours(8);

    @Bean(destroyMethod = "shutdown")
    @Primary
    public DataSource writeDataSource() {
        return new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .setScriptEncoding("UTF-8")
                .addScript("db/sso/schema-h2.sql")
                .build();
    }

    @Bean
    public TUserMapper tUserMapper() {
        TUser admin = new TUser();
        admin.setId(ADMIN_ID);
        admin.setUsername(ADMIN_USERNAME);
        admin.setNickname(ADMIN_NICKNAME);
        admin.setPassword(ADMIN_PASSWORD_HASH);
        admin.setRoleNo(ADMIN_ROLE_NO);
        TUserMapper mapper = mock(TUserMapper.class);
        when(mapper.selectByUsername(anyString()))
                .thenAnswer(invocation -> ADMIN_USERNAME.equals(invocation.getArgument(0)) ? admin : null);
        return mapper;
    }

    @Bean
    public ImageService imageService() {
        return new ImageService() {
            @Override
            public UserInfo createImageWithVerifyCode(int width, int height, int length) {
                UserInfo userInfo = new UserInfo();
                userInfo.setImageCode(CAPTCHA_ANSWER);
                userInfo.setImageWithVerifyCode(CAPTCHA_IMAGE);
                return userInfo;
            }
        };
    }

    @Bean
    public SsoStore ssoStore(SsoProperties properties) {
        return new InMemorySsoStore(properties);
    }

    @Bean
    public MapSessionRepository sessionRepository() {
        return new MapSessionRepository(new ConcurrentHashMap<>());
    }

    @Bean
    public SessionRegistry sessionRegistry() {
        return new SessionRegistryImpl();
    }

    @Bean
    @Order(0)
    public ApplicationRunner testClientRegistrar(RegisteredClientRepository registeredClientRepository,
            PasswordEncoder passwordEncoder) {
        return new OrderedTestClientRunner(registeredClientRepository, passwordEncoder);
    }

    private static final class OrderedTestClientRunner implements ApplicationRunner, Ordered {

        private final RegisteredClientRepository registeredClientRepository;

        private final PasswordEncoder passwordEncoder;

        private OrderedTestClientRunner(RegisteredClientRepository registeredClientRepository,
                PasswordEncoder passwordEncoder) {
            this.registeredClientRepository = registeredClientRepository;
            this.passwordEncoder = passwordEncoder;
        }

        @Override
        public int getOrder() {
            return 0;
        }

        @Override
        public void run(ApplicationArguments args) {
            if (registeredClientRepository.findByClientId(TEST_CLIENT_ID) != null) {
                return;
            }
            RegisteredClient client = RegisteredClient.withId(UUID.randomUUID().toString())
                    .clientId(TEST_CLIENT_ID)
                    .clientSecret(passwordEncoder.encode(TEST_CLIENT_SECRET))
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                    .redirectUri(TEST_REDIRECT_URI)
                    .postLogoutRedirectUri(TEST_POST_LOGOUT_REDIRECT_URI)
                    .scope(OidcScopes.OPENID)
                    .scope(OidcScopes.PROFILE)
                    .clientSettings(ClientSettings.builder()
                            .requireProofKey(true)
                            .requireAuthorizationConsent(false)
                            .setting(SsoClientSettings.BACKCHANNEL_LOGOUT_URI, TEST_BACKCHANNEL_LOGOUT_URI)
                            .build())
                    .tokenSettings(TokenSettings.builder()
                            .authorizationCodeTimeToLive(Duration.ofMinutes(5))
                            .accessTokenTimeToLive(Duration.ofMinutes(15))
                            .refreshTokenTimeToLive(TEST_REFRESH_TOKEN_TTL)
                            .reuseRefreshTokens(false)
                            .accessTokenFormat(OAuth2TokenFormat.SELF_CONTAINED)
                            .idTokenSignatureAlgorithm(SignatureAlgorithm.RS256)
                            .build())
                    .build();
            registeredClientRepository.save(client);
        }
    }
}
