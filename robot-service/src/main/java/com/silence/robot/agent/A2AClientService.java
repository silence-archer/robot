package com.silence.robot.agent;

import org.a2aproject.sdk.A2A;
import org.a2aproject.sdk.client.Client;
import org.a2aproject.sdk.client.ClientEvent;
import org.a2aproject.sdk.client.MessageEvent;
import org.a2aproject.sdk.client.TaskEvent;
import org.a2aproject.sdk.client.config.ClientConfig;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransport;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransportConfigBuilder;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.Artifact;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.Part;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskPushNotificationConfig;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TextPart;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

@Service
public class A2AClientService {

    private static final Logger log = LoggerFactory.getLogger(A2AClientService.class);

    private static final Duration CARD_TTL = Duration.ofMinutes(5);

    private final Map<String, CachedCard> cardCache = new ConcurrentHashMap<>();

    public String send(String agentBaseUrl, String contextId, String text) {
        String baseUrl = normalize(agentBaseUrl);
        AgentCard card = resolveCard(baseUrl);
        ReplyCollector collector = new ReplyCollector();

        Client client = Client.builder(card)
                .withTransport(JSONRPCTransport.class, new JSONRPCTransportConfigBuilder())
                .clientConfig(new ClientConfig.Builder().setStreaming(false).build())
                .addConsumer(collector)
                .build();
        log.debug("A2A 调用 agent={}, contextId={}", baseUrl, contextId);
        client.sendMessage(A2A.createUserTextMessage(text, contextId, null),
                (TaskPushNotificationConfig) null, (Map<String, Object>) null, null);
        return collector.result(agentBaseUrl);
    }

    private AgentCard resolveCard(String baseUrl) {
        CachedCard cached = cardCache.get(baseUrl);
        if (cached != null && cached.expiresAt().isAfter(Instant.now())) {
            return cached.card();
        }
        AgentCard card = A2A.getAgentCard(baseUrl);
        cardCache.put(baseUrl, new CachedCard(card, Instant.now().plus(CARD_TTL)));
        return card;
    }

    private String normalize(String agentBaseUrl) {
        if (!StringUtils.hasText(agentBaseUrl)) {
            throw new IllegalArgumentException("A2A Agent 地址不能为空");
        }
        String url = agentBaseUrl.trim();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private record CachedCard(AgentCard card, Instant expiresAt) {
    }

    private static final class ReplyCollector implements BiConsumer<ClientEvent, AgentCard> {

        private volatile String reply;

        private volatile String error;

        @Override
        public void accept(ClientEvent event, AgentCard card) {
            if (event instanceof TaskEvent taskEvent) {
                collectTask(taskEvent.getTask());
            } else if (event instanceof MessageEvent messageEvent) {
                reply = extractMessage(messageEvent.getMessage());
            }
        }

        private void collectTask(Task task) {
            if (task.status() != null && task.status().state() == TaskState.TASK_STATE_FAILED) {
                error = "A2A 任务失败: " + extractMessage(task.status().message());
                return;
            }
            if (task.artifacts() != null) {
                reply = task.artifacts().stream()
                        .map(Artifact::parts)
                        .filter(parts -> parts != null)
                        .flatMap(List::stream)
                        .map(ReplyCollector::extractPart)
                        .collect(Collectors.joining())
                        .trim();
            }
            if (!StringUtils.hasText(reply) && task.status() != null) {
                reply = extractMessage(task.status().message());
            }
        }

        String result(String agentBaseUrl) {
            if (error != null) {
                throw new IllegalStateException(error);
            }
            if (!StringUtils.hasText(reply)) {
                throw new IllegalStateException("A2A Agent 未返回内容: " + agentBaseUrl);
            }
            return reply;
        }

        private static String extractMessage(Message message) {
            if (message == null || message.parts() == null) {
                return "";
            }
            return message.parts().stream()
                    .map(ReplyCollector::extractPart)
                    .collect(Collectors.joining())
                    .trim();
        }

        private static String extractPart(Part<?> part) {
            return part instanceof TextPart textPart ? textPart.text() : "";
        }
    }
}
