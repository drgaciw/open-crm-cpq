package com.opencrm.product.schemaversion;

import com.opencrm.product.attribute.AttributeDataType;

import java.util.List;
import java.util.Set;

/**
 * DTOs for DRG-419 (A2.1..A2.2) versioned attribute schemas, narrowing-only inheritance, and breaking-change gates.
 */
public final class VersionedSchemaDtos {

    private VersionedSchemaDtos() {
    }

    public record AttributeConstraintDef(
            String attributeKey,
            AttributeDataType dataType,
            boolean required,
            List<String> allowedEnumCodes,
            List<String> allowedUnits,
            String defaultValue) {
    }

    public record CategoryConstraintLayer(
            Long categoryId,
            String categoryName,
            int depth,
            List<AttributeConstraintDef> attributes) {
    }

    public record ResolvedAttributeField(
            String attributeKey,
            AttributeDataType dataType,
            boolean required,
            List<String> allowedEnumCodes,
            List<String> allowedUnits,
            String defaultValue,
            Long inheritedFromCategoryId,
            int sourceLevel,
            Long narrowedByCategoryId) {
    }

    public record ResolvedAttributeSchemaDto(
            String releaseId,
            int schemaVersion,
            Long categoryNodeId,
            List<ResolvedAttributeField> fields,
            String schemaDigest) {
    }

    public record SkuAttributeUsage(
            Long productId,
            String sku,
            String attributeKey,
            String enumCode,
            String billingUnit,
            String pinnedReleaseId) {
    }

    public record BreakingChangeFinding(
            String attributeKey,
            String changeType,
            String detail,
            List<String> affectedSkus) {
    }

    public record BreakingChangeReportDto(
            String priorReleaseId,
            String candidateReleaseId,
            boolean hasBreakingChanges,
            boolean promotionBlocked,
            boolean compatiblePricingCoverage,
            int affectedSkuCount,
            List<String> affectedSkus,
            List<BreakingChangeFinding> findings) {
    }

    public record PinSchemaReleaseRequest(
            String releaseId,
            Long categoryNodeId,
            List<CategoryConstraintLayer> layers,
            String priorReleaseId,
            List<SkuAttributeUsage> referencedSkus,
            Set<String> retainedOnPriorReleaseSkus,
            boolean compatiblePricingCoverage) {
    }
}
