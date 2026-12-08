package com.silence.robot.agent;

import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class AgentConfiguration {

    @Bean
    public SessionService agentSessionService(AgentProperties properties) {
        return DefaultSessionService.builder()
                .sessionRepository(InMemorySessionRepository.builder().build())
                .defaultTimeToLive(Duration.ofMinutes(properties.getMemory().getSessionTtlMinutes()))
                .allowSystemMessages(true)
                .build();
    }
}
