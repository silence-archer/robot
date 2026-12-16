package com.silence.robot.sso.config;

import com.silence.robot.sso.auth.SsoPasswordEncoder;
import com.silence.robot.sso.auth.SsoUserProfileService;
import com.silence.robot.sso.client.SsoClientDirectory;
import com.silence.robot.sso.filter.CaptchaValidationFilter;
import com.silence.robot.sso.filter.SsoRefreshTokenFilter;
import com.silence.robot.sso.logout.JavaSsoLogoutHttpClient;
import com.silence.robot.sso.logout.SsoLogoutEndpointFailureHandler;
import com.silence.robot.sso.logout.SsoLogoutHandler;
import com.silence.robot.sso.logout.SsoLogoutHttpClient;
import com.silence.robot.sso.logout.SsoLogoutService;
import com.silence.robot.sso.logout.SsoLogoutTokenFactory;
import com.silence.robot.sso.logout.SsoSessionIdHasher;
import com.silence.robot.sso.session.SsoLoginSuccessHandler;
import com.silence.robot.sso.store.SsoStore;
import com.silence.robot.sso.token.SsoTokenCustomizer;
import com.silence.robot.sso.token.SsoTokenEndpointSuccessHandler;
import com.silence.robot.sso.token.SsoUserInfoMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.oidc.web.authentication.OidcLogoutAuthenticationSuccessHandler;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;

