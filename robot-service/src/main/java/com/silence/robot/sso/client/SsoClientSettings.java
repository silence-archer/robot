package com.silence.robot.sso.client;

import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;

/**
 * SSO 客户端自定义设置的键名与读取工具。
 */
public final class SsoClientSettings {

    /**
     * Back-Channel Logout 通知地址，存放在客户端自定义设置中。
     */
    public static final String BACKCHANNEL_LOGOUT_URI = "settings.client.backchannel-logout-uri";

    private SsoClientSettings() {
    }

    @Nullable
    public static String backchannelLogoutUri(RegisteredClient registeredClient) {
        return registeredClient.getClientSettings().getSetting(BACKCHANNEL_LOGOUT_URI);
    }
}
