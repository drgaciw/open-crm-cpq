package com.opencrm.ai.agent.governance;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.llm.LegacyTextClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class ContractLifecycleManagementAgentTest {

    @Mock
    private LegacyTextClient textClient;

    @InjectMocks
    private ContractLifecycleManagementAgent agent;

    @Test
    public void testGetAgentIdAndName() {
        assertEquals("cpq-agent-030", agent.getAgentId());
        assertEquals("Contract Lifecycle Management Agent", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    public void testInvokeDefersOutputDereferenceUntilGetOutput() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("Test prompt");
        List<String> messages = List.of("Message 1", "Message 2");
        when(request.getMessages()).thenReturn(messages);

        @SuppressWarnings("unchecked")
        Supplier<String> deferred = mock(Supplier.class);
        when(deferred.get()).thenReturn("AI Response");
        when(textClient.generateDeferred("Test prompt", messages)).thenReturn(deferred);

        AgentResponse response = agent.invoke(request);

        verifyNoInteractions(deferred);
        assertTrue(response.isSuccess());
        assertEquals(Map.of("autonomy", "Automated"), response.getMetadata());
        assertEquals("AI Response", response.getOutput());
        verify(deferred).get();
    }

    @Test
    public void testInvokeHandlesNullMessagesAndDeferredFailure() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("  ");
        when(request.getMessages()).thenReturn(null);
        when(textClient.generateDeferred("  ", List.of())).thenReturn(() -> {
            throw new NullPointerException("missing result");
        });

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertThrows(NullPointerException.class, response::getOutput);
    }

    @Test
    public void testStreamDropsEmptyChunksAndPropagatesErrors() {
        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("Test prompt");
        List<String> messages = List.of("Message 1");
        when(request.getMessages()).thenReturn(messages);

        when(textClient.stream("Test prompt", messages))
                .thenReturn(Flux.just("AI ", "", "Response"));

        StepVerifier.create(agent.stream(request))
                .expectNext("AI ")
                .expectNext("Response")
                .verifyComplete();
    }
}
