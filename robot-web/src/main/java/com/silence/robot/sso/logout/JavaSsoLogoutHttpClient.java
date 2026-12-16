package com.silence.robot.sso.logout;

import com.silence.robot.sso.config.SsoProperties;
import org.springframework.util.Assert;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

/**
 * 基于 {@link HttpClient} 的 Back-Channel Logout 投递实现：表单 POST {@code logout_token}，
 * 每请求超时 {@code silence.sso.logout.timeout}，非 2xx 或传输失败时最多重试 {@code logout.max-retries} 次。
 */
public class JavaSsoLogoutHttpClient implements SsoLogoutHttpClient {

    private static final String LOGOUT_TOKEN_PARAMETER = "logout_token";

    private static final String FORM_CONTENT_TYPE = "application/x-www-form-urlencoded";

    private final SsoProperties properties;

    private final HttpClient httpClient;

    public JavaSsoLogoutHttpClient(SsoProperties properties) {
        Assert.notNull(properties, "properties cannot be null");
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getLogout().getTimeout())
                .build();
    }

    @Override
    public void postLogoutToken(String uri, String logoutToken) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(uri))
                .timeout(properties.getLogout().getTimeout())
                .header("Content-Type", FORM_CONTENT_TYPE)
                .POST(HttpRequest.BodyPublishers.ofString(
                        LOGOUT_TOKEN_PARAMETER + "=" + URLEncoder.encode(logoutToken, StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8))
                .build();
        int totalAttempts = 1 + Math.max(0, properties.getLogout().getMaxRetries());
        IOException lastFailure = null;
        for (int attempt = 1; attempt <= totalAttempts; attempt++) {
            try {
                HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
                int statusCode = response.statusCode();
                if (statusCode >= 200 && statusCode < 300) {
                    return;
                }
                lastFailure = new IOException("Back-channel logout notification to " + uri
                        + " returned HTTP " + statusCode + " (attempt " + attempt + "/" + totalAttempts + ")");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw e;
            } catch (IOException e) {
                lastFailure = new IOException("Back-channel logout notification to " + uri
                        + " failed: " + e.getMessage(), e);
            }
        }
        throw lastFailure != null ? lastFailure : new IOException(
                "Back-channel logout notification to " + uri + " failed");
    }
}
