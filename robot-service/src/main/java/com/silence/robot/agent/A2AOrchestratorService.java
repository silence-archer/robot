package com.silence.robot.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class A2AOrchestratorService {

    private static final Logger log = LoggerFactory.getLogger(A2AOrchestratorService.class);

    private final A2AProperties properties;

    private final A2AClientService clientService;

    private final ObjectMapper objectMapper;

    private final KnowledgeBaseService knowledgeBaseService;

    public A2AOrchestratorService(A2AProperties properties, A2AClientService clientService,
            ObjectMapper objectMapper, KnowledgeBaseService knowledgeBaseService) {
        this.properties = properties;
        this.clientService = clientService;
        this.objectMapper = objectMapper;
        this.knowledgeBaseService = knowledgeBaseService;
    }

    public OrchestrationResult run(String requirement) {
        if (!StringUtils.hasText(requirement)) {
            throw new IllegalArgumentException("requirement 不能为空");
        }
        A2AProperties.Orchestrator config = properties.getOrchestrator();
        if (!StringUtils.hasText(config.getDeveloperUrl()) || !StringUtils.hasText(config.getTesterUrl())) {
            throw new IllegalStateException(
                    "未配置 A2A 开发/测试 Agent 地址，请设置 SILENCE_AGENT_A2A_DEVELOPER_URL 与 SILENCE_AGENT_A2A_TESTER_URL");
        }

        int maxRounds = Math.max(1, config.getMaxRounds());
        String contextId = UUID.randomUUID().toString();
        List<RoundResult> rounds = new ArrayList<>();
        String feedback = null;

        for (int round = 1; round <= maxRounds; round++) {
            List<KnowledgeBaseService.KnowledgeMatch> knowledge = retrieveKnowledge(requirement, feedback);
            String change = clientService.send(config.getDeveloperUrl(), contextId,
                    developerPrompt(requirement, round, feedback, knowledge));
            String reportText = clientService.send(config.getTesterUrl(), contextId,
                    testerPrompt(requirement, change, knowledge));

            TestReport report = parseReport(reportText);
            rounds.add(new RoundResult(round, change, report));
            if (report.passed()) {
                return new OrchestrationResult(contextId, true, rounds.size(), rounds, report.summary());
            }
            feedback = report.summary();
        }
        return new OrchestrationResult(contextId, false, rounds.size(), rounds,
                "达到最大轮数 " + maxRounds + " 仍未通过测试");
    }

    private List<KnowledgeBaseService.KnowledgeMatch> retrieveKnowledge(String requirement, String feedback) {
        if (!knowledgeBaseService.isEnabled()) {
            return List.of();
        }
        String query = StringUtils.hasText(feedback) ? requirement + "\n" + feedback : requirement;
        try {
            return knowledgeBaseService.search(query, null);
        } catch (Exception e) {
            log.warn("知识库检索失败，本轮不使用知识库上下文: {}", e.getMessage());
            return List.of();
        }
    }

    private String developerPrompt(String requirement, int round, String feedback,
            List<KnowledgeBaseService.KnowledgeMatch> knowledge) {
        String feedbackBlock = StringUtils.hasText(feedback)
                ? "上一轮测试未通过，反馈如下：\n" + feedback
                : "这是第一轮，请直接实现需求。";
        return """
                你是开发助手，负责根据需求和测试反馈修改代码。
                需求：
                %s

                %s第 %d 轮。
                %s

                请给出本轮修改内容和变更说明。
                """.formatted(requirement, knowledgeBlock(knowledge), round, feedbackBlock);
    }

    private String testerPrompt(String requirement, String change,
            List<KnowledgeBaseService.KnowledgeMatch> knowledge) {
        return """
                你是测试助手，请验证以下需求及开发变更是否通过测试。
                需求：
                %s

                开发变更：
                %s

                %s只返回 JSON，不要输出其他内容：
                {"passed": true 或 false, "summary": "失败原因或通过说明"}
                """.formatted(requirement, change, knowledgeBlock(knowledge));
    }

    private String knowledgeBlock(List<KnowledgeBaseService.KnowledgeMatch> knowledge) {
        String context = knowledgeBaseService.formatContext(knowledge);
        return StringUtils.hasText(context)
                ? "知识库参考文档（请优先依据以下内容）：\n" + context + "\n\n"
                : "";
    }

    private TestReport parseReport(String text) {
        if (!StringUtils.hasText(text)) {
            return new TestReport(false, "测试 Agent 未返回内容");
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            try {
                JsonNode node = objectMapper.readTree(text.substring(start, end + 1));
                boolean passed = node.path("passed").asBoolean(false)
                        || node.path("success").asBoolean(false);
                String summary = text(node, "summary");
                if (!StringUtils.hasText(summary)) {
                    summary = text(node, "detail");
                }
                return new TestReport(passed, StringUtils.hasText(summary) ? summary : text);
            } catch (Exception e) {
                return new TestReport(false, text);
            }
        }
        return new TestReport(false, text);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString(null);
    }

    public record OrchestrationResult(String contextId, boolean success, int rounds,
            List<RoundResult> details, String summary) {
    }

    public record RoundResult(int round, String change, TestReport report) {
    }

    public record TestReport(boolean passed, String summary) {
    }
}
