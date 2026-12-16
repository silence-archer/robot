package com.silence.robot.sso.config;

import com.silence.robot.sso.auth.SsoPasswordEncoder;
import com.silence.robot.sso.filter.CaptchaValidationFilter;
import com.silence.robot.sso.session.SsoLoginSuccessHandler;
import com.silence.robot.sso.store.SsoStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * SSO 登录安全过滤链：仅匹配 {@code /sso/**}，表单登录配合一次性图形验证码，禁用默认登出端点。
 */
@Configuration(proxyBeanMethods = false)
public class SsoSecurityConfiguration {

    private static final String LOGIN_PAGE = "/sso/login";

    private static final String LOGIN_PROCESSING_URL = "/sso/login";

    private static final String LOGIN_FAILURE_URL = "/sso/login?error";

    private static final String CAPTCHA_PATH = "/sso/captcha";

    private static final String LOGOUT_PATH = "/sso/logout";

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new SsoPasswordEncoder();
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
