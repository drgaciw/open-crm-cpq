package com.opencrm.quote.continuation;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.AmendmentApplyResult;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.AmendmentLineMapping;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.ContinuationRelationshipDecision;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.DisputeHistoryEventType;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.DisputeHistoryRecord;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.MappingStatus;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.PreviewLineMappingInput;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.RelationshipDecisionType;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.RelationshipEdge;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.RelationshipType;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.RevalidationRefreshResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DRG-576 (Catalog A7.1) continuation relationship decision persistence &amp; upgrade-not-renewal-substitution,
 * and DRG-599 (Catalog A7.2) whole-amendment 3-line MAPPING_CONTESTED 0-line hold, role separation,
 * full revalidation/reprice/approval refresh, and immutable history tests.
 */
@Tag("unit")
@DisplayName("DRG-576 (A7.1) & DRG-599 (A7.2) continuation relationships and whole-amendment MAPPING_CONTESTED dispute workflow")
class ContinuationRelationshipAndDisputeTest {

    private static final String TENANT = "11111111-1111-4111-8111-111111111111";
    private static final Instant FIXED_NOW = Instant.parse("2026-12-10T14:00:00Z");

    private ContinuationRelationshipService newRelationshipService() {
        @SuppressWarnings("unchecked")
        ObjectProvider<ContinuationRelationshipRepository> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return new ContinuationRelationshipService(provider, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    private AmendmentMappingDisputeService newDisputeService() {
        @SuppressWarnings("unchecked")
        ObjectProvider<ContinuationRelationshipRepository> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return new AmendmentMappingDisputeService(provider, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("A7.1: same-SKU renewal allowed without successor; V1->V3 requires versioned SUCCESSOR; UPGRADE-only edge rejected")
    void a7_1_sameSkuRenewalAllowedSuccessorRequiredAndUpgradeOnlyRejected() {
        ContinuationRelationshipService service = newRelationshipService();

        // 1. Same-SKU renewal with valid entitlement (no successor relationship required)
        ContinuationRelationshipDecision sameSku = service.evaluateAndPersistLineDecision(
                TENANT, "CONT-1", 1, "SKU-V1", "SKU-V1", "RENEW", true, List.of());
        assertThat(sameSku.decision()).isEqualTo(RelationshipDecisionType.ALLOWED_SAME_SKU);
        assertThat(sameSku.sourceSku()).isEqualTo("SKU-V1");
        assertThat(sameSku.targetSku()).isEqualTo("SKU-V1");
        assertThat(sameSku.lifecycleIntent()).isEqualTo("RENEW");
        assertThat(sameSku.decidedAt()).isEqualTo(FIXED_NOW);

        // 2. V1 -> V3 renewal with ONLY an UPGRADE relationship -> MUST be rejected!
        List<RelationshipEdge> upgradeOnly = List.of(
                new RelationshipEdge("SKU-V1", "SKU-V3", RelationshipType.UPGRADE, "rel-upg-v1", true));
        assertThatThrownBy(() -> service.evaluateAndPersistLineDecision(
                TENANT, "CONT-UPG-FAIL", 1, "SKU-V1", "SKU-V3", "RENEW", true, upgradeOnly))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode())
                            .isEqualTo(ContinuationRelationshipService.UPGRADE_CANNOT_AUTHORIZE_RENEWAL_SUBSTITUTION);
                });
        // Rejected decision was persisted for auditability
        List<ContinuationRelationshipDecision> rejectedPersisted = service.listDecisions(TENANT, "CONT-UPG-FAIL");
        assertThat(rejectedPersisted).hasSize(1);
        assertThat(rejectedPersisted.get(0).decision()).isEqualTo(RelationshipDecisionType.REJECTED);
        assertThat(rejectedPersisted.get(0).reasonCode())
                .isEqualTo(ContinuationRelationshipService.UPGRADE_CANNOT_AUTHORIZE_RENEWAL_SUBSTITUTION);

        // 3. V1 -> V3 renewal with valid versioned SUCCESSOR relationship -> allowed & persisted
        List<RelationshipEdge> activeSuccessor = List.of(
                new RelationshipEdge("SKU-V1", "SKU-V3", RelationshipType.SUCCESSOR, "rel-succ-v2.1", true));
        ContinuationRelationshipDecision substituted = service.evaluateAndPersistLineDecision(
                TENANT, "CONT-1", 2, "SKU-V1", "SKU-V3", "RENEW", true, activeSuccessor);
        assertThat(substituted.decision()).isEqualTo(RelationshipDecisionType.ALLOWED_SUCCESSOR);
        assertThat(substituted.relationshipVersion()).isEqualTo("rel-succ-v2.1");
        assertThat(substituted.decidedAt()).isEqualTo(FIXED_NOW);

        // Recheck before application succeeds while SUCCESSOR edge remains active
        assertThat(service.recheckBeforeApplication(TENANT, "CONT-1", activeSuccessor)).hasSize(2);

        // If SUCCESSOR relationship is deactivated before application -> recheck fails closed!
        List<RelationshipEdge> deactivatedSuccessor = List.of(
                new RelationshipEdge("SKU-V1", "SKU-V3", RelationshipType.SUCCESSOR, "rel-succ-v2.1", false));
        assertThatThrownBy(() -> service.recheckBeforeApplication(TENANT, "CONT-1", deactivatedSuccessor))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ContinuationRelationshipService.RELATIONSHIP_DECISION_STALE));
    }

    @Test
    @DisplayName("A7.2: 3-line amendment 1-line Sales dispute holds ALL lines (0/3 applied), enforces Product Admin role separation, requires full revalidation/reprice/approval refresh, and keeps immutable history")
    void a7_2_wholeAmendmentMappingContestedHoldRoleSeparationRevalidationAndImmutableHistory() {
        AmendmentMappingDisputeService service = newDisputeService();

        // Register 3-line amendment preview mappings
        List<AmendmentLineMapping> initial = service.registerPreviewMappings(
                TENANT, "AMD-300",
                List.of(
                        new PreviewLineMappingInput(1, "LEGACY-CORE", "CLOUD-CORE-V2", "map-v1"),
                        new PreviewLineMappingInput(2, "LEGACY-ADDON", "CLOUD-ADDON-STD", "map-v1"),
                        new PreviewLineMappingInput(3, "LEGACY-SUPPORT", "CLOUD-SUPPORT-PREM", "map-v1")));
        assertThat(initial).hasSize(3);

        // Sales disputes line 2 after preview
        AmendmentLineMapping contestedLine = service.disputeMapping(
                TENANT, "AMD-300", 2, "sales-rep-1", "CPQ.User",
                "Customer contracted for Enterprise Add-on, not Standard");
        assertThat(contestedLine.status()).isEqualTo(MappingStatus.CONTESTED);

        // Attempt PARTIAL application of uncontested lines [1, 3] -> MUST apply 0/3 lines and throw MAPPING_CONTESTED!
        assertThatThrownBy(() -> service.applyAmendment(TENANT, "AMD-300", List.of(1, 3), "sales-rep-1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(AmendmentMappingDisputeService.MAPPING_CONTESTED);
                });
        assertThat(service.getAppliedLineNumbers(TENANT, "AMD-300")).isEmpty();

        // Attempt FULL application -> ALSO applies 0/3 lines and throws MAPPING_CONTESTED!
        assertThatThrownBy(() -> service.applyAmendment(TENANT, "AMD-300", List.of(1, 2, 3), "sales-rep-1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(AmendmentMappingDisputeService.MAPPING_CONTESTED));
        assertThat(service.getAppliedLineNumbers(TENANT, "AMD-300")).isEmpty();

        // Role separation: Sales CANNOT resolve dispute
        assertThatThrownBy(() -> service.resolveDispute(
                TENANT, "AMD-300", 2, "sales-mgr-2", "CPQ.User",
                "CLOUD-ADDON-ENT", "map-v2", "Sales attempt"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(AmendmentMappingDisputeService.PRODUCT_ADMIN_REQUIRED);
                });

        // Separation of duties: disputing actor CANNOT self-resolve even if claiming ProductAdmin
        assertThatThrownBy(() -> service.resolveDispute(
                TENANT, "AMD-300", 2, "sales-rep-1", "ProductAdmin",
                "CLOUD-ADDON-ENT", "map-v2", "Self-resolve attempt"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(AmendmentMappingDisputeService.SELF_RESOLUTION_FORBIDDEN);
                });

        // Product Admin resolves line 2 with different target SKU CLOUD-ADDON-ENT (map-v2)
        AmendmentLineMapping resolved = service.resolveDispute(
                TENANT, "AMD-300", 2, "prod-admin-1", "ProductAdmin",
                "CLOUD-ADDON-ENT", "map-v2",
                "Confirmed Enterprise Add-on entitlement; updated mapping table to map-v2");
        assertThat(resolved.status()).isEqualTo(MappingStatus.RESOLVED);
        assertThat(resolved.resolvedTargetSku()).isEqualTo("CLOUD-ADDON-ENT");
        assertThat(resolved.mappingVersion()).isEqualTo("map-v2");

        // Attempting to apply BEFORE full revalidation, repricing, and approval refresh MUST fail (0/3 applied)
        assertThatThrownBy(() -> service.applyAmendment(TENANT, "AMD-300", List.of(1, 2, 3), "ops-applier"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(AmendmentMappingDisputeService.REVALIDATION_REPRICE_APPROVAL_REFRESH_REQUIRED));
        assertThat(service.getAppliedLineNumbers(TENANT, "AMD-300")).isEmpty();

        // Full revalidation, repricing, and approval refresh across ALL 3 lines
        AtomicInteger validatedLineCount = new AtomicInteger(0);
        RevalidationRefreshResult refreshed = service.revalidateRepriceAndRefreshApprovals(
                TENANT, "AMD-300", "deal-desk-1", new BigDecimal("12450.00"),
                lines -> {
                    validatedLineCount.set(lines.size());
                    assertThat(lines.get(1).effectiveTargetSku()).isEqualTo("CLOUD-ADDON-ENT");
                });
        assertThat(validatedLineCount.get()).isEqualTo(3);
        assertThat(refreshed.revalidated()).isTrue();
        assertThat(refreshed.repriced()).isTrue();
        assertThat(refreshed.approvalsRefreshed()).isTrue();
        assertThat(refreshed.repricedTotalNet()).isEqualByComparingTo("12450.00");

        // Apply now succeeds cleanly across all 3 lines
        AmendmentApplyResult applied = service.applyAmendment(TENANT, "AMD-300", List.of(1, 2, 3), "ops-applier");
        assertThat(applied.applied()).isTrue();
        assertThat(applied.appliedLineCount()).isEqualTo(3);
        assertThat(applied.totalLineCount()).isEqualTo(3);
        assertThat(applied.appliedLineNumbers()).containsExactly(1, 2, 3);
        assertThat(applied.repricedTotalNet()).isEqualByComparingTo("12450.00");
        assertThat(applied.approvalsRefreshed()).isTrue();

        // Immutable append-only history preserves original dispute, blocked applications, resolution, refresh, and apply
        List<DisputeHistoryRecord> history = service.getImmutableHistory(TENANT, "AMD-300");
        assertThat(history).extracting(DisputeHistoryRecord::eventType)
                .containsExactly(
                        DisputeHistoryEventType.DISPUTED,
                        DisputeHistoryEventType.APPLICATION_BLOCKED,
                        DisputeHistoryEventType.APPLICATION_BLOCKED,
                        DisputeHistoryEventType.RESOLVED,
                        DisputeHistoryEventType.REVALIDATED_AND_REPRICED,
                        DisputeHistoryEventType.APPLIED);
        assertThat(history.get(0).actorId()).isEqualTo("sales-rep-1");
        assertThat(history.get(0).mappingVersion()).isEqualTo("map-v1");
        assertThat(history.get(3).actorId()).isEqualTo("prod-admin-1");
        assertThat(history.get(3).mappingVersion()).isEqualTo("map-v2");
        assertThat(history.get(3).previousTargetSku()).isEqualTo("CLOUD-ADDON-STD");
        assertThat(history.get(3).targetSku()).isEqualTo("CLOUD-ADDON-ENT");
    }
}
