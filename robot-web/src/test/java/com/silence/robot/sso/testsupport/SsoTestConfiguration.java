package com.silence.robot.sso.testsupport;

import com.silence.robot.domain.UserInfo;
import com.silence.robot.mapper.TUserMapper;
import com.silence.robot.model.TUser;
import com.silence.robot.service.ImageService;
import com.silence.robot.sso.store.InMemorySsoStore;
import com.silence.robot.sso.store.SsoStore;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.session.MapSessionRepository;

import javax.sql.DataSource;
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
    public SsoStore ssoStore() {
        return new InMemorySsoStore();
    }

    @Bean
    public MapSessionRepository sessionRepository() {
        return new MapSessionRepository(new ConcurrentHashMap<>());
    }

    @Bean
    public SessionRegistry sessionRegistry() {
        return new SessionRegistryImpl();
    }
}
