package com.opencrm.ai.agent.orchestration;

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

class CommercialArchitectAgentTest {

    private LegacyTextClient textClient;
    private CommercialArchitectAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new CommercialArchitectAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-03", agent.getAgentId());
        assertEquals("Commercial Architect", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are a commercial architecture agent.");
        List<String> messages = List.of("Structure revenue recognition for this deal.", "Include the rationale.");
        when(request.getMessages()).thenReturn(messages);

        String mockResponseContent = "Revenue structure defined per ASC 606.";
        when(textClient.generate("You are a commercial architecture agent.", messages)).thenReturn(mockResponseContent);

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
        when(textClient.generate("", List.of("Execute Commercial Architect task based on the provided context.")))
                .thenThrow(new RuntimeException("LLM error"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertEquals("Error executing Commercial Architect: LLM error", response.getOutput());
        assertEquals(Map.of("autonomy", "Automated", "error", true), response.getMetadata());
    }

    @Test
    void testStreamSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("  ");
        List<String> messages = List.of("User message", "Follow-up");
        when(request.getMessages()).thenReturn(messages);
        when(textClient.stream("  ", messages)).thenReturn(Flux.just("Commercial ", "architecture defined."));

        Flux<String> resultFlux = agent.stream(request);

        StepVerifier.create(resultFlux)
                .expectNext("Commercial ")
                .expectNext("architecture defined.")
                .verifyComplete();
    }

    @Test
    void testStreamFailureUsesTheDefaultMessage() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getMessages()).thenReturn(List.of());
        List<String> messages = List.of("Execute Commercial Architect task based on the provided context.");
        when(textClient.stream(null, messages))
                .thenThrow(new IllegalStateException("request rejected"))
                .thenReturn(Flux.concat(Flux.just("first chunk"), Flux.error(new IllegalStateException("stream failed"))));

        StepVerifier.create(agent.stream(request))
                .expectNext("Error streaming Commercial Architect: request rejected")
                .verifyComplete();
        StepVerifier.create(agent.stream(request))
                .expectNext("first chunk", "Error streaming Commercial Architect: stream failed")
                .verifyComplete();
    }
}
