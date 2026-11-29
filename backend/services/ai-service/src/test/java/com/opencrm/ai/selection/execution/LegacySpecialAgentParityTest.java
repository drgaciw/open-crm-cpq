package com.opencrm.ai.selection.execution;

import com.opencrm.ai.agent.DefaultAgentRequest;
import com.opencrm.ai.agent.governance.ContractLifecycleManagementAgent;
import com.opencrm.ai.agent.governance.MultiLevelApprovalRoutingAgent;
import com.opencrm.ai.agent.intelligence.RecommendationUpsellAgent;
import com.opencrm.ai.agent.intelligence.UpgradeDowngradePathAgent;
import com.opencrm.ai.agent.subscription.PerpetualLicenseAgent;
import com.opencrm.ai.llm.SpringAiLegacyTextClient;
import com.opencrm.ai.profile.SellingProfileContextProvider;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.ChatClient;
import org.springframework.ai.chat.ChatResponse;
import org.springframework.ai.chat.Generation;
import org.springframework.ai.chat.StreamingChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LegacySpecialAgentParityTest {

    @Test
    void contractLifecycleDefersOutputDereferenceAndDropsEmptyStreamChunks() {
        ChatClient chat = mock(ChatClient.class);
        StreamingChatClient streaming = mock(StreamingChatClient.class);
        var agent = new ContractLifecycleManagementAgent(new SpringAiLegacyTextClient(chat, streaming));
        when(chat.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of()));

        var response = agent.invoke(DefaultAgentRequest.of("redline"));
        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getMetadata()).isEqualTo(Map.of("autonomy", "Automated"));
        assertThatThrownBy(response::getOutput).isInstanceOf(NullPointerException.class);

        Generation missingOutput = mock(Generation.class);
        Generation nullText = mock(Generation.class);
        when(nullText.getOutput()).thenReturn(mock(AssistantMessage.class));
        when(streaming.stream(any(Prompt.class))).thenReturn(Flux.just(
                new ChatResponse(List.of()),
                new ChatResponse(List.of(missingOutput)),
                new ChatResponse(List.of(new Generation("part-1"))),
                new ChatResponse(List.of(new Generation(""))),
                new ChatResponse(List.of(nullText)),
                new ChatResponse(List.of(new Generation("part-2")))));

        StepVerifier.create(agent.stream(DefaultAgentRequest.of("redline")))
                .expectNext("part-1", "part-2")
                .verifyComplete();
    }

    @Test
    void multiLevelApprovalOmitsBlankSystemPromptAndKeepsStaticStreamInOptInMode() {
        ChatClient chat = mock(ChatClient.class);
        StreamingChatClient streaming = mock(StreamingChatClient.class);
        when(chat.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation("approved"))));
        var agent = new MultiLevelApprovalRoutingAgent(new SpringAiLegacyTextClient(chat, streaming));

        var response = agent.invoke(new DefaultAgentRequest("   ", List.of("route"), Map.of()));
        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getOutput()).isEqualTo("approved");
        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chat).call(captor.capture());
        assertThat(captor.getValue().getInstructions()).extracting(Message::getMessageType)
                .containsExactly(MessageType.USER);

        var unavailable = new UnavailableLegacyChatClient();
        var optInAgent = new MultiLevelApprovalRoutingAgent(new SpringAiLegacyTextClient(unavailable, unavailable));
        assertThatThrownBy(() -> optInAgent.invoke(DefaultAgentRequest.of("route")))
                .isInstanceOf(ExecutionTypes.Unavailable.class)
                .hasMessage(UnavailableLegacyChatClient.REASON);
        StepVerifier.create(optInAgent.stream(DefaultAgentRequest.of("route")))
                .expectNext("Starting stream for Multi-Level Approval Routing Agent...", "Processing...", "Done")
                .verifyComplete();
    }

    @Test
    void recommendationUpsellPreservesTenantPromptOrderAndNullChunkError() {
        ChatClient chat = mock(ChatClient.class);
        StreamingChatClient streaming = mock(StreamingChatClient.class);
        SellingProfileContextProvider profiles = mock(SellingProfileContextProvider.class);
        when(profiles.promptBlock("tenant-1")).thenReturn("Selling profile block");
        when(chat.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation("upsell"))));

        Generation nullText = mock(Generation.class);
        when(nullText.getOutput()).thenReturn(mock(AssistantMessage.class));
        when(streaming.stream(any(Prompt.class))).thenReturn(Flux.just(
                new ChatResponse(List.of()),
                new ChatResponse(List.of(new Generation("first"))),
                new ChatResponse(List.of(new Generation(""))),
                new ChatResponse(List.of(nullText)),
                new ChatResponse(List.of(new Generation("after-null")))));

        var agent = new RecommendationUpsellAgent(new SpringAiLegacyTextClient(chat, streaming), profiles);
        var jwt = Jwt.withTokenValue("test").header("alg", "none").subject("u").claim("tid", "tenant-1").build();
        var sec = SecurityContextHolder.createEmptyContext();
        sec.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        SecurityContextHolder.setContext(sec);
        try {
            var request = new DefaultAgentRequest("sys", List.of("ask"), Map.of("tenantId", "forged"));
            var response = agent.invoke(request);
            assertThat(response.getOutput()).isEqualTo("upsell");
            assertThat(response.getMetadata()).isEqualTo(Map.of("autonomy", "Advisory"));

            ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
            verify(chat).call(captor.capture());
            assertThat(captor.getValue().getInstructions()).extracting(Message::getMessageType)
                    .containsExactly(MessageType.SYSTEM, MessageType.USER, MessageType.USER);
            assertThat(captor.getValue().getInstructions()).extracting(Message::getContent)
                    .containsExactly("sys", "Selling profile block", "ask");

            StepVerifier.create(agent.stream(request))
                    .expectNext("first")
                    .expectError(NullPointerException.class)
                    .verify();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void upgradeDowngradeAndPerpetualReturnEmptyOnMissingResponseAndPreserveOptInDenial() {
        ChatClient chat = mock(ChatClient.class);
        StreamingChatClient streaming = mock(StreamingChatClient.class);
        when(chat.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of()));

        var upgradeAgent = new UpgradeDowngradePathAgent(new SpringAiLegacyTextClient(chat, streaming));
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("plan", "Pro");
        var upgradeResp = upgradeAgent.invoke(new DefaultAgentRequest(null, List.of("renew"), ctx));
        assertThat(upgradeResp.isSuccess()).isTrue();
        assertThat(upgradeResp.getOutput()).isEmpty();
        assertThat(upgradeResp.getMetadata()).isEqualTo(Map.of("autonomy", "Automated", "model", "azure-openai"));

        ArgumentCaptor<Prompt> upgradePrompt = ArgumentCaptor.forClass(Prompt.class);
        verify(chat).call(upgradePrompt.capture());
        assertThat(upgradePrompt.getValue().getInstructions()).extracting(Message::getMessageType)
                .containsExactly(MessageType.SYSTEM, MessageType.USER, MessageType.USER);
        assertThat(upgradePrompt.getValue().getInstructions().get(2).getContent()).isEqualTo("Context:\nplan: Pro");

        var perpetualAgent = new PerpetualLicenseAgent(new SpringAiLegacyTextClient(chat, streaming));
        var perpetualResp = perpetualAgent.invoke(DefaultAgentRequest.of("price"));
        assertThat(perpetualResp.isSuccess()).isTrue();
        assertThat(perpetualResp.getOutput()).isEmpty();

        Generation nullText = mock(Generation.class);
        when(nullText.getOutput()).thenReturn(mock(AssistantMessage.class));
        when(streaming.stream(any(Prompt.class))).thenReturn(Flux.just(
                new ChatResponse(List.of(new Generation("a"))),
                new ChatResponse(List.of(new Generation(""))),
                new ChatResponse(List.of(nullText)),
                new ChatResponse(List.of(new Generation("b")))));
        StepVerifier.create(perpetualAgent.stream(DefaultAgentRequest.of("price")))
                .expectNext("a")
                .expectError(NullPointerException.class)
                .verify();

        var unavailable = new UnavailableLegacyChatClient();
        var optInClient = new SpringAiLegacyTextClient(unavailable, unavailable);
        var optInContract = new ContractLifecycleManagementAgent(optInClient);
        var optInRec = new RecommendationUpsellAgent(optInClient, mock(SellingProfileContextProvider.class));
        var optInUpgrade = new UpgradeDowngradePathAgent(optInClient);
        var optInPerpetual = new PerpetualLicenseAgent(optInClient);

        for (var throwingAgent : List.of(optInContract, optInRec, optInUpgrade)) {
            assertThatThrownBy(() -> throwingAgent.invoke(DefaultAgentRequest.of("q")))
                    .isInstanceOf(ExecutionTypes.Unavailable.class)
                    .hasMessage(UnavailableLegacyChatClient.REASON);
            StepVerifier.create(throwingAgent.stream(DefaultAgentRequest.of("q")))
                    .expectErrorMatches(e -> e instanceof ExecutionTypes.Unavailable
                            && UnavailableLegacyChatClient.REASON.equals(e.getMessage()))
                    .verify();
        }

        var perpetualDenied = optInPerpetual.invoke(DefaultAgentRequest.of("q"));
        assertThat(perpetualDenied.isSuccess()).isFalse();
        assertThat(perpetualDenied.getOutput())
                .isEqualTo("Error executing LLM call: " + UnavailableLegacyChatClient.REASON);
        assertThat(perpetualDenied.getMetadata())
                .isEqualTo(Map.of("autonomy", "Automated", "error", UnavailableLegacyChatClient.REASON));
        StepVerifier.create(optInPerpetual.stream(DefaultAgentRequest.of("q")))
                .expectErrorMatches(e -> e instanceof ExecutionTypes.Unavailable
                        && UnavailableLegacyChatClient.REASON.equals(e.getMessage()))
                .verify();
    }
}
