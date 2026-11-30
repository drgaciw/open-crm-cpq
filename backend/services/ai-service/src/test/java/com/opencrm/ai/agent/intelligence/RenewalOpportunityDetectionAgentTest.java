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

class RenewalOpportunityDetectionAgentTest {

    private LegacyTextClient textClient;
    private RenewalOpportunityDetectionAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new RenewalOpportunityDetectionAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-028", agent.getAgentId());
        assertEquals("Renewal Opportunity Detection Agent", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("System context");
        when(request.getMessages()).thenReturn(List.of("Detect renewal opportunities"));

        when(textClient.generate("System context", List.of("Detect renewal opportunities")))
                .thenReturn("3 renewals due in 30 days; 1 at churn risk");

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals("3 renewals due in 30 days; 1 at churn risk", response.getOutput());
    }

    @Test
    void testInvokeFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn(null);
        when(request.getMessages()).thenReturn(List.of("Detect renewal opportunities"));

        when(textClient.generate(null, List.of("Detect renewal opportunities"))).thenThrow(new RuntimeException("Backend failure"));

        assertThrows(RuntimeException.class, () -> agent.invoke(request));
    }

    @Test
    void testStreamSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn(null);
        when(request.getMessages()).thenReturn(List.of("Stream renewal detection"));

        when(textClient.stream(null, List.of("Stream renewal detection"))).thenReturn(Flux.just("Chunk 1", "Chunk 2"));

        Flux<String> result = agent.stream(request);

        StepVerifier.create(result)
                .expectNext("Chunk 1")
                .expectNext("Chunk 2")
                .verifyComplete();
    }

    @Test
    void nullMessagesUseTheDefaultButEmptyMessagesStayEmpty() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getMessages()).thenReturn(null).thenReturn(List.of());
        when(textClient.generate(null, List.of("Analyze upcoming renewal risks and opportunities.")))
                .thenReturn("default result");
        when(textClient.generate(null, List.of())).thenReturn("empty-list result");

        assertEquals("default result", agent.invoke(request).getOutput());
        assertEquals("empty-list result", agent.invoke(request).getOutput());
    }

    @Test
    void streamingPropagatesAnUpstreamErrorAfterAnEmittedChunk() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getMessages()).thenReturn(List.of());
        var failure = new IllegalStateException("stream failed");
        when(textClient.stream(null, List.of())).thenReturn(Flux.concat(Flux.just("chunk"), Flux.error(failure)));

        StepVerifier.create(agent.stream(request))
                .expectNext("chunk")
                .expectErrorMatches(error -> error == failure)
                .verify();
    }
}
