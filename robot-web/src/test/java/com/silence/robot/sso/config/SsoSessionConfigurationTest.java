package com.silence.robot.sso.config;

import com.silence.robot.sso.filter.SsoSessionExpiryFilter;
import com.silence.robot.sso.store.RedisSsoStore;
import com.silence.robot.sso.store.SsoRedisResources;
import com.silence.robot.sso.store.SsoStore;
import com.silence.robot.sso.web.config.SsoSessionConfiguration;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.session.MapSessionRepository;
import org.springframework.session.data.redis.RedisIndexedSessionRepository;
import org.springframework.session.security.SpringSessionBackedSessionRegistry;
import org.springframework.session.web.http.SessionRepositoryFilter;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SsoSessionConfigurationTest {

    private static final List<String> EXPECTED_URL_PATTERNS =
            List.of("/sso/*", "/oauth2/*", "/connect/*", "/userinfo");

    private final SsoSessionConfiguration configuration = new SsoSessionConfiguration();

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(SsoSessionConfiguration.class)
            .withBean(SsoProperties.class, SsoProperties::new);

    @Test
    void sessionFilterRegistrationIsScopedToSsoPathsWithOrderMinus200() {
        SsoProperties properties = new SsoProperties();
        MapSessionRepository repository = new MapSessionRepository(new HashMap<>());

        FilterRegistrationBean<SessionRepositoryFilter<?>> registration =
                configuration.ssoSessionRepositoryFilter(repository, properties);

        assertEquals(Set.copyOf(EXPECTED_URL_PATTERNS), new HashSet<>(registration.getUrlPatterns()));
        assertEquals(-200, registration.getOrder());
        assertNotNull(registration.getFilter());
    }

    @Test
    void sessionCookieUsesSsoNameHttpOnlySameSiteLaxPathRootAndNoSecureByDefault() throws Exception {
        String cookie = executeSessionRequest(new SsoProperties());

        assertNotNull(cookie);
        assertTrue(cookie.startsWith("SSO_SESSION="), cookie);
        assertTrue(cookie.contains("HttpOnly"), cookie);
        assertTrue(cookie.contains("SameSite=Lax"), cookie);
        assertTrue(cookie.contains("Path=/"), cookie);
        assertFalse(cookie.contains("Secure"), cookie);
    }

    @Test
    void sessionCookieIncludesSecureWhenCookieSecureEnabled() throws Exception {
        SsoProperties properties = new SsoProperties();
        properties.getSession().setCookieSecure(true);

        String cookie = executeSessionRequest(properties);

        assertNotNull(cookie);
        assertTrue(cookie.contains("Secure"), cookie);
    }

    @Test
    void sessionCookieUsesConfiguredCookieName() throws Exception {
        SsoProperties properties = new SsoProperties();
        properties.getSession().setCookieName("CUSTOM_SSO_SESSION");

        String cookie = executeSessionRequest(properties);

        assertNotNull(cookie);
        assertTrue(cookie.startsWith("CUSTOM_SSO_SESSION="), cookie);
    }

    @Test
    void expiryFilterRegistrationSharesSessionFilterPatternsWithOrderMinus190() {
        SsoProperties properties = new SsoProperties();
        MapSessionRepository repository = new MapSessionRepository(new HashMap<>());

        FilterRegistrationBean<SessionRepositoryFilter<?>> sessionRegistration =
                configuration.ssoSessionRepositoryFilter(repository, properties);
        FilterRegistrationBean<SsoSessionExpiryFilter> expiryRegistration =
                configuration.ssoSessionExpiryFilter(properties);

        assertEquals(Set.copyOf(EXPECTED_URL_PATTERNS), new HashSet<>(expiryRegistration.getUrlPatterns()));
        assertEquals(new HashSet<>(sessionRegistration.getUrlPatterns()),
                new HashSet<>(expiryRegistration.getUrlPatterns()));
        assertEquals(-190, expiryRegistration.getOrder());
        assertInstanceOf(SsoSessionExpiryFilter.class, expiryRegistration.getFilter());
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisSessionRepositoryUsesConfiguredIdleTimeout() {
        SsoRedisResources resources = mock(SsoRedisResources.class);
        RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        when(resources.sessionRedisTemplate()).thenReturn(redisTemplate);
        SsoProperties properties = new SsoProperties();
        properties.getSession().setIdleTimeout(Duration.ofMinutes(45));

        RedisIndexedSessionRepository repository = configuration.sessionRepository(resources, properties);

        assertEquals(Duration.ofMinutes(45), repository.createSession().getMaxInactiveInterval());
    }

    @Test
    void springSessionRegistryIsBackedBySessionRepository() {
        RedisIndexedSessionRepository repository = mock(RedisIndexedSessionRepository.class);

        SessionRegistry registry = configuration.springSessionRegistry(repository);

        assertInstanceOf(SpringSessionBackedSessionRegistry.class, registry);
    }

    @Test
    @SuppressWarnings("unchecked")
    void ssoStoreIsRedisBackedByDedicatedStringRedisTemplate() {
        SsoRedisResources resources = mock(SsoRedisResources.class);
        StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOperations = mock(ValueOperations.class);
        when(resources.stringRedisTemplate()).thenReturn(stringRedisTemplate);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);

        SsoStore store = configuration.ssoStore(resources, new SsoProperties());

        assertInstanceOf(RedisSsoStore.class, store);
        store.saveCaptcha("captcha-1", "ABCD", Duration.ofSeconds(60));
        verify(valueOperations).set("sso:captcha:captcha-1", "ABCD", Duration.ofSeconds(60));
    }

    @Test
    void redisSessionStoreConditionRegistersRedisBackedBeansByDefault() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SsoRedisResources.class);
            assertThat(context).doesNotHaveBean(RedisConnectionFactory.class);
            assertThat(context).hasSingleBean(RedisIndexedSessionRepository.class);
            assertThat(context).hasSingleBean(SessionRegistry.class);
            assertThat(context).hasSingleBean(SsoStore.class);
            assertThat(context.getBean(SessionRegistry.class))
                    .isInstanceOf(SpringSessionBackedSessionRegistry.class);
            assertThat(context.getBean(SsoStore.class)).isInstanceOf(RedisSsoStore.class);
            assertThat(context).hasBean("ssoSessionRepositoryFilter");
            assertThat(context).hasBean("ssoSessionExpiryFilter");
        });
    }

    @Test
    void memorySessionStoreConditionSkipsRedisBeansButKeepsSessionFilters() {
        contextRunner
                .withPropertyValues("silence.sso.session-store=memory")
                .withBean(MapSessionRepository.class, () -> new MapSessionRepository(new HashMap<>()))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(SsoRedisResources.class);
                    assertThat(context).doesNotHaveBean(RedisIndexedSessionRepository.class);
                    assertThat(context).doesNotHaveBean(SessionRegistry.class);
                    assertThat(context).doesNotHaveBean(SsoStore.class);
                    assertThat(context).hasBean("ssoSessionRepositoryFilter");
                    assertThat(context).hasBean("ssoSessionExpiryFilter");
                });
    }

    private String executeSessionRequest(SsoProperties properties) throws Exception {
        MapSessionRepository repository = new MapSessionRepository(new HashMap<>());
        FilterRegistrationBean<SessionRepositoryFilter<?>> registration =
                configuration.ssoSessionRepositoryFilter(repository, properties);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sso/login");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = (servletRequest, servletResponse) -> {
            HttpSession session = ((HttpServletRequest) servletRequest).getSession(true);
            session.setAttribute("k", "v");
        };

        registration.getFilter().doFilter(request, response, chain);

        return response.getHeader("Set-Cookie");
    }
}
