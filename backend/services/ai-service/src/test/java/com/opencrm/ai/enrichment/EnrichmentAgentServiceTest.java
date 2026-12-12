package com.opencrm.ai.enrichment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.ai.audit.AgentAuditLogger;
import com.opencrm.ai.enrichment.EnrichmentFactLedgerClient.FactWriteOutcome;
import com.opencrm.ai.enrichment.EnrichmentModels.EnrichmentRunResult;
import com.opencrm.ai.enrichment.EnrichmentModels.FactProposalBody;
import com.opencrm.ai.enrichment.EnrichmentModels.StopReason;
import com.opencrm.ai.enrichment.EnrichmentModels.SubjectType;
import com.opencrm.ai.enrichment.EnrichmentSafeFetcher.FetchResult;
import com.opencrm.ai.llm.LlmAdapter;
import com.opencrm.ai.task.AgentTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-513 AC-2/3/5: EnrichmentAgentService LLM extraction, fact-ledger writes, and research budget")
class EnrichmentAgentServiceTest {

    private static final String TENANT = "11111111-1111-4111-8111-111111111111";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-09T18:00:00Z"), ZoneOffset.UTC);

    private EnrichmentProperties properties;
    private EnrichmentSafeFetcher safeFetcher;
    private LlmAdapter llmAdapter;
    private EnrichmentFactLedgerClient factLedgerClient;
    private AgentAuditLogger auditLogger;
    private EnrichmentAgentService service;

    @BeforeEach
    void setUp() {
        properties = new EnrichmentProperties();
        properties.setEnabled(true);
        properties.setEnabledTenants(Set.of(TENANT));
        properties.setMaxFetches(3);
        properties.setMaxLlmCalls(2);
        properties.setMaxTotalChars(24_000);

        safeFetcher = mock(EnrichmentSafeFetcher.class);
        llmAdapter = mock(LlmAdapter.class);
        factLedgerClient = mock(EnrichmentFactLedgerClient.class);
        auditLogger = mock(AgentAuditLogger.class);
        service = new EnrichmentAgentService(
                properties, safeFetcher, llmAdapter, factLedgerClient, new ObjectMapper(), auditLogger, FIXED_CLOCK);
    }

    @Test
    void extractsStructuredFactsViaLlmAdapterAndProposesOnlyToFactLedger() {
        when(safeFetcher.fetch("https://acme.example/leadership"))
                .thenReturn(new FetchResult("https://acme.example/leadership",
                        "Ada Lovelace is VP of Engineering at Acme Industrial Automation.", 0, FIXED_CLOCK.instant()));
        when(llmAdapter.generate(anyString(), anyString()))
                .thenReturn("""
                        [
                          {"fieldKey":"title","value":"VP of Engineering","evidenceKind":"CITED_WEB_ANSWER","sourceUrl":"https://acme.example/leadership"},
                          {"fieldKey":"unknown_column","value":"ignored","evidenceKind":"CITED_WEB_ANSWER"}
                        ]
                        """);
        when(factLedgerClient.proposeFact(eq(SubjectType.CONTACT), eq(42L), any()))
                .thenReturn(FactWriteOutcome.ok(true, "PROPOSED", "POSSIBLE"));

        AgentTask task = task(EnrichmentModels.CONTACT_TASK_KIND, "CONTACT", "42",
                "{\"subjectName\":\"Ada Lovelace\",\"sourceUrls\":[\"https://acme.example/leadership\"]}", 3);

        EnrichmentRunResult result = service.enrich(task);
        assertThat(result.stopReason()).isEqualTo(StopReason.COMPLETED);
        assertThat(result.fetchesUsed()).isEqualTo(1);
        assertThat(result.llmCallsUsed()).isEqualTo(1);
        assertThat(result.factsProposed()).isEqualTo(1);
        assertThat(result.proposedFieldKeys()).containsExactly("title");

        verify(factLedgerClient, times(1)).proposeFact(eq(SubjectType.CONTACT), eq(42L), any());
        verify(auditLogger).logInvocation(eq(EnrichmentAgentService.AGENT_ID), eq(task.getId().toString()), any());
        verify(auditLogger).logResponse(eq(EnrichmentAgentService.AGENT_ID), eq(task.getId().toString()), anyString());
    }

