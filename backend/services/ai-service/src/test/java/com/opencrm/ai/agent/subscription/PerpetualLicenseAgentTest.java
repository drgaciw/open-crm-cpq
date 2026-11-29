package com.opencrm.ai.agent.subscription;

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

class PerpetualLicenseAgentTest {

    private LegacyTextClient textClient;
    private PerpetualLicenseAgent agent;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        agent = new PerpetualLicenseAgent(textClient);
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-022", agent.getAgentId());
        assertEquals("Perpetual License Agent", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are a pricing agent.");
        List<String> messages = List.of("What is the price for 10 users?");
        when(request.getMessages()).thenReturn(messages);

        String mockResponseContent = "The price is $1000.";
        when(textClient.generateOrEmpty("You are a pricing agent.", messages)).thenReturn(mockResponseContent);

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals(mockResponseContent, response.getOutput());

        Map<String, Object> metadata = response.getMetadata();
        assertEquals("Automated", metadata.get("autonomy"));
        assertEquals("cpq-agent-022", metadata.get("agentId"));
        assertEquals("Perpetual License Agent", metadata.get("agentName"));
    }

    @Test
    void testInvokeReturnsSuccessWithEmptyOutputWhenResponseIsMissing() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn(null);
        when(request.getMessages()).thenReturn(null);
        when(textClient.generateOrEmpty(null, List.of())).thenReturn("");

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals("", response.getOutput());
        assertEquals("cpq-agent-022", response.getMetadata().get("agentId"));
    }

    @Test
    void testInvokeFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("You are a pricing agent.");
        List<String> messages = List.of("What is the price?");
        when(request.getMessages()).thenReturn(messages);

        when(textClient.generateOrEmpty("You are a pricing agent.", messages))
                .thenThrow(new RuntimeException("API error"));

        AgentResponse response = agent.invoke(request);

        assertFalse(response.isSuccess());
        assertEquals("Error executing LLM call: API error", response.getOutput());

        Map<String, Object> metadata = response.getMetadata();
        assertEquals("Automated", metadata.get("autonomy"));
        assertEquals("API error", metadata.get("error"));
    }

    @Test
    void testStreamDropsEmptyChunksFailsOnNullChunkAndWrapsSyncThrows() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("System prompt");
        List<String> messages = List.of("User message");
        when(request.getMessages()).thenReturn(messages);

        when(textClient.streamChunks("System prompt", messages))
                .thenReturn(Flux.just(
                        new LegacyTextClient.TextChunk("Hello "),
                        new LegacyTextClient.TextChunk(""),
                        new LegacyTextClient.TextChunk("World!")))
                .thenReturn(Flux.just(
                        new LegacyTextClient.TextChunk("Hello "),
                        new LegacyTextClient.TextChunk(null),
                        new LegacyTextClient.TextChunk("Must not emit")))
                .thenThrow(new IllegalStateException("sync failure"));

        StepVerifier.create(agent.stream(request))
                .expectNext("Hello ", "World!")
                .verifyComplete();

        StepVerifier.create(agent.stream(request))
                .expectNext("Hello ")
                .expectError(NullPointerException.class)
                .verify();

        StepVerifier.create(agent.stream(request))
                .expectErrorMatches(e -> e instanceof IllegalStateException && "sync failure".equals(e.getMessage()))
                .verify();
    }
}
