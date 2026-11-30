package com.opencrm.ai.agent.governance;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.llm.LegacyTextClient;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PriceBookManagementAgentTest {

    private final LegacyTextClient textClient = mock(LegacyTextClient.class);
    private final PriceBookManagementAgent agent = new PriceBookManagementAgent(textClient);

    @Test
    void invocationPassesOrderedMessagesAndReturnsAdvisoryMetadata() {
        AgentRequest request = mock(AgentRequest.class);
        List<String> messages = List.of("Validate this price book", "Explain any gaps");
        when(request.getSystemPrompt()).thenReturn("pricing context");
        when(request.getMessages()).thenReturn(messages);
        when(textClient.generate("pricing context", messages)).thenReturn("validated");

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals("validated", response.getOutput());
        assertEquals(Map.of("autonomy", "Advisory"), response.getMetadata());
    }

    @Test
    void invocationUsesDefaultMessageAndRetainsFailureMetadata() {
        AgentRequest request = mock(AgentRequest.class);
        when(textClient.generate(null, List.of("Manage and validate price book entries over time.")))
                .thenThrow(new IllegalStateException("request rejected"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertEquals("Error executing Price Book Management Agent: request rejected", response.getOutput());
        assertEquals(Map.of("error", "request rejected"), response.getMetadata());
    }

    @Test
    void streamingDistinguishesInitializationFailureFromAnUpstreamError() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getMessages()).thenReturn(List.of());
        List<String> messages = List.of("Manage and validate price book entries over time.");
        when(textClient.stream(null, messages))
                .thenThrow(new IllegalStateException("request rejected"))
                .thenReturn(Flux.concat(Flux.just("first chunk"), Flux.error(new IllegalStateException("stream failed"))));

        StepVerifier.create(agent.stream(request))
                .expectNext("Error initializing stream for Price Book Management Agent: request rejected")
                .verifyComplete();
        StepVerifier.create(agent.stream(request))
                .expectNext("first chunk", "Error streaming Price Book Management Agent: stream failed")
                .verifyComplete();
    }
}
