package com.opencrm.ai.agent.product;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.llm.LegacyTextClient;
import com.opencrm.ai.llm.LegacyTextClient.TextChunk;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ValidationRulesAgentTest {

    private LegacyTextClient textClient;
    private ValidationRulesAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new ValidationRulesAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-016", agent.getAgentId());
        assertEquals("Validation Rules Agent", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are a validation agent.");
        List<String> messages = List.of("Validate configuration for quote #789.", "Include the rationale.");
        when(request.getMessages()).thenReturn(messages);
        String output = "Configuration for quote #789 passed all validation rules.";
        when(textClient.generate("You are a validation agent.", messages)).thenReturn(output);

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals(output, response.getOutput());
        assertEquals(Map.of("autonomy", "Semi-autonomous"), response.getMetadata());
    }

    @Test
    void testInvokeFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getMessages()).thenReturn(null);
        List<String> messages = List.of("Validate product configurations against business rules.");
        when(textClient.generate(null, messages)).thenThrow(new RuntimeException("API error"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertEquals("Error invoking Validation Rules Agent: API error", response.getOutput());
        assertTrue(response.getMetadata().isEmpty());
    }

    @Test
    void testStreamSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("  ");
        List<String> messages = List.of("User message", "Follow-up");
        when(request.getMessages()).thenReturn(messages);
        when(textClient.streamChunks("  ", messages))
                .thenReturn(Flux.just(new TextChunk("Validation "), new TextChunk("rules passed.")));

        StepVerifier.create(agent.stream(request))
                .expectNext("Validation ", "rules passed.")
                .verifyComplete();
    }
}
