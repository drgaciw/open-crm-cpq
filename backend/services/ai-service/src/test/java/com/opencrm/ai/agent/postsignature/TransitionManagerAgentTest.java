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

class TransitionManagerAgentTest {

    private LegacyTextClient textClient;
    private TransitionManagerAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new TransitionManagerAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-E-2", agent.getAgentId());
        assertEquals("Transition Manager", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are a transition manager agent.");
        when(request.getMessages()).thenReturn(List.of("Translate CRM objects to ERP."));

        String mockResponseContent = "CRM to ERP transition completed.";
        when(textClient.generate("You are a transition manager agent.", List.of("Translate CRM objects to ERP."))).thenReturn(mockResponseContent);

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals(mockResponseContent, response.getOutput());

        Map<String, Object> metadata = response.getMetadata();
        assertEquals("Automated", metadata.get("autonomy"));
    }

    @Test
    void testInvokeFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are a transition manager agent.");
        when(request.getMessages()).thenReturn(List.of("Translate CRM objects to ERP."));

        when(textClient.generate("You are a transition manager agent.", List.of("Translate CRM objects to ERP."))).thenThrow(new RuntimeException("LLM error"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertTrue(response.getOutput().contains("LLM error"));
    }

    @Test
    void testStreamSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("System prompt");
        when(request.getMessages()).thenReturn(List.of("User message"));

        when(textClient.stream("System prompt", List.of("User message"))).thenReturn(Flux.just("Transition ", "completed."));

        Flux<String> resultFlux = agent.stream(request);

        StepVerifier.create(resultFlux)
                .expectNext("Transition ")
                .expectNext("completed.")
                .verifyComplete();
    }
}
