package com.silence.robot.sso.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.JdbcRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;

import javax.sql.DataSource;

/**
 * OAuth2 授权服务器 JDBC 存储配置，固定使用主写库（writeDataSource），避免动态数据源路由与读写分离影响授权记录一致性。
 */
@Configuration(proxyBeanMethods = false)
public class SsoJdbcConfiguration {

    @Bean
    public JdbcTemplate ssoJdbcTemplate(@Qualifier("writeDataSource") DataSource writeDataSource) {
        return new JdbcTemplate(writeDataSource);
    }

    @Bean
    public RegisteredClientRepository registeredClientRepository(
            @Qualifier("ssoJdbcTemplate") JdbcTemplate ssoJdbcTemplate) {
        return new JdbcRegisteredClientRepository(ssoJdbcTemplate);
    }

    @Bean
    public OAuth2AuthorizationService authorizationService(
            @Qualifier("ssoJdbcTemplate") JdbcTemplate ssoJdbcTemplate,
            RegisteredClientRepository registeredClientRepository) {
        return new JdbcOAuth2AuthorizationService(ssoJdbcTemplate, registeredClientRepository);
    }

    @Bean
    public OAuth2AuthorizationConsentService authorizationConsentService(
            @Qualifier("ssoJdbcTemplate") JdbcTemplate ssoJdbcTemplate,
            RegisteredClientRepository registeredClientRepository) {
        return new JdbcOAuth2AuthorizationConsentService(ssoJdbcTemplate, registeredClientRepository);
    }

    @Bean
    public AuthorizationServerSettings authorizationServerSettings(SsoProperties properties) {
        return AuthorizationServerSettings.builder()
                .issuer(properties.getIssuer())
                .build();
    }
}
