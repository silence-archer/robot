package com.silence.robot.sso.store;

import com.silence.robot.sso.config.SsoProperties;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.JdkSerializationRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class SsoRedisResourcesTest {

    @Test
    void createsDedicatedLettuceFactoryWithConfiguredDatabaseAndTemplates() {
        SsoProperties properties = new SsoProperties();
        properties.getRedis().setHost("127.0.0.1");
        properties.getRedis().setPort(6390);
        properties.getRedis().setDatabase(3);
        properties.getRedis().setPassword("");

        SsoRedisResources resources = new SsoRedisResources(properties);
        try {
            LettuceConnectionFactory factory =
                    (LettuceConnectionFactory) resources.stringRedisTemplate().getConnectionFactory();
            assertSame(factory, resources.sessionRedisTemplate().getConnectionFactory());
            assertEquals("127.0.0.1", factory.getHostName());
            assertEquals(6390, factory.getPort());
            assertEquals(3, factory.getDatabase());
            assertNull(factory.getPassword(), "empty password must not be set on the dedicated factory");

            RedisTemplate<String, Object> sessionTemplate = resources.sessionRedisTemplate();
            assertInstanceOf(StringRedisSerializer.class, sessionTemplate.getKeySerializer());
            assertInstanceOf(StringRedisSerializer.class, sessionTemplate.getHashKeySerializer());
            assertInstanceOf(JdkSerializationRedisSerializer.class, sessionTemplate.getValueSerializer());
            assertInstanceOf(JdkSerializationRedisSerializer.class, sessionTemplate.getHashValueSerializer());
            assertInstanceOf(StringRedisSerializer.class,
                    resources.stringRedisTemplate().getKeySerializer());
            assertInstanceOf(StringRedisSerializer.class,
                    resources.stringRedisTemplate().getValueSerializer());
        } finally {
            resources.destroy();
        }
    }

    @Test
    void setsPasswordWhenTextPresent() {
        SsoProperties properties = new SsoProperties();
        properties.getRedis().setPassword("secret");

        SsoRedisResources resources = new SsoRedisResources(properties);
        try {
            LettuceConnectionFactory factory =
                    (LettuceConnectionFactory) resources.stringRedisTemplate().getConnectionFactory();
            assertEquals("secret", factory.getPassword());
        } finally {
            resources.destroy();
        }
    }

    @Test
    void doesNotExposeRedisConnectionFactoryBeanWhenRegistered() {
        SsoProperties properties = new SsoProperties();
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.registerBean(SsoProperties.class, () -> properties);
        context.registerBean(SsoRedisResources.class, () -> new SsoRedisResources(properties));
        context.refresh();
        try {
            assertNotNull(context.getBean(SsoRedisResources.class));
            assertEquals(0, context.getBeanNamesForType(RedisConnectionFactory.class).length,
                    "SSO resources must not register a RedisConnectionFactory bean");
        } finally {
            context.close();
        }
    }
}
