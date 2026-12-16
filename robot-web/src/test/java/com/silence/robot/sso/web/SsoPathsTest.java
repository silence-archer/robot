package com.silence.robot.sso.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SsoPathsTest {

    @Test
    void isSsoPathMatchesSsoEndpointsButNotLegacyLogin() {
        assertTrue(SsoPaths.isSsoPath("/sso/login"));
        assertTrue(SsoPaths.isSsoPath("/oauth2/authorize"));
        assertTrue(SsoPaths.isSsoPath("/connect/logout"));
        assertTrue(SsoPaths.isSsoPath("/userinfo"));
        assertFalse(SsoPaths.isSsoPath("/login"));
    }

    @Test
    void isPublicMetadataPathMatchesWellKnownAndJwksOnly() {
        assertTrue(SsoPaths.isPublicMetadataPath("/.well-known/openid-configuration"));
        assertTrue(SsoPaths.isPublicMetadataPath("/oauth2/jwks"));
        assertFalse(SsoPaths.isPublicMetadataPath("/oauth2/authorize"));
    }
}
