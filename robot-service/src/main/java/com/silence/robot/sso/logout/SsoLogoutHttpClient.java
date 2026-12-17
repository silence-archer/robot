package com.silence.robot.sso.logout;

import java.io.IOException;

/**
 * 向客户端 {@code backchannel_logout_uri} 投递 OIDC Back-Channel Logout Token 的传输接口。
 */
public interface SsoLogoutHttpClient {

    void postLogoutToken(String uri, String logoutToken) throws IOException, InterruptedException;
}
