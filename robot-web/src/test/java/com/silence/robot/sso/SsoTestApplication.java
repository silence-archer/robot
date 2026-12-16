package com.silence.robot.sso;

import com.silence.robot.sso.testsupport.SsoTestConfiguration;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerAutoConfiguration;
import org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerJwtAutoConfiguration;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Import;

/**
 * SSO 集成测试专用启动类：仅扫描 SSO 包并导入测试配置，避免加载旧业务组件。
 */
@SpringBootApplication(scanBasePackages = "com.silence.robot.sso",
        exclude = {OAuth2AuthorizationServerAutoConfiguration.class,
                OAuth2AuthorizationServerJwtAutoConfiguration.class},
        excludeName = {
                "org.apache.shiro.spring.boot.autoconfigure.ShiroAutoConfiguration",
                "org.apache.shiro.spring.boot.autoconfigure.ShiroBeanAutoConfiguration",
                "org.apache.shiro.spring.boot.autoconfigure.ShiroAnnotationProcessorAutoConfiguration",
                "org.apache.shiro.spring.config.web.autoconfigure.ShiroWebAutoConfiguration",
                "org.apache.shiro.spring.config.web.autoconfigure.ShiroWebFilterConfiguration",
                "org.apache.shiro.spring.config.web.autoconfigure.ShiroWebMvcAutoConfiguration",
                "org.springaicommunity.a2a.server.autoconfigure.A2AServerAutoConfiguration"
        })
@Import(SsoTestConfiguration.class)
@TestComponent
public class SsoTestApplication {
}
