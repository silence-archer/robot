package com.silence.robot.sso.testsupport;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 封装 {@link HttpClient} 的测试客户端：不自动跟随重定向、维护独立 Cookie、支持表单提交与 CSRF 提取。
 */
public final class SsoTestClient {

    private static final Pattern CSRF_NAME_FIRST =
            Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"");

    private static final Pattern CSRF_VALUE_FIRST =
            Pattern.compile("value=\"([^\"]+)\"[^>]*name=\"_csrf\"");

    private static final Pattern CAPTCHA_ID = Pattern.compile("\"captchaId\"\\s*:\\s*\"([^\"]+)\"");

    private static final Pattern IMAGE_DATA_URL =
            Pattern.compile("\"imageDataUrl\"\\s*:\\s*\"([^\"]+)\"");

    private final String baseUrl;

    private final CookieManager cookieManager;

    private final HttpClient httpClient;

    public SsoTestClient(int port) {
        this("http://localhost:" + port);
    }

    public SsoTestClient(String baseUrl) {
        this.baseUrl = baseUrl;
        this.cookieManager = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .cookieHandler(cookieManager)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public HttpResponse<String> get(String path) throws Exception {
        return get(path, Map.of());
    }

    public HttpResponse<String> get(String path, Map<String, String> headers) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(10))
                .GET();
        applyHeaders(builder, headers);
        return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    public HttpResponse<String> postForm(String path, Map<String, String> form) throws Exception {
        return postForm(path, form, Map.of());
    }

    public HttpResponse<String> postForm(String path, Map<String, String> form,
            Map<String, String> headers) throws Exception {
        String body = form.entrySet().stream()
                .map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8)
                        + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        applyHeaders(builder, headers);
        return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static void applyHeaders(HttpRequest.Builder builder, Map<String, String> headers) {
        headers.forEach(builder::header);
    }

    public String loadLoginPageAndExtractCsrf() throws Exception {
        HttpResponse<String> response = get("/sso/login");
        if (response.statusCode() != 200) {
            throw new IllegalStateException("GET /sso/login returned " + response.statusCode());
        }
        return extractCsrfToken(response.body());
    }

    public String loadCaptchaId() throws Exception {
        HttpResponse<String> response = get("/sso/captcha");
        if (response.statusCode() != 200) {
            throw new IllegalStateException("GET /sso/captcha returned " + response.statusCode());
        }
        return extractCaptchaId(response.body());
    }

    public HttpResponse<String> loadCaptcha() throws Exception {
        return get("/sso/captcha");
    }

    public static String extractCsrfToken(String html) {
        Matcher nameFirst = CSRF_NAME_FIRST.matcher(html);
        if (nameFirst.find()) {
            return nameFirst.group(1);
        }
        Matcher valueFirst = CSRF_VALUE_FIRST.matcher(html);
        if (valueFirst.find()) {
            return valueFirst.group(1);
        }
        throw new IllegalStateException("No _csrf hidden input found in HTML");
    }

    public static String extractCaptchaId(String json) {
        Matcher matcher = CAPTCHA_ID.matcher(json);
        if (!matcher.find()) {
            throw new IllegalStateException("No captchaId found in JSON: " + json);
        }
        return matcher.group(1);
    }

    public static String extractImageDataUrl(String json) {
        Matcher matcher = IMAGE_DATA_URL.matcher(json);
        if (!matcher.find()) {
            throw new IllegalStateException("No imageDataUrl found in JSON: " + json);
        }
        return matcher.group(1);
    }

    public Optional<String> cookie(String name) {
        return cookieManager.getCookieStore().getCookies().stream()
                .filter(cookie -> cookie.getName().equals(name))
                .map(java.net.HttpCookie::getValue)
                .findFirst();
    }

    public void clearCookies() {
        cookieManager.getCookieStore().removeAll();
    }

    public String baseUrl() {
        return baseUrl;
    }
}