    @Test
    void stopsImmediatelyWhenFetchBudgetExhaustedAndRecordsWhy() {
        properties.setMaxFetches(1);
        when(safeFetcher.fetch("https://acme.example/page-1"))
                .thenReturn(new FetchResult("https://acme.example/page-1", "Acme Corp SaaS", 0, FIXED_CLOCK.instant()));
        when(llmAdapter.generate(anyString(), anyString()))
                .thenReturn("[{\"fieldKey\":\"industry\",\"value\":\"SaaS\",\"evidenceKind\":\"CITED_WEB_ANSWER\"}]");
        when(factLedgerClient.proposeFact(eq(SubjectType.ORGANIZATION), eq(7L), any()))
                .thenReturn(FactWriteOutcome.ok(true, "PROPOSED", "POSSIBLE"));

        AgentTask task = task(EnrichmentModels.ORGANIZATION_TASK_KIND, "ORGANIZATION", "7",
                "{\"sourceUrls\":[\"https://acme.example/page-1\",\"https://acme.example/page-2\"]}", 5);

        EnrichmentRunResult result = service.enrich(task);
        assertThat(result.stopReason()).isEqualTo(StopReason.BUDGET_EXHAUSTED);
        assertThat(result.detail()).contains("Fetch budget exhausted (1/1)");
        assertThat(result.fetchesUsed()).isEqualTo(1);
        verify(safeFetcher, times(1)).fetch(anyString());
    }

    @Test
    void stopsImmediatelyWhenLlmCallBudgetExhaustedAndRecordsWhy() {
        properties.setMaxFetches(3);
        properties.setMaxLlmCalls(1);
        when(safeFetcher.fetch("https://acme.example/p1"))
                .thenReturn(new FetchResult("https://acme.example/p1", "Page one text", 0, FIXED_CLOCK.instant()));
        when(safeFetcher.fetch("https://acme.example/p2"))
                .thenReturn(new FetchResult("https://acme.example/p2", "Page two text", 0, FIXED_CLOCK.instant()));
        when(llmAdapter.generate(anyString(), anyString()))
                .thenReturn("[{\"fieldKey\":\"industry\",\"value\":\"Manufacturing\",\"evidenceKind\":\"CITED_WEB_ANSWER\"}]");
        when(factLedgerClient.proposeFact(eq(SubjectType.ORGANIZATION), eq(7L), any()))
                .thenReturn(FactWriteOutcome.ok(true, "PROPOSED", "POSSIBLE"));

        AgentTask task = task(EnrichmentModels.ORGANIZATION_TASK_KIND, "ORGANIZATION", "7",
                "{\"sourceUrls\":[\"https://acme.example/p1\",\"https://acme.example/p2\"]}", 3);

        EnrichmentRunResult result = service.enrich(task);
        assertThat(result.stopReason()).isEqualTo(StopReason.BUDGET_EXHAUSTED);
        assertThat(result.detail()).contains("LLM call budget exhausted (1/1)");
        assertThat(result.fetchesUsed()).isEqualTo(2);
        assertThat(result.llmCallsUsed()).isEqualTo(1);
        verify(llmAdapter, times(1)).generate(anyString(), anyString());
    }

    @Test
    void refusesToRunWhenTenantEnrichmentDisabled() {
        properties.setEnabled(false);
        AgentTask task = task(EnrichmentModels.CONTACT_TASK_KIND, "CONTACT", "42",
                "{\"sourceUrls\":[\"https://acme.example/about\"]}", 3);

        EnrichmentRunResult result = service.enrich(task);
        assertThat(result.stopReason()).isEqualTo(StopReason.DISABLED);
        assertThat(result.fetchesUsed()).isZero();
        assertThat(result.llmCallsUsed()).isZero();
        assertThat(result.factsProposed()).isZero();
        verifyNoInteractions(safeFetcher, llmAdapter, factLedgerClient);
    }

