package com.silence.robot.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.agent.tools.SkillsTool;
import org.springaicommunity.agent.utils.MarkdownParser;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class RemoteSkillService {

    private static final Logger log = LoggerFactory.getLogger(RemoteSkillService.class);

    private static final int MAX_INDEX_CHARS = 1024 * 1024;

    private static final int MAX_SKILL_CHARS = 512 * 1024;

    private final AgentProperties properties;

    private final ObjectMapper objectMapper;

    private final HttpClient httpClient;

    private volatile CachedTool cachedTool;

    public RemoteSkillService(AgentProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getSkills().getRequestTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public ToolCallback getSkillTool() {
        long now = System.currentTimeMillis();
        CachedTool cached = this.cachedTool;
        if (cached != null && cached.expiresAt() > now) {
            return cached.tool();
        }
        synchronized (this) {
            cached = this.cachedTool;
            if (cached != null && cached.expiresAt() > now) {
                return cached.tool();
            }
            ToolCallback tool = null;
            try {
                tool = buildSkillTool();
            } catch (RuntimeException e) {
                log.warn("加载 Agent Skills 失败", e);
            }
            long ttlSeconds = Math.max(30, properties.getSkills().getRefreshIntervalSeconds());
            this.cachedTool = new CachedTool(tool, now + ttlSeconds * 1000L);
            return tool;
        }
    }

    private ToolCallback buildSkillTool() {
        SkillsTool.Builder builder = SkillsTool.builder();
        boolean hasSkill = false;

        for (String directory : properties.getSkills().getLocalDirectories()) {
            if (!StringUtils.hasText(directory)) {
                continue;
            }
            Path path = Path.of(directory);
            if (!Files.isDirectory(path)) {
                log.warn("本地技能目录不存在，已跳过: {}", directory);
                continue;
            }
            try {
                builder.addSkillsDirectory(path.toAbsolutePath().toString());
                hasSkill = true;
            } catch (RuntimeException e) {
                log.warn("加载本地技能目录失败，已跳过: {}", directory, e);
            }
        }

        List<RemoteSkill> remoteSkills = loadRemoteSkills();
        for (RemoteSkill skill : remoteSkills) {
            builder.addSkill(skill.name(), skill.description(), skill.content());
            hasSkill = true;
        }
        if (!remoteSkills.isEmpty()) {
            log.info("已加载 {} 个远端技能", remoteSkills.size());
        }

        return hasSkill ? builder.build() : null;
    }

    private List<RemoteSkill> loadRemoteSkills() {
        String indexUrl = properties.getSkills().getRemoteIndexUrl();
        if (!StringUtils.hasText(indexUrl)) {
            return List.of();
        }
        try {
            URI indexUri = URI.create(indexUrl.trim());
            JsonNode root = objectMapper.readTree(download(indexUri, "技能索引"));
            JsonNode skillsNode = root.isArray() ? root : root.path("skills");
            if (!skillsNode.isArray()) {
                log.warn("远端技能索引格式错误，期望 JSON 数组或包含 skills 数组的对象: {}", indexUrl);
                return List.of();
            }
            List<RemoteSkill> skills = new ArrayList<>();
            for (JsonNode node : skillsNode) {
                try {
                    RemoteSkill skill = toRemoteSkill(indexUri, node);
                    if (skill != null) {
                        skills.add(skill);
                    }
                } catch (Exception e) {
                    log.warn("加载远端技能失败，已跳过: {}", node, e);
                }
            }
            return skills;
        } catch (Exception e) {
            log.warn("获取远端技能索引失败: {}", indexUrl, e);
            return List.of();
        }
    }

    private RemoteSkill toRemoteSkill(URI indexUri, JsonNode node) throws IOException, InterruptedException {
        String manifestName = text(node, "name");
        String manifestDescription = text(node, "description");
        String content = text(node, "content");
        if (!StringUtils.hasText(content)) {
            String contentUrl = text(node, "url");
            if (!StringUtils.hasText(contentUrl)) {
                log.warn("远端技能缺少 content 和 url: {}", node);
                return null;
            }
            content = download(indexUri.resolve(contentUrl.trim()), "技能内容");
        }

        MarkdownParser parser = new MarkdownParser(content);
        Map<String, Object> frontMatter = parser.getFrontMatter();
        String name = firstText(value(frontMatter.get("name")), manifestName);
        String description = firstText(value(frontMatter.get("description")), manifestDescription);
        String instructions = StringUtils.hasText(parser.getContent()) ? parser.getContent() : content;

        if (!StringUtils.hasText(name) || !StringUtils.hasText(description)) {
            log.warn("远端技能缺少 name 或 description，已跳过: {}", node);
            return null;
        }
        return new RemoteSkill(name.trim(), description.trim(), instructions);
    }

    private String download(URI uri, String resourceName) throws IOException, InterruptedException {
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new IOException(resourceName + "地址仅支持 http/https: " + uri);
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(properties.getSkills().getRequestTimeoutMs()))
                .header("Accept", "application/json, text/markdown, text/plain, */*")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException(resourceName + "请求失败，HTTP " + response.statusCode() + ": " + uri);
        }
        String body = response.body();
        int maxChars = "技能索引".equals(resourceName) ? MAX_INDEX_CHARS : MAX_SKILL_CHARS;
        if (body.length() > maxChars) {
            throw new IOException(resourceName + "内容过大: " + uri);
        }
        return body;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString(null);
    }

    private static String value(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String firstText(String first, String second) {
        return StringUtils.hasText(first) ? first : second;
    }

    private record RemoteSkill(String name, String description, String content) {
    }

    private record CachedTool(ToolCallback tool, long expiresAt) {
    }
}
