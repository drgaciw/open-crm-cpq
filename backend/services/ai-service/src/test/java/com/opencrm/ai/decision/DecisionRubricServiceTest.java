package com.opencrm.ai.decision;

import com.opencrm.ai.decision.DecisionModels.CapabilityProfile;
import com.opencrm.ai.decision.DecisionModels.HardRule;
import com.opencrm.ai.decision.DecisionModels.ProviderKind;
import com.opencrm.ai.decision.DecisionModels.QuestionKind;
import com.opencrm.ai.decision.DecisionModels.RubricDefinition;
import com.opencrm.ai.decision.DecisionModels.RubricLevel;
import com.opencrm.ai.decision.DecisionModels.RubricQuestion;
import com.opencrm.ai.decision.DecisionModels.RubricStatus;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;
import com.opencrm.ai.decision.DecisionModels.ValidationError;
import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
@DisplayName("DRG-1069 N1.1..N1.5 DecisionRubricService & DecisionRubricValidator")
class DecisionRubricServiceTest {

    private static final String TENANT_A = "tenant-a";
    private static final String AUTHOR = "oid-author-1";
    private static final String APPROVER = "oid-approver-2";
    private static final Instant NOW = Instant.parse("2026-10-15T12:00:00Z");

    @Mock
    private DecisionRubricRepository repository;

    private DecisionRubricValidator validator;
    private DecisionRubricService service;
    private final Map<UUID, RubricVersionRecord> store = new HashMap<>();

    @BeforeEach
    void setUp() {
        store.clear();
        validator = new DecisionRubricValidator();
        service = new DecisionRubricService(repository, validator, Clock.fixed(NOW, ZoneOffset.UTC));

        lenient().doAnswer(inv -> {
            RubricVersionRecord rec = inv.getArgument(0);
            store.put(rec.id(), rec);
            return null;
        }).when(repository).insertVersion(any());

        lenient().doAnswer(inv -> {
            RubricVersionRecord rec = inv.getArgument(0);
            store.put(rec.id(), rec);
            return null;
        }).when(repository).updateVersion(any());

        lenient().when(repository.findById(anyString(), any(UUID.class))).thenAnswer(inv -> {
            String t = inv.getArgument(0);
            UUID id = inv.getArgument(1);
            RubricVersionRecord rec = store.get(id);
            return rec != null && t.equals(rec.tenantId()) ? Optional.of(rec) : Optional.empty();
        });

        lenient().when(repository.findActive(anyString(), anyString())).thenAnswer(inv -> {
            String t = inv.getArgument(0);
            String k = inv.getArgument(1);
            return store.values().stream()
                    .filter(r -> t.equals(r.tenantId()) && k.equals(r.rubricKey()) && r.status() == RubricStatus.ACTIVE)
                    .findFirst();
        });

        lenient().when(repository.findByKeyAndVersion(anyString(), anyString(), any(Integer.class))).thenAnswer(inv -> {
            String t = inv.getArgument(0);
            String k = inv.getArgument(1);
            int ver = inv.getArgument(2);
            return store.values().stream()
                    .filter(r -> t.equals(r.tenantId()) && k.equals(r.rubricKey()) && r.versionNumber() == ver)
                    .findFirst();
        });

        lenient().when(repository.nextVersionNumber(anyString(), anyString())).thenAnswer(inv -> {
            String t = inv.getArgument(0);
            String k = inv.getArgument(1);
            return store.values().stream()
                    .filter(r -> t.equals(r.tenantId()) && k.equals(r.rubricKey()))
                    .mapToInt(RubricVersionRecord::versionNumber)
                    .max().orElse(0) + 1;
        });
    }

