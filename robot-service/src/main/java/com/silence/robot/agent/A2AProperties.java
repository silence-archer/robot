package com.silence.robot.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "silence.agent.a2a")
public class A2AProperties {

    private boolean enabled = true;

    private String baseUrl = "http://127.0.0.1:18002";

    private String cardName = "robot-agent";

    private String cardDescription = "企业助手，可调用 Skill 与 MCP 工具";

    private String cardVersion = "1.0.0";

    private final Orchestrator orchestrator = new Orchestrator();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getCardName() {
        return cardName;
    }

    public void setCardName(String cardName) {
        this.cardName = cardName;
    }

    public String getCardDescription() {
        return cardDescription;
    }

    public void setCardDescription(String cardDescription) {
        this.cardDescription = cardDescription;
    }

    public String getCardVersion() {
        return cardVersion;
    }

    public void setCardVersion(String cardVersion) {
        this.cardVersion = cardVersion;
    }

    public Orchestrator getOrchestrator() {
        return orchestrator;
    }

    public static class Orchestrator {

        private int maxRounds = 5;

        private String testerUrl = "";

        private String developerUrl = "";

        public int getMaxRounds() {
            return maxRounds;
        }

        public void setMaxRounds(int maxRounds) {
            this.maxRounds = maxRounds;
        }

        public String getTesterUrl() {
            return testerUrl;
        }

        public void setTesterUrl(String testerUrl) {
            this.testerUrl = testerUrl;
        }

        public String getDeveloperUrl() {
            return developerUrl;
        }

        public void setDeveloperUrl(String developerUrl) {
            this.developerUrl = developerUrl;
        }
    }
}
