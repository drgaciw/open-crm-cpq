package com.opencrm.ai.agent.postsignature;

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

class SupplyChainSynthesizerAgentTest {

    private LegacyTextClient textClient;
    private SupplyChainSynthesizerAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new SupplyChainSynthesizerAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-E-1", agent.getAgentId());
        assertEquals("Supply Chain Synthesizer", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are a supply chain synthesizer agent.");
        when(request.getMessages()).thenReturn(List.of("Check component availability and alternatives."));

        String mockResponseContent = "Supply chain synthesized successfully.";
        when(textClient.generate("You are a supply chain synthesizer agent.", List.of("Check component availability and alternatives."))).thenReturn(mockResponseContent);

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals(mockResponseContent, response.getOutput());

        Map<String, Object> metadata = response.getMetadata();
        assertEquals("Automated", metadata.get("autonomy"));
    }

    @Test
    void testInvokeFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are a supply chain synthesizer agent.");
        when(request.getMessages()).thenReturn(List.of("Check component availability and alternatives."));

        when(textClient.generate("You are a supply chain synthesizer agent.", List.of("Check component availability and alternatives."))).thenThrow(new RuntimeException("LLM error"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertTrue(response.getOutput().contains("LLM error"));
    }

    @Test
    void testStreamSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("System prompt");
        when(request.getMessages()).thenReturn(List.of("User message"));

        when(textClient.stream("System prompt", List.of("User message"))).thenReturn(Flux.just("Supply chain ", "synthesized."));

        Flux<String> resultFlux = agent.stream(request);

        StepVerifier.create(resultFlux)
                .expectNext("Supply chain ")
                .expectNext("synthesized.")
                .verifyComplete();
    }
}
