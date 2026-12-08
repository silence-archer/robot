package com.silence.robot.controller;

import com.silence.robot.agent.AgentChatRequest;
import com.silence.robot.agent.AgentProperties;
import com.silence.robot.agent.AgentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/agent")
public class AgentController {

    private static final Logger log = LoggerFactory.getLogger(AgentController.class);

    private final AgentService agentService;

    private final AgentProperties properties;

    public AgentController(AgentService agentService, AgentProperties properties) {
        this.agentService = agentService;
        this.properties = properties;
    }

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@RequestBody AgentChatRequest request) {
        SseEmitter emitter = new SseEmitter(properties.getTimeoutMs());
        AgentService.AgentStream stream;
        try {
            stream = agentService.stream(request);
        } catch (Exception e) {
            log.error("Agent 请求初始化失败", e);
            sendEvent(emitter, "error", Map.of("message", e.getMessage() == null ? "Agent 请求失败" : e.getMessage()));
            emitter.complete();
            return emitter;
        }

        Disposable disposable = stream.content().subscribe(
                content -> {
                    if (content != null) {
                        sendEvent(emitter, "delta", Map.of("content", content));
                    }
                },
                error -> {
                    log.error("Agent 流式响应失败, sessionId={}", stream.sessionId(), error);
                    sendEvent(emitter, "error", Map.of("message", "Agent 调用失败"));
                    emitter.complete();
                },
                () -> {
                    sendEvent(emitter, "done", Map.of("sessionId", stream.sessionId()));
                    emitter.complete();
                });

        emitter.onTimeout(disposable::dispose);
        emitter.onCompletion(disposable::dispose);
        emitter.onError(error -> disposable.dispose());
        return emitter;
    }

    private void sendEvent(SseEmitter emitter, String event, Map<String, ?> data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            log.debug("SSE 客户端已断开, event={}", event, e);
        }
    }
}
