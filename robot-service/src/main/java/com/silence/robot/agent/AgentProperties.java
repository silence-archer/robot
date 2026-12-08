package com.silence.robot.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
@ConfigurationProperties(prefix = "silence.agent")
public class AgentProperties {

    private boolean enabled = true;

    private long timeoutMs = 300_000;

    private String systemPrompt = """
            你是一个可以调用技能（Skills）和 MCP 工具的企业助手。
            当用户任务与某个技能描述匹配时，先调用 Skill 工具加载该技能的完整说明，再按说明执行。
            需要外部系统数据或操作时，优先使用已接入的 MCP 工具。
            不要编造工具返回的数据；回答使用与用户相同的语言，保持简洁准确。
            """;

    private final Memory memory = new Memory();

    private final Skills skills = new Skills();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(long timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public String getSystemPrompt() {
        return systemPrompt;
    }

    public void setSystemPrompt(String systemPrompt) {
        this.systemPrompt = systemPrompt;
    }

    public Memory getMemory() {
        return memory;
    }

    public Skills getSkills() {
        return skills;
    }

    public static class Memory {

        private int maxTurns = 20;

        private int windowTurns = 10;

        private int sessionTtlMinutes = 120;

        public int getMaxTurns() {
            return maxTurns;
        }

        public void setMaxTurns(int maxTurns) {
            this.maxTurns = maxTurns;
        }

        public int getWindowTurns() {
            return windowTurns;
        }

        public void setWindowTurns(int windowTurns) {
            this.windowTurns = windowTurns;
        }

        public int getSessionTtlMinutes() {
            return sessionTtlMinutes;
        }

        public void setSessionTtlMinutes(int sessionTtlMinutes) {
            this.sessionTtlMinutes = sessionTtlMinutes;
        }
    }

    public static class Skills {

        private List<String> localDirectories = new ArrayList<>();

        private String remoteIndexUrl = "";

        private int requestTimeoutMs = 10_000;

        private long refreshIntervalSeconds = 300;

        public List<String> getLocalDirectories() {
            return localDirectories;
        }

        public void setLocalDirectories(List<String> localDirectories) {
            this.localDirectories = localDirectories;
        }

        public String getRemoteIndexUrl() {
            return remoteIndexUrl;
        }

        public void setRemoteIndexUrl(String remoteIndexUrl) {
            this.remoteIndexUrl = remoteIndexUrl;
        }

        public int getRequestTimeoutMs() {
            return requestTimeoutMs;
        }

        public void setRequestTimeoutMs(int requestTimeoutMs) {
            this.requestTimeoutMs = requestTimeoutMs;
        }

        public long getRefreshIntervalSeconds() {
            return refreshIntervalSeconds;
        }

        public void setRefreshIntervalSeconds(long refreshIntervalSeconds) {
            this.refreshIntervalSeconds = refreshIntervalSeconds;
        }
    }
}
