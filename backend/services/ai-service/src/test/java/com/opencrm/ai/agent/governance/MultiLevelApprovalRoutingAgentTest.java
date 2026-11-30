package com.opencrm.ai.agent.governance;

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

class MultiLevelApprovalRoutingAgentTest {

    private LegacyTextClient textClient;
    private MultiLevelApprovalRoutingAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new MultiLevelApprovalRoutingAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-024", agent.getAgentId());
        assertEquals("Multi-Level Approval Routing Agent", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are an approval routing agent.");
        List<String> messages = List.of("Route this quote for approval.", "Include escalation tier.");
        when(request.getMessages()).thenReturn(messages);

        String mockResponseContent = "Quote routed for multi-level approval.";
        when(textClient.generate("You are an approval routing agent.", messages)).thenReturn(mockResponseContent);

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals(mockResponseContent, response.getOutput());
        assertEquals(Map.of("autonomy", "Automated"), response.getMetadata());
    }

    @Test
    void testInvokeOmitsBlankSystemPromptAndHandlesNullMessages() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("   ");
        when(request.getMessages()).thenReturn(null);
        when(textClient.generate(null, List.of())).thenReturn("Routed");

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals("Routed", response.getOutput());
        verify(textClient).generate(null, List.of());
    }

    @Test
    void testInvokeFailurePropagates() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are an approval routing agent.");
        List<String> messages = List.of("Route this quote for approval.");
        when(request.getMessages()).thenReturn(messages);

        when(textClient.generate("You are an approval routing agent.", messages))
                .thenThrow(new RuntimeException("LLM error"));

        assertThrows(RuntimeException.class, () -> agent.invoke(request));
    }

    @Test
    void testStreamUsesBuiltInFluxWithoutProviderInteraction() {
        AgentRequest request = mock(AgentRequest.class);

        Flux<String> resultFlux = agent.stream(request);

        StepVerifier.create(resultFlux)
                .expectNext("Starting stream for Multi-Level Approval Routing Agent...")
                .expectNext("Processing...")
                .expectNext("Done")
                .verifyComplete();
        verifyNoInteractions(textClient);
    }
}
