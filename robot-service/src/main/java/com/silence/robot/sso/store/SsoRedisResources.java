package com.silence.robot.sso.store;

import com.silence.robot.sso.config.SsoProperties;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.JdkSerializationRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import org.springframework.util.StringUtils;

/**
 * SSO 专用 Redis 资源：内部持有并销毁独立的 {@link LettuceConnectionFactory}，使用配置的独立 DB 索引，
 * 不注册为 Spring 的 RedisConnectionFactory Bean，避免影响现有 Boot 自动配置与既有清理逻辑。
 */
public class SsoRedisResources implements DisposableBean {

    private final LettuceConnectionFactory connectionFactory;

    private final RedisTemplate<String, Object> sessionRedisTemplate;

    private final StringRedisTemplate stringRedisTemplate;

    public SsoRedisResources(SsoProperties properties) {
        SsoProperties.Redis redis = properties.getRedis();
        LettuceConnectionFactory factory = new LettuceConnectionFactory(redis.getHost(), redis.getPort());
        if (StringUtils.hasText(redis.getPassword())) {
            factory.setPassword(redis.getPassword());
        }
        factory.setDatabase(redis.getDatabase());
        factory.afterPropertiesSet();
        this.connectionFactory = factory;
        this.sessionRedisTemplate = createSessionRedisTemplate(factory);
        this.stringRedisTemplate = new StringRedisTemplate(factory);
    }

    public RedisTemplate<String, Object> sessionRedisTemplate() {
        return sessionRedisTemplate;
    }

    public StringRedisTemplate stringRedisTemplate() {
        return stringRedisTemplate;
    }

    @Override
    public void destroy() {
        connectionFactory.destroy();
    }

    private static RedisTemplate<String, Object> createSessionRedisTemplate(LettuceConnectionFactory factory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(factory);
        StringRedisSerializer stringSerializer = new StringRedisSerializer();
        JdkSerializationRedisSerializer jdkSerializer = new JdkSerializationRedisSerializer();
        template.setKeySerializer(stringSerializer);
        template.setHashKeySerializer(stringSerializer);
        template.setValueSerializer(jdkSerializer);
        template.setHashValueSerializer(jdkSerializer);
        template.afterPropertiesSet();
        return template;
    }
}