import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * SSO 安全过滤链：{@code @Order(1)} 授权服务器端点链，以及仅匹配 {@code /sso/**} 的表单登录链
 * （一次性图形验证码、禁用默认登出端点）。
 */
@Configuration(proxyBeanMethods = false)
public class SsoSecurityConfiguration {

    private static final String LOGIN_PAGE = "/sso/login";

    private static final String LOGIN_PROCESSING_URL = "/sso/login";

    private static final String LOGIN_FAILURE_URL = "/sso/login?error";

    private static final String CAPTCHA_PATH = "/sso/captcha";

    private static final String LOGOUT_PATH = "/sso/logout";

    private static final String OIDC_LOGOUT_PATH = "/connect/logout";

    private static final String TOKEN_ENDPOINT_PATH = "/oauth2/token";

    private static final int REFRESH_TOKEN_FILTER_ORDER = -150;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new SsoPasswordEncoder();
    }

    @Bean
    public OAuth2TokenCustomizer<JwtEncodingContext> ssoTokenCustomizer(SsoUserProfileService userProfileService,
            SsoStore ssoStore, SsoProperties properties) {
        return new SsoTokenCustomizer(userProfileService, ssoStore, properties);
    }

    @Bean
    public SsoUserInfoMapper ssoUserInfoMapper() {
        return new SsoUserInfoMapper();
    }

    @Bean
    public SsoTokenEndpointSuccessHandler ssoTokenEndpointSuccessHandler(SsoStore ssoStore,
            OAuth2AuthorizationService authorizationService, SsoProperties properties) {
        return new SsoTokenEndpointSuccessHandler(ssoStore, authorizationService, properties);
    }

    @Bean
    public FilterRegistrationBean<SsoRefreshTokenFilter> ssoRefreshTokenFilter(SsoStore ssoStore,
            OAuth2AuthorizationService authorizationService, SsoProperties properties) {
        FilterRegistrationBean<SsoRefreshTokenFilter> registration =
                new FilterRegistrationBean<>(new SsoRefreshTokenFilter(ssoStore, authorizationService, properties));
        registration.setUrlPatterns(List.of(TOKEN_ENDPOINT_PATH));
        registration.setOrder(REFRESH_TOKEN_FILTER_ORDER);
        return registration;
    }

    @Bean
    public SsoSessionIdHasher ssoSessionIdHasher() {
        return new SsoSessionIdHasher();
    }

    @Bean
    public SsoLogoutTokenFactory ssoLogoutTokenFactory(JwtEncoder jwtEncoder, SsoProperties properties) {
        return new SsoLogoutTokenFactory(jwtEncoder, properties);
    }

    @Bean
    public SsoLogoutHttpClient ssoLogoutHttpClient(SsoProperties properties) {
        return new JavaSsoLogoutHttpClient(properties);
    }

    @Bean
    public SsoLogoutService ssoLogoutService(SsoStore ssoStore, OAuth2AuthorizationService authorizationService,
            SsoClientDirectory clientDirectory, SsoLogoutTokenFactory logoutTokenFactory,
            SsoLogoutHttpClient logoutHttpClient, SsoProperties properties,
            @Qualifier("ssoLogoutExecutor") Executor ssoLogoutExecutor) {
        return new SsoLogoutService(ssoStore, authorizationService, clientDirectory, logoutTokenFactory,
                logoutHttpClient, properties, ssoLogoutExecutor);
    }

    @Bean
    public SsoLogoutHandler ssoLogoutHandler(SsoLogoutService logoutService,
            SsoSessionIdHasher sessionIdHasher) {
        return new SsoLogoutHandler(logoutService, sessionIdHasher);
    }

    @Bean
    @Order(1)
    public SecurityFilterChain authorizationServerSecurityFilterChain(HttpSecurity http,
            SsoUserInfoMapper ssoUserInfoMapper,
            SsoTokenEndpointSuccessHandler ssoTokenEndpointSuccessHandler,
            SsoLogoutHandler ssoLogoutHandler,
            RegisteredClientRepository registeredClientRepository) throws Exception {
        OAuth2AuthorizationServerConfigurer authorizationServer = new OAuth2AuthorizationServerConfigurer();
        MediaTypeRequestMatcher htmlRequestMatcher = new MediaTypeRequestMatcher(MediaType.TEXT_HTML);
        htmlRequestMatcher.setIgnoredMediaTypes(Set.of(MediaType.ALL));
        OidcLogoutAuthenticationSuccessHandler logoutSuccessHandler = new OidcLogoutAuthenticationSuccessHandler();
        logoutSuccessHandler.setLogoutHandler(ssoLogoutHandler);
        http
                .securityMatcher(authorizationServer.getEndpointsMatcher())
                .with(authorizationServer, server -> server
                        .tokenEndpoint(tokenEndpoint -> tokenEndpoint
                                .accessTokenResponseHandler(ssoTokenEndpointSuccessHandler))
                        .oidc(oidc -> oidc
                                .userInfoEndpoint(userInfo -> userInfo.userInfoMapper(ssoUserInfoMapper))
                                .logoutEndpoint(logoutEndpoint -> logoutEndpoint
                                        .logoutResponseHandler(logoutSuccessHandler)
                                        .errorResponseHandler(
                                                new SsoLogoutEndpointFailureHandler(registeredClientRepository)))))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(OIDC_LOGOUT_PATH).permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer.jwt(Customizer.withDefaults()))
                .exceptionHandling(exceptions -> exceptions.defaultAuthenticationEntryPointFor(
                        new LoginUrlAuthenticationEntryPoint(LOGIN_PAGE), htmlRequestMatcher));
        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain ssoLoginSecurityFilterChain(HttpSecurity http, SsoStore ssoStore) throws Exception {
        http
                .securityMatcher("/sso/**")
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(LOGIN_PAGE, CAPTCHA_PATH, LOGOUT_PATH).permitAll()
                        .anyRequest().authenticated())
                .formLogin(formLogin -> formLogin
                        .loginPage(LOGIN_PAGE)
                        .loginProcessingUrl(LOGIN_PROCESSING_URL)
                        .successHandler(new SsoLoginSuccessHandler())
                        .failureUrl(LOGIN_FAILURE_URL)
                        .permitAll())
                .addFilterBefore(new CaptchaValidationFilter(ssoStore),
                        UsernamePasswordAuthenticationFilter.class)
                .logout(AbstractHttpConfigurer::disable);
        return http.build();
    }
}
