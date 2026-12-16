package com.silence.robot.sso.testsupport;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jakarta.annotation.PreDestroy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 测试用 Back-Channel Logout 接收端：绑定本地随机端口，记录收到的 {@code logout_token} 表单值、
 * 请求方法与 Content-Type，并可通过 {@link #setResponseStatus(int)} 模拟接收端失败。
 */
public class SsoTestBackchannelReceiver implements AutoCloseable {

    public static final String PATH = "/sso/backchannel-logout";

    private final HttpServer server;

    private final List<ReceivedRequest> requests = new CopyOnWriteArrayList<>();

    private volatile int responseStatus = 200;

    public SsoTestBackchannelReceiver() throws IOException {
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        this.server.createContext(PATH, this::handle);
        this.server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String uri() {
        return "http://127.0.0.1:" + port() + PATH;
    }

    public void setResponseStatus(int responseStatus) {
        this.responseStatus = responseStatus;
    }

    public List<ReceivedRequest> requests() {
        return List.copyOf(requests);
    }

    public List<String> logoutTokens() {
        List<String> tokens = new CopyOnWriteArrayList<>();
        for (ReceivedRequest request : requests) {
            String token = request.logoutToken();
            if (token != null) {
                tokens.add(token);
            }
        }
        return List.copyOf(tokens);
    }

    public ReceivedRequest awaitRequest(int minimumRequests, long timeoutMillis) throws InterruptedException {
        long deadline = System.nanoTime() + timeoutMillis * 1_000_000L;
        while (System.nanoTime() < deadline) {
            List<ReceivedRequest> snapshot = List.copyOf(requests);
            if (snapshot.size() >= minimumRequests) {
                return snapshot.get(snapshot.size() - 1);
            }
            Thread.sleep(25L);
        }
        throw new AssertionError("Expected at least " + minimumRequests
                + " backchannel logout request(s) within " + timeoutMillis + "ms, received "
                + requests.size());
    }

    @PreDestroy
    public void stop() {
        server.stop(0);
    }

    @Override
    public void close() {
        stop();
    }

    private void handle(HttpExchange exchange) throws IOException {
        ReceivedRequest request;
        try {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
            request = new ReceivedRequest(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    contentType == null ? "" : contentType, parseForm(body));
            requests.add(request);
        } finally {
            exchange.sendResponseHeaders(responseStatus, -1);
            exchange.close();
        }
    }

    private static Map<String, String> parseForm(String body) {
        Map<String, String> parameters = new LinkedHashMap<>();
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

    public record ReceivedRequest(String method, String path, String contentType,
            Map<String, String> formParameters) {

        public String logoutToken() {
            return formParameters.get("logout_token");
        }
    }
}
