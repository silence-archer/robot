package com.silence.robot.sso.logout;

import com.silence.robot.sso.web.logout.SsoLogoutEndpointFailureHandler;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SsoLogoutEndpointFailureHandlerTest {

    private static final String CLIENT_ID = "test-client";

    private static final String REGISTERED_POST_LOGOUT_REDIRECT_URI = "http://localhost:18002/logged-out";

    private static final String PERCENT_ENCODED_POST_LOGOUT_REDIRECT_URI =
            "http://localhost:18002/logged-out%20done?next=https%3A%2F%2Fapp.example.com%2Fhome";

    private static final String ID_TOKEN_HINT = "header.payload.signature";

    private RegisteredClientRepository registeredClientRepository;

    private SsoLogoutEndpointFailureHandler handler;

    @BeforeEach
    void setUp() {
        registeredClientRepository = mock(RegisteredClientRepository.class);
        RegisteredClient client = RegisteredClient.withId("id-" + CLIENT_ID)
                .clientId(CLIENT_ID)
                .clientSecret("secret")
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("http://localhost:18002/callback")
                .postLogoutRedirectUri(REGISTERED_POST_LOGOUT_REDIRECT_URI)
                .postLogoutRedirectUri(PERCENT_ENCODED_POST_LOGOUT_REDIRECT_URI)
                .build();
        when(registeredClientRepository.findByClientId(CLIENT_ID)).thenReturn(client);
        handler = new SsoLogoutEndpointFailureHandler(registeredClientRepository);
    }

    @Test
    void invalidTokenWithRegisteredClientAndExactUriRedirectsAndPreservesState() throws Exception {
        MockHttpServletResponse response = invoke(
                request(ID_TOKEN_HINT, CLIENT_ID, REGISTERED_POST_LOGOUT_REDIRECT_URI, "logout-state"),
                oauth2Error("invalid_token"));

        assertEquals(302, response.getStatus());
        assertEquals(REGISTERED_POST_LOGOUT_REDIRECT_URI + "?state=logout-state",
                response.getHeader("Location"));
    }

    @Test
    void invalidTokenRedirectOmitsStateWhenStateAbsent() throws Exception {
        MockHttpServletResponse response = invoke(
                request(ID_TOKEN_HINT, CLIENT_ID, REGISTERED_POST_LOGOUT_REDIRECT_URI, null),
                oauth2Error("invalid_token"));

        assertEquals(302, response.getStatus());
        assertEquals(REGISTERED_POST_LOGOUT_REDIRECT_URI, response.getHeader("Location"));
    }

    @Test
    void percentEncodedRegisteredRedirectUriIsPreservedAndStateIsEncodedOnlyOnce() throws Exception {
        MockHttpServletResponse response = invoke(
                request(ID_TOKEN_HINT, CLIENT_ID, PERCENT_ENCODED_POST_LOGOUT_REDIRECT_URI, "a b&c"),
                oauth2Error("invalid_token"));

        assertEquals(302, response.getStatus());
        assertEquals(PERCENT_ENCODED_POST_LOGOUT_REDIRECT_URI + "&state=a%20b%26c",
                response.getHeader("Location"));
        assertFalse(response.getHeader("Location").contains("%253A"), response.getHeader("Location"));
        assertFalse(response.getHeader("Location").contains("%2520"), response.getHeader("Location"));
    }

    @Test
    void invalidTokenLogsWarningWithClientIdAndNonReversibleFingerprintWithoutFullToken() throws Exception {
        String sensitiveIdToken = "header.payload.signature-secret-value";
        Logger logger = (Logger) LoggerFactory.getLogger(SsoLogoutEndpointFailureHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        MockHttpServletResponse response;
        try {
            response = invoke(
                    request(sensitiveIdToken, CLIENT_ID, REGISTERED_POST_LOGOUT_REDIRECT_URI, "state"),
                    oauth2Error("invalid_token"));
        } finally {
            logger.detachAppender(appender);
        }

        assertEquals(302, response.getStatus());
        assertFalse(appender.list.isEmpty(), "expected WARN log for invalid_token");
        ILoggingEvent event = appender.list.get(appender.list.size() - 1);
        assertEquals(Level.WARN, event.getLevel());
        String message = event.getFormattedMessage();
        assertTrue(message.contains(CLIENT_ID), message);
        assertTrue(message.contains("sha256:"), message);
        assertTrue(message.contains("len=" + sensitiveIdToken.length()), message);
        assertFalse(message.contains(sensitiveIdToken), "log must not contain full id_token_hint: " + message);
        assertFalse(message.contains("signature-secret-value"), message);
    }

    @Test
    void invalidTokenWithoutClientIdLogsWarningWithoutFullToken() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(SsoLogoutEndpointFailureHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            MockHttpServletResponse response = invoke(
                    request(ID_TOKEN_HINT, null, REGISTERED_POST_LOGOUT_REDIRECT_URI, "state"),
                    oauth2Error("invalid_token"));
            assertBadRequestWithoutRedirect(response);
        } finally {
            logger.detachAppender(appender);
        }

        assertFalse(appender.list.isEmpty(), "expected WARN log for invalid_token");
        String message = appender.list.get(appender.list.size() - 1).getFormattedMessage();
        assertEquals(Level.WARN, appender.list.get(appender.list.size() - 1).getLevel());
        assertTrue(message.contains("client_id=<missing>"), message);
        assertTrue(message.contains("sha256:"), message);
        assertFalse(message.contains(ID_TOKEN_HINT), message);
    }

    @Test
    void unregisteredClientReturnsBadRequestWithoutLocation() throws Exception {
        when(registeredClientRepository.findByClientId("unknown-client")).thenReturn(null);

        MockHttpServletResponse response = invoke(
                request(ID_TOKEN_HINT, "unknown-client", REGISTERED_POST_LOGOUT_REDIRECT_URI, "state"),
                oauth2Error("invalid_token"));

        assertBadRequestWithoutRedirect(response);
        verify(registeredClientRepository).findByClientId("unknown-client");
    }

    @Test
    void registeredClientWithUnregisteredPostLogoutUriReturnsBadRequestWithoutLocation() throws Exception {
        MockHttpServletResponse response = invoke(
                request(ID_TOKEN_HINT, CLIENT_ID, "http://localhost:18002/other", "state"),
                oauth2Error("invalid_token"));

        assertBadRequestWithoutRedirect(response);
    }

    @Test
    void externalAttackerPostLogoutUriReturnsBadRequestWithoutLocation() throws Exception {
        MockHttpServletResponse response = invoke(
                request(ID_TOKEN_HINT, CLIENT_ID, "https://attacker.example/", "state"),
                oauth2Error("invalid_token"));

        assertBadRequestWithoutRedirect(response);
    }

    @Test
    void prefixAndQueryLookalikePostLogoutUrisAreRejected() throws Exception {
        List<String> lookalikeUris = List.of(
                REGISTERED_POST_LOGOUT_REDIRECT_URI + ".attacker.example/",
                REGISTERED_POST_LOGOUT_REDIRECT_URI + "/extra",
                REGISTERED_POST_LOGOUT_REDIRECT_URI + "?next=https://attacker.example/",
                "https://attacker.example/?next=" + REGISTERED_POST_LOGOUT_REDIRECT_URI);
        for (String uri : lookalikeUris) {
            MockHttpServletResponse response = invoke(
                    request(ID_TOKEN_HINT, CLIENT_ID, uri, "state"),
                    oauth2Error("invalid_token"));
            assertBadRequestWithoutRedirect(response);
            assertNull(response.getHeader("Location"), "must not redirect for " + uri);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"id_token_hint", "client_id", "post_logout_redirect_uri"})
    void missingRequiredParameterReturnsBadRequestWithoutLocation(String omittedParameter) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/connect/logout");
        if (!"id_token_hint".equals(omittedParameter)) {
            request.addParameter("id_token_hint", ID_TOKEN_HINT);
        }
        if (!"client_id".equals(omittedParameter)) {
            request.addParameter("client_id", CLIENT_ID);
        }
        if (!"post_logout_redirect_uri".equals(omittedParameter)) {
            request.addParameter("post_logout_redirect_uri", REGISTERED_POST_LOGOUT_REDIRECT_URI);
        }
        request.addParameter("state", "state");

        MockHttpServletResponse response = invoke(request, oauth2Error("invalid_token"));

        assertBadRequestWithoutRedirect(response);
    }

    @Test
    void blankRequiredParametersReturnBadRequestWithoutLocation() throws Exception {
        List<String[]> blankCombinations = List.of(
                new String[] {" ", CLIENT_ID, REGISTERED_POST_LOGOUT_REDIRECT_URI},
                new String[] {ID_TOKEN_HINT, "", REGISTERED_POST_LOGOUT_REDIRECT_URI},
                new String[] {ID_TOKEN_HINT, CLIENT_ID, "  "});
        for (String[] params : blankCombinations) {
            MockHttpServletResponse response = invoke(
                    request(params[0], params[1], params[2], "state"),
                    oauth2Error("invalid_token"));
            assertBadRequestWithoutRedirect(response);
        }
    }

    @Test
    void nonInvalidTokenErrorWithValidParametersReturnsBadRequestWithoutRedirect() throws Exception {
        MockHttpServletResponse response = invoke(
                request(ID_TOKEN_HINT, CLIENT_ID, REGISTERED_POST_LOGOUT_REDIRECT_URI, "state"),
                oauth2Error("invalid_request"));

        assertBadRequestWithoutRedirect(response);
        verifyNoInteractions(registeredClientRepository);
    }

    @Test
    void nonOAuth2AuthenticationExceptionReturnsBadRequestWithoutRedirect() throws Exception {
        MockHttpServletResponse response = invoke(
                request(ID_TOKEN_HINT, CLIENT_ID, REGISTERED_POST_LOGOUT_REDIRECT_URI, "state"),
                new BadCredentialsException("not an oauth2 error"));

        assertBadRequestWithoutRedirect(response);
        verifyNoInteractions(registeredClientRepository);
    }

    private MockHttpServletResponse invoke(MockHttpServletRequest request,
            org.springframework.security.core.AuthenticationException exception) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationFailure(request, response, exception);
        return response;
    }

    private static void assertBadRequestWithoutRedirect(MockHttpServletResponse response) {
        assertEquals(400, response.getStatus());
        assertTrue(response.getHeader("Location") == null,
                "unexpected Location header: " + response.getHeader("Location"));
        assertNull(response.getRedirectedUrl());
    }

    private static MockHttpServletRequest request(String idTokenHint, String clientId,
            String postLogoutRedirectUri, String state) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/connect/logout");
        if (idTokenHint != null) {
            request.addParameter("id_token_hint", idTokenHint);
        }
        if (clientId != null) {
            request.addParameter("client_id", clientId);
        }
        if (postLogoutRedirectUri != null) {
            request.addParameter("post_logout_redirect_uri", postLogoutRedirectUri);
        }
        if (state != null) {
            request.addParameter("state", state);
        }
        return request;
    }

    private static OAuth2AuthenticationException oauth2Error(String errorCode) {
        return new OAuth2AuthenticationException(new OAuth2Error(errorCode, "test description", null));
    }
}
