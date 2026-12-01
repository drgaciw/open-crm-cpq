package com.opencrm.ai.agent.engineering;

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

class IntentRecognitionAgentTest {

    private LegacyTextClient textClient;
    private IntentRecognitionAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new IntentRecognitionAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-A-1", agent.getAgentId());
        assertEquals("Intent Recognition Agent", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are an intent recognition agent.");
        List<String> messages = List.of("Identify buyer intent.", "Include the rationale.");
        when(request.getMessages()).thenReturn(messages);

        String mockResponseContent = "Intent recognized: CAPEX optimization.";
        when(textClient.generate("You are an intent recognition agent.", messages)).thenReturn(mockResponseContent);

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals(mockResponseContent, response.getOutput());

        Map<String, Object> metadata = response.getMetadata();
        assertEquals("Automated", metadata.get("autonomy"));
    }

    @Test
    void testInvokeFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("");
        when(request.getMessages()).thenReturn(null);
        when(textClient.generate("", List.of("Execute Intent Recognition Agent task based on the provided context.")))
                .thenThrow(new RuntimeException("LLM error"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertEquals("Error executing Intent Recognition Agent: LLM error", response.getOutput());
        assertEquals(Map.of("autonomy", "Automated", "error", true), response.getMetadata());
    }

    @Test
    void testStreamSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("  ");
        List<String> messages = List.of("User message", "Follow-up");
        when(request.getMessages()).thenReturn(messages);
        when(textClient.stream("  ", messages)).thenReturn(Flux.just("Intent ", "recognized."));

        Flux<String> resultFlux = agent.stream(request);

        StepVerifier.create(resultFlux)
                .expectNext("Intent ")
                .expectNext("recognized.")
                .verifyComplete();
    }

    @Test
    void testStreamFailureUsesTheDefaultMessage() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getMessages()).thenReturn(List.of());
        List<String> messages = List.of("Execute Intent Recognition Agent task based on the provided context.");
        when(textClient.stream(null, messages))
                .thenThrow(new IllegalStateException("request rejected"))
                .thenReturn(Flux.concat(Flux.just("first chunk"), Flux.error(new IllegalStateException("stream failed"))));

        StepVerifier.create(agent.stream(request))
                .expectNext("Error streaming Intent Recognition Agent: request rejected")
                .verifyComplete();
        StepVerifier.create(agent.stream(request))
                .expectNext("first chunk", "Error streaming Intent Recognition Agent: stream failed")
                .verifyComplete();
    }
}
