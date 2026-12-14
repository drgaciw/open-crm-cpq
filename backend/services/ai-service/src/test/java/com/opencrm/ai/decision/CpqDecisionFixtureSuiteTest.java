package com.opencrm.ai.decision;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.ai.decision.DecisionModels.CapabilityProfile;
import com.opencrm.ai.decision.DecisionModels.ChoiceResponse;
import com.opencrm.ai.decision.DecisionModels.ConfidenceSemantics;
import com.opencrm.ai.decision.DecisionModels.CreateRubricDraftCommand;
import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationRequest;
import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationResult;
import com.opencrm.ai.decision.DecisionModels.EvaluationRunAuditRow;
import com.opencrm.ai.decision.DecisionModels.EvaluationStatus;
import com.opencrm.ai.decision.DecisionModels.HardRule;
import com.opencrm.ai.decision.DecisionModels.MandatoryControlResult;
import com.opencrm.ai.decision.DecisionModels.ProviderKind;
import com.opencrm.ai.decision.DecisionModels.QuestionInput;
import com.opencrm.ai.decision.DecisionModels.QuestionKind;
import com.opencrm.ai.decision.DecisionModels.RawEvaluationPayload;
import com.opencrm.ai.decision.DecisionModels.RollbackRubricCommand;
import com.opencrm.ai.decision.DecisionModels.RubricDefinition;
import com.opencrm.ai.decision.DecisionModels.RubricLevel;
import com.opencrm.ai.decision.DecisionModels.RubricQuestion;
import com.opencrm.ai.decision.DecisionModels.RubricStatus;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;
import com.opencrm.ai.decision.DecisionModels.ScoreResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Constructor;
import java.lang.reflect.Parameter;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end offline CPQ Decision Fixture Suite (DRG-1069 / DRG-1070 / DRG-1071 — N1 through N3).
 *
 * <p>Exercises {@link DecisionController}, {@link DecisionRubricService}, {@link DecisionRubricValidator},
 * {@link DecisionEvaluationService}, {@link DecisionScoringEngine}, {@link RecordedJevEvaluatorAdapter}, and
 * {@link RecordedGeminiEvaluatorAdapter} together with ZERO live network calls and ZERO database dependency.</p>
 */
@Tag("unit")
@DisplayName("DRG-1069/1070/1071 Offline End-to-End Decision Fixture Suite (N1-N3)")
class CpqDecisionFixtureSuiteTest {

    private static final String TENANT_A = "tenant-cpq-a";
    private static final String AUTHOR = "oid-author-1";
    private static final String APPROVER = "oid-approver-2";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-12T18:00:00Z"), ZoneOffset.UTC);

