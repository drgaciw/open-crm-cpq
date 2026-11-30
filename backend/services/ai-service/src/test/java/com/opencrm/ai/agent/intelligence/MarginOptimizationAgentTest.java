package com.opencrm.ai.agent.intelligence;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.llm.LegacyTextClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarginOptimizationAgentTest {

    private LegacyTextClient textClient;
    private MarginOptimizationAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new MarginOptimizationAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-027", agent.getAgentId());
        assertEquals("Margin Optimization Agent", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("System context");
        when(request.getMessages()).thenReturn(List.of("Optimize deal margin"));

        when(textClient.generate("System context", List.of("Optimize deal margin")))
                .thenReturn("Optimal margin: 32% with volume discount lever");

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals("Optimal margin: 32% with volume discount lever", response.getOutput());
    }

    @Test
    void testInvokeFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn(null);
        when(request.getMessages()).thenReturn(List.of("Optimize deal margin"));

        when(textClient.generate(null, List.of("Optimize deal margin"))).thenThrow(new RuntimeException("Model not available"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertNotNull(response.getOutput());
        assertTrue(response.getOutput().contains("Model not available"));
    }

    @Test
    void testStreamSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn(null);
        when(request.getMessages()).thenReturn(List.of("Stream margin analysis"));

        when(textClient.stream(null, List.of("Stream margin analysis"))).thenReturn(Flux.just("Chunk 1", "Chunk 2"));

        Flux<String> result = agent.stream(request);

        StepVerifier.create(result)
                .expectNext("Chunk 1")
                .expectNext("Chunk 2")
                .verifyComplete();
    }
}
