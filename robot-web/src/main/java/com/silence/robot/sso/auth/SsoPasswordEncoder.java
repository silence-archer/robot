package com.silence.robot.sso.auth;

import org.apache.shiro.authc.credential.PasswordMatcher;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * SSO 登录密码校验适配：{bcrypt}/{noop} 前缀交由 Spring Security 委托编码器，其余沿用 Shiro {@link PasswordMatcher} 校验逻辑。
 */
public class SsoPasswordEncoder implements PasswordEncoder {

    private static final String BCRYPT_PREFIX = "{bcrypt}";

    private static final String NOOP_PREFIX = "{noop}";

    private final PasswordEncoder delegatingPasswordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    private final PasswordMatcher passwordMatcher = new PasswordMatcher();

    @Override
    public String encode(CharSequence rawPassword) {
        return delegatingPasswordEncoder.encode(rawPassword);
    }

    @Override
    public boolean matches(CharSequence rawPassword, String encodedPassword) {
        if (rawPassword == null || encodedPassword == null || encodedPassword.isEmpty()) {
            return false;
        }
        try {
            if (encodedPassword.startsWith(BCRYPT_PREFIX) || encodedPassword.startsWith(NOOP_PREFIX)) {
                return delegatingPasswordEncoder.matches(rawPassword, encodedPassword);
            }
            return passwordMatcher.getPasswordService().passwordsMatch(rawPassword, encodedPassword);
        } catch (RuntimeException e) {
            return false;
        }
    }
}