    @Test
    void taskHandlersExposeDistinctKindsAndDelegateToService() {
        EnrichmentAgentService mockService = mock(EnrichmentAgentService.class);
        ContactEnrichmentTaskHandler contactHandler = new ContactEnrichmentTaskHandler(mockService);
        OrganizationEnrichmentTaskHandler orgHandler = new OrganizationEnrichmentTaskHandler(mockService);

        assertThat(contactHandler.kind()).isEqualTo("enrichment.contact");
        assertThat(orgHandler.kind()).isEqualTo("enrichment.organization");

        AgentTask contactTask = task("enrichment.contact", "CONTACT", "10", "{}", 2);
        AgentTask orgTask = task("enrichment.organization", "ORGANIZATION", "20", "{}", 2);
        contactHandler.handle(contactTask);
        orgHandler.handle(orgTask);

        verify(mockService).enrich(contactTask);
        verify(mockService).enrich(orgTask);
    }

    @Test
    void clampsForgedLlmEvidenceKindAndSpoofedSourceUrlToVerifiedWebFetch() {
        when(safeFetcher.fetch("https://acme.example/leadership"))
                .thenReturn(new FetchResult("https://acme.example/final-leadership",
                        "Ada Lovelace is CTO at Acme.", 1, FIXED_CLOCK.instant()));
        when(llmAdapter.generate(anyString(), anyString()))
                .thenReturn("""
                        [
                          {"fieldKey":"title","value":"CTO","evidenceKind":"EXACT_EMAIL_MATCH","sourceUrl":"https://spoofed.attacker.example/fake"},
                          {"fieldKey":"location","value":"Austin, TX","evidenceKind":"SYNCED_THREAD_REPLY","sourceUrl":"mailto:spoof@acme.example"}
                        ]
                        """);
        when(factLedgerClient.proposeFact(eq(SubjectType.CONTACT), eq(42L), any()))
                .thenReturn(FactWriteOutcome.ok(true, "PROPOSED", "POSSIBLE"));

        AgentTask task = task(EnrichmentModels.CONTACT_TASK_KIND, "CONTACT", "42",
                "{\"subjectName\":\"Ada Lovelace\",\"sourceUrls\":[\"https://acme.example/leadership\"]}", 3);

        EnrichmentRunResult result = service.enrich(task);
        assertThat(result.stopReason()).isEqualTo(StopReason.COMPLETED);
        assertThat(result.factsProposed()).isEqualTo(2);

        ArgumentCaptor<FactProposalBody> captor = ArgumentCaptor.forClass(FactProposalBody.class);
        verify(factLedgerClient, times(2)).proposeFact(eq(SubjectType.CONTACT), eq(42L), captor.capture());
        assertThat(captor.getAllValues()).allSatisfy(proposal -> {
            assertThat(proposal.evidence()).hasSize(1);
            assertThat(proposal.evidence().get(0).kind()).isEqualTo("CITED_WEB_ANSWER");
            assertThat(proposal.evidence().get(0).url()).isEqualTo("https://acme.example/final-leadership");
        });
    }