    private InMemoryDecisionRubricRepository repository;
    private DecisionRubricService rubricService;
    private DecisionScoringEngine scoringEngine;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        repository = new InMemoryDecisionRubricRepository();
        rubricService = new DecisionRubricService(repository, new DecisionRubricValidator(), FIXED_CLOCK);
        scoringEngine = new DecisionScoringEngine();
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("N1.1..N1.3: full lifecycle DRAFT -> TESTED -> APPROVED (independent) -> ACTIVE -> tenant override rollback preserving hard rules")
    void fullRubricLifecycleAndTenantOverrideRollbackPreservingHardRules() throws Exception {
        MockMvc mvc = buildMvc(true, List.of(new RecordedJevEvaluatorAdapter(), new RecordedGeminiEvaluatorAdapter()));

        HardRule sharedFloor = new HardRule("RULE-MARGIN-FLOOR", "margin_pct >= 25.0", "Finance");
        RubricDefinition v1Def = new RubricDefinition(
                "cpq.deal.priority",
                "Deal priority rubric v1",
                List.of(scoreQuestion("fit", "0.6000", 5), scoreQuestion("margin", "0.4000", 5)),
                List.of(sharedFloor),
                Set.of("margin_pct", "segment"));
        CapabilityProfile profile = new CapabilityProfile(
                Set.of(ProviderKind.JEV, ProviderKind.GEMINI),
                Map.of(ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL,
                        ProviderKind.GEMINI, RecordedGeminiEvaluatorAdapter.DEFAULT_MODEL),
                10,
                4096);

        // 1. Author creates DRAFT v1
        authenticate(TENANT_A, AUTHOR);
        MvcResult createRes = mvc.perform(post(DecisionController.PATH + "/rubrics")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateRubricDraftCommand(v1Def, profile, null))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.versionNumber").value(1))
                .andExpect(jsonPath("$.data.packageDigestSha256").isNotEmpty())
                .andReturn();
        UUID v1Id = UUID.fromString(objectMapper.readTree(createRes.getResponse().getContentAsString())
                .path("data").path("id").asText());

        // 2. Mark TESTED
        mvc.perform(post(DecisionController.PATH + "/rubrics/{id}/test", v1Id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("TESTED"));

        // 3. Author self-approval MUST fail closed with 403 SELF_APPROVAL_FORBIDDEN
        mvc.perform(post(DecisionController.PATH + "/rubrics/{id}/approve", v1Id))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(DecisionRubricService.SELF_APPROVAL_FORBIDDEN));

        // 4. Independent approver approves -> APPROVED, then activate -> ACTIVE
        authenticate(TENANT_A, APPROVER);
        mvc.perform(post(DecisionController.PATH + "/rubrics/{id}/approve", v1Id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.approverId").value(APPROVER));

        mvc.perform(post(DecisionController.PATH + "/rubrics/{id}/activate", v1Id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        // 5. Tenant override relaxing shared hard rule MUST fail 422 SHARED_HARD_RULE_RELAXED while v1 stays ACTIVE
        authenticate(TENANT_A, AUTHOR);
        RubricDefinition weakenedOverride = new RubricDefinition(
                "cpq.deal.priority",
                "Weakened tenant override",
                List.of(scoreQuestion("fit", "0.5000", 5), scoreQuestion("margin", "0.5000", 5)),
                List.of(new HardRule("RULE-MARGIN-FLOOR", "margin_pct >= 10.0", "Finance")),
                Set.of("margin_pct", "segment"));
        mvc.perform(post(DecisionController.PATH + "/rubrics")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateRubricDraftCommand(weakenedOverride, profile, v1Id))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(DecisionRubricService.SHARED_HARD_RULE_RELAXED));
        assertThat(repository.findActive(TENANT_A, "cpq.deal.priority")).get()
                .extracting(rubricVersionRecord -> rubricVersionRecord.id()).isEqualTo(v1Id);

        // 6. Valid tenant override preserving shared hard rule + adding tenant rule -> v2 ACTIVE (v1 RETIRED)
        RubricDefinition validOverride = new RubricDefinition(
                "cpq.deal.priority",
                "Valid tenant override v2",
                List.of(scoreQuestion("fit", "0.5000", 5), scoreQuestion("margin", "0.5000", 5)),
                List.of(sharedFloor, new HardRule("RULE-TENANT-CAP", "discount_pct <= 20.0", "DealDesk")),
                Set.of("margin_pct", "segment"));
        MvcResult v2Res = mvc.perform(post(DecisionController.PATH + "/rubrics")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateRubricDraftCommand(validOverride, profile, v1Id))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.versionNumber").value(2))
                .andReturn();
        UUID v2Id = UUID.fromString(objectMapper.readTree(v2Res.getResponse().getContentAsString())
                .path("data").path("id").asText());

        mvc.perform(post(DecisionController.PATH + "/rubrics/{id}/test", v2Id)).andExpect(status().isOk());
        authenticate(TENANT_A, APPROVER);
        mvc.perform(post(DecisionController.PATH + "/rubrics/{id}/approve", v2Id)).andExpect(status().isOk());
        mvc.perform(post(DecisionController.PATH + "/rubrics/{id}/activate", v2Id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        // 7. Rollback to v1 reactivates v1, retires v2, and keeps all historical versions readable
        mvc.perform(post(DecisionController.PATH + "/rubrics/{rubricKey}/rollback", "cpq.deal.priority")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RollbackRubricCommand(1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionNumber").value(1))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        MvcResult listRes = mvc.perform(get(DecisionController.PATH + "/rubrics/{rubricKey}", "cpq.deal.priority"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode versions = objectMapper.readTree(listRes.getResponse().getContentAsString()).path("data");
        assertThat(versions).hasSize(2);
        assertThat(versions.get(0).path("versionNumber").asInt()).isEqualTo(2);
        assertThat(versions.get(0).path("status").asText()).isEqualTo("RETIRED");
        assertThat(versions.get(1).path("versionNumber").asInt()).isEqualTo(1);
        assertThat(versions.get(1).path("status").asText()).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("N1.4/N1.5: Jev 10-level vs Gemini 11-level score limits and Gemini 255/256 choice option limits")
    void enforcesProviderCapabilityLimitsForLevelsAndChoiceOptions() throws Exception {
        MockMvc mvc = buildMvc(true, List.of(new RecordedJevEvaluatorAdapter(), new RecordedGeminiEvaluatorAdapter()));
        authenticate(TENANT_A, AUTHOR);

        CapabilityProfile jointProfile = new CapabilityProfile(
                Set.of(ProviderKind.JEV, ProviderKind.GEMINI),
                Map.of(ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL,
                        ProviderKind.GEMINI, RecordedGeminiEvaluatorAdapter.DEFAULT_MODEL),
                10, 4096);
        CapabilityProfile geminiOnlyProfile = new CapabilityProfile(
                Set.of(ProviderKind.GEMINI),
                Map.of(ProviderKind.GEMINI, RecordedGeminiEvaluatorAdapter.DEFAULT_MODEL),
                10, 4096);

        // 11-level SCORE rejected for joint {JEV, GEMINI} (Jev max 10, never silently collapsed)
        RubricDefinition elevenLevel = new RubricDefinition(
                "cpq.scale.test", "11-level score",
                List.of(scoreQuestion("scale11", "1.0000", 11)), List.of(), Set.of("margin_pct"));
        mvc.perform(post(DecisionController.PATH + "/rubrics")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateRubricDraftCommand(elevenLevel, jointProfile, null))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(DecisionRubricService.RUBRIC_VALIDATION_FAILED))
                .andExpect(jsonPath("$.data[0].constraint").value("SCORE_LEVEL_LIMIT_EXCEEDED"));

        // Same 11-level SCORE accepted for GEMINI-only (Gemini max 11)
        mvc.perform(post(DecisionController.PATH + "/rubrics")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateRubricDraftCommand(elevenLevel, geminiOnlyProfile, null))))
                .andExpect(status().isCreated());

        // 10-level SCORE accepted for joint {JEV, GEMINI}
        RubricDefinition tenLevel = new RubricDefinition(
                "cpq.scale.joint", "10-level score",
                List.of(scoreQuestion("scale10", "1.0000", 10)), List.of(), Set.of("margin_pct"));
        mvc.perform(post(DecisionController.PATH + "/rubrics")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateRubricDraftCommand(tenLevel, jointProfile, null))))
                .andExpect(status().isCreated());

        // Gemini CHOICE: 255 options accepted, 256 options rejected
        RubricDefinition choice255 = new RubricDefinition(
                "cpq.choice.255", "255 options",
                List.of(choiceQuestion("route255", 255)), List.of(), Set.of("segment"));
        mvc.perform(post(DecisionController.PATH + "/rubrics")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateRubricDraftCommand(choice255, geminiOnlyProfile, null))))
                .andExpect(status().isCreated());

        RubricDefinition choice256 = new RubricDefinition(
                "cpq.choice.256", "256 options",
                List.of(choiceQuestion("route256", 256)), List.of(), Set.of("segment"));
        mvc.perform(post(DecisionController.PATH + "/rubrics")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateRubricDraftCommand(choice256, geminiOnlyProfile, null))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.data[0].constraint").value("CHOICE_OPTIONS_LIMIT_EXCEEDED"));
    }

    @Test
    @DisplayName("N2.1..N2.4: legend mismatch, probability-sum invalidation, unapproved fallback -> UNAVAILABLE, cross-scope batch refusal")
    void enforcesPayloadIntegrityNoUnapprovedFallbackAndCrossScopeBatchGuard() throws Exception {
        RubricVersionRecord jevRubric = activateRubric(
                "cpq.n2.guard",
                List.of(scoreQuestion("q1", "1.0000", 3)),
                Set.of(ProviderKind.JEV),
                Map.of(ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL),
                2,
                500);
        authenticate(TENANT_A, AUTHOR);

        // N2.1: reversed legend order -> INVALID (LEVEL_ORDER_MISMATCH)
        DecisionEvaluatorAdapter reversedLegend = stubAdapter(ProviderKind.JEV, (_, _) ->
                new RawEvaluationPayload(ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL, "resp-rev",
                        new BigDecimal("0.001000"), List.of(), List.of(),
                        List.of(new ScoreResponse("q1", List.of("L2", "L1", "L0"),
                                List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE),
                                new BigDecimal("100.00"), null, RecordedJevEvaluatorAdapter.DEFAULT_MODEL,
                                "resp-rev", new BigDecimal("0.001000")))));
        MockMvc mvcReversed = buildMvc(true, List.of(reversedLegend));
        mvcReversed.perform(post(DecisionController.PATH + "/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DecisionEvaluationRequest(
                                jevRubric.id(), "deal-100", "corr-n2-1", List.of(), List.of()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INVALID"))
                .andExpect(jsonPath("$.data.reasonCode").value(DecisionEvaluationService.LEVEL_ORDER_MISMATCH));

        // N2.2: invalid probability sum (0.80 != 1.00) -> INVALID with sanitized PII-free diagnostic
        DecisionEvaluatorAdapter badSum = stubAdapter(ProviderKind.JEV, (_, _) ->
                new RawEvaluationPayload(ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL, "resp-sum",
                        new BigDecimal("0.001000"), List.of(), List.of(),
                        List.of(new ScoreResponse("q1", List.of("L0", "L1", "L2"),
                                List.of(new BigDecimal("0.30"), new BigDecimal("0.20"), new BigDecimal("0.30")),
                                new BigDecimal("50.00"), null, RecordedJevEvaluatorAdapter.DEFAULT_MODEL,
                                "resp-sum", new BigDecimal("0.001000")))));
        MockMvc mvcBadSum = buildMvc(true, List.of(badSum));
        MvcResult badSumRes = mvcBadSum.perform(post(DecisionController.PATH + "/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DecisionEvaluationRequest(
                                jevRubric.id(), "deal-100", "corr-n2-2",
                                List.of(new QuestionInput("q1", "deal-100", "secret-contact@acme.example", 100)),
                                List.of()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INVALID"))
                .andExpect(jsonPath("$.data.sanitizedDiagnostics[0]").value(org.hamcrest.Matchers.containsString("INVALID_PROBABILITY_SUM")))
                .andReturn();
        assertThat(badSumRes.getResponse().getContentAsString()).doesNotContain("secret-contact@acme.example");

        // N2.3: permitted provider JEV fails -> MUST return UNAVAILABLE, NEVER fall back to unapproved GEMINI
        AtomicReference<Boolean> geminiCalled = new AtomicReference<>(false);
        DecisionEvaluatorAdapter failingJev = stubAdapter(ProviderKind.JEV, (_, _) -> {
            throw new IllegalStateException("jev timeout");
        });
        DecisionEvaluatorAdapter trackingGemini = stubAdapter(ProviderKind.GEMINI, (r, req) -> {
            geminiCalled.set(true);
            return new RecordedGeminiEvaluatorAdapter().evaluate(r, req);
        });
        MockMvc mvcFallbackGuard = buildMvc(true, List.of(failingJev, trackingGemini));
        mvcFallbackGuard.perform(post(DecisionController.PATH + "/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DecisionEvaluationRequest(
                                jevRubric.id(), "deal-100", "corr-n2-3", List.of(), List.of()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.data.reasonCode").value(DecisionEvaluationService.EVALUATOR_UNAVAILABLE))
                .andExpect(jsonPath("$.data.attemptCount").value(1));
        assertThat(geminiCalled.get()).isFalse();

        // N2.4: cross-scope batch refusal -> 422 CROSS_SCOPE_BATCH_FORBIDDEN before calling adapter
        MockMvc mvcCrossScope = buildMvc(true, List.of(new RecordedJevEvaluatorAdapter()));
        mvcCrossScope.perform(post(DecisionController.PATH + "/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DecisionEvaluationRequest(
                                jevRubric.id(), "deal-100", "corr-n2-4",
                                List.of(
                                        new QuestionInput("q1", "deal-100", "ctx-1", 100),
                                        new QuestionInput("q1", "deal-999", "ctx-2", 100)),
                                List.of()))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(DecisionEvaluationService.CROSS_SCOPE_BATCH_FORBIDDEN));
    }

    @Test
    @DisplayName("N3.1..N3.5: 71.5 worked example, [0.5,0,0.5] bimodal abstention, 100/100 mandatory control block, 0.20 NOUL Gemini 0.80 vs Jev 0.60, 0.50/0.50 Choice tie")
    void verifiesDeterministicScoringAbstentionMandatoryControlsAndSeparateConfidenceFields() throws Exception {
        authenticate(TENANT_A, AUTHOR);

        // N3.1: 71.5 worked example (0.50 * 80 + 0.30 * 75 + 0.20 * 45 = 40.0 + 22.5 + 9.0 = 71.5000)
        RubricVersionRecord workedRubric = activateRubric(
                "cpq.n3.worked715",
                List.of(
                        scoreQuestion("strategic_fit", "0.5000", 5),
                        scoreQuestion("margin_quality", "0.3000", 5),
                        scoreQuestion("delivery_readiness", "0.2000", 5)),
                Set.of(ProviderKind.JEV),
                Map.of(ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL),
                5, 2000);
        DecisionEvaluatorAdapter worked715Adapter = stubAdapter(ProviderKind.JEV, (_, _) ->
                new RawEvaluationPayload(ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL, "resp-715",
                        new BigDecimal("0.001000"), List.of(), List.of(),
                        List.of(
                                // 0.20*L0 + 0.80*L4 -> 100*(0.80*4)/4 = 80.0000
                                new ScoreResponse("strategic_fit", List.of("L0", "L1", "L2", "L3", "L4"),
                                        List.of(new BigDecimal("0.20"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("0.80")),
                                        new BigDecimal("80.00"), null, RecordedJevEvaluatorAdapter.DEFAULT_MODEL, "resp-715", new BigDecimal("0.001000")),
                                // 1.00*L3 -> 100*(3)/4 = 75.0000
                                new ScoreResponse("margin_quality", List.of("L0", "L1", "L2", "L3", "L4"),
                                        List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO),
                                        new BigDecimal("75.00"), null, RecordedJevEvaluatorAdapter.DEFAULT_MODEL, "resp-715", new BigDecimal("0.001000")),
                                // 0.20*L1 + 0.80*L2 -> 100*(0.20*1 + 0.80*2)/4 = 180/4 = 45.0000
                                new ScoreResponse("delivery_readiness", List.of("L0", "L1", "L2", "L3", "L4"),
                                        List.of(BigDecimal.ZERO, new BigDecimal("0.20"), new BigDecimal("0.80"), BigDecimal.ZERO, BigDecimal.ZERO),
                                        new BigDecimal("45.00"), null, RecordedJevEvaluatorAdapter.DEFAULT_MODEL, "resp-715", new BigDecimal("0.001000"))
                        )));
        MvcResult r715 = buildMvc(true, List.of(worked715Adapter)).perform(post(DecisionController.PATH + "/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DecisionEvaluationRequest(
                                workedRubric.id(), "deal-715", "corr-715", List.of(), List.of()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("EVALUATED"))
                .andReturn();
        DecisionEvaluationResult eval715 = objectMapper.treeToValue(
                objectMapper.readTree(r715.getResponse().getContentAsString()).path("data"),
                DecisionEvaluationResult.class);
        assertThat(eval715.weightedPriorityIndex()).isEqualByComparingTo("71.5000");
        assertThat(eval715.contributions()).hasSize(3);
        assertThat(eval715.contributions().get(0).weightedContribution()).isEqualByComparingTo("40.0000");
        assertThat(eval715.contributions().get(1).weightedContribution()).isEqualByComparingTo("22.5000");
        assertThat(eval715.contributions().get(2).weightedContribution()).isEqualByComparingTo("9.0000");

        // N3.2: [0.5, 0, 0.5] bimodal opposing extremes -> ABSTAINED
        RubricVersionRecord triRubric = activateRubric(
                "cpq.n3.bimodal",
                List.of(scoreQuestion("risk", "1.0000", 3)),
                Set.of(ProviderKind.JEV),
                Map.of(ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL),
                5, 2000);
        DecisionEvaluatorAdapter bimodalAdapter = stubAdapter(ProviderKind.JEV, (_, _) ->
                new RawEvaluationPayload(ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL, "resp-bimodal",
                        new BigDecimal("0.001000"), List.of(), List.of(),
                        List.of(new ScoreResponse("risk", List.of("L0", "L1", "L2"),
                                List.of(new BigDecimal("0.50"), BigDecimal.ZERO, new BigDecimal("0.50")),
                                new BigDecimal("50.00"), null, RecordedJevEvaluatorAdapter.DEFAULT_MODEL, "resp-bimodal", new BigDecimal("0.001000")))));
        buildMvc(true, List.of(bimodalAdapter)).perform(post(DecisionController.PATH + "/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DecisionEvaluationRequest(
                                triRubric.id(), "deal-bi", "corr-bi", List.of(), List.of()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ABSTAINED"))
                .andExpect(jsonPath("$.data.reasonCode").value(DecisionScoringEngine.BIMODAL_OPPOSING_EXTREMES))
                .andExpect(jsonPath("$.data.weightedPriorityIndex").doesNotExist());

        // N3.3: 100/100 score stays strictly 100.0000 while mandatory control blocks separately
        DecisionEvaluatorAdapter perfectScoreAdapter = stubAdapter(ProviderKind.JEV, (_, _) ->
                new RawEvaluationPayload(ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL, "resp-100",
                        new BigDecimal("0.001000"), List.of(), List.of(),
                        List.of(new ScoreResponse("risk", List.of("L0", "L1", "L2"),
                                List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE),
                                new BigDecimal("100.00"), null, RecordedJevEvaluatorAdapter.DEFAULT_MODEL, "resp-100", new BigDecimal("0.001000")))));
        MvcResult rBlocked = buildMvc(true, List.of(perfectScoreAdapter)).perform(post(DecisionController.PATH + "/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DecisionEvaluationRequest(
                                triRubric.id(), "deal-100", "corr-100", List.of(),
                                List.of(new MandatoryControlResult("CTRL-EXPORT", false, "Compliance", "Sanctions hold"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("EVALUATED"))
                .andExpect(jsonPath("$.data.blockedByMandatoryControl").value(true))
                .andExpect(jsonPath("$.data.reasonCode").value(DecisionScoringEngine.BLOCKED_BY_MANDATORY_CONTROL))
                .andReturn();
        DecisionEvaluationResult evalBlocked = objectMapper.treeToValue(
                objectMapper.readTree(rBlocked.getResponse().getContentAsString()).path("data"),
                DecisionEvaluationResult.class);
        assertThat(evalBlocked.weightedPriorityIndex()).isEqualByComparingTo("100.0000");
        assertThat(evalBlocked.failedMandatoryControls()).hasSize(1);

        // N3.4: NOUL p(Yes)=0.20 -> Recorded Gemini reports providerConfidence=0.80 (PROVIDER_REPORTED),
        //       Recorded Jev derives certainty=0.600000 (DERIVED); both recommend NO and store separate fields.
        RubricVersionRecord geminiNoulRubric = activateRubric(
                "cpq.n3.noul.gemini",
                List.of(new RubricQuestion("approve_fast_track", QuestionKind.NOUL, "Fast track?", null, true, null, null, List.of("margin_pct"))),
                Set.of(ProviderKind.GEMINI),
                Map.of(ProviderKind.GEMINI, RecordedGeminiEvaluatorAdapter.DEFAULT_MODEL),
                5, 2000);
        MvcResult rGem = buildMvc(true, List.of(new RecordedGeminiEvaluatorAdapter())).perform(post(DecisionController.PATH + "/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DecisionEvaluationRequest(
                                geminiNoulRubric.id(), "deal-noul-g", "corr-noul-g", List.of(), List.of()))))
                .andExpect(status().isOk())
                .andReturn();
        DecisionEvaluationResult gemResult = objectMapper.treeToValue(
                objectMapper.readTree(rGem.getResponse().getContentAsString()).path("data"),
                DecisionEvaluationResult.class);
        assertThat(gemResult.noulAssessments()).hasSize(1);
        assertThat(gemResult.noulAssessments().get(0).probabilityOfYes()).isEqualByComparingTo("0.200000");
        assertThat(gemResult.noulAssessments().get(0).providerConfidence()).isEqualByComparingTo("0.800000");
        assertThat(gemResult.noulAssessments().get(0).derivedCertainty()).isNull();
        assertThat(gemResult.noulAssessments().get(0).confidenceSemantics()).isEqualTo(ConfidenceSemantics.PROVIDER_REPORTED);
        assertThat(gemResult.noulAssessments().get(0).recommended()).isFalse();
        assertThat(gemResult.noulAssessments().get(0).outcome()).isEqualTo("NO");

        RubricVersionRecord jevNoulRubric = activateRubric(
                "cpq.n3.noul.jev",
                List.of(new RubricQuestion("approve_fast_track", QuestionKind.NOUL, "Fast track?", null, true, null, null, List.of("margin_pct"))),
                Set.of(ProviderKind.JEV),
                Map.of(ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL),
                5, 2000);
        MvcResult rJev = buildMvc(true, List.of(new RecordedJevEvaluatorAdapter())).perform(post(DecisionController.PATH + "/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DecisionEvaluationRequest(
                                jevNoulRubric.id(), "deal-noul-j", "corr-noul-j", List.of(), List.of()))))
                .andExpect(status().isOk())
                .andReturn();
        DecisionEvaluationResult jevResult = objectMapper.treeToValue(
                objectMapper.readTree(rJev.getResponse().getContentAsString()).path("data"),
                DecisionEvaluationResult.class);
        assertThat(jevResult.noulAssessments()).hasSize(1);
        assertThat(jevResult.noulAssessments().get(0).probabilityOfYes()).isEqualByComparingTo("0.200000");
        assertThat(jevResult.noulAssessments().get(0).providerConfidence()).isNull();
        assertThat(jevResult.noulAssessments().get(0).derivedCertainty()).isEqualByComparingTo("0.600000");
        assertThat(jevResult.noulAssessments().get(0).confidenceSemantics()).isEqualTo(ConfidenceSemantics.DERIVED);
        assertThat(jevResult.noulAssessments().get(0).recommended()).isFalse();
        assertThat(jevResult.noulAssessments().get(0).outcome()).isEqualTo("NO");

        // Verify audit trail rows persisted separate probabilityOfYes, providerConfidence, derivedCertainty
        EvaluationRunAuditRow lastAudit = repository.auditRows.get(repository.auditRows.size() - 1);
        assertThat(lastAudit.probabilityOfYes()).isEqualByComparingTo("0.200000");
        assertThat(lastAudit.providerConfidence()).isNull();
        assertThat(lastAudit.derivedCertainty()).isEqualByComparingTo("0.600000");
        assertThat(lastAudit.confidenceSemantics()).isEqualTo(ConfidenceSemantics.DERIVED);

        // N3.5: 0.50/0.50 Choice tie -> ABSTAINED preserving providerReportedKey as evidence only
        RubricVersionRecord choiceRubric = activateRubric(
                "cpq.n3.choice.tie",
                List.of(choiceQuestion("route_lane", 2)),
                Set.of(ProviderKind.JEV),
                Map.of(ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL),
                5, 2000);
        DecisionEvaluatorAdapter tieAdapter = stubAdapter(ProviderKind.JEV, (_, _) ->
                new RawEvaluationPayload(ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL, "resp-tie",
                        new BigDecimal("0.001000"),
                        List.of(new ChoiceResponse("route_lane", "OPT-0",
                                Map.of("OPT-0", new BigDecimal("0.50"), "OPT-1", new BigDecimal("0.50")),
                                null, RecordedJevEvaluatorAdapter.DEFAULT_MODEL, "resp-tie", new BigDecimal("0.001000"))),
                        List.of(), List.of()));
        MvcResult rTie = buildMvc(true, List.of(tieAdapter)).perform(post(DecisionController.PATH + "/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DecisionEvaluationRequest(
                                choiceRubric.id(), "deal-tie", "corr-tie", List.of(), List.of()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ABSTAINED"))
                .andExpect(jsonPath("$.data.reasonCode").value(DecisionScoringEngine.CHOICE_PROBABILITY_TIE))
                .andReturn();
        DecisionEvaluationResult tieResult = objectMapper.treeToValue(
                objectMapper.readTree(rTie.getResponse().getContentAsString()).path("data"),
                DecisionEvaluationResult.class);
        assertThat(tieResult.choiceAssessments()).hasSize(1);
        assertThat(tieResult.choiceAssessments().get(0).status()).isEqualTo(EvaluationStatus.ABSTAINED);
        assertThat(tieResult.choiceAssessments().get(0).recommendedOption()).isNull();
        assertThat(tieResult.choiceAssessments().get(0).providerReportedKey()).isEqualTo("OPT-0");
    }

    @Test
    @DisplayName("ADR-015 Hold: opencrm.jev.decision-service.enabled defaults to false and fails closed with HTTP 403 DECISION_SERVICE_DISABLED")
    void failsClosedWhenDecisionServiceFlagIsDisabledByDefault() throws Exception {
        // Verify constructor @Value default expression is strictly false
        Constructor<?> ctor = DecisionController.class.getConstructors()[0];
        Parameter flagParam = ctor.getParameters()[2];
        Value valueAnn = flagParam.getAnnotation(Value.class);
        assertThat(valueAnn).isNotNull();
        assertThat(valueAnn.value()).isEqualTo("${opencrm.jev.decision-service.enabled:false}");

        // Verify application.yml keeps the flag off (never flipped to true)
        Path appYml = Path.of("src/main/resources/application.yml");
        if (Files.exists(appYml)) {
            String yml = Files.readString(appYml);
            assertThat(yml).doesNotContain("decision-service:\n      enabled: true");
        }

        MockMvc disabledMvc = buildMvc(false, List.of(new RecordedJevEvaluatorAdapter()));
        authenticate(TENANT_A, AUTHOR);

        disabledMvc.perform(get(DecisionController.PATH + "/rubrics/cpq.any"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value(DecisionController.DECISION_SERVICE_DISABLED));

        disabledMvc.perform(post(DecisionController.PATH + "/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DecisionEvaluationRequest(
                                UUID.randomUUID(), "deal-1", "corr-disabled", List.of(), List.of()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value(DecisionController.DECISION_SERVICE_DISABLED));

        assertThat(repository.auditRows).isEmpty();
    }

    private MockMvc buildMvc(boolean enabled, List<DecisionEvaluatorAdapter> adapters) {
        DecisionEvaluationService evalService = new DecisionEvaluationService(
                repository, scoringEngine, adapters, FIXED_CLOCK);
        DecisionController controller = new DecisionController(rubricService, evalService, enabled);
        return MockMvcBuilders.standaloneSetup(controller).build();
    }

    private RubricVersionRecord activateRubric(
            String rubricKey,
            List<RubricQuestion> questions,
            Set<ProviderKind> providers,
            Map<ProviderKind, String> pinnedModels,
            int maxBatchQuestions,
            int maxTokenBudget) {
        RubricDefinition def = new RubricDefinition(
                rubricKey, "Fixture rubric " + rubricKey, questions, List.of(), Set.of("margin_pct", "segment"));
        CapabilityProfile profile = new CapabilityProfile(providers, pinnedModels, maxBatchQuestions, maxTokenBudget);
        RubricVersionRecord draft = rubricService.createDraft(TENANT_A, AUTHOR, def, profile, null);
        rubricService.markTested(TENANT_A, draft.id());
        rubricService.approve(TENANT_A, draft.id(), APPROVER);
        return rubricService.activate(TENANT_A, draft.id());
    }

    private static RubricQuestion scoreQuestion(String id, String weight, int levelCount) {
        List<RubricLevel> levels = new ArrayList<>();
        for (int i = 0; i < levelCount; i++) {
            levels.add(new RubricLevel("L" + i, "Level " + i));
        }
        return new RubricQuestion(id, QuestionKind.SCORE, "Score " + id,
                new BigDecimal(weight), true, levels, null, List.of("margin_pct"));
    }

    private static RubricQuestion choiceQuestion(String id, int optionCount) {
        List<String> options = new ArrayList<>(optionCount);
        for (int i = 0; i < optionCount; i++) {
            options.add("OPT-" + i);
        }
        return new RubricQuestion(id, QuestionKind.CHOICE, "Choose " + id,
                null, true, null, options, List.of("segment"));
    }

    private static DecisionEvaluatorAdapter stubAdapter(
            ProviderKind provider,
            java.util.function.BiFunction<RubricVersionRecord, DecisionEvaluationRequest, RawEvaluationPayload> fn) {
        return new DecisionEvaluatorAdapter() {
            @Override
            public ProviderKind provider() {
                return provider;
            }

            @Override
            public RawEvaluationPayload evaluate(RubricVersionRecord rubric, DecisionEvaluationRequest request) {
                return fn.apply(rubric, request);
            }
        };
    }

    private static void authenticate(String tenantId, String actorId) {
        Jwt jwt = Jwt.withTokenValue("offline-fixture-jwt")
                .header("alg", "none")
                .claim("oid", actorId)
                .claim("tid", tenantId)
                .claim("roles", List.of("Admin"))
                .issuedAt(FIXED_CLOCK.instant())
                .expiresAt(FIXED_CLOCK.instant().plusSeconds(3600))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_Admin")), actorId));
    }

    /** In-memory test double for {@link DecisionRubricRepository} requiring zero DB/Docker. */
    private static final class InMemoryDecisionRubricRepository extends DecisionRubricRepository {

        private final Map<UUID, RubricVersionRecord> versions = new LinkedHashMap<>();
        private final List<EvaluationRunAuditRow> auditRows = new ArrayList<>();

        InMemoryDecisionRubricRepository() {
            super(null);
        }

        @Override
        public int nextVersionNumber(String tenantId, String rubricKey) {
            return versions.values().stream()
                    .filter(v -> v.tenantId().equals(tenantId) && v.rubricKey().equals(rubricKey))
                    .mapToInt(rubricVersionRecord -> rubricVersionRecord.versionNumber())
                    .max()
                    .orElse(0) + 1;
        }

        @Override
        public void insertVersion(RubricVersionRecord record) {
            versions.put(record.id(), record);
        }

        @Override
        public void updateVersion(RubricVersionRecord record) {
            versions.put(record.id(), record);
        }

        @Override
        public Optional<RubricVersionRecord> findById(String tenantId, UUID id) {
            RubricVersionRecord rec = versions.get(id);
            return rec != null && rec.tenantId().equals(tenantId) ? Optional.of(rec) : Optional.empty();
        }

        @Override
        public Optional<RubricVersionRecord> findByKeyAndVersion(String tenantId, String rubricKey, int versionNumber) {
            return versions.values().stream()
                    .filter(v -> v.tenantId().equals(tenantId)
                            && v.rubricKey().equals(rubricKey)
                            && v.versionNumber() == versionNumber)
                    .findFirst();
        }

        @Override
        public Optional<RubricVersionRecord> findActive(String tenantId, String rubricKey) {
            return versions.values().stream()
                    .filter(v -> v.tenantId().equals(tenantId)
                            && v.rubricKey().equals(rubricKey)
                            && v.status() == RubricStatus.ACTIVE)
                    .findFirst();
        }

        @Override
        public List<RubricVersionRecord> listVersions(String tenantId, String rubricKey) {
            return versions.values().stream()
                    .filter(v -> v.tenantId().equals(tenantId) && v.rubricKey().equals(rubricKey))
                    .sorted(Comparator.comparingInt((RubricVersionRecord rubricVersionRecord) -> rubricVersionRecord.versionNumber()).reversed())
                    .toList();
        }

        @Override
        public void appendEvaluationRun(EvaluationRunAuditRow row) {
            auditRows.add(row);
        }
    }
}
