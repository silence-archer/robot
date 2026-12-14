package com.silence.robot.controller;

import com.silence.robot.agent.A2AOrchestratorService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/agent/a2a")
public class A2AController {

    private final A2AOrchestratorService orchestratorService;

    public A2AController(A2AOrchestratorService orchestratorService) {
        this.orchestratorService = orchestratorService;
    }

    @PostMapping("/orchestrate")
    public A2AOrchestratorService.OrchestrationResult orchestrate(@RequestBody OrchestrateRequest request) {
        return orchestratorService.run(request == null ? null : request.requirement());
    }

    public record OrchestrateRequest(String requirement) {
    }
}
