package com.opencrm.ai.selection.execution;

import com.opencrm.ai.agent.DefaultAgentRequest;
import com.opencrm.ai.agent.governance.ContractLifecycleManagementAgent;
import com.opencrm.ai.agent.governance.MultiLevelApprovalRoutingAgent;
import com.opencrm.ai.agent.intelligence.RecommendationUpsellAgent;
import com.opencrm.ai.agent.intelligence.UpgradeDowngradePathAgent;
import com.opencrm.ai.agent.subscription.PerpetualLicenseAgent;
import com.opencrm.ai.llm.LegacyTextClient;
import com.opencrm.ai.llm.LegacyTextClient.TextChunk;
import com.opencrm.ai.profile.SellingProfileContextProvider;
import org.junit.jupiter.api.Test;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LegacySpecialAgentParityTest {

    @Test
    void contractLifecycleDefersOutputDereferenceAndDropsEmptyStreamChunks() {
        var client = mock(LegacyTextClient.class);
        var agent = new ContractLifecycleManagementAgent(client);
        when(client.generateDeferred(null, List.of("redline"))).thenReturn(() -> {
            throw new NullPointerException();
        });

        var response = agent.invoke(DefaultAgentRequest.of("redline"));
        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getMetadata()).isEqualTo(Map.of("autonomy", "Automated"));
        assertThatThrownBy(response::getOutput).isInstanceOf(NullPointerException.class);

        when(client.stream(null, List.of("redline"))).thenReturn(Flux.just("part-1", "", "part-2"));

        StepVerifier.create(agent.stream(DefaultAgentRequest.of("redline")))
                .expectNext("part-1", "part-2")
                .verifyComplete();
    }

    @Test
    void multiLevelApprovalOmitsBlankSystemPromptAndKeepsStaticStreamInOptInMode() {
        var client = mock(LegacyTextClient.class);
        when(client.generate(null, List.of("route"))).thenReturn("approved");
        var agent = new MultiLevelApprovalRoutingAgent(client);

        var response = agent.invoke(new DefaultAgentRequest("   ", List.of("route"), Map.of()));
        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getOutput()).isEqualTo("approved");
        verify(client).generate(null, List.of("route"));

        var optInAgent = new MultiLevelApprovalRoutingAgent(new UnavailableLegacyChatClient());
        assertThatThrownBy(() -> optInAgent.invoke(DefaultAgentRequest.of("route")))
                .isInstanceOf(ExecutionTypes.Unavailable.class)
                .hasMessage(UnavailableLegacyChatClient.REASON);
        StepVerifier.create(optInAgent.stream(DefaultAgentRequest.of("route")))
                .expectNext("Starting stream for Multi-Level Approval Routing Agent...", "Processing...", "Done")
                .verifyComplete();
    }

    @Test
    void recommendationUpsellPreservesTenantPromptOrderAndNullChunkError() {
        var client = mock(LegacyTextClient.class);
        SellingProfileContextProvider profiles = mock(SellingProfileContextProvider.class);
        when(profiles.promptBlock("tenant-1")).thenReturn("Selling profile block");
        var messages = List.of("Selling profile block", "ask");
        when(client.generate("sys", messages)).thenReturn("upsell");
        when(client.streamChunks("sys", messages)).thenReturn(Flux.just(
                new TextChunk("first"),
                new TextChunk(""),
                new TextChunk(null),
                new TextChunk("after-null")));

        var agent = new RecommendationUpsellAgent(client, profiles);
        var jwt = Jwt.withTokenValue("test").header("alg", "none").subject("u").claim("tid", "tenant-1").build();
        var sec = SecurityContextHolder.createEmptyContext();
        sec.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        SecurityContextHolder.setContext(sec);
        try {
            var request = new DefaultAgentRequest("sys", List.of("ask"), Map.of("tenantId", "forged"));
            var response = agent.invoke(request);
            assertThat(response.getOutput()).isEqualTo("upsell");
            assertThat(response.getMetadata()).isEqualTo(Map.of("autonomy", "Advisory"));

            verify(client).generate("sys", messages);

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
        var client = mock(LegacyTextClient.class);
        var upgradeMessages = List.of("renew", "Context:\nplan: Pro");
        when(client.generateOrEmpty(anyString(), eq(upgradeMessages))).thenReturn("");
        when(client.generateOrEmpty(null, List.of("price"))).thenReturn("");

        var upgradeAgent = new UpgradeDowngradePathAgent(client);
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("plan", "Pro");
        var upgradeResp = upgradeAgent.invoke(new DefaultAgentRequest(null, List.of("renew"), ctx));
        assertThat(upgradeResp.isSuccess()).isTrue();
        assertThat(upgradeResp.getOutput()).isEmpty();
        assertThat(upgradeResp.getMetadata()).isEqualTo(Map.of("autonomy", "Automated", "model", "azure-openai"));

        verify(client).generateOrEmpty(anyString(), eq(upgradeMessages));

        var perpetualAgent = new PerpetualLicenseAgent(client);
        var perpetualResp = perpetualAgent.invoke(DefaultAgentRequest.of("price"));
        assertThat(perpetualResp.isSuccess()).isTrue();
        assertThat(perpetualResp.getOutput()).isEmpty();

        when(client.streamChunks(null, List.of("price"))).thenReturn(Flux.just(
                new TextChunk("a"),
                new TextChunk(""),
                new TextChunk(null),
                new TextChunk("b")));
        StepVerifier.create(perpetualAgent.stream(DefaultAgentRequest.of("price")))
                .expectNext("a")
                .expectError(NullPointerException.class)
                .verify();

        var optInClient = new UnavailableLegacyChatClient();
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
