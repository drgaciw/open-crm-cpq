package com.opencrm.ai.agent.governance;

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

class ExceptionHandlingAgentTest {

    private LegacyTextClient textClient;
    private ExceptionHandlingAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new ExceptionHandlingAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-025", agent.getAgentId());
        assertEquals("Exception Handling Agent", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are an exception handling agent.");
        List<String> messages = List.of("Handle this exception.", "Include the rationale.");
        when(request.getMessages()).thenReturn(messages);
        String output = "Exception handled successfully.";
        when(textClient.generate("You are an exception handling agent.", messages)).thenReturn(output);

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals(output, response.getOutput());
        assertEquals(Map.of("autonomy", "Semi-autonomous"), response.getMetadata());
    }

    @Test
    void testInvokeFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getMessages()).thenReturn(null);
        List<String> messages = List.of("Handle exceptions and escalations in CPQ workflows.");
        when(textClient.generate(null, messages)).thenThrow(new RuntimeException("LLM error"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertEquals("Error invoking Exception Handling Agent: LLM error", response.getOutput());
        assertTrue(response.getMetadata().isEmpty());
    }

    @Test
    void testStreamSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("  ");
        List<String> messages = List.of("User message", "Follow-up");
        when(request.getMessages()).thenReturn(messages);
        when(textClient.streamChunks("  ", messages))
                .thenReturn(Flux.just(new TextChunk("Exception "), new TextChunk("resolved.")));

        StepVerifier.create(agent.stream(request))
                .expectNext("Exception ", "resolved.")
                .verifyComplete();
    }
}
