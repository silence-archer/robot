package com.silence.robot.sso.logout;

import com.silence.robot.sso.config.SsoProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaSsoLogoutHttpClientTest {

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void postsFormEncodedLogoutTokenAndRetriesUntilSuccess() throws Exception {
        List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
        AtomicInteger attempt = new AtomicInteger();
        int port = startServer(exchange -> {
            requests.add(record(exchange));
            int current = attempt.incrementAndGet();
            respond(exchange, current <= 2 ? 500 : 200);
        });
        JavaSsoLogoutHttpClient client = new JavaSsoLogoutHttpClient(properties());

        client.postLogoutToken("http://127.0.0.1:" + port + "/sso/backchannel-logout",
                "header.payload.signature-_");

        assertEquals(3, attempts(requests));
        RecordedRequest first = requests.get(0);
        assertEquals("POST", first.method());
        assertEquals("/sso/backchannel-logout", first.path());
        assertTrue(first.contentType().startsWith("application/x-www-form-urlencoded"),
                first.contentType());
        assertEquals("header.payload.signature-_", first.logoutToken());
    }

    @Test
    void throwsIOExceptionAfterAllRetriesReturnNon2xx() throws Exception {
        List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
        int port = startServer(exchange -> {
            requests.add(record(exchange));
            respond(exchange, 500);
        });
        JavaSsoLogoutHttpClient client = new JavaSsoLogoutHttpClient(properties());

        assertThrows(IOException.class, () -> client.postLogoutToken(
                "http://127.0.0.1:" + port + "/sso/backchannel-logout", "logout-token"));

        assertEquals(3, attempts(requests));
        assertEquals("logout-token", requests.get(0).logoutToken());
        assertEquals("logout-token", requests.get(2).logoutToken());
    }

    private SsoProperties properties() {
        SsoProperties properties = new SsoProperties();
        properties.getLogout().setTimeout(Duration.ofSeconds(2));
        properties.getLogout().setMaxRetries(2);
        return properties;
    }

    private int startServer(ThrowingHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/sso/backchannel-logout", exchange -> {
            try {
                handler.handle(exchange);
            } catch (Exception e) {
                respond(exchange, 500);
            }
        });
        server.start();
        return server.getAddress().getPort();
    }

    private static RecordedRequest record(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, String> form = parseForm(body);
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        return new RecordedRequest(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                contentType == null ? "" : contentType, form.get("logout_token"));
    }

    private static void respond(HttpExchange exchange, int status) throws IOException {
        exchange.sendResponseHeaders(status, -1);
        exchange.close();
    }

    private static Map<String, String> parseForm(String body) {
        Map<String, String> parameters = new java.util.HashMap<>();
        if (body == null || body.isEmpty()) {
            return parameters;
        }
        for (String pair : body.split("&")) {
            int separator = pair.indexOf('=');
            String key = separator >= 0 ? pair.substring(0, separator) : pair;
            String value = separator >= 0 ? pair.substring(separator + 1) : "";
            parameters.put(URLDecoder.decode(key, StandardCharsets.UTF_8),
                    URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return parameters;
    }

    private static int attempts(List<RecordedRequest> requests) {
        return requests.size();
    }

    @FunctionalInterface
    private interface ThrowingHandler {
        void handle(HttpExchange exchange) throws Exception;
    }

    private record RecordedRequest(String method, String path, String contentType, String logoutToken) {
    }
}
