package com.silence.robot.sso.auth;

/**
 * SSO 登录用户基础资料，供 ID token / userinfo 声明映射使用。
 */
public record SsoUserProfile(String id, String username, String nickname, String roleNo) {
}
