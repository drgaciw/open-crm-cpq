package com.opencrm.ai.agent.intelligence;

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

class WinProbabilityAnalysisAgentTest {

    private LegacyTextClient textClient;
    private WinProbabilityAnalysisAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new WinProbabilityAnalysisAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-026", agent.getAgentId());
        assertEquals("Win Probability Analysis Agent", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("System context");
        List<String> messages = List.of("Analyze win probability", "Include the rationale.");
        when(request.getMessages()).thenReturn(messages);
        String output = "Win probability: 78% based on deal size and history";
        when(textClient.generate("System context", messages)).thenReturn(output);

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals(output, response.getOutput());
        assertEquals(Map.of("autonomy", "Semi-autonomous"), response.getMetadata());
    }

    @Test
    void testInvokeFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getMessages()).thenReturn(null);
        List<String> messages = List.of("Analyze the win probability for the provided deal or quote.");
        when(textClient.generate(null, messages)).thenThrow(new RuntimeException("Service error"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertEquals("Error invoking Win Probability Analysis Agent: Service error", response.getOutput());
        assertTrue(response.getMetadata().isEmpty());
    }

    @Test
    void testStreamSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("  ");
        List<String> messages = List.of("User message", "Follow-up");
        when(request.getMessages()).thenReturn(messages);
        when(textClient.streamChunks("  ", messages))
                .thenReturn(Flux.just(new TextChunk("Chunk 1"), new TextChunk("Chunk 2")));

        StepVerifier.create(agent.stream(request))
                .expectNext("Chunk 1", "Chunk 2")
                .verifyComplete();
    }
}
