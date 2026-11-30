package com.opencrm.ai.agent.intelligence;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.llm.LegacyTextClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UpgradeDowngradePathAgentTest {

    private static final String DEFAULT_SYSTEM_PROMPT =
            "You are an AI assistant that suggests upgrade and downgrade paths for customer subscriptions at renewal.";

    private LegacyTextClient textClient;
    private UpgradeDowngradePathAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new UpgradeDowngradePathAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-029", agent.getAgentId());
        assertEquals("Upgrade/Downgrade Path Agent", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccessWithContextAppendedAfterUserMessages() {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("tier", "Professional");
        context.put("seats", 50);

        List<String> expectedMessages = List.of(
                "Suggest upgrade/downgrade paths",
                "Context:\ntier: Professional\nseats: 50");
        when(textClient.generateOrEmpty("System context", expectedMessages))
                .thenReturn("Recommended upgrade: Professional to Enterprise");

        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("System context");
        when(request.getMessages()).thenReturn(List.of("Suggest upgrade/downgrade paths"));
        when(request.getContext()).thenReturn(context);

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals("Recommended upgrade: Professional to Enterprise", response.getOutput());
        assertEquals(Map.of("autonomy", "Automated", "model", "azure-openai"), response.getMetadata());
    }

    @Test
    void testInvokeUsesDefaultSystemPromptAndAllowsEmptyResponse() {
        when(textClient.generateOrEmpty(DEFAULT_SYSTEM_PROMPT, List.of())).thenReturn("");

        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("");
        when(request.getMessages()).thenReturn(null);
        when(request.getContext()).thenReturn(null);

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals("", response.getOutput());
        assertEquals(Map.of("autonomy", "Automated", "model", "azure-openai"), response.getMetadata());
    }

    @Test
    void testInvokeFailure() {
        when(textClient.generateOrEmpty(DEFAULT_SYSTEM_PROMPT, List.of("Suggest upgrade/downgrade paths")))
                .thenThrow(new RuntimeException("Timeout"));

        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn(null);
        when(request.getMessages()).thenReturn(List.of("Suggest upgrade/downgrade paths"));
        when(request.getContext()).thenReturn(Map.of());

        // UpgradeDowngradePathAgent does not wrap in try-catch, exception propagates
        assertThrows(RuntimeException.class, () -> agent.invoke(request));
    }

    @Test
    void testStreamSuccessUsesDefaultPromptAndDropsEmptyChunks() {
        when(textClient.stream(DEFAULT_SYSTEM_PROMPT, List.of("Stream upgrade/downgrade paths")))
                .thenReturn(Flux.just("Chunk 1", "", "Chunk 2"));

        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn(null);
        when(request.getMessages()).thenReturn(List.of("Stream upgrade/downgrade paths"));
        when(request.getContext()).thenReturn(Map.of());

        StepVerifier.create(agent.stream(request))
                .expectNext("Chunk 1", "Chunk 2")
                .verifyComplete();
    }
}
