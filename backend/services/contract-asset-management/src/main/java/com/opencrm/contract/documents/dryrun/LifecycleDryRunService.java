package com.opencrm.contract.documents.dryrun;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunApplyOutcome;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunAuditDisposition;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunMode;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunPins;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunPreviewRequest;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunPreviewResponse;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.TrueUpSnapshotInput;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.TrueUpSummary;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * DRG-551 strictly read-only lifecycle dry-run preview service (#667 D1-A).
 *
 * <p>Deliberately injects ZERO write services (never {@code DocumentApplyOrchestrator},
 * {@code OutboxEventPublisher}, or {@code AuditTrailService}) and executes inside
 * {@code @Transactional(readOnly = true)} to guarantee zero mutations across all CAM, outbox, and
 * audit tables.</p>
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LifecycleDryRunService {

    public static final String AUDIT_REASON_NO_CHAIN_ROW = "NO_DOCUMENT_CHAIN_ROW";
    public static final String BLOCK_CONTRACT_NOT_FOUND = "CONTRACT_NOT_FOUND";
    public static final String BLOCK_SUBSCRIPTION_NOT_FOUND = "SUBSCRIPTION_NOT_FOUND";
    public static final String BLOCK_SUBSCRIPTION_NOT_ON_CONTRACT = "SUBSCRIPTION_NOT_ON_CONTRACT";
    public static final String BLOCK_SUBSCRIPTION_NOT_ACTIVE = "SUBSCRIPTION_NOT_ACTIVE";
    public static final String BLOCK_STALE_COMMERCIAL_REVISION = "STALE_COMMERCIAL_REVISION";
    public static final String INVALID_DRY_RUN_REQUEST = "INVALID_DRY_RUN_REQUEST";

    private static final DryRunAuditDisposition NO_AUDIT_WRITTEN =
            new DryRunAuditDisposition(false, false, AUDIT_REASON_NO_CHAIN_ROW);

    private final ContractHeaderRepository contracts;
    private final SubscriptionRepository subscriptions;

    public DryRunPreviewResponse preview(UUID tenantId, DryRunPreviewRequest request) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        if (request == null || request.contractId() == null) {
            throw new BusinessException("contractId is required", HttpStatus.BAD_REQUEST, INVALID_DRY_RUN_REQUEST);
        }

        DryRunMode mode = request.mode() == null ? DryRunMode.LIFECYCLE_CHANGE_PREVIEW : request.mode();
        // #667 D6-A / OQ-551-6: a true-up subject carries the F9 fields, so it cannot be previewed without input
        if (mode == DryRunMode.TRUE_UP_SNAPSHOT && isEmptyTrueUp(request.trueUp())) {
            throw new BusinessException("trueUp is required for TRUE_UP_SNAPSHOT",
                    HttpStatus.BAD_REQUEST, INVALID_DRY_RUN_REQUEST);
        }
        List<String> blockingCodes = new ArrayList<>();

        Optional<ContractHeader> contractOpt = contracts.findByIdAndTenantId(request.contractId(), tenantId);
        if (contractOpt.isEmpty()) {
            blockingCodes.add(BLOCK_CONTRACT_NOT_FOUND);
        }

        Subscription targetSub = resolveTargetSubscription(tenantId, request, blockingCodes);
        long observedRevision = targetSub == null || targetSub.getCommercialRevision() == null
                ? 0L
                : targetSub.getCommercialRevision();

        if (targetSub != null) {
            if (!request.contractId().equals(targetSub.getContractId())) {
                blockingCodes.add(BLOCK_SUBSCRIPTION_NOT_ON_CONTRACT);
            }
            if (targetSub.getStatus() != SubscriptionStatus.ACTIVE) {
                blockingCodes.add(BLOCK_SUBSCRIPTION_NOT_ACTIVE);
            }
            if (request.expectedCommercialRevision() != null
                    && request.expectedCommercialRevision().longValue() != observedRevision) {
                blockingCodes.add(BLOCK_STALE_COMMERCIAL_REVISION);
            }
        }

        DryRunApplyOutcome outcome = blockingCodes.isEmpty()
                ? DryRunApplyOutcome.WOULD_APPLY
                : DryRunApplyOutcome.WOULD_BLOCK;

        TrueUpSummary trueUpSummary = mode == DryRunMode.TRUE_UP_SNAPSHOT
                ? buildTrueUpSummary(request.trueUp())
                : null;

        Long resolvedSubId = targetSub != null ? targetSub.getId() : request.subscriptionId();
        DryRunPins pins = new DryRunPins(
                request.contractId(),
                resolvedSubId,
                blankToNull(request.pricebookVersion()),
                blankToNull(request.policyVersion()),
                blankToNull(request.configurationHash()));

        return new DryRunPreviewResponse(
                true,
                false,
                false,
                mode,
                pins,
                trueUpSummary,
                observedRevision,
                observedRevision + 1L,
                outcome,
                List.copyOf(blockingCodes),
                NO_AUDIT_WRITTEN);
    }

    private Subscription resolveTargetSubscription(
            UUID tenantId, DryRunPreviewRequest request, List<String> blockingCodes) {
        if (request.subscriptionId() != null) {
            Optional<Subscription> found = subscriptions.findByIdAndTenantId(request.subscriptionId(), tenantId)
                    .filter(s -> !s.isDeleted());
            if (found.isEmpty()) {
                blockingCodes.add(BLOCK_SUBSCRIPTION_NOT_FOUND);
                return null;
            }
            return found.get();
        }
        List<Subscription> active = subscriptions.findByTenantIdAndContractIdAndStatusAndDeletedFalse(
                tenantId, request.contractId(), SubscriptionStatus.ACTIVE);
        if (active.isEmpty()) {
            blockingCodes.add(BLOCK_SUBSCRIPTION_NOT_FOUND);
            return null;
        }
        return active.get(0);
    }

    /** A block with every field null or "" carries no snapshot data; explicit zeros do count as data. */
    private static boolean isEmptyTrueUp(TrueUpSnapshotInput input) {
        return input == null
                || (isNullOrEmpty(input.metricCode())
                && input.committedQuantity() == null
                && input.measuredQuantity() == null
                && input.unitRate() == null
                && isNullOrEmpty(input.currencyCode()));
    }

    private static boolean isNullOrEmpty(String value) {
        return value == null || value.isEmpty();
    }

    private static TrueUpSummary buildTrueUpSummary(TrueUpSnapshotInput input) {
        if (input == null) {
            return null;
        }
        BigDecimal committed = input.committedQuantity() == null ? BigDecimal.ZERO : input.committedQuantity();
        BigDecimal measured = input.measuredQuantity() == null ? BigDecimal.ZERO : input.measuredQuantity();
        BigDecimal overage = measured.subtract(committed).max(BigDecimal.ZERO);
        BigDecimal unitRate = input.unitRate() == null ? BigDecimal.ZERO : input.unitRate();
        BigDecimal estimated = overage.multiply(unitRate).setScale(2, RoundingMode.HALF_UP);
        return new TrueUpSummary(
                blankToNull(input.metricCode()),
                committed,
                measured,
                overage,
                unitRate,
                estimated,
                blankToNull(input.currencyCode()));
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}
