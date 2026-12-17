package com.silence.robot.sso.web.config;

import com.silence.robot.sso.config.SsoProperties;
import com.silence.robot.sso.filter.SsoSessionExpiryFilter;
import com.silence.robot.sso.store.RedisSsoStore;
import com.silence.robot.sso.store.SsoRedisResources;
import com.silence.robot.sso.store.SsoStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.data.redis.RedisIndexedSessionRepository;
import org.springframework.session.security.SpringSessionBackedSessionRegistry;
import org.springframework.session.web.http.CookieHttpSessionIdResolver;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.session.web.http.HttpSessionIdResolver;
import org.springframework.session.web.http.SessionRepositoryFilter;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * 仅针对 SSO 路径的 Spring Session 配置：路径限定的 {@link SessionRepositoryFilter} 与绝对会话超时过滤器，
 * 以及仅在 {@code silence.sso.session-store=redis}（或未配置）时启用的 SSO 专用 Redis 会话资源。
 */
@Configuration(proxyBeanMethods = false)
public class SsoSessionConfiguration {

    private static final String SSO_PROPERTIES_PREFIX = "silence.sso";

    private static final List<String> SSO_URL_PATTERNS =
            List.of("/sso/*", "/oauth2/*", "/connect/*", "/userinfo");

    private static final int SESSION_FILTER_ORDER = -200;

    private static final int SESSION_EXPIRY_FILTER_ORDER = -190;

    @Bean
    @ConditionalOnProperty(prefix = SSO_PROPERTIES_PREFIX, name = "session-store",
            havingValue = "redis", matchIfMissing = true)
    public SsoRedisResources ssoRedisResources(SsoProperties properties) {
        return new SsoRedisResources(properties);
    }

    @Bean
    @ConditionalOnProperty(prefix = SSO_PROPERTIES_PREFIX, name = "session-store",
            havingValue = "redis", matchIfMissing = true)
    public RedisIndexedSessionRepository sessionRepository(SsoRedisResources ssoRedisResources,
                                                           SsoProperties properties) {
        RedisIndexedSessionRepository repository =
                new RedisIndexedSessionRepository(ssoRedisResources.sessionRedisTemplate());
        repository.setDefaultMaxInactiveInterval(properties.getSession().getIdleTimeout());
        return repository;
    }

    @Bean
    @ConditionalOnProperty(prefix = SSO_PROPERTIES_PREFIX, name = "session-store",
            havingValue = "redis", matchIfMissing = true)
    public SessionRegistry springSessionRegistry(RedisIndexedSessionRepository sessionRepository) {
        return new SpringSessionBackedSessionRegistry<>(sessionRepository);
    }

    @Bean
    @ConditionalOnProperty(prefix = SSO_PROPERTIES_PREFIX, name = "session-store",
            havingValue = "redis", matchIfMissing = true)
    public SsoStore ssoStore(SsoRedisResources ssoRedisResources, SsoProperties properties) {
        return new RedisSsoStore(ssoRedisResources.stringRedisTemplate(), properties);
    }

    @Bean
    public FilterRegistrationBean<SessionRepositoryFilter<?>> ssoSessionRepositoryFilter(
            SessionRepository<?> sessionRepository, SsoProperties properties) {
        SessionRepositoryFilter<?> filter =
                createSessionRepositoryFilter(sessionRepository, createHttpSessionIdResolver(properties));
        FilterRegistrationBean<SessionRepositoryFilter<?>> registration = new FilterRegistrationBean<>(filter);
        registration.setUrlPatterns(SSO_URL_PATTERNS);
        registration.setOrder(SESSION_FILTER_ORDER);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<SsoSessionExpiryFilter> ssoSessionExpiryFilter(SsoProperties properties) {
        FilterRegistrationBean<SsoSessionExpiryFilter> registration =
                new FilterRegistrationBean<>(new SsoSessionExpiryFilter(properties));
        registration.setUrlPatterns(SSO_URL_PATTERNS);
        registration.setOrder(SESSION_EXPIRY_FILTER_ORDER);
        return registration;
    }

    @Bean(name = "ssoLogoutExecutor", destroyMethod = "close")
    public Executor ssoLogoutExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    public static HttpSessionIdResolver createHttpSessionIdResolver(SsoProperties properties) {
        SsoProperties.Session session = properties.getSession();
        DefaultCookieSerializer cookieSerializer = new DefaultCookieSerializer();
        cookieSerializer.setCookieName(session.getCookieName());
        cookieSerializer.setUseHttpOnlyCookie(true);
        cookieSerializer.setSameSite("Lax");
        cookieSerializer.setUseSecureCookie(session.isCookieSecure());
        cookieSerializer.setCookiePath("/");
        CookieHttpSessionIdResolver resolver = new CookieHttpSessionIdResolver();
        resolver.setCookieSerializer(cookieSerializer);
        return resolver;
    }

    private static <S extends Session> SessionRepositoryFilter<S> createSessionRepositoryFilter(
            SessionRepository<S> sessionRepository, HttpSessionIdResolver httpSessionIdResolver) {
        SessionRepositoryFilter<S> filter = new SessionRepositoryFilter<>(sessionRepository);
        filter.setHttpSessionIdResolver(httpSessionIdResolver);
        return filter;
    }
}
