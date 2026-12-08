package com.opencrm.contract.restructure;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.AmendmentIntent;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.QuantitySemantics;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.opencrm.contract.restructure.RestructurePlanDtos.PlannedRestructureUnit;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructureLineAction;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructureLineInput;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructureLineRole;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructurePlanRequest;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructurePlanResponse;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructureUnitKind;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * DRG-559 read-only on-prem to SaaS restructure 3-unit planner.
 *
 * <p>Validates typed {@link AmendmentIntent#RESTRUCTURE}, same-tenant {@code priorAgreementId},
 * DRG-341 hybrid-pair refusal, required {@code creditPolicyRef} pin to DRG-573, and line-plan
 * completeness (maintenance TERMINATE + perpetual surrender TERMINATE with {@code entitlementEndDate}
 * + SaaS ADD with {@link QuantitySemantics#ABSOLUTE} positive quantity), producing a deterministic
 * 3-unit create-before-terminate plan while preserving {@code s4ExecutionHeld = true}.</p>
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RestructurePlanService {

    public static final String RESTRUCTURE_INTENT_REQUIRED = "RESTRUCTURE_INTENT_REQUIRED";
    public static final String PRIOR_AGREEMENT_REQUIRED = "PRIOR_AGREEMENT_REQUIRED";
    public static final String CROSS_TENANT_PRIOR_AGREEMENT = "CROSS_TENANT_PRIOR_AGREEMENT";
    public static final String HYBRID_PAIR_NOT_RESTRUCTURE = "HYBRID_PAIR_NOT_RESTRUCTURE";
    public static final String CREDIT_POLICY_REF_REQUIRED = "CREDIT_POLICY_REF_REQUIRED";
    public static final String INVALID_RESTRUCTURE_LINE_PLAN = "INVALID_RESTRUCTURE_LINE_PLAN";

    private static final String HYBRID_FAMILY_MARKER = "HYBRID_MIGRATION_RAMP";

    private final ContractHeaderRepository contracts;

    public RestructurePlanResponse plan(UUID tenantId, RestructurePlanRequest request) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        if (request == null || request.intent() != AmendmentIntent.RESTRUCTURE) {
            throw unprocessable(
                    "DRG-559 restructure planning requires typed intent RESTRUCTURE",
                    RESTRUCTURE_INTENT_REQUIRED);
        }
        if (Boolean.TRUE.equals(request.hybridMigrationPair()) || hasHybridLine(request.lines())) {
            throw unprocessable(
                    "DRG-341 hybrid migration ramp pair cannot be submitted as a DRG-559 RESTRUCTURE",
                    HYBRID_PAIR_NOT_RESTRUCTURE);
        }
        if (request.priorAgreementId() == null) {
            throw unprocessable(
                    "priorAgreementId is required for RESTRUCTURE",
                    PRIOR_AGREEMENT_REQUIRED);
        }

        ContractHeader priorContract = contracts.findByIdAndTenantId(request.priorAgreementId(), tenantId)
                .orElseThrow(() -> new BusinessException(
                        "priorAgreementId does not belong to caller tenant or does not exist",
                        HttpStatus.FORBIDDEN,
                        CROSS_TENANT_PRIOR_AGREEMENT));

        if (isBlank(request.creditPolicyRef())) {
            throw unprocessable(
                    "Explicit creditPolicyRef pinning DRG-573 conversion credit policy is required",
                    CREDIT_POLICY_REF_REQUIRED);
        }

        if (request.lines() == null || request.lines().isEmpty()) {
            throw unprocessable(
                    "Restructure line plan requires MAINTENANCE TERMINATE, PERPETUAL_SURRENDER TERMINATE, and SAAS_TARGET ADD lines",
                    INVALID_RESTRUCTURE_LINE_PLAN);
        }

        RestructureLineInput maintenanceLine = null;
        RestructureLineInput perpetualLine = null;
        RestructureLineInput saasLine = null;

        for (RestructureLineInput line : request.lines()) {
            if (line == null || line.role() == null || line.action() == null) {
                throw unprocessable("Each restructure line must specify role and action", INVALID_RESTRUCTURE_LINE_PLAN);
            }
            switch (line.role()) {
                case MAINTENANCE -> {
                    if (line.action() != RestructureLineAction.TERMINATE || isBlank(line.sourceLineRef())) {
                        throw unprocessable(
                                "MAINTENANCE restructure line must be TERMINATE with non-blank sourceLineRef",
                                INVALID_RESTRUCTURE_LINE_PLAN);
                    }
                    if (maintenanceLine != null) {
                        throw unprocessable("Duplicate MAINTENANCE line in restructure plan", INVALID_RESTRUCTURE_LINE_PLAN);
                    }
                    maintenanceLine = line;
                }
                case PERPETUAL_SURRENDER -> {
                    if (line.action() != RestructureLineAction.TERMINATE
                            || isBlank(line.sourceLineRef())
                            || line.entitlementEndDate() == null) {
                        throw unprocessable(
                                "PERPETUAL_SURRENDER line must be TERMINATE with non-blank sourceLineRef and non-null entitlementEndDate",
                                INVALID_RESTRUCTURE_LINE_PLAN);
                    }
                    if (perpetualLine != null) {
                        throw unprocessable("Duplicate PERPETUAL_SURRENDER line in restructure plan", INVALID_RESTRUCTURE_LINE_PLAN);
                    }
                    perpetualLine = line;
                }
                case SAAS_TARGET -> {
                    if (line.action() != RestructureLineAction.ADD
                            || line.quantitySemantics() != QuantitySemantics.ABSOLUTE
                            || line.quantity() == null
                            || line.quantity().signum() <= 0
                            || isBlank(line.targetProductExternalId())) {
                        throw unprocessable(
                                "SAAS_TARGET line must be ADD with QuantitySemantics.ABSOLUTE, quantity > 0, and non-blank targetProductExternalId",
                                INVALID_RESTRUCTURE_LINE_PLAN);
                    }
                    if (saasLine != null) {
                        throw unprocessable("Duplicate SAAS_TARGET line in restructure plan", INVALID_RESTRUCTURE_LINE_PLAN);
                    }
                    saasLine = line;
                }
            }
        }

        if (maintenanceLine == null || perpetualLine == null || saasLine == null) {
            throw unprocessable(
                    "Restructure plan must include all three lines: MAINTENANCE TERMINATE, PERPETUAL_SURRENDER TERMINATE, and SAAS_TARGET ADD",
                    INVALID_RESTRUCTURE_LINE_PLAN);
        }

        LocalDate effectiveDate = request.effectiveDate() != null
                ? request.effectiveDate()
                : perpetualLine.entitlementEndDate();
        LocalDate entitlementEndDate = perpetualLine.entitlementEndDate();

        // Deterministic 3-unit create-before-terminate plan (A5 / OQ-559-6 / OQ-559-10)
        List<PlannedRestructureUnit> units = List.of(
                new PlannedRestructureUnit(
                        1,
                        null,
                        RestructureUnitKind.CREATE_SAAS_SUBSCRIPTION,
                        saasLine.targetProductExternalId().trim(),
                        effectiveDate),
                new PlannedRestructureUnit(
                        2,
                        1,
                        RestructureUnitKind.END_MAINTENANCE,
                        maintenanceLine.sourceLineRef().trim(),
                        effectiveDate),
                new PlannedRestructureUnit(
                        3,
                        2,
                        RestructureUnitKind.REVOKE_PERPETUAL_ENTITLEMENT,
                        perpetualLine.sourceLineRef().trim(),
                        entitlementEndDate)
        );

        return new RestructurePlanResponse(
                AmendmentIntent.RESTRUCTURE,
                priorContract.getId(),
                priorContract.getContractNumber(),
                effectiveDate,
                request.creditPolicyRef().trim(),
                false,
                true,
                units);
    }

    private static boolean hasHybridLine(List<RestructureLineInput> lines) {
        if (lines == null) {
            return false;
        }
        for (RestructureLineInput line : lines) {
            if (line == null) {
                continue;
            }
            if (Boolean.TRUE.equals(line.hybridMigrationLine())) {
                return true;
            }
            if (line.productFamily() != null
                    && HYBRID_FAMILY_MARKER.equalsIgnoreCase(line.productFamily().trim().toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static BusinessException unprocessable(String message, String errorCode) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, errorCode);
    }
}
