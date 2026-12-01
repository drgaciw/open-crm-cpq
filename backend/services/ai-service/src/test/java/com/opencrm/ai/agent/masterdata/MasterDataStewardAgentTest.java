package com.opencrm.ai.agent.masterdata;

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

class MasterDataStewardAgentTest {

    private LegacyTextClient textClient;
    private MasterDataStewardAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new MasterDataStewardAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-F-1", agent.getAgentId());
        assertEquals("Master Data Steward", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are a master data steward agent.");
        when(request.getMessages()).thenReturn(List.of("Detect and resolve SKU duplicates."));

        String mockResponseContent = "Master data validated and cleaned.";
        when(textClient.generate("You are a master data steward agent.", List.of("Detect and resolve SKU duplicates."))).thenReturn(mockResponseContent);

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals(mockResponseContent, response.getOutput());

        Map<String, Object> metadata = response.getMetadata();
        assertEquals("Automated", metadata.get("autonomy"));
    }

    @Test
    void testInvokeFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are a master data steward agent.");
        when(request.getMessages()).thenReturn(List.of("Detect and resolve SKU duplicates."));

        when(textClient.generate("You are a master data steward agent.", List.of("Detect and resolve SKU duplicates."))).thenThrow(new RuntimeException("LLM error"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertTrue(response.getOutput().contains("LLM error"));
    }

    @Test
    void testStreamSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("System prompt");
        when(request.getMessages()).thenReturn(List.of("User message"));

        when(textClient.stream("System prompt", List.of("User message"))).thenReturn(Flux.just("Master data ", "validated."));

        Flux<String> resultFlux = agent.stream(request);

        StepVerifier.create(resultFlux)
                .expectNext("Master data ")
                .expectNext("validated.")
                .verifyComplete();
    }
}
