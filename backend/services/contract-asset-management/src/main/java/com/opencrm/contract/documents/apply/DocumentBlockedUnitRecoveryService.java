package com.opencrm.contract.documents.apply;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.common.commercial.CommercialDigest;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.asset.AssetChangeApply;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.ExpectedEffects;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryClass;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryCommand;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryCommitResult;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryDryRunResult;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryOutcome;
import com.opencrm.contract.documents.events.AmendmentEventAppend;
import com.opencrm.contract.documents.events.AmendmentEventWriter;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionRatePeriod;
import com.opencrm.contract.domain.documents.ActorType;
import com.opencrm.contract.domain.documents.AmendmentApplicationUnit;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.ApplicationUnitStatus;
import com.opencrm.contract.domain.documents.ApplyTargetType;
import com.opencrm.contract.domain.documents.DocumentApplyLedgerEntry;
import com.opencrm.contract.repository.SubscriptionRatePeriodRepository;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.repository.documents.AmendmentApplicationUnitRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.opencrm.contract.repository.documents.DocumentApplyLedgerRepository;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-627 S4 blocked-unit recovery dry-run and R1 unchanged-retry service.
 *
 * <p>Implements OQ1–OQ9 Option A and all 6 Hard Refusals without mutating {@link DocumentApplyOrchestrator}:
 * <ul>
 *   <li>Only externally remediable membership faults ({@code TARGET_CONTRACT_UNSET},
 *       {@code TARGET_CONTRACT_MISMATCH}) qualify for {@link RecoveryClass#R1_UNCHANGED_RETRY}.</li>
 *   <li>All other block reasons classify as {@link RecoveryClass#R3_CORRECTING_AMENDMENT}.</li>
 *   <li>Never emulates fixture resets: never reverts unit status to {@code PENDING}, never clears
 *       {@code blockReason}, {@code applyKeyDigest}, {@code attemptRevisionNo}, or {@code attemptPinFingerprint},
 *       never alters {@code observedCommercialRevision}, and never touches {@code APPLIED} siblings.</li>
 *   <li>Shares the exact same document and subscription advisory locks as apply.</li>
 *   <li>Preserves {@code #749 / ASSET_LIFECYCLE_HOLD} precedence on both dry-run and commit.</li>
 * </ul>
 */
@Service
public class DocumentBlockedUnitRecoveryService {

    public static final String EVENT_RECOVERY_COMMITTED = "APPLY_UNIT_RECOVERY_COMMITTED";
    public static final String EVENT_RECOVERY_REFUSED = "APPLY_UNIT_RECOVERY_REFUSED";
    public static final String EVENT_RECOVERY_HELD = "APPLY_UNIT_RECOVERY_HELD";
    public static final String EVENT_DOCUMENT_RECOVERY_FINALIZED = "DOCUMENT_RECOVERY_FINALIZED";

    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";
    public static final String ASSET_LIFECYCLE_HOLD = "ASSET_LIFECYCLE_HOLD";
    public static final String RECOVERY_REQUIRES_CORRECTING_AMENDMENT = "RECOVERY_REQUIRES_CORRECTING_AMENDMENT";
    public static final String RECOVERY_PRECONDITION_UNMET = "RECOVERY_PRECONDITION_UNMET";
    public static final String DIGEST_CONFLICT = "DIGEST_CONFLICT";
    public static final String RECOVERY_INVALID_STATE = "RECOVERY_INVALID_STATE";
    public static final String UNSUPPORTED_TARGET_TYPE = "UNSUPPORTED_TARGET_TYPE";

    private static final String FORBIDDEN_GENERIC_ACTOR = "SYSTEM";
    private static final Set<String> R1_ELIGIBLE_REASONS = Set.of(
            "TARGET_CONTRACT_UNSET",
            "TARGET_CONTRACT_MISMATCH"
    );
    private static final String HOLD_EXPLANATION =
            "Installed-asset lifecycle hold (#749 / ASSET_LIFECYCLE_HOLD) is active; recovery commit is refused until readiness is satisfied.";

    private static final Logger log = LoggerFactory.getLogger(DocumentBlockedUnitRecoveryService.class);

    private final AmendmentDocumentRepository documents;
    private final AmendmentApplicationUnitRepository units;
    private final DocumentApplyLedgerRepository ledger;
    private final SubscriptionRepository subscriptions;
    private final SubscriptionRatePeriodRepository rates;
    private final AmendmentEventWriter events;
    private final DocumentApplyGateway gateway;
    private final TransactionTemplate unitTransaction;
    private final EntityManager entityManager;
    private final AssetLifecycleReadiness assetLifecycleReadiness;

    private ContractHeaderRepository contracts;
    private AssetChangeApply assetChanges;
    private AuditTrailService auditTrailService;

    public DocumentBlockedUnitRecoveryService(
            AmendmentDocumentRepository documents,
            AmendmentApplicationUnitRepository units,
            DocumentApplyLedgerRepository ledger,
            SubscriptionRepository subscriptions,
            SubscriptionRatePeriodRepository rates,
            AmendmentEventWriter events,
            DocumentApplyGateway gateway,
            PlatformTransactionManager transactions,
            EntityManager entityManager,
            AssetLifecycleReadiness assetLifecycleReadiness) {
        this.documents = documents;
        this.units = units;
        this.ledger = ledger;
        this.subscriptions = subscriptions;
        this.rates = rates;
        this.events = events;
        this.gateway = gateway;
        this.entityManager = entityManager;
        this.assetLifecycleReadiness = assetLifecycleReadiness;
        this.unitTransaction = new TransactionTemplate(transactions);
        this.unitTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Autowired(required = false)
    void setContracts(ContractHeaderRepository contracts) {
        this.contracts = contracts;
    }

    @Autowired(required = false)
    void setAssetChanges(AssetChangeApply assetChanges) {
        this.assetChanges = assetChanges;
    }

    @Autowired(required = false)
    void setAuditTrailService(AuditTrailService auditTrailService) {
        this.auditTrailService = auditTrailService;
    }

    /**
     * Read-only dry-run assessment of a single blocked unit. Writes zero rows, zero events, zero ledger entries.
     */
    @Transactional(readOnly = true)
    public RecoveryDryRunResult dryRun(RecoveryCommand command) {
        validateCallerAndTenant(command);
        AmendmentDocument document = documents.findById(command.amendmentId())
                .orElseThrow(() -> unknown(command.amendmentId()));
        if (!document.getTenantId().equals(command.tenantId())) {
            throw unknown(document.getId());
        }
        if (document.getStatus() != AmendmentDocumentStatus.PARTIALLY_APPLIED
                && document.getStatus() != AmendmentDocumentStatus.APPLY_BLOCKED) {
            throw new DocumentApplyException(
                    "Document must be PARTIALLY_APPLIED or APPLY_BLOCKED for blocked-unit recovery",
                    HttpStatus.CONFLICT, RECOVERY_INVALID_STATE);
        }

        List<AmendmentApplicationUnit> ordered = orderedUnits(document);
        AmendmentApplicationUnit unit = findUnit(ordered, document.getId(), command.unitNo());
        if (!document.getTenantId().equals(unit.getTenantId()) || hasForeignTenantLedger(document, unit)) {
            throw new DocumentApplyException("Recovery unit tenant or ledger mismatch",
                    HttpStatus.CONFLICT, DIGEST_CONFLICT);
        }
        if (unit.getTargetType() != ApplyTargetType.SUBSCRIPTION) {
            throw new DocumentApplyException("Only SUBSCRIPTION target units are supported for recovery",
                    HttpStatus.UNPROCESSABLE_CONTENT, UNSUPPORTED_TARGET_TYPE);
        }
        if (unit.getStatus() != ApplicationUnitStatus.BLOCKED) {
            throw new DocumentApplyException("Target unit must be BLOCKED for recovery dry-run",
                    HttpStatus.CONFLICT, RECOVERY_INVALID_STATE);
        }

        ApplyCommand applyCommand = command.toApplyCommand();
        List<ApplyLine> unitLines = linesFor(gateway.lines(document.getId(), attemptRevision(document)), unit.getUnitNo());
        String digest = DocumentApplyDigest.unitDigest(document.getId(), unit, unitLines);
        if (!digest.equals(unit.getApplyKeyDigest())
                || !hasAttemptEvidence(document, unit, applyCommand)
                || !blockedLedgerConsistent(document, unit)) {
            throw new DocumentApplyException("Signed unit content or attempt evidence does not match recorded block",
                    HttpStatus.CONFLICT, DIGEST_CONFLICT);
        }

        String originalReason = unit.getBlockReason();
        RecoveryClass recoveryClass = classifyReason(originalReason);
        boolean holdActive = hasAssetWork(unitLines) && !isReadinessSatisfied(document.getTenantId());

        Subscription subscription = gateway.subscription(unit.getTargetRef())
                .flatMap(target -> subscriptions.findById(target.id()))
                .orElse(null);

        MembershipAssessment membership = assessMembershipReadOnly(subscription, document);
        String liveBlockReason = membership.blockReason();
        if (liveBlockReason == null) {
            List<SubscriptionRatePeriod> periods = subscription == null
                    ? List.of()
                    : rates.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(
                            subscription.getId());
            String observedPricebook = command.observedPricebookByUnit().get(unit.getUnitNo());
            liveBlockReason = DocumentApplyPeriods.blockReason(
                    unit, subscription, unitLines, periods, observedPricebook,
                    gateway.contractEndDate(document.getContractId()).orElse(null));
        }

        boolean eligibleForCommit = recoveryClass == RecoveryClass.R1_UNCHANGED_RETRY
                && !holdActive
                && "MATCHED".equals(membership.status())
                && liveBlockReason == null;

        ExpectedEffects effects = buildExpectedEffects(ordered, unit, unitLines, recoveryClass);

        return new RecoveryDryRunResult(
                document.getId(),
                unit.getUnitNo(),
                document.getStatus().name(),
                unit.getStatus().name(),
                originalReason,
                recoveryClass,
                recoveryClass == RecoveryClass.R1_UNCHANGED_RETRY,
                eligibleForCommit,
                recoveryClass == RecoveryClass.R1_UNCHANGED_RETRY ? "NONE" : "NEW_CORRECTING_AMENDMENT_REQUIRED",
                membership.status(),
                liveBlockReason,
                effects,
                holdActive,
                holdActive ? HOLD_EXPLANATION : null
        );
    }

    /**
     * Commits an R1 unchanged-retry recovery for a single blocked unit under the exact document and
     * subscription advisory locks used by apply.
     */
    public RecoveryCommitResult recover(RecoveryCommand command) {
        validateCallerAndTenant(command);
        AmendmentDocument initial = documents.findById(command.amendmentId())
                .orElseThrow(() -> unknown(command.amendmentId()));
        if (!initial.getTenantId().equals(command.tenantId())) {
            throw unknown(initial.getId());
        }

        LockedExecution execution = unitTransaction.execute(_ -> executeRecoveryUnderLock(command));
        if (execution == null) {
            throw new IllegalStateException("blocked-unit recovery transaction did not complete");
        }

        if (execution.auditEntry() != null) {
            appendExternalAudit(execution.auditEntry());
        }
        if (execution.failure() != null) {
            throw execution.failure();
        }
        return execution.result();
    }

    private LockedExecution executeRecoveryUnderLock(RecoveryCommand command) {
        lockAndRefresh(command.amendmentId());
        AmendmentDocument document = documents.findById(command.amendmentId())
                .orElseThrow(() -> unknown(command.amendmentId()));
        if (!document.getTenantId().equals(command.tenantId())) {
            throw unknown(document.getId());
        }

        List<AmendmentApplicationUnit> ordered = orderedUnits(document);
        AmendmentApplicationUnit unit = findUnit(ordered, document.getId(), command.unitNo());
        if (unit.getTargetType() != ApplyTargetType.SUBSCRIPTION) {
            throw new DocumentApplyException("Only SUBSCRIPTION target units are supported for recovery",
                    HttpStatus.UNPROCESSABLE_CONTENT, UNSUPPORTED_TARGET_TYPE);
        }

        ApplyCommand applyCommand = command.toApplyCommand();
        List<ApplyLine> documentLines = gateway.lines(document.getId(), attemptRevision(document));
        List<ApplyLine> unitLines = linesFor(documentLines, unit.getUnitNo());
        String digest = DocumentApplyDigest.unitDigest(document.getId(), unit, unitLines);

        if (!document.getTenantId().equals(unit.getTenantId()) || hasForeignTenantLedger(document, unit)) {
            return recordRefusal(document, unit, command, HttpStatus.CONFLICT, DIGEST_CONFLICT,
                    "Recovery unit tenant or ledger differs", "tenant_or_ledger_mismatch");
        }

        // Deterministic idempotent replay for a unit already recovered via R1
        if (unit.getStatus() == ApplicationUnitStatus.APPLIED) {
            if (isR1EligibleReason(unit.getBlockReason())
                    && digest.equals(unit.getApplyKeyDigest())
                    && hasAttemptEvidence(document, unit, applyCommand)
                    && matchesAppliedLedger(document, unit, digest)) {
                return LockedExecution.success(new RecoveryCommitResult(
                        document.getId(),
                        unit.getUnitNo(),
                        document.getStatus().name(),
                        unit.getStatus().name(),
                        unit.getBlockReason(),
                        RecoveryClass.R1_UNCHANGED_RETRY,
                        RecoveryOutcome.REPLAYED,
                        true,
                        unit.getObservedCommercialRevision(),
                        unit.getAppliedCommercialRevision(),
                        digest
                ));
            }
            if (isR1EligibleReason(unit.getBlockReason()) && !digest.equals(unit.getApplyKeyDigest())) {
                return recordRefusal(document, unit, command, HttpStatus.CONFLICT, DIGEST_CONFLICT,
                        "Signed unit content changed after recovery", "digest_mismatch_on_replay");
            }
            throw new DocumentApplyException(
                    "Target unit is already APPLIED and was not a blocked R1 recovery unit",
                    HttpStatus.CONFLICT, RECOVERY_INVALID_STATE);
        }

        if (document.getStatus() != AmendmentDocumentStatus.PARTIALLY_APPLIED
                && document.getStatus() != AmendmentDocumentStatus.APPLY_BLOCKED) {
            throw new DocumentApplyException(
                    "Document must be PARTIALLY_APPLIED or APPLY_BLOCKED for blocked-unit recovery",
                    HttpStatus.CONFLICT, RECOVERY_INVALID_STATE);
        }
        if (unit.getStatus() != ApplicationUnitStatus.BLOCKED) {
            throw new DocumentApplyException(
                    "Target unit must be BLOCKED for recovery commit",
                    HttpStatus.CONFLICT, RECOVERY_INVALID_STATE);
        }

        // Hard Refusal #3: verify signed unit digest, attempt revision, pin fingerprint, and ledger consistency
        if (!digest.equals(unit.getApplyKeyDigest())
                || !hasAttemptEvidence(document, unit, applyCommand)
                || !blockedLedgerConsistent(document, unit)) {
            return recordRefusal(document, unit, command, HttpStatus.CONFLICT, DIGEST_CONFLICT,
                    "Signed unit content or attempt evidence does not match recorded block", "digest_or_pin_changed");
        }

        // OQ1 Option A: only TARGET_CONTRACT_UNSET / TARGET_CONTRACT_MISMATCH are R1; everything else is R3
        String originalReason = unit.getBlockReason();
        RecoveryClass recoveryClass = classifyReason(originalReason);
        if (recoveryClass != RecoveryClass.R1_UNCHANGED_RETRY) {
            return recordRefusal(document, unit, command, HttpStatus.CONFLICT,
                    RECOVERY_REQUIRES_CORRECTING_AMENDMENT,
                    "Block reason " + originalReason + " requires a correcting amendment (R3)",
                    "r3_reason:" + originalReason);
        }

        // OQ6 Option A + Hard Refusal #2: #749 hold outranks recovery commit
        if (hasAssetWork(unitLines) && !isReadinessSatisfied(document.getTenantId())) {
            return recordHold(document, unit, command, originalReason);
        }

        // OQ4 Option A: acquire subscription advisory lock + row lock in exact apply lock order
        gateway.lockSubscription(unit.getTargetRef());
        Subscription subscription = gateway.subscription(unit.getTargetRef())
                .flatMap(target -> subscriptions.findByIdForUpdate(target.id()))
                .orElse(null);

        Optional<String> liveMembershipBlock = membershipBlockLocked(subscription, document);
        List<SubscriptionRatePeriod> periods = subscription == null
                ? List.of()
                : rates.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(
                        subscription.getId());
        String observedPricebook = command.observedPricebookByUnit().get(unit.getUnitNo());
        String liveBlock = liveMembershipBlock.orElseGet(() -> DocumentApplyPeriods.blockReason(
                unit, subscription, unitLines, periods, observedPricebook,
                gateway.contractEndDate(document.getContractId()).orElse(null)));

        if (liveBlock != null) {
            return recordRefusal(document, unit, command, HttpStatus.CONFLICT,
                    RECOVERY_PRECONDITION_UNMET,
                    "Recovery precondition unmet (" + liveBlock + "): " + DocumentApplyPeriods.detail(liveBlock),
                    "precondition_unmet:" + liveBlock);
        }

        // R1 commit for ONLY the target blocked unit (APPLIED siblings untouched; prior evidence preserved)
        int revisionNo = attemptRevision(document);
        if (subscription == null) throw new IllegalStateException("Missing subscription passed apply preconditions");
        var opened = DocumentApplyPeriods.write(subscription, revisionNo, unitLines, periods, rates, gateway);
        if (assetChanges != null) {
            assetChanges.onUnitApplied(subscription, unitLines, document.getId(), unit.getUnitNo(),
                    command.correlationId(), opened);
        }

        long previousRevision = subscription.getCommercialRevision();
        long nextRevision = Math.addExact(previousRevision, 1L);
        subscription.setCommercialRevision(nextRevision);
        subscriptions.save(subscription);

        // Transition directly BLOCKED -> APPLIED; NEVER clear blockReason/applyKeyDigest/attempt evidence
        unit.setStatus(ApplicationUnitStatus.APPLIED);
        unit.setAppliedCommercialRevision(nextRevision);
        unit.setUpdatedBy(limit(command.callerId(), 255));
        units.save(unit);

        ledger.save(DocumentApplyLedgerEntry.builder()
                .documentId(document.getId())
                .unitNo(unit.getUnitNo())
                .tenantId(document.getTenantId())
                .applyKeyDigest(digest)
                .createdBy(limit(command.callerId(), 255))
                .build());
        entityManager.flush();

        String commitPayloadRef = "recovery:R1_UNCHANGED_RETRY:unit=" + unit.getUnitNo()
                + ":originalReason=" + originalReason
                + ":oldRev=" + previousRevision
                + ":newRev=" + nextRevision
                + ":outcome=APPLIED";
        events.appendApplyDecision(event(document, command, EVENT_RECOVERY_COMMITTED,
                document.getStatus(), document.getStatus(), unit.getUnitNo(),
                originalReason, commitPayloadRef));

        // Re-evaluate document status based on all units
        AmendmentDocumentStatus priorDocStatus = document.getStatus();
        AmendmentDocumentStatus targetDocStatus = documentOutcome(ordered);
        if (targetDocStatus != priorDocStatus) {
            document.setStatus(targetDocStatus);
            document.setAppliedAt(Instant.now().truncatedTo(ChronoUnit.MICROS));
            document.setUpdatedBy(limit(command.callerId(), 255));
            documents.save(document);
            entityManager.flush();
            if (targetDocStatus == AmendmentDocumentStatus.APPLIED) {
                events.appendApplyDecision(event(document, command, EVENT_DOCUMENT_RECOVERY_FINALIZED,
                        priorDocStatus, targetDocStatus, unit.getUnitNo(),
                        originalReason, "recovery:document:APPLIED:unit=" + unit.getUnitNo()));
            }
        }

        log.info("blocked-unit recovery committed documentId={} unitNo={} status={} oldRev={} newRev={}",
                document.getId(), unit.getUnitNo(), document.getStatus(), previousRevision, nextRevision);

        return LockedExecution.success(new RecoveryCommitResult(
                document.getId(),
                unit.getUnitNo(),
                document.getStatus().name(),
                unit.getStatus().name(),
                originalReason,
                RecoveryClass.R1_UNCHANGED_RETRY,
                RecoveryOutcome.APPLIED,
                false,
                previousRevision,
                nextRevision,
                digest
        ));
    }

    private LockedExecution recordHold(
            AmendmentDocument document,
            AmendmentApplicationUnit unit,
            RecoveryCommand command,
            String originalReason) {
        String payloadRef = "recovery:HELD:unit=" + unit.getUnitNo()
                + ":originalReason=" + originalReason
                + ":reason=" + ASSET_LIFECYCLE_HOLD;
        events.appendApplyDecision(event(document, command, EVENT_RECOVERY_HELD,
                document.getStatus(), document.getStatus(), unit.getUnitNo(),
                ASSET_LIFECYCLE_HOLD, payloadRef));
        AppendAuditEntryCommand auditEntry = buildExternalAudit(document, command, EVENT_RECOVERY_HELD,
                ASSET_LIFECYCLE_HOLD, payloadRef);
        return LockedExecution.failed(
                new DocumentApplyException(
                        "Installed-asset lifecycle work is held until it is ready",
                        HttpStatus.SERVICE_UNAVAILABLE, ASSET_LIFECYCLE_HOLD),
                auditEntry);
    }

    private LockedExecution recordRefusal(
            AmendmentDocument document,
            AmendmentApplicationUnit unit,
            RecoveryCommand command,
            HttpStatus status,
            String errorCode,
            String message,
            String detailTag) {
        String payloadRef = "recovery:REFUSED:unit=" + unit.getUnitNo()
                + ":code=" + errorCode
                + ":detail=" + detailTag;
        events.appendApplyDecision(event(document, command, EVENT_RECOVERY_REFUSED,
                document.getStatus(), document.getStatus(), unit.getUnitNo(),
                errorCode, payloadRef));
        AppendAuditEntryCommand auditEntry = buildExternalAudit(document, command, EVENT_RECOVERY_REFUSED,
                errorCode, payloadRef);
        return LockedExecution.failed(new DocumentApplyException(message, status, errorCode), auditEntry);
    }

    private AppendAuditEntryCommand buildExternalAudit(
            AmendmentDocument document,
            RecoveryCommand command,
            String eventType,
            String reasonCode,
            String detail) {
        String authorities = command.authorities().isBlank() ? "NONE" : command.authorities();
        String details = "reason=" + reasonCode
                + ";unitNo=" + command.unitNo()
                + ";authorities=" + authorities
                + ";correlationId=" + command.correlationId()
                + ";detail=" + detail;
        return new AppendAuditEntryCommand(
                document.getTenantId() == null ? null : document.getTenantId().toString(),
                "AmendmentDocument",
                document.getId().toString(),
                limit(command.callerId(), 255),
                eventType,
                details,
                Instant.now().truncatedTo(ChronoUnit.MICROS));
    }

    private void appendExternalAudit(AppendAuditEntryCommand entry) {
        if (auditTrailService != null) {
            auditTrailService.append(entry);
        }
    }

    private void lockAndRefresh(UUID documentId) {
        gateway.lockDocument(documentId);
        entityManager.clear();
    }

    private Optional<String> membershipBlockLocked(Subscription subscription, AmendmentDocument document) {
        if (subscription == null) {
            return Optional.empty();
        }
        String tenantBlock = gateway.contractTenantBlock(subscription.getId());
        if (tenantBlock != null) {
            return Optional.of(tenantBlock);
        }
        String accountBlock = gateway.contractCustomerAccountBlock(subscription.getId());
        if (accountBlock != null) {
            return Optional.of(accountBlock);
        }
        TargetContractMembership membership = gateway.targetContractMembership(
                subscription.getId(), document.getContractId(), document.getTenantId());
        return switch (membership) {
            case MATCHED -> Optional.empty();
            case UNSET -> Optional.of("TARGET_CONTRACT_UNSET");
            case MISMATCH -> Optional.of("TARGET_CONTRACT_MISMATCH");
        };
    }

    private MembershipAssessment assessMembershipReadOnly(Subscription subscription, AmendmentDocument document) {
        if (subscription == null) {
            return new MembershipAssessment("SUBSCRIPTION_MISSING", "V3");
        }
        String tenantBlock = gateway.contractTenantBlock(subscription.getId());
        if (tenantBlock != null) {
            return new MembershipAssessment(tenantBlock, tenantBlock);
        }
        String accountBlock = gateway.contractCustomerAccountBlock(subscription.getId());
        if (accountBlock != null) {
            return new MembershipAssessment(accountBlock, accountBlock);
        }
        TargetContractMembership membership;
        if (contracts != null) {
            UUID linkedContractId = subscription.getContractId();
            if (linkedContractId == null) {
                membership = TargetContractMembership.UNSET;
            } else if (!linkedContractId.equals(document.getContractId())) {
                membership = TargetContractMembership.MISMATCH;
            } else {
                membership = contracts.findByIdAndTenantId(document.getContractId(), document.getTenantId()).isPresent()
                        ? TargetContractMembership.MATCHED
                        : TargetContractMembership.MISMATCH;
            }
        } else {
            membership = gateway.targetContractMembership(
                    subscription.getId(), document.getContractId(), document.getTenantId());
        }
        return switch (membership) {
            case MATCHED -> new MembershipAssessment("MATCHED", null);
            case UNSET -> new MembershipAssessment("UNSET", "TARGET_CONTRACT_UNSET");
            case MISMATCH -> new MembershipAssessment("MISMATCH", "TARGET_CONTRACT_MISMATCH");
        };
    }

    private record MembershipAssessment(String status, String blockReason) {
    }

    private record LockedExecution(
            RecoveryCommitResult result,
            DocumentApplyException failure,
            AppendAuditEntryCommand auditEntry
    ) {
        static LockedExecution success(RecoveryCommitResult result) {
            return new LockedExecution(result, null, null);
        }

        static LockedExecution failed(DocumentApplyException failure, AppendAuditEntryCommand auditEntry) {
            return new LockedExecution(null, failure, auditEntry);
        }
    }

    private ExpectedEffects buildExpectedEffects(
            List<AmendmentApplicationUnit> ordered,
            AmendmentApplicationUnit targetUnit,
            List<ApplyLine> unitLines,
            RecoveryClass recoveryClass) {
        if (recoveryClass != RecoveryClass.R1_UNCHANGED_RETRY) {
            return new ExpectedEffects(0, false, false, orderedOutcomeUnchanged(ordered).name());
        }
        int rateWrites = 0;
        for (ApplyLine line : unitLines) {
            if (line.action() == null) {
                continue;
            }
            rateWrites += switch (line.action()) {
                case ADD, REMOVE, TERMINATE -> 1;
                case UPDATE, UPGRADE, SWAP -> 2;
                case NO_CHANGE, RENEW, DOWNGRADE, CONVERT_METRIC, SUSPEND, RESUME -> 0;
            };
        }
        boolean allOtherApplied = ordered.stream()
                .filter(u -> !u.getUnitNo().equals(targetUnit.getUnitNo()))
                .allMatch(u -> u.getStatus() == ApplicationUnitStatus.APPLIED);
        String resultingDocStatus = allOtherApplied
                ? AmendmentDocumentStatus.APPLIED.name()
                : AmendmentDocumentStatus.PARTIALLY_APPLIED.name();
        return new ExpectedEffects(rateWrites, true, hasAssetWork(unitLines), resultingDocStatus);
    }

    private static AmendmentDocumentStatus orderedOutcomeUnchanged(List<AmendmentApplicationUnit> ordered) {
        long applied = ordered.stream().filter(u -> u.getStatus() == ApplicationUnitStatus.APPLIED).count();
        if (applied == ordered.size()) {
            return AmendmentDocumentStatus.APPLIED;
        }
        return applied == 0 ? AmendmentDocumentStatus.APPLY_BLOCKED : AmendmentDocumentStatus.PARTIALLY_APPLIED;
    }

    private static AmendmentDocumentStatus documentOutcome(List<AmendmentApplicationUnit> ordered) {
        long applied = ordered.stream().filter(u -> u.getStatus() == ApplicationUnitStatus.APPLIED).count();
        if (applied == ordered.size()) {
            return AmendmentDocumentStatus.APPLIED;
        }
        return applied == 0 ? AmendmentDocumentStatus.APPLY_BLOCKED : AmendmentDocumentStatus.PARTIALLY_APPLIED;
    }

    private static RecoveryClass classifyReason(String blockReason) {
        return isR1EligibleReason(blockReason)
                ? RecoveryClass.R1_UNCHANGED_RETRY
                : RecoveryClass.R3_CORRECTING_AMENDMENT;
    }

    private static boolean isR1EligibleReason(String blockReason) {
        return blockReason != null && R1_ELIGIBLE_REASONS.contains(blockReason);
    }

    private boolean isReadinessSatisfied(UUID tenantId) {
        return assetLifecycleReadiness.isReady()
                && (!assetLifecycleReadiness.isTenantScoped()
                    || assetLifecycleReadiness.isReadyForTenant(tenantId));
    }

    private static boolean hasAssetWork(List<ApplyLine> unitLines) {
        if (unitLines.isEmpty()) {
            return true;
        }
        return unitLines.stream().anyMatch(line -> line.action() == null
                || switch (line.action()) {
                    case ADD, UPDATE, REMOVE, TERMINATE, SWAP, UPGRADE -> true;
                    case NO_CHANGE, RENEW, DOWNGRADE, CONVERT_METRIC, SUSPEND, RESUME -> false;
                });
    }

    private boolean hasAttemptEvidence(
            AmendmentDocument document,
            AmendmentApplicationUnit unit,
            ApplyCommand applyCommand) {
        return document.getTenantId().equals(unit.getTenantId())
                && Objects.equals(attemptRevision(document), unit.getAttemptRevisionNo())
                && DocumentApplyOrchestrator.pinFingerprint(document, unit, applyCommand)
                        .equals(unit.getAttemptPinFingerprint())
                && unit.getBlockReason() != null && !unit.getBlockReason().isBlank();
    }

    private boolean blockedLedgerConsistent(AmendmentDocument document, AmendmentApplicationUnit unit) {
        Optional<DocumentApplyLedgerEntry> entry = ledger.findByTenantIdAndDocumentIdAndUnitNo(
                document.getTenantId(), document.getId(), unit.getUnitNo());
        if (DIGEST_CONFLICT.equals(unit.getBlockReason())) {
            return entry.isPresent() && !unit.getApplyKeyDigest().equals(entry.get().getApplyKeyDigest());
        }
        return entry.isEmpty();
    }

    private boolean matchesAppliedLedger(
            AmendmentDocument document,
            AmendmentApplicationUnit unit,
            String digest) {
        return ledger.findByTenantIdAndDocumentIdAndUnitNo(
                        document.getTenantId(), document.getId(), unit.getUnitNo())
                .map(entry -> digest.equals(entry.getApplyKeyDigest()))
                .orElse(false);
    }

    private boolean hasForeignTenantLedger(AmendmentDocument document, AmendmentApplicationUnit unit) {
        return ledger.findById(new DocumentApplyLedgerEntry.Key(document.getId(), unit.getUnitNo()))
                .map(entry -> !document.getTenantId().equals(entry.getTenantId()))
                .orElse(false);
    }

    private List<AmendmentApplicationUnit> orderedUnits(AmendmentDocument document) {
        return units.findByDocumentIdOrderByDependencyOrderAscUnitNoAsc(document.getId()).stream()
                .sorted(Comparator.comparing((AmendmentApplicationUnit amendmentApplicationUnit) -> amendmentApplicationUnit.getDependencyOrder())
                        .thenComparing(amendmentApplicationUnit -> amendmentApplicationUnit.getUnitNo()))
                .toList();
    }

    private static AmendmentApplicationUnit findUnit(
            List<AmendmentApplicationUnit> ordered,
            UUID documentId,
            int unitNo) {
        return ordered.stream()
                .filter(row -> Objects.equals(row.getUnitNo(), unitNo))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("AmendmentApplicationUnit", documentId + ":" + unitNo));
    }

    private static List<ApplyLine> linesFor(List<ApplyLine> lines, int unitNo) {
        return lines.stream().filter(line -> line.unitNo() == unitNo).toList();
    }

    private static int attemptRevision(AmendmentDocument document) {
        return document.getExecutedRevisionNo() == null
                ? document.getCurrentRevisionNo()
                : document.getExecutedRevisionNo();
    }

    private AmendmentEventAppend event(
            AmendmentDocument document,
            RecoveryCommand command,
            String type,
            AmendmentDocumentStatus from,
            AmendmentDocumentStatus to,
            Integer unitNo,
            String reason,
            String payloadRef) {
        String authorities = command.authorities().isBlank() ? "NONE" : command.authorities();
        return new AmendmentEventAppend(
                document.getId(),
                type,
                from,
                to,
                document.getExecutedRevisionNo(),
                unitNo,
                limit(command.callerId(), 255),
                ActorType.SERVICE,
                limit(authorities, 255),
                Instant.now(),
                reason,
                CommercialDigest.sha256(type.getBytes(StandardCharsets.UTF_8)),
                limit(payloadRef, 1024),
                null,
                limit(command.correlationId(), 255),
                limit(command.callerId(), 255)
        );
    }

    private static void validateCallerAndTenant(RecoveryCommand command) {
        if (command == null || command.amendmentId() == null || command.unitNo() < 1) {
            throw new DocumentApplyException("amendmentId and positive unitNo are required",
                    HttpStatus.BAD_REQUEST, "VALIDATION_REJECTED");
        }
        if (command.callerId() == null || command.callerId().isBlank()
                || FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(command.callerId().trim())) {
            throw new DocumentApplyException("Verified caller identity is required",
                    HttpStatus.FORBIDDEN, ACTOR_REQUIRED);
        }
        if (command.tenantId() == null) {
            throw new DocumentApplyException("Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
    }

    private static ResourceNotFoundException unknown(UUID id) {
        return new ResourceNotFoundException("AmendmentDocument", String.valueOf(id));
    }

    private static String limit(String value, int max) {
        return value != null && value.length() > max ? value.substring(0, max) : value;
    }
}