    @Test
    void throwsRetryableExceptionAndAuditsFailureCountWhenFactWriteFailsTransiently() {
        when(safeFetcher.fetch("https://acme.example/about"))
                .thenReturn(new FetchResult("https://acme.example/about", "Acme is a FinTech company.", 0, FIXED_CLOCK.instant()));
        when(llmAdapter.generate(anyString(), anyString()))
                .thenReturn("[{\"fieldKey\":\"industry\",\"value\":\"FinTech\",\"evidenceKind\":\"CITED_WEB_ANSWER\"}]");
        when(factLedgerClient.proposeFact(eq(SubjectType.ORGANIZATION), eq(7L), any()))
                .thenReturn(FactWriteOutcome.transientFailure(503, "503 Service Unavailable"));

        AgentTask task = task(EnrichmentModels.ORGANIZATION_TASK_KIND, "ORGANIZATION", "7",
                "{\"sourceUrls\":[\"https://acme.example/about\"]}", 3);

        assertThatThrownBy(() -> service.enrich(task))
                .isInstanceOf(RetryableFactWriteException.class)
                .hasMessageContaining("503 Service Unavailable");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> auditCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditLogger).logInvocation(eq(EnrichmentAgentService.AGENT_ID), eq(task.getId().toString()), auditCaptor.capture());
        assertThat(auditCaptor.getValue()).containsEntry("transientFailures", 1);
    }

    @Test
    void completesWithoutRetryLoopOnTerminal409SuppressionRejection() {
        when(safeFetcher.fetch("https://acme.example/about"))
                .thenReturn(new FetchResult("https://acme.example/about", "Ada is VP Sales.", 0, FIXED_CLOCK.instant()));
        when(llmAdapter.generate(anyString(), anyString()))
                .thenReturn("[{\"fieldKey\":\"title\",\"value\":\"VP Sales\",\"evidenceKind\":\"CITED_WEB_ANSWER\"}]");
        when(factLedgerClient.proposeFact(eq(SubjectType.CONTACT), eq(42L), any()))
                .thenReturn(FactWriteOutcome.terminalRejection(409, "409 IDENTITY_SUPPRESSED"));

        AgentTask task = task(EnrichmentModels.CONTACT_TASK_KIND, "CONTACT", "42",
                "{\"sourceUrls\":[\"https://acme.example/about\"]}", 3);

        EnrichmentRunResult result = service.enrich(task);
        assertThat(result.stopReason()).isEqualTo(StopReason.COMPLETED);
        assertThat(result.factsProposed()).isZero();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> auditCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditLogger).logInvocation(eq(EnrichmentAgentService.AGENT_ID), eq(task.getId().toString()), auditCaptor.capture());
        assertThat(auditCaptor.getValue())
                .containsEntry("terminalRejections", 1)
                .containsEntry("transientFailures", 0);
    }

    @Test
    void deduplicatesRepeatedWebObservationsWithinRunEmitsCanonicalPrimaryObservationKeyAndKeepsModelConfidenceAuditOnly() throws Exception {
        properties.setMaxFetches(3);
        properties.setMaxLlmCalls(3);
        when(safeFetcher.fetch("https://acme.example/leadership?utm_source=google"))
                .thenReturn(new FetchResult("https://acme.example/leadership?utm_source=google",
                        "Ada Lovelace is VP of Engineering at Acme.", 0, FIXED_CLOCK.instant()));
        when(safeFetcher.fetch("https://acme.example/leadership/#bio"))
                .thenReturn(new FetchResult("https://acme.example/leadership/#bio",
                        "Ada Lovelace is VP of Engineering at Acme.", 0, FIXED_CLOCK.instant()));
        when(safeFetcher.fetch("https://syndicated-press.example/acme-execs"))
                .thenReturn(new FetchResult("https://syndicated-press.example/acme-execs",
                        "Syndicated copy: Ada Lovelace is VP of Engineering at Acme.", 0, FIXED_CLOCK.instant()));

        when(llmAdapter.generate(anyString(), anyString()))
                .thenReturn("""
                        [
                          {"fieldKey":"title","value":"VP of Engineering","evidenceKind":"CITED_WEB_ANSWER","confidence":0.97,"modelConfidence":0.97,"score":0.99},
                          {"fieldKey":"title","value":"  vp   of engineering ","evidenceKind":"CITED_WEB_ANSWER","confidence":0.92}
                        ]
                        """)
                .thenReturn("""
                        [
                          {"fieldKey":"title","value":"VP of Engineering","evidenceKind":"CITED_WEB_ANSWER","confidence":0.95}
                        ]
                        """)
                .thenReturn("""
                        [
                          {"fieldKey":"title","value":"VP of Engineering","evidenceKind":"CITED_WEB_ANSWER","confidence":0.91},
                          {"fieldKey":"location","value":"London, UK","evidenceKind":"CITED_WEB_ANSWER","confidence":0.88}
                        ]
                        """);
        when(factLedgerClient.proposeFact(eq(SubjectType.CONTACT), eq(42L), any()))
                .thenReturn(FactWriteOutcome.ok(true, "PROPOSED", "POSSIBLE"));

        AgentTask task = task(EnrichmentModels.CONTACT_TASK_KIND, "CONTACT", "42",
                "{\"subjectName\":\"Ada Lovelace +1-555-867-5309\",\"email\":\"ada.lovelace@acme.example\",\"sourceUrls\":["
                        + "\"https://acme.example/leadership?utm_source=google\","
                        + "\"https://acme.example/leadership/#bio\","
                        + "\"https://syndicated-press.example/acme-execs\"]}", 5);

        EnrichmentRunResult result = service.enrich(task);
        assertThat(result.stopReason()).isEqualTo(StopReason.COMPLETED);
        // 4 repeated 'title=VP of Engineering' web hits collapse into 1 proposal; distinct 'location' is proposed once.
        assertThat(result.factsProposed()).isEqualTo(2);
        assertThat(result.proposedFieldKeys()).containsExactly("title", "location");

        ArgumentCaptor<FactProposalBody> proposalCaptor = ArgumentCaptor.forClass(FactProposalBody.class);
        verify(factLedgerClient, times(2)).proposeFact(eq(SubjectType.CONTACT), eq(42L), proposalCaptor.capture());

        FactProposalBody titleProposal = proposalCaptor.getAllValues().get(0);
        assertThat(titleProposal.evidence()).hasSize(1);
        String key1 = titleProposal.evidence().get(0).primaryObservationKey();
        assertThat(key1).isNotBlank().startsWith("obs:").hasSizeLessThanOrEqualTo(256);

        // Serialized payload sent to CRM MUST contain primaryObservationKey and ZERO model confidence / score / weight
        ObjectMapper json = new ObjectMapper().findAndRegisterModules();
        String wireJson = json.writeValueAsString(titleProposal);
        assertThat(wireJson).contains("\"primaryObservationKey\":\"" + key1 + "\"");
        assertThat(wireJson).doesNotContain("confidence", "modelConfidence", "\"score\"", "\"weight\"");

        // Canonical key stability across tracking-query & fragment URL variants (cross-run CRM dedup)
        String canonicalFromTracking = EnrichmentAgentService.computePrimaryObservationKey(
                SubjectType.CONTACT, 42L, "title", "VP of Engineering",
                "https://acme.example/leadership?utm_source=google");
        String canonicalFromFragment = EnrichmentAgentService.computePrimaryObservationKey(
                SubjectType.CONTACT, 42L, "title", "  vp  of engineering ",
                "https://acme.example/leadership/#bio");
        assertThat(canonicalFromTracking).isEqualTo(canonicalFromFragment).isEqualTo(key1);

        // Outbound LLM prompt MUST NOT leak raw contact email or phone PII
        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        verify(llmAdapter, times(3)).generate(anyString(), promptCaptor.capture());
        assertThat(promptCaptor.getAllValues()).allSatisfy(prompt -> {
            assertThat(prompt).doesNotContain("ada.lovelace@acme.example");
            assertThat(prompt).doesNotContain("555-867-5309");
            assertThat(prompt).contains("Subject ref: CONTACT:42");
        });

        // Audit summary records deduplicated count and audit-only model confidence strictly inside ai-service
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> auditCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditLogger).logInvocation(eq(EnrichmentAgentService.AGENT_ID), eq(task.getId().toString()), auditCaptor.capture());
        assertThat(auditCaptor.getValue())
                .containsEntry("deduplicatedObservations", 3)
                .containsKey("auditOnlyModelConfidence");
    }

    private static AgentTask task(String kind, String subjectType, String subjectId, String payload, Integer budget) {
        AgentTask t = new AgentTask();
        t.setId(UUID.randomUUID());
        t.setTenantId(TENANT);
        t.setKind(kind);
        t.setSubjectType(subjectType);
        t.setSubjectId(subjectId);
        t.setPayload(payload);
        t.setBudget(budget);
        return t;
    }
}
