package com.opencrm.ai.selection.execution;

import com.opencrm.ai.agent.CpqAgent;
import com.opencrm.ai.agent.DefaultAgentRequest;
import com.opencrm.ai.agent.governance.AuditComplianceReportingAgent;
import com.opencrm.ai.agent.governance.DealDeskWorkflowOrchestrationAgent;
import com.opencrm.ai.agent.governance.ExceptionHandlingAgent;
import com.opencrm.ai.agent.governance.QuoteDocumentGenerationAgent;
import com.opencrm.ai.agent.intelligence.WinProbabilityAnalysisAgent;
import com.opencrm.ai.agent.product.AttributeFeatureCatalogAgent;
import com.opencrm.ai.agent.product.ValidationRulesAgent;
import com.opencrm.ai.agent.subscription.UsageBasedPricingAgent;
import com.opencrm.ai.llm.LegacyTextClient;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LegacyNullableChunkAgentTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("workflows")
    void stopsAfterNullText(Workflow workflow) {
        var client = mock(LegacyTextClient.class);
        CpqAgent agent = workflow.create().apply(client);
        when(client.streamChunks("  ", List.of(workflow.defaultText()))).thenReturn(Flux.just(
                new LegacyTextClient.TextChunk("first"),
                new LegacyTextClient.TextChunk(""),
                new LegacyTextClient.TextChunk(null),
                new LegacyTextClient.TextChunk("must not be emitted")));
        var request = new DefaultAgentRequest("  ", List.of(), Map.of());

        StepVerifier.create(agent.stream(request))
                .expectNext("first", "")
                .assertNext(error -> assertThat(error)
                        .startsWith("Error streaming " + agent.getName() + ": The mapper [" + agent.getClass().getName())
                        .endsWith("returned a null value."))
                .verifyComplete();

        verify(client).streamChunks("  ", List.of(workflow.defaultText()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("workflows")
    void preservesSynchronousAndReactiveProviderErrors(Workflow workflow) {
        var client = mock(LegacyTextClient.class);
        CpqAgent agent = workflow.create().apply(client);
        when(client.streamChunks(null, List.of("user task")))
                .thenThrow(new IllegalStateException("request rejected"))
                .thenReturn(Flux.concat(Flux.just(new LegacyTextClient.TextChunk("first")),
                        Flux.error(new IllegalStateException("stream failed"))));
        var request = DefaultAgentRequest.of("user task");
        String prefix = "Error streaming " + agent.getName() + ": ";

        StepVerifier.create(agent.stream(request)).expectNext(prefix + "request rejected").verifyComplete();
        StepVerifier.create(agent.stream(request)).expectNext("first", prefix + "stream failed").verifyComplete();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("workflows")
    void retainsTheOptInUnavailableReason(Workflow workflow) {
        var unavailable = new UnavailableLegacyChatClient();
        CpqAgent agent = workflow.create().apply(unavailable);
        var request = DefaultAgentRequest.of("user task");

        var response = agent.invoke(request);

        assertThat(response.isSuccess()).isFalse();
        assertThat(response.getOutput()).isEqualTo("Error invoking " + agent.getName() + ": "
                + UnavailableLegacyChatClient.REASON);
        assertThat(response.getMetadata()).isEmpty();
        StepVerifier.create(agent.stream(request))
                .expectNext("Error streaming " + agent.getName() + ": " + UnavailableLegacyChatClient.REASON)
                .verifyComplete();
    }

    private static Stream<Workflow> workflows() {
        return Stream.of(
                new Workflow("Audit Compliance Reporting", "Generate audit compliance reports and tracking.",
                        AuditComplianceReportingAgent::new),
                new Workflow("Deal Desk Workflow Orchestration", "Orchestrate deal desk workflows and approval processes.",
                        DealDeskWorkflowOrchestrationAgent::new),
                new Workflow("Exception Handling", "Handle exceptions and escalations in CPQ workflows.",
                        ExceptionHandlingAgent::new),
                new Workflow("Quote Document Generation", "Generate a professional quote document from the provided CPQ data.",
                        QuoteDocumentGenerationAgent::new),
                new Workflow("Win Probability Analysis", "Analyze the win probability for the provided deal or quote.",
                        WinProbabilityAnalysisAgent::new),
                new Workflow("Attribute Feature Catalog", "Manage product attribute and feature catalog entries.",
                        AttributeFeatureCatalogAgent::new),
                new Workflow("Validation Rules", "Validate product configurations against business rules.",
                        ValidationRulesAgent::new),
                new Workflow("Usage Based Pricing", "Calculate usage-based pricing for subscription services.",
                        UsageBasedPricingAgent::new));
    }

    private record Workflow(String name, String defaultText, Function<LegacyTextClient, CpqAgent> create) {
        @Override
        public String toString() {
            return name;
        }
    }
}
