package com.silence.robot.agent;

import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.spec.APIKeySecurityScheme;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.AgentSkill;
import org.a2aproject.sdk.spec.SecurityRequirement;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;

@Configuration
public class A2AConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "silence.agent.a2a", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    public AgentCard agentCard(A2AProperties properties) {
        String baseUrl = properties.getBaseUrl();
        return AgentCard.builder()
                .name(properties.getCardName())
                .description(properties.getCardDescription())
                .version(properties.getCardVersion())
                .url(baseUrl)
                .capabilities(AgentCapabilities.builder()
                        .streaming(false)
                        .pushNotifications(false)
                        .build())
                .defaultInputModes(List.of("text/plain"))
                .defaultOutputModes(List.of("text/plain"))
                .skills(List.of(AgentSkill.builder()
                        .id("chat")
                        .name("企业助手")
                        .description("回答业务问题，并可调用已接入的 Skill 与 MCP 工具")
                        .tags(List.of("chat", "skill", "mcp"))
                        .build()))
                .supportedInterfaces(List.of(new AgentInterface(
                        TransportProtocol.JSONRPC.asString(), baseUrl, null, "1.0")))
                .securitySchemes(Map.of("token", APIKeySecurityScheme.builder()
                        .location(APIKeySecurityScheme.Location.HEADER)
                        .name("token")
                        .description("登录后获取的 JWT，通过 token 请求头传递")
                        .build()))
                .securityRequirements(List.of(SecurityRequirement.builder()
                        .scheme("token", List.of())
                        .build()))
                .build();
    }

    @Bean
    @ConditionalOnProperty(prefix = "silence.agent.a2a", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    public AgentExecutor agentExecutor(AgentService agentService) {
        return new SpringAiAgentExecutor(agentService);
    }
}
