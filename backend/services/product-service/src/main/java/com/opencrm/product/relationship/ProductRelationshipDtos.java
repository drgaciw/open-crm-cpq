package com.opencrm.product.relationship;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.time.LocalDate;

/**
 * DRG-576 + DRG-599 request and response DTOs.
 *
 * <p>Request records carry zero caller-identity fields (ADR-016 D6: actor comes from the verified token).
 * {@link AllowedTransitionResponse} carries strictly catalog/dispute metadata and NEVER any price, amount,
 * or currency field (DRG-576 A11 / DRG-599 A7).
 */
public final class ProductRelationshipDtos {

    private ProductRelationshipDtos() {
    }

    public record CreateRelationshipRequest(
            @NotBlank String sourceSku,
            @NotBlank String targetSku,
            @NotNull ProductRelationshipType relationshipType,
            @Min(1) Integer relationshipVersion,
            @NotNull LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String catalogVersion,
            String quantityMapping
    ) {
    }

    public record ProductRelationshipResponse(
            Long id,
            String uuid,
            String sourceSku,
            String targetSku,
            ProductRelationshipType relationshipType,
            Integer relationshipVersion,
            RelationshipLifecycleStatus lifecycleStatus,
            RelationshipDisputeStatus disputeStatus,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String catalogVersion,
            String quantityMapping,
            String disputeReason,
            String resolutionNote,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static ProductRelationshipResponse from(ProductRelationship entity) {
            return new ProductRelationshipResponse(
                    entity.getId(),
                    entity.getUuid(),
                    entity.getSourceSku(),
                    entity.getTargetSku(),
                    entity.getRelationshipType(),
                    entity.getRelationshipVersion(),
                    entity.getLifecycleStatus(),
                    entity.getDisputeStatus(),
                    entity.getEffectiveFrom(),
                    entity.getEffectiveTo(),
                    entity.getCatalogVersion(),
                    entity.getQuantityMapping(),
                    entity.getDisputeReason(),
                    entity.getResolutionNote(),
                    entity.getCreatedAt(),
                    entity.getUpdatedAt()
            );
        }
    }

    public record CreateEligibilityRequest(
            @NotBlank String sku,
            @NotNull LifecycleAction lifecycleAction,
            @NotNull Boolean eligible,
            @NotNull LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String refusalReason,
            String catalogVersion
    ) {
    }

    public record ProductEligibilityResponse(
            Long id,
            String uuid,
            String sku,
            LifecycleAction lifecycleAction,
            boolean eligible,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String refusalReason,
            String catalogVersion,
            Instant createdAt
    ) {
        public static ProductEligibilityResponse from(ProductEligibility entity) {
            return new ProductEligibilityResponse(
                    entity.getId(),
                    entity.getUuid(),
                    entity.getSku(),
                    entity.getLifecycleAction(),
                    entity.isEligible(),
                    entity.getEffectiveFrom(),
                    entity.getEffectiveTo(),
                    entity.getRefusalReason(),
                    entity.getCatalogVersion(),
                    entity.getCreatedAt()
            );
        }
    }

    public record OpenDisputeRequest(
            @NotBlank String reason
    ) {
    }

    public record ResolveDisputeRequest(
            @NotBlank String resolutionNote
    ) {
    }

    public record DisputeAuditResponse(
            Long id,
            String uuid,
            Long relationshipId,
            Integer relationshipVersion,
            DisputeAuditEventType eventType,
            String actorId,
            String actorRoles,
            String fromStatus,
            String toStatus,
            String reason,
            Instant createdAt
    ) {
        public static DisputeAuditResponse from(ProductRelationshipDisputeAudit entity) {
            return new DisputeAuditResponse(
                    entity.getId(),
                    entity.getUuid(),
                    entity.getRelationshipId(),
                    entity.getRelationshipVersion(),
                    entity.getEventType(),
                    entity.getActorId(),
                    entity.getActorRoles(),
                    entity.getFromStatus(),
                    entity.getToStatus(),
                    entity.getReason(),
                    entity.getCreatedAt()
            );
        }
    }

    /**
     * Internal read-only evaluation request. {@code tenantId} is optional and used only when called by an
     * internal service token (whose user context is absent).
     */
    public record AllowedTransitionRequest(
            String sourceSku,
            String targetSku,
            ProductRelationshipType relationshipType,
            LifecycleAction lifecycleAction,
            LocalDate effectiveDate,
            Integer pinnedVersion,
            String tenantId
    ) {
        public AllowedTransitionRequest(String sourceSku,
                                        String targetSku,
                                        ProductRelationshipType relationshipType,
                                        LifecycleAction lifecycleAction,
                                        LocalDate effectiveDate,
                                        Integer pinnedVersion) {
            this(sourceSku, targetSku, relationshipType, lifecycleAction, effectiveDate, pinnedVersion, null);
        }
    }

    /**
     * Strict internal read-only evaluation response (DRG-576 + DRG-599).
     * Never contains any price, amount, or currency field.
     */
    public record AllowedTransitionResponse(
            boolean allowed,
            Integer relationshipVersion,
            RelationshipDisputeStatus disputeStatus,
            String holdState,
            boolean applyAllowed,
            String refusalReason,
            String quantityMapping,
            String catalogVersion
    ) {
        public static final String HOLD_NONE = "NONE";
        public static final String HOLD_MAPPING = "MAPPING_HOLD";
    }
}
