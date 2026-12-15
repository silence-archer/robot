package com.silence.robot.agent;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class A2AOrchestratorServiceTest {

    private static final String DEV_URL = "http://dev-agent";
    private static final String TESTER_URL = "http://tester-agent";

    private A2AClientService clientService;

    private KnowledgeBaseService knowledgeBaseService;

    private A2AProperties properties;

    private A2AOrchestratorService orchestratorService;

    @BeforeEach
    void setUp() {
        clientService = mock(A2AClientService.class);
        knowledgeBaseService = mock(KnowledgeBaseService.class);
        properties = new A2AProperties();
        properties.getOrchestrator().setDeveloperUrl(DEV_URL);
        properties.getOrchestrator().setTesterUrl(TESTER_URL);
        orchestratorService = new A2AOrchestratorService(properties, clientService, JsonMapper.builder().build(),
                knowledgeBaseService);
    }

    @Test
    void retriesUntilTesterPasses() {
        when(clientService.send(eq(DEV_URL), anyString(), anyString()))
                .thenReturn("change-1", "change-2");
        when(clientService.send(eq(TESTER_URL), anyString(), anyString()))
                .thenReturn("{\"passed\":false,\"summary\":\"bug A\"}")
                .thenReturn("{\"passed\":true,\"summary\":\"all tests pass\"}");

        A2AOrchestratorService.OrchestrationResult result = orchestratorService.run("fix login");

        assertTrue(result.success());
        assertEquals(2, result.rounds());
        assertEquals(2, result.details().size());
        assertFalse(result.details().get(0).report().passed());
        assertEquals("all tests pass", result.summary());

        ArgumentCaptor<String> devPrompt = ArgumentCaptor.forClass(String.class);
        verify(clientService, times(2)).send(eq(DEV_URL), anyString(), devPrompt.capture());
        assertTrue(devPrompt.getAllValues().get(0).contains("这是第一轮"));
        assertTrue(devPrompt.getAllValues().get(1).contains("bug A"));
    }

    @Test
    void stopsAtMaxRounds() {
        properties.getOrchestrator().setMaxRounds(2);
        when(clientService.send(eq(DEV_URL), anyString(), anyString())).thenReturn("change");
        when(clientService.send(eq(TESTER_URL), anyString(), anyString()))
                .thenReturn("{\"passed\":false,\"summary\":\"still broken\"}");

        A2AOrchestratorService.OrchestrationResult result = orchestratorService.run("fix login");

        assertFalse(result.success());
        assertEquals(2, result.rounds());
        assertEquals("达到最大轮数 2 仍未通过测试", result.summary());
        verify(clientService, times(2)).send(eq(DEV_URL), anyString(), anyString());
    }

    @Test
    void treatsUnparsableReportAsFailure() {
        properties.getOrchestrator().setMaxRounds(1);
        when(clientService.send(eq(DEV_URL), anyString(), anyString())).thenReturn("change");
        when(clientService.send(eq(TESTER_URL), anyString(), anyString())).thenReturn("looks fine to me");

        A2AOrchestratorService.OrchestrationResult result = orchestratorService.run("fix login");

        assertFalse(result.success());
        assertEquals("looks fine to me", result.details().get(0).report().summary());
    }

    @Test
    void rejectsMissingAgentUrls() {
        properties.getOrchestrator().setTesterUrl("");

        assertThrows(IllegalStateException.class, () -> orchestratorService.run("fix login"));
    }

    @Test
    void injectsKnowledgeIntoDeveloperAndTesterPrompts() {
        when(knowledgeBaseService.isEnabled()).thenReturn(true);
        KnowledgeBaseService.KnowledgeMatch match = new KnowledgeBaseService.KnowledgeMatch(
                "A2A 使用 JSON-RPC 传输", "knowledge/a2a.md", 0.9);
        when(knowledgeBaseService.search(anyString(), any())).thenReturn(List.of(match));
        when(knowledgeBaseService.formatContext(anyList()))
                .thenReturn("[1] 来源: knowledge/a2a.md\nA2A 使用 JSON-RPC 传输");
        when(clientService.send(eq(DEV_URL), anyString(), anyString())).thenReturn("change");
        when(clientService.send(eq(TESTER_URL), anyString(), anyString()))
                .thenReturn("{\"passed\":true,\"summary\":\"ok\"}");

        A2AOrchestratorService.OrchestrationResult result = orchestratorService.run("实现 A2A 接口");

        assertTrue(result.success());
        ArgumentCaptor<String> devPrompt = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> testerPrompt = ArgumentCaptor.forClass(String.class);
        verify(clientService).send(eq(DEV_URL), anyString(), devPrompt.capture());
        verify(clientService).send(eq(TESTER_URL), anyString(), testerPrompt.capture());
        assertTrue(devPrompt.getValue().contains("知识库参考文档"));
        assertTrue(devPrompt.getValue().contains("A2A 使用 JSON-RPC 传输"));
        assertTrue(testerPrompt.getValue().contains("knowledge/a2a.md"));
    }

    @Test
    void continuesWhenKnowledgeSearchFails() {
        when(knowledgeBaseService.isEnabled()).thenReturn(true);
        when(knowledgeBaseService.search(anyString(), any())).thenThrow(new IllegalStateException("no embedding key"));
        when(clientService.send(eq(DEV_URL), anyString(), anyString())).thenReturn("change");
        when(clientService.send(eq(TESTER_URL), anyString(), anyString()))
                .thenReturn("{\"passed\":true,\"summary\":\"ok\"}");

        A2AOrchestratorService.OrchestrationResult result = orchestratorService.run("fix login");

        assertTrue(result.success());
        ArgumentCaptor<String> devPrompt = ArgumentCaptor.forClass(String.class);
        verify(clientService).send(eq(DEV_URL), anyString(), devPrompt.capture());
        assertFalse(devPrompt.getValue().contains("知识库参考文档"));
    }
}
