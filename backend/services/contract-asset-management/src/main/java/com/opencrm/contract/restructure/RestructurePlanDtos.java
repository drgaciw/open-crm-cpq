package com.opencrm.contract.restructure;

import com.opencrm.contract.domain.documents.AmendmentIntent;
import com.opencrm.contract.domain.documents.QuantitySemantics;
import jakarta.validation.Valid;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * DRG-559 on-prem to SaaS restructure 3-unit planner DTOs.
 */
public final class RestructurePlanDtos {

    private RestructurePlanDtos() {
    }

    /** Required line roles for a complete on-prem to SaaS restructure plan (A3 / OQ-559-4). */
    public enum RestructureLineRole {
        MAINTENANCE,
        PERPETUAL_SURRENDER,
        SAAS_TARGET
    }

    /** Supported line actions in the restructure line plan. */
    public enum RestructureLineAction {
        ADD,
        TERMINATE
    }

    /** Deterministic 3-unit create-before-terminate plan kinds (A5 / OQ-559-6 / OQ-559-10). */
    public enum RestructureUnitKind {
        CREATE_SAAS_SUBSCRIPTION,
        END_MAINTENANCE,
        REVOKE_PERPETUAL_ENTITLEMENT
    }

    /** Single line in the restructure plan request. */
    public record RestructureLineInput(
            RestructureLineRole role,
            RestructureLineAction action,
            String sourceLineRef,
            String targetProductExternalId,
            QuantitySemantics quantitySemantics,
            BigDecimal quantity,
            LocalDate entitlementEndDate,
            String productFamily,
            Boolean hybridMigrationLine
    ) {
    }

    /** Request to validate and plan a DRG-559 on-prem to SaaS restructure. */
    public record RestructurePlanRequest(
            AmendmentIntent intent,
            UUID priorAgreementId,
            LocalDate effectiveDate,
            String creditPolicyRef,
            Boolean hybridMigrationPair,
            List<@Valid RestructureLineInput> lines
    ) {
    }

    /** One ordered application unit in the deterministic 3-unit create-before-terminate plan. */
    public record PlannedRestructureUnit(
            int dependencyOrder,
            Integer dependsOnOrder,
            RestructureUnitKind unitKind,
            String targetRef,
            LocalDate notBefore
    ) {
    }

    /** Validated, non-persisted DRG-559 restructure execution plan with S4 hold preserved. */
    public record RestructurePlanResponse(
            AmendmentIntent intent,
            UUID priorAgreementId,
            String priorContractNumber,
            LocalDate effectiveDate,
            String creditPolicyRef,
            boolean persisted,
            boolean s4ExecutionHeld,
            List<PlannedRestructureUnit> units
    ) {
    }
}
