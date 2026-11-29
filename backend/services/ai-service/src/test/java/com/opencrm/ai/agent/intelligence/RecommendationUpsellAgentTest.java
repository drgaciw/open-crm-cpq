package com.opencrm.ai.agent.intelligence;

import com.opencrm.ai.agent.AgentRequest;
import com.opencrm.ai.agent.AgentResponse;
import com.opencrm.ai.agent.DefaultAgentRequest;
import com.opencrm.ai.llm.LegacyTextClient;
import com.opencrm.ai.profile.SellingProfileContextProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RecommendationUpsellAgentTest {

    private LegacyTextClient textClient;
    private RecommendationUpsellAgent agent;
    private SellingProfileContextProvider sellingProfiles;

    @BeforeEach
    void setUp() {
        textClient = mock(LegacyTextClient.class);
        sellingProfiles = mock(SellingProfileContextProvider.class);
        agent = new RecommendationUpsellAgent(textClient, sellingProfiles);
    }

    @Test
    void streamUsesAuthenticatedTenantProfileAsUserReferenceData() {
        var jwt = Jwt.withTokenValue("test").header("alg", "none")
                .subject("actor").claim("tid", "workspace-a").build();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        SecurityContextHolder.setContext(context);
        try {
            String profile = "Workspace selling profile: example products";
            when(sellingProfiles.promptBlock("workspace-a")).thenReturn(profile);
            when(textClient.streamChunks("System instructions", List.of(profile, "Suggest an upsell")))
                    .thenReturn(Flux.empty());

            StepVerifier.create(agent.stream(new DefaultAgentRequest("System instructions", List.of("Suggest an upsell"),
                    Map.of("tenantId", "workspace-b")))).verifyComplete();

            verify(textClient).streamChunks("System instructions", List.of(profile, "Suggest an upsell"));
            verify(sellingProfiles).promptBlock("workspace-a");
            verifyNoMoreInteractions(sellingProfiles);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void invokePrependsAuthenticatedTenantProfileBeforeUserMessages() {
        var jwt = Jwt.withTokenValue("test").header("alg", "none")
                .subject("actor").claim("tid", "workspace-a").build();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        SecurityContextHolder.setContext(context);
        try {
            String profile = "Workspace selling profile: example products";
            when(sellingProfiles.promptBlock("workspace-a")).thenReturn(profile);
            when(textClient.generate("System context", List.of(profile, "First", "Second")))
                    .thenReturn("Upsell plan");

            AgentResponse response = agent.invoke(new DefaultAgentRequest("System context", List.of("First", "Second"),
                    Map.of("tenantId", "workspace-b")));

            assertTrue(response.isSuccess());
            assertEquals("Upsell plan", response.getOutput());
            assertEquals(Map.of("autonomy", "Advisory"), response.getMetadata());
            verify(sellingProfiles).promptBlock("workspace-a");
            verifyNoMoreInteractions(sellingProfiles);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void testGetAgentIdAndName() {
        assertEquals("cpq-agent-017", agent.getAgentId());
        assertEquals("Recommendation & Upsell Agent", agent.getName());
        assertNotNull(agent.getDescription());
    }

    @Test
    void testInvokeSuccess() {
        when(textClient.generate("System context", List.of("Suggest upsell opportunities")))
                .thenReturn("Upsell opportunity: Upgrade to Enterprise plan (+$500/mo)");

        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn("System context");
        when(request.getMessages()).thenReturn(List.of("Suggest upsell opportunities"));

        AgentResponse response = agent.invoke(request);

        assertTrue(response.isSuccess());
        assertEquals("Upsell opportunity: Upgrade to Enterprise plan (+$500/mo)", response.getOutput());
        assertEquals(Map.of("autonomy", "Advisory"), response.getMetadata());
    }

    @Test
    void testInvokeFailure() {
        when(textClient.generate(null, List.of("Suggest upsell opportunities")))
                .thenThrow(new RuntimeException("Network error"));

        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn(null);
        when(request.getMessages()).thenReturn(List.of("Suggest upsell opportunities"));

        // RecommendationUpsellAgent does not wrap in try-catch, so exception propagates
        assertThrows(RuntimeException.class, () -> agent.invoke(request));
    }

    @Test
    void testStreamDropsEmptyChunksAndFailsOnNullChunkText() {
        when(textClient.streamChunks(null, List.of("Stream upsell recommendations")))
                .thenReturn(Flux.just(
                        new LegacyTextClient.TextChunk("Chunk 1"),
                        new LegacyTextClient.TextChunk(""),
                        new LegacyTextClient.TextChunk("Chunk 2")))
                .thenReturn(Flux.just(
                        new LegacyTextClient.TextChunk("Chunk 1"),
                        new LegacyTextClient.TextChunk(null),
                        new LegacyTextClient.TextChunk("Must not emit")));

        AgentRequest request = mock(AgentRequest.class);
        when(request.getSystemPrompt()).thenReturn(null);
        when(request.getMessages()).thenReturn(List.of("Stream upsell recommendations"));

        StepVerifier.create(agent.stream(request))
                .expectNext("Chunk 1", "Chunk 2")
                .verifyComplete();

        StepVerifier.create(agent.stream(request))
                .expectNext("Chunk 1")
                .expectError(NullPointerException.class)
                .verify();
    }
}
