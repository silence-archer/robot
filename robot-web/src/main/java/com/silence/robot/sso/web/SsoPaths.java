package com.silence.robot.sso.web;

/**
 * SSO 过滤器链所负责的路径约定，供 Shiro/拦截器排除与 CORS 收敛复用。
 */
public final class SsoPaths {

    private static final String[] SSO_PREFIXES = {"/sso/", "/oauth2/", "/connect/"};
    private static final String USERINFO_PATH = "/userinfo";
    private static final String WELL_KNOWN_PREFIX = "/.well-known/";
    private static final String JWKS_PATH = "/oauth2/jwks";

    private SsoPaths() {
    }

    public static boolean isSsoPath(String uri) {
        if (uri == null) {
            return false;
        }
        for (String prefix : SSO_PREFIXES) {
            if (uri.startsWith(prefix)) {
                return true;
            }
        }
        return USERINFO_PATH.equals(uri);
    }

    public static boolean isPublicMetadataPath(String uri) {
        if (uri == null) {
            return false;
        }
        return uri.startsWith(WELL_KNOWN_PREFIX) || JWKS_PATH.equals(uri);
    }
}
