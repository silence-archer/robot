package com.silence.robot.sso.web;

/**
 * SSO 会话属性等常量约定。
 */
public final class SsoConstants {

    /**
     * 会话中记录本次 SSO 登录时间的属性名，用于绝对会话超时判断。
     */
    public static final String LOGIN_TIME_ATTRIBUTE = "SSO_LOGIN_TIME";

    private SsoConstants() {
    }
}
