package com.silence.robot.agent;

import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.agentexecution.RequestContext;
import org.a2aproject.sdk.server.tasks.AgentEmitter;
import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.TextPart;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.stream.Collectors;

public class SpringAiAgentExecutor implements AgentExecutor {

    private static final Logger log = LoggerFactory.getLogger(SpringAiAgentExecutor.class);

    private final AgentService agentService;

    public SpringAiAgentExecutor(AgentService agentService) {
        this.agentService = agentService;
    }

    @Override
    public void execute(RequestContext context, AgentEmitter emitter) throws A2AError {
        try {
            if (context.getTask() == null) {
                emitter.submit();
            }
            emitter.startWork();

            String input = extractText(context.getMessage());
            if (!StringUtils.hasText(input)) {
                throw new IllegalArgumentException("A2A 消息内容不能为空");
            }
            String sessionId = StringUtils.hasText(context.getContextId())
                    ? context.getContextId() : context.getTaskId();
            String reply = agentService.answer(input, sessionId);

            emitter.addArtifact(List.of(new TextPart(reply)));
            emitter.complete();
        } catch (Exception e) {
            log.error("A2A 任务执行失败, taskId={}", context.getTaskId(), e);
            String message = e.getMessage() == null ? "Agent 执行失败" : e.getMessage();
            emitter.fail(new A2AError(-32603, message, null));
        }
    }

    @Override
    public void cancel(RequestContext context, AgentEmitter emitter) throws A2AError {
        log.info("A2A 任务取消, taskId={}", context.getTaskId());
        emitter.cancel();
    }

    static String extractText(Message message) {
        if (message == null || message.parts() == null) {
            return "";
        }
        return message.parts().stream()
                .filter(part -> part instanceof TextPart)
                .map(part -> ((TextPart) part).text())
                .collect(Collectors.joining())
                .trim();
    }
}
