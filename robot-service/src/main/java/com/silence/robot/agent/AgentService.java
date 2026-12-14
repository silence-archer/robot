package com.silence.robot.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.session.compaction.TurnCountTrigger;
import org.springframework.ai.session.compaction.WindowCompactionStrategy;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Service
public class AgentService {

    private static final Logger log = LoggerFactory.getLogger(AgentService.class);

    private final AgentProperties properties;

    private final RemoteSkillService remoteSkillService;

    private final ObjectProvider<ChatClient.Builder> chatClientBuilderProvider;

    private final ObjectProvider<ToolCallbackProvider> toolCallbackProviders;

    private final List<Advisor> sessionAdvisors;

    public AgentService(AgentProperties properties, RemoteSkillService remoteSkillService,
            ObjectProvider<ChatClient.Builder> chatClientBuilderProvider,
            ObjectProvider<ToolCallbackProvider> toolCallbackProviders,
            SessionService sessionService) {
        this.properties = properties;
        this.remoteSkillService = remoteSkillService;
        this.chatClientBuilderProvider = chatClientBuilderProvider;
        this.toolCallbackProviders = toolCallbackProviders;
        this.sessionAdvisors = SessionAdvisors.builder(sessionService)
                .compaction(new TurnCountTrigger(properties.getMemory().getMaxTurns()),
                        WindowCompactionStrategy.builder()
                                .lastTurns(properties.getMemory().getWindowTurns())
                                .build())
                .asyncCompaction(true)
                .build();
    }

    public AgentStream stream(AgentChatRequest request) {
        String message = request == null ? null : request.message();
        String sessionId = resolveSessionId(request == null ? null : request.sessionId());
        ChatClient.ChatClientRequestSpec spec = buildRequestSpec(message, sessionId);
        return new AgentStream(sessionId, spec.stream().content());
    }

    public String answer(String message, String sessionId) {
        String resolvedSessionId = resolveSessionId(sessionId);
        return buildRequestSpec(message, resolvedSessionId).call().content();
    }

    private ChatClient.ChatClientRequestSpec buildRequestSpec(String message, String sessionId) {
        if (!properties.isEnabled()) {
            throw new IllegalStateException("Agent 功能未启用");
        }
        if (!StringUtils.hasText(message)) {
            throw new IllegalArgumentException("message 不能为空");
        }
        ChatClient.Builder builder = chatClientBuilderProvider.getIfAvailable();
        if (builder == null) {
            throw new IllegalStateException("未配置可用的 ChatModel");
        }

        List<ToolCallback> tools = collectTools();
        log.debug("Agent 请求 sessionId={}, 工具数量={}", sessionId, tools.size());

        ChatClient chatClient = builder.defaultSystem(properties.getSystemPrompt())
                .defaultAdvisors(sessionAdvisors)
                .build();
        ChatClient.ChatClientRequestSpec spec = chatClient.prompt()
                .user(message)
                .advisors(SessionAdvisors.session(sessionId));
        if (!tools.isEmpty()) {
            spec.tools(tools.toArray());
        }
        return spec;
    }

    private String resolveSessionId(String sessionId) {
        return StringUtils.hasText(sessionId) ? sessionId.trim() : UUID.randomUUID().toString();
    }

    private List<ToolCallback> collectTools() {
        List<ToolCallback> tools = new ArrayList<>();
        ToolCallback skillTool = remoteSkillService.getSkillTool();
        if (skillTool != null) {
            tools.add(skillTool);
        }
        toolCallbackProviders.orderedStream().forEach(provider -> {
            ToolCallback[] callbacks = provider.getToolCallbacks();
            if (callbacks != null) {
                tools.addAll(Arrays.asList(callbacks));
            }
        });
        return tools;
    }

    public record AgentStream(String sessionId, Flux<String> content) {
    }
}
