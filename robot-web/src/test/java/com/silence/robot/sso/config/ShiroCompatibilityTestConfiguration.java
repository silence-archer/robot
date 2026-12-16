package com.silence.robot.sso.config;

import com.silence.robot.configuration.InterceptorConfiguration;
import com.silence.robot.configuration.ShiroConfig;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpSession;
import org.apache.shiro.web.servlet.AbstractShiroFilter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SSO/Shiro 兼容性测试配置：导入真实旧链路配置（Shiro 过滤器链、JWT 拦截器），
 * 并注册验证旧链路所需的测试端点。
 */
@TestConfiguration(proxyBeanMethods = false)
@Import({ShiroConfig.class, InterceptorConfiguration.class})
public class ShiroCompatibilityTestConfiguration {

    /**
     * 与 Shiro starter 的 {@code ShiroWebFilterConfiguration} 对齐：把
     * {@link ShiroConfig#shiroFilterFactoryBean} 产出的过滤器注册为名为 {@code shiroFilter}、
     * 顺序为 1 的 Servlet 过滤器。{@code SsoTestApplication} 排除了 starter 自动配置，
     * 因此需要在此显式注册。
     */
    @Bean
    public FilterRegistrationBean<AbstractShiroFilter> shiroFilterRegistration(
            @Qualifier("shiroFilterFactoryBean") Filter shiroFilter) {
        FilterRegistrationBean<AbstractShiroFilter> registration = new FilterRegistrationBean<>();
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.FORWARD,
                DispatcherType.INCLUDE, DispatcherType.ERROR);
        registration.setFilter((AbstractShiroFilter) shiroFilter);
        registration.setName("shiroFilter");
        registration.setOrder(1);
        return registration;
    }

    /**
     * 仅用于兼容性测试的旧链路端点：{@code /protected/ping} 受 Shiro/旧拦截器保护，
     * {@code /verifyCode} 等价于旧 {@code ImageController#getImageCode} 的最小实现。
     * {@link TestComponent} 是 Spring Boot 的测试组件（元注解为 {@code @Component}），会被
     * Spring Boot 组件扫描的类型排除过滤器跳过，因此这些端点只在显式导入本测试配置的兼容性测试中注册，
     * 不会影响其他仅扫描 {@code com.silence.robot.sso} 的 SSO 测试上下文。
     */
    @RestController
    @TestComponent
    public static class CompatibilityTestController {

        @GetMapping("/protected/ping")
        public Map<String, Object> ping() {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("pong", true);
            return body;
        }

        @GetMapping("/verifyCode")
        public Map<String, Object> verifyCode(HttpSession httpSession) {
            httpSession.setAttribute("imageCode", "ABCD-" + System.currentTimeMillis());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("imageCode", "data:image/png;base64,PNG");
            return body;
        }
    }
}