    @Test
    @DisplayName("N1.1: returns ALL invalid field errors in one pass without modifying any active version")
    void n1_1_collectsAllValidationErrorsWithoutMutatingActiveVersion() {
        String key65 = "q".repeat(65);
        RubricDefinition invalid = new RubricDefinition(
                "deal-priority",
                "Broken rubric",
                List.of(
                        new RubricQuestion("dup-q", QuestionKind.SCORE, "Score 1", new BigDecimal("0.60"), true,
                                List.of(
                                        new RubricLevel("L1", "Low"),
                                        new RubricLevel("L1", "Duplicate anchor"),
                                        new RubricLevel("L3", "   ")),
                                null, List.of("unapproved.feature")),
                        new RubricQuestion("dup-q", QuestionKind.SCORE, "Score 2", new BigDecimal("0.50"), true,
                                List.of(new RubricLevel("A", "Low"), new RubricLevel("B", "High")),
                                null, List.of()),
                        new RubricQuestion(key65, QuestionKind.NOUL, "Long key", null, false, null, null, List.of())),
                List.of(),
                Set.of("approved.feature"));

        assertThatThrownBy(() -> service.createDraft(TENANT_A, AUTHOR, invalid, jevAndGeminiProfile(), null))
                .isInstanceOf(DecisionValidationException.class)
                .satisfies(ex -> {
                    DecisionValidationException dve = (DecisionValidationException) ex;
                    assertThat(dve.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(dve.getErrors()).extracting(ValidationError::constraint)
                            .contains("DUPLICATE_LEVEL_ANCHOR", "BLANK_RUBRIC_LEVEL", "UNAPPROVED_FEATURE_REFERENCE",
                                    "DUPLICATE_QUESTION_ID", "QUESTION_KEY_TOO_LONG", "WEIGHT_SUM_INVALID");
                });
        verify(repository, never()).insertVersion(any());
        verify(repository, never()).updateVersion(any());
    }

    @Test
    @DisplayName("N1.2: enforces independent approval, invalidates approval on post-approval edit with new SHA-256 digest, and locks ACTIVE")
    void n1_2_independentApprovalDigestInvalidationAndImmutability() {
        RubricVersionRecord draft = service.createDraft(
                TENANT_A, AUTHOR, validThreeCriterionRubric("deal-priority", new BigDecimal("0.40"), new BigDecimal("0.35"), new BigDecimal("0.25")),
                jevAndGeminiProfile(), null);
        assertThat(draft.status()).isEqualTo(RubricStatus.DRAFT);
        assertThat(draft.packageDigestSha256()).matches("^[0-9a-f]{64}$");

        RubricVersionRecord tested = service.markTested(TENANT_A, draft.id());
        assertThat(tested.status()).isEqualTo(RubricStatus.TESTED);

        // Self-approval refused 403
        assertThatThrownBy(() -> service.approve(TENANT_A, tested.id(), AUTHOR))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.FORBIDDEN, DecisionRubricService.SELF_APPROVAL_FORBIDDEN);

        // Independent approver succeeds
        RubricVersionRecord approved = service.approve(TENANT_A, tested.id(), APPROVER);
        assertThat(approved.status()).isEqualTo(RubricStatus.APPROVED);
        assertThat(approved.approverId()).isEqualTo(APPROVER);
        String originalDigest = approved.packageDigestSha256();

        // Editing a weight after approval invalidates approval & computes a new SHA-256 package digest
        RubricDefinition editedDef = validThreeCriterionRubric(
                "deal-priority", new BigDecimal("0.50"), new BigDecimal("0.25"), new BigDecimal("0.25"));
        RubricVersionRecord resetToDraft = service.amendUnactivatedVersion(
                TENANT_A, approved.id(), AUTHOR, editedDef, jevAndGeminiProfile());
        assertThat(resetToDraft.status()).isEqualTo(RubricStatus.DRAFT);
        assertThat(resetToDraft.approverId()).isNull();
        assertThat(resetToDraft.approvedAt()).isNull();
        assertThat(resetToDraft.packageDigestSha256()).isNotEqualTo(originalDigest);

        // Cannot activate without re-testing and re-approving
        assertThatThrownBy(() -> service.activate(TENANT_A, resetToDraft.id()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(DecisionRubricService.INVALID_LIFECYCLE_TRANSITION);

        // Re-test, re-approve independently, activate -> ACTIVE becomes immutable
        service.markTested(TENANT_A, resetToDraft.id());
        service.approve(TENANT_A, resetToDraft.id(), APPROVER);
        RubricVersionRecord active = service.activate(TENANT_A, resetToDraft.id());
        assertThat(active.status()).isEqualTo(RubricStatus.ACTIVE);

        assertThatThrownBy(() -> service.amendUnactivatedVersion(
                TENANT_A, active.id(), AUTHOR, editedDef, jevAndGeminiProfile()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(DecisionRubricService.IMMUTABLE_VERSION);
    }

    @Test
    @DisplayName("N1.3: tenant override cannot relax shared hard rules; rollback reactivates previous version while preserving history")
    void n1_3_tenantHardRulePreservationAndRollback() {
        List<HardRule> sharedRules = List.of(new HardRule("HR-MARGIN", "margin >= 0.25", "DealDesk"));
        RubricDefinition v1Def = new RubricDefinition(
                "deal-priority", "v1",
                List.of(new RubricQuestion("q1", QuestionKind.SCORE, "Fit", BigDecimal.ONE, true,
                        levels(5), null, List.of())),
                sharedRules, Set.of());

        RubricVersionRecord v1 = service.createDraft(TENANT_A, AUTHOR, v1Def, jevAndGeminiProfile(), null);
        service.markTested(TENANT_A, v1.id());
        service.approve(TENANT_A, v1.id(), APPROVER);
        service.activate(TENANT_A, v1.id());

        // Attempting to relax shared hard rule fails closed
        RubricDefinition weakenedOverride = new RubricDefinition(
                "deal-priority", "weakened",
                v1Def.questions(),
                List.of(new HardRule("HR-MARGIN", "margin >= 0.10", "DealDesk")),
                Set.of());
        assertThatThrownBy(() -> service.createDraft(TENANT_A, AUTHOR, weakenedOverride, jevAndGeminiProfile(), v1.id()))
                .isInstanceOf(DecisionValidationException.class)
                .extracting("errorCode").isEqualTo(DecisionRubricService.SHARED_HARD_RULE_RELAXED);

        // Valid v2 preserving shared hard rules activates and retires v1
        RubricDefinition v2Def = new RubricDefinition(
                "deal-priority", "v2", v1Def.questions(), sharedRules, Set.of());
        RubricVersionRecord v2 = service.createDraft(TENANT_A, AUTHOR, v2Def, jevAndGeminiProfile(), v1.id());
        service.markTested(TENANT_A, v2.id());
        service.approve(TENANT_A, v2.id(), APPROVER);
        service.activate(TENANT_A, v2.id());
        assertThat(store.get(v1.id()).status()).isEqualTo(RubricStatus.RETIRED);
        assertThat(store.get(v2.id()).status()).isEqualTo(RubricStatus.ACTIVE);

        // Rollback reactivates v1 and retires v2 while keeping both versions readable
        RubricVersionRecord rolledBack = service.rollback(TENANT_A, "deal-priority", 1);
        assertThat(rolledBack.id()).isEqualTo(v1.id());
        assertThat(rolledBack.status()).isEqualTo(RubricStatus.ACTIVE);
        assertThat(store.get(v2.id()).status()).isEqualTo(RubricStatus.RETIRED);
        assertThat(service.getVersion(TENANT_A, v2.id()).versionNumber()).isEqualTo(2);
    }

    @Test
    @DisplayName("N1.4 & N1.5: 11 score levels allowed Gemini-only, rejected on joint Jev+Gemini; Gemini Choice allows 255 and rejects 256")
    void n1_4_and_n1_5_providerCapabilityValidation() {
        RubricDefinition elevenLevels = new RubricDefinition(
                "eleven-scale", "11 levels",
                List.of(new RubricQuestion("score-11", QuestionKind.SCORE, "Scale 0..10", BigDecimal.ONE, true,
                        levels(11), null, List.of())),
                List.of(), Set.of());

        CapabilityProfile geminiOnly = new CapabilityProfile(
                Set.of(ProviderKind.GEMINI), Map.of(ProviderKind.GEMINI, RecordedGeminiEvaluatorAdapter.DEFAULT_MODEL), 20, 8000);

        // Gemini-only allows 11 score levels
        assertThat(validator.validate(elevenLevels, geminiOnly)).isEmpty();

        // Joint Jev+Gemini rejects 11 score levels locally without silently collapsing
        List<ValidationError> jointErrors = validator.validate(elevenLevels, jevAndGeminiProfile());
        assertThat(jointErrors).singleElement().satisfies(err -> {
            assertThat(err.questionId()).isEqualTo("score-11");
            assertThat(err.constraint()).isEqualTo("SCORE_LEVEL_LIMIT_EXCEEDED");
        });

        // Gemini Choice: 255 options PASS, 256 options FAIL with questionId + constraint
        List<String> opts255 = IntStream.range(0, 255).mapToObj(i -> "OPT_" + i).toList();
        List<String> opts256 = IntStream.range(0, 256).mapToObj(i -> "OPT_" + i).toList();

        RubricDefinition choice255 = new RubricDefinition("choice-255", "255 options",
                List.of(new RubricQuestion("q-choice", QuestionKind.CHOICE, "Pick", null, true, null, opts255, List.of())),
                List.of(), Set.of());
        assertThat(validator.validate(choice255, geminiOnly)).isEmpty();

        RubricDefinition choice256 = new RubricDefinition("choice-256", "256 options",
                List.of(new RubricQuestion("q-choice-256", QuestionKind.CHOICE, "Pick", null, true, null, opts256, List.of())),
                List.of(), Set.of());
        assertThat(validator.validate(choice256, geminiOnly)).singleElement().satisfies(err -> {
            assertThat(err.questionId()).isEqualTo("q-choice-256");
            assertThat(err.constraint()).isEqualTo("CHOICE_OPTIONS_LIMIT_EXCEEDED");
        });
    }

    private static CapabilityProfile jevAndGeminiProfile() {
        return new CapabilityProfile(
                Set.of(ProviderKind.JEV, ProviderKind.GEMINI),
                Map.of(
                        ProviderKind.JEV, RecordedJevEvaluatorAdapter.DEFAULT_MODEL,
                        ProviderKind.GEMINI, RecordedGeminiEvaluatorAdapter.DEFAULT_MODEL),
                20, 8000);
    }

    private static List<RubricLevel> levels(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> new RubricLevel("L" + i, "Level " + i))
                .toList();
    }

    private static RubricDefinition validThreeCriterionRubric(String key, BigDecimal w1, BigDecimal w2, BigDecimal w3) {
        return new RubricDefinition(
                key, "Deal Priority",
                List.of(
                        new RubricQuestion("c1", QuestionKind.SCORE, "Strategic Fit", w1, true, levels(5), null, List.of()),
                        new RubricQuestion("c2", QuestionKind.SCORE, "Margin Quality", w2, true, levels(5), null, List.of()),
                        new RubricQuestion("c3", QuestionKind.SCORE, "Close Velocity", w3, true, levels(5), null, List.of())),
                List.of(), Set.of());
    }
}
