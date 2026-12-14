package com.silence.robot.agent;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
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

    private A2AProperties properties;

    private A2AOrchestratorService orchestratorService;

    @BeforeEach
    void setUp() {
        clientService = mock(A2AClientService.class);
        properties = new A2AProperties();
        properties.getOrchestrator().setDeveloperUrl(DEV_URL);
        properties.getOrchestrator().setTesterUrl(TESTER_URL);
        orchestratorService = new A2AOrchestratorService(properties, clientService, JsonMapper.builder().build());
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
}
