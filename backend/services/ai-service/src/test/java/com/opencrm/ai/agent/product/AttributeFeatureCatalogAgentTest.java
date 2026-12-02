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

class AttributeFeatureCatalogAgentTest {

    private LegacyTextClient textClient;
    private AttributeFeatureCatalogAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new AttributeFeatureCatalogAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-014", agent.getAgentId());
        assertEquals("Attribute Feature Catalog Agent", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are a product catalog agent.");
        List<String> messages = List.of("List attributes for product category Laptops.", "Include the rationale.");
        when(request.getMessages()).thenReturn(messages);
        String output = "Attributes for Laptops: RAM, Storage, CPU, Display size.";
        when(textClient.generate("You are a product catalog agent.", messages)).thenReturn(output);

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals(output, response.getOutput());
        assertEquals(Map.of("autonomy", "Semi-autonomous"), response.getMetadata());
    }

    @Test
    void testInvokeFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getMessages()).thenReturn(null);
        List<String> messages = List.of("Manage product attribute and feature catalog entries.");
        when(textClient.generate(null, messages)).thenThrow(new RuntimeException("API error"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertEquals("Error invoking Attribute Feature Catalog Agent: API error", response.getOutput());
        assertTrue(response.getMetadata().isEmpty());
    }

    @Test
    void testStreamSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("  ");
        List<String> messages = List.of("User message", "Follow-up");
        when(request.getMessages()).thenReturn(messages);
        when(textClient.streamChunks("  ", messages))
                .thenReturn(Flux.just(new TextChunk("Attribute "), new TextChunk("catalog loaded.")));

        StepVerifier.create(agent.stream(request))
                .expectNext("Attribute ", "catalog loaded.")
                .verifyComplete();
    }
}
