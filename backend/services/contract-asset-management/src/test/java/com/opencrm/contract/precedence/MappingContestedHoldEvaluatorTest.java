package com.opencrm.contract.precedence;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.precedence.MappingContestedHoldEvaluator.HoldEvaluationOutcome;
import com.opencrm.contract.precedence.MappingContestedHoldEvaluator.LineMappingEvaluationInput;
import com.opencrm.contract.precedence.MappingContestedHoldEvaluator.MappingLineAction;
import com.opencrm.contract.precedence.MappingContestedHoldEvaluator.TransitionCheckResult;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for DRG-599 {@link MappingContestedHoldEvaluator}.
 */
@Tag("unit")
class MappingContestedHoldEvaluatorTest {

    private final MappingContestedHoldEvaluator evaluator = new MappingContestedHoldEvaluator();

    @ParameterizedTest
    @EnumSource(value = AmendmentDocumentStatus.class, names = {"DRAFT", "IN_REVIEW", "APPROVED", "OUT_FOR_SIGNATURE"})
    void contestedMappingThrows409MappingContestedForOpenDocuments(AmendmentDocumentStatus status) {
        AmendmentDocument doc = sampleDocument(status);
        LineMappingEvaluationInput input = new LineMappingEvaluationInput(
                MappingLineAction.UPGRADE, "SKU-PRO", "SKU-ENT", 1,
                new TransitionCheckResult(false, 1, "CONTESTED", "MAPPING_HOLD", false, "MAPPING_CONTESTED"));

        assertThatThrownBy(() -> evaluator.evaluate(doc, input))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(MappingContestedHoldEvaluator.MAPPING_CONTESTED);
                });
        // Document status and commercial envelope stay untouched
        assertThat(doc.getStatus()).isEqualTo(status);
        assertThat(doc.getTcvDelta()).isEqualByComparingTo("12000.0000");
    }

    @Test
    void executedEnvelopeIsNeverMutatedWhenContestedHoldFires() {
        AmendmentDocument executed = sampleDocument(AmendmentDocumentStatus.EXECUTED);
        LineMappingEvaluationInput input = new LineMappingEvaluationInput(
                MappingLineAction.SWAP, "SKU-OLD", "SKU-NEW", 2,
                new TransitionCheckResult(false, 2, "CONTESTED", "MAPPING_HOLD", false, "MAPPING_CONTESTED"));

        assertThatThrownBy(() -> evaluator.evaluate(executed, input))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(MappingContestedHoldEvaluator.MAPPING_CONTESTED);
                });
        assertThat(executed.getStatus()).isEqualTo(AmendmentDocumentStatus.EXECUTED);
        assertThat(executed.getContentDigest()).isEqualTo("digest-abc");
        assertThat(executed.getTcvDelta()).isEqualByComparingTo("12000.0000");
    }

    @Test
    void alreadyAppliedEnvelopeIsNeverMutatedAndReturnsHoldInspection() {
        AmendmentDocument applied = sampleDocument(AmendmentDocumentStatus.APPLIED);
        LineMappingEvaluationInput input = new LineMappingEvaluationInput(
                MappingLineAction.SWAP, "SKU-OLD", "SKU-NEW", 2,
                new TransitionCheckResult(false, 2, "CONTESTED", "MAPPING_HOLD", false, "MAPPING_CONTESTED"));

        HoldEvaluationOutcome outcome = evaluator.evaluate(applied, input);
        assertThat(outcome.held()).isTrue();
        assertThat(outcome.applyAllowed()).isFalse();
        assertThat(outcome.holdState()).isEqualTo("MAPPING_HOLD");
        assertThat(applied.getStatus()).isEqualTo(AmendmentDocumentStatus.APPLIED);
    }

    @Test
    void sameSkuUpdateAndAddWithoutSourceNeedNoMapping() {
        AmendmentDocument draft = sampleDocument(AmendmentDocumentStatus.DRAFT);

        HoldEvaluationOutcome sameSku = evaluator.evaluate(draft, new LineMappingEvaluationInput(
                MappingLineAction.UPDATE, "SKU-PRO", "SKU-PRO", null, null));
        assertThat(sameSku.mappingRequired()).isFalse();
        assertThat(sameSku.held()).isFalse();
        assertThat(sameSku.applyAllowed()).isTrue();
        assertThat(sameSku.holdState()).isEqualTo("NONE");

        HoldEvaluationOutcome addNoSource = evaluator.evaluate(draft, new LineMappingEvaluationInput(
                MappingLineAction.ADD, null, "SKU-ADDON", null, null));
        assertThat(addNoSource.mappingRequired()).isFalse();
        assertThat(addNoSource.held()).isFalse();
        assertThat(addNoSource.applyAllowed()).isTrue();
    }

    @Test
    void pinnedVersionClearsOnlyWhenProductResolvesThatExactVersion() {
        AmendmentDocument doc = sampleDocument(AmendmentDocumentStatus.IN_REVIEW);

        // Wrong version resolved -> still blocked 409 MAPPING_CONTESTED
        LineMappingEvaluationInput wrongVersion = new LineMappingEvaluationInput(
                MappingLineAction.UPGRADE, "SKU-PRO", "SKU-ENT", 1,
                new TransitionCheckResult(true, 2, "RESOLVED", "NONE", true, null));
        assertThatThrownBy(() -> evaluator.evaluate(doc, wrongVersion))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(MappingContestedHoldEvaluator.MAPPING_CONTESTED));

        // Exact pinned version resolved -> clears cleanly
        LineMappingEvaluationInput resolvedPin = new LineMappingEvaluationInput(
                MappingLineAction.UPGRADE, "SKU-PRO", "SKU-ENT", 1,
                new TransitionCheckResult(true, 1, "RESOLVED", "NONE", true, null));
        HoldEvaluationOutcome cleared = evaluator.evaluate(doc, resolvedPin);
        assertThat(cleared.mappingRequired()).isTrue();
        assertThat(cleared.held()).isFalse();
        assertThat(cleared.applyAllowed()).isTrue();
        assertThat(cleared.holdState()).isEqualTo("NONE");
        assertThat(cleared.resolvedRelationshipVersion()).isEqualTo(1);
    }

    private static AmendmentDocument sampleDocument(AmendmentDocumentStatus status) {
        return AmendmentDocument.builder()
                .id(UUID.randomUUID())
                .status(status)
                .tcvDelta(new BigDecimal("12000.0000"))
                .contentDigest("digest-abc")
                .build();
    }
}
