package com.opencrm.ai.agent.subscription;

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

class MaintenanceSupportFeeAgentTest {

    private LegacyTextClient textClient;
    private MaintenanceSupportFeeAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new MaintenanceSupportFeeAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-023", agent.getAgentId());
        assertEquals("Maintenance & Support Fee Agent", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("System context");
        when(request.getMessages()).thenReturn(List.of("Calculate maintenance fee"));

        when(textClient.generate("System context", List.of("Calculate maintenance fee")))
                .thenReturn("Maintenance fee: $500/year");

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals("Maintenance fee: $500/year", response.getOutput());
    }

    @Test
    void testInvokeFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn(null);
        when(request.getMessages()).thenReturn(List.of("Calculate maintenance fee"));

        when(textClient.generate(null, List.of("Calculate maintenance fee"))).thenThrow(new RuntimeException("Service unavailable"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertNotNull(response.getOutput());
        assertTrue(response.getOutput().contains("Service unavailable"));
    }

    @Test
    void testStreamSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn(null);
        when(request.getMessages()).thenReturn(List.of("Stream maintenance fee"));

        when(textClient.stream(null, List.of("Stream maintenance fee"))).thenReturn(Flux.just("Chunk 1", "Chunk 2"));

        Flux<String> result = agent.stream(request);

        StepVerifier.create(result)
                .expectNext("Chunk 1")
                .expectNext("Chunk 2")
                .verifyComplete();
    }
}
