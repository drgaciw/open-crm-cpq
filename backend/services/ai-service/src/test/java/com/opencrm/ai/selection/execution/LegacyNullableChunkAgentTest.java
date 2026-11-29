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
import com.opencrm.ai.llm.SpringAiLegacyTextClient;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.ChatClient;
import org.springframework.ai.chat.ChatResponse;
import org.springframework.ai.chat.Generation;
import org.springframework.ai.chat.StreamingChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LegacyNullableChunkAgentTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("workflows")
    void skipsMissingOutputAndStopsAfterNullText(Workflow workflow) {
        StreamingChatClient streaming = mock(StreamingChatClient.class);
        CpqAgent agent = workflow.create().apply(new SpringAiLegacyTextClient(mock(ChatClient.class), streaming));
        Generation missingOutput = mock(Generation.class);
        Generation nullText = mock(Generation.class);
        when(nullText.getOutput()).thenReturn(mock(AssistantMessage.class));
        when(streaming.stream(any(Prompt.class))).thenReturn(Flux.just(
                new ChatResponse(List.of()),
                new ChatResponse(List.of(missingOutput)),
                new ChatResponse(List.of(new Generation("first"))),
                new ChatResponse(List.of(new Generation(""))),
                new ChatResponse(List.of(nullText)),
                new ChatResponse(List.of(new Generation("must not be emitted")))));
        var request = new DefaultAgentRequest("  ", List.of(), Map.of());

        StepVerifier.create(agent.stream(request))
                .expectNext("first", "")
                .assertNext(error -> assertThat(error)
                        .startsWith("Error streaming " + agent.getName() + ": The mapper [" + agent.getClass().getName())
                        .endsWith("returned a null value."))
                .verifyComplete();

        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(streaming).stream(prompt.capture());
        assertThat(prompt.getValue().getInstructions()).extracting(Message::getMessageType)
                .containsExactly(MessageType.SYSTEM, MessageType.USER);
        assertThat(prompt.getValue().getInstructions()).extracting(Message::getContent)
                .containsExactly("  ", workflow.defaultText());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("workflows")
    void preservesSynchronousAndReactiveProviderErrors(Workflow workflow) {
        StreamingChatClient streaming = mock(StreamingChatClient.class);
        CpqAgent agent = workflow.create().apply(new SpringAiLegacyTextClient(mock(ChatClient.class), streaming));
        when(streaming.stream(any(Prompt.class)))
                .thenThrow(new IllegalStateException("request rejected"))
                .thenReturn(Flux.concat(Flux.just(new ChatResponse(List.of(new Generation("first")))),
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
        CpqAgent agent = workflow.create().apply(new SpringAiLegacyTextClient(unavailable, unavailable));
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
