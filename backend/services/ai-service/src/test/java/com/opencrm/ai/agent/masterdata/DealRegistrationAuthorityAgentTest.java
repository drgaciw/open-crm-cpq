package com.opencrm.ai.agent.masterdata;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.llm.LegacyTextClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DealRegistrationAuthorityAgentTest {

    private LegacyTextClient textClient;
    private DealRegistrationAuthorityAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new DealRegistrationAuthorityAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-F-2", agent.getAgentId());
        assertEquals("Deal Registration Authority", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are a deal registration authority agent.");
        when(request.getMessages()).thenReturn(List.of("Register this deal."));

        String mockResponseContent = "Deal registered successfully.";
        when(textClient.generate("You are a deal registration authority agent.", List.of("Register this deal."))).thenReturn(mockResponseContent);

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals(mockResponseContent, response.getOutput());

        Map<String, Object> metadata = response.getMetadata();
        assertEquals("Automated", metadata.get("autonomy"));
    }

    @Test
    void testInvokeFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are a deal registration authority agent.");
        when(request.getMessages()).thenReturn(List.of("Register this deal."));

        when(textClient.generate("You are a deal registration authority agent.", List.of("Register this deal."))).thenThrow(new RuntimeException("LLM error"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertTrue(response.getOutput().contains("LLM error"));
    }

    @Test
    void testStreamSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("System prompt");
        when(request.getMessages()).thenReturn(List.of("User message"));

        when(textClient.stream("System prompt", List.of("User message"))).thenReturn(Flux.just("Deal ", "registered."));

        Flux<String> resultFlux = agent.stream(request);

        StepVerifier.create(resultFlux)
                .expectNext("Deal ")
                .expectNext("registered.")
                .verifyComplete();
    }
}
