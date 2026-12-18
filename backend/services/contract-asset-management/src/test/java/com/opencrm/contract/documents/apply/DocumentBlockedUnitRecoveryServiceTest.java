package com.opencrm.contract.documents.apply;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryClass;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryCommand;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryCommitResult;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryDryRunResult;
import com.opencrm.contract.documents.apply.DocumentBlockedUnitRecoveryDtos.RecoveryOutcome;
import com.opencrm.contract.documents.events.AmendmentEventAppend;
import com.opencrm.contract.documents.events.AmendmentEventWriter;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionRatePeriod;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.domain.documents.ActionCode;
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
import com.opencrm.contract.repository.documents.DocumentApplyLedgerRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for DRG-627 {@link DocumentBlockedUnitRecoveryService}.
 */
@Tag("unit")
class DocumentBlockedUnitRecoveryServiceTest {

    private static final LocalDate START = LocalDate.of(2026, 6, 1);
    private static final LocalDate END = LocalDate.of(2026, 12, 31);

    @ParameterizedTest
    @ValueSource(strings = {"TARGET_CONTRACT_UNSET", "TARGET_CONTRACT_MISMATCH"})
    @DisplayName("dry-run classifies membership faults as R1_UNCHANGED_RETRY, explains hold, and writes zero state")
    void dryRunClassifiesR1ExplainsHoldAndWritesNothing(String blockReason) {
        RecoveryHarness h = new RecoveryHarness(false);
        h.seedPartialDocument(blockReason);

        RecoveryDryRunResult result = h.service.dryRun(h.command(2));

        assertThat(result.documentId()).isEqualTo(h.document.getId());
        assertThat(result.unitNo()).isEqualTo(2);
        assertThat(result.originalBlockReason()).isEqualTo(blockReason);
        assertThat(result.recoveryClass()).isEqualTo(RecoveryClass.R1_UNCHANGED_RETRY);
        assertThat(result.retryable()).isTrue();
        assertThat(result.holdActive()).isTrue();
        assertThat(result.holdExplanation()).contains("ASSET_LIFECYCLE_HOLD");
        assertThat(result.eligibleForCommit()).isFalse();
        assertThat(result.proposedObservationDelta()).isEqualTo("NONE");
        assertThat(result.expectedEffects().writesLedgerEntry()).isTrue();
        assertThat(result.expectedEffects().resultingDocumentStatus()).isEqualTo("APPLIED");
        assertThat(h.events).isEmpty();
        assertThat(h.ledger).hasSize(1); // Only sibling unit 1
        assertThat(h.periods).hasSize(1); // Only sibling unit 1
    }

    @ParameterizedTest
    @ValueSource(strings = {"V3", "V4", "V9", "CO_TERM_MISSING", "CO_TERM_MISMATCH", "START_DATE_MISSING", "ACTION_NOT_IN_SLICE", "DIGEST_CONFLICT"})
    @DisplayName("non-membership block reasons classify as R3_CORRECTING_AMENDMENT and refuse commit with 409")
    void r3BlockReasonsRefuseCommitWithAuditAndZeroMutation(String blockReason) {
        RecoveryHarness h = new RecoveryHarness(true);
        h.seedPartialDocument(blockReason);
        if ("DIGEST_CONFLICT".equals(blockReason)) {
            h.ledger.put(h.document.getId() + ":2", DocumentApplyLedgerEntry.builder()
                    .documentId(h.document.getId())
                    .unitNo(2)
                    .tenantId(h.tenantId)
                    .applyKeyDigest("ef".repeat(32))
                    .createdBy("earlier")
                    .build());
        }

        RecoveryDryRunResult dryRun = h.service.dryRun(h.command(2));
        assertThat(dryRun.recoveryClass()).isEqualTo(RecoveryClass.R3_CORRECTING_AMENDMENT);
        assertThat(dryRun.retryable()).isFalse();
        assertThat(dryRun.eligibleForCommit()).isFalse();

        assertThatThrownBy(() -> h.service.recover(h.command(2)))
                .isInstanceOfSatisfying(DocumentApplyException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode())
                            .isEqualTo(DocumentBlockedUnitRecoveryService.RECOVERY_REQUIRES_CORRECTING_AMENDMENT);
                });

        assertThat(h.unit(2).getStatus()).isEqualTo(ApplicationUnitStatus.BLOCKED);
        assertThat(h.document.getStatus()).isEqualTo(AmendmentDocumentStatus.PARTIALLY_APPLIED);
        assertThat(h.periods).hasSize(1);
        assertThat(h.events).hasSize(1);
        assertThat(h.events.getFirst().eventType()).isEqualTo(DocumentBlockedUnitRecoveryService.EVENT_RECOVERY_REFUSED);
    }

    @Test
    @DisplayName("held commit returns 503 ASSET_LIFECYCLE_HOLD with APPLY_UNIT_RECOVERY_HELD audit and zero mutation")
    void heldCommitReturns503AndMutatesNothing() {
        RecoveryHarness h = new RecoveryHarness(false);
        h.seedPartialDocument("TARGET_CONTRACT_UNSET");

        assertThatThrownBy(() -> h.service.recover(h.command(2)))
                .isInstanceOfSatisfying(DocumentApplyException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getErrorCode()).isEqualTo(DocumentBlockedUnitRecoveryService.ASSET_LIFECYCLE_HOLD);
                });

        assertThat(h.unit(2).getStatus()).isEqualTo(ApplicationUnitStatus.BLOCKED);
        assertThat(h.unit(2).getBlockReason()).isEqualTo("TARGET_CONTRACT_UNSET");
        assertThat(h.document.getStatus()).isEqualTo(AmendmentDocumentStatus.PARTIALLY_APPLIED);
        assertThat(h.ledger).hasSize(1);
        assertThat(h.periods).hasSize(1);
        assertThat(h.events).hasSize(1);
        assertThat(h.events.getFirst().eventType()).isEqualTo(DocumentBlockedUnitRecoveryService.EVENT_RECOVERY_HELD);
    }

    @Test
    @DisplayName("R1 commit applies only blocked unit, preserves block evidence and sibling, finalizes document, and replays cleanly")
    void r1CommitAppliesOnlyTargetUnitAndReplaysDeterministically() {
        RecoveryHarness h = new RecoveryHarness(true);
        h.seedPartialDocument("TARGET_CONTRACT_UNSET");
        String originalDigest = h.unit(2).getApplyKeyDigest();
        String originalPin = h.unit(2).getAttemptPinFingerprint();

        RecoveryCommitResult committed = h.service.recover(h.command(2));

        assertThat(committed.outcome()).isEqualTo(RecoveryOutcome.APPLIED);
        assertThat(committed.replayed()).isFalse();
        assertThat(committed.documentStatus()).isEqualTo("APPLIED");
        assertThat(committed.unitStatus()).isEqualTo("APPLIED");
        assertThat(committed.originalBlockReason()).isEqualTo("TARGET_CONTRACT_UNSET");
        assertThat(committed.previousCommercialRevision()).isEqualTo(0L);
        assertThat(committed.appliedCommercialRevision()).isEqualTo(1L);
        assertThat(committed.applyKeyDigest()).isEqualTo(originalDigest);

        // Historical attempt evidence preserved (Hard Refusal #1 & #3)
        assertThat(h.unit(2).getBlockReason()).isEqualTo("TARGET_CONTRACT_UNSET");
        assertThat(h.unit(2).getApplyKeyDigest()).isEqualTo(originalDigest);
        assertThat(h.unit(2).getAttemptRevisionNo()).isEqualTo(1);
        assertThat(h.unit(2).getAttemptPinFingerprint()).isEqualTo(originalPin);
        assertThat(h.unit(2).getObservedCommercialRevision()).isEqualTo(0L);
        assertThat(h.unit(2).getAppliedCommercialRevision()).isEqualTo(1L);

        // Sibling unit 1 completely untouched
        assertThat(h.unit(1).getStatus()).isEqualTo(ApplicationUnitStatus.APPLIED);
        assertThat(h.unit(1).getAppliedCommercialRevision()).isEqualTo(1L);
        assertThat(h.ledger).hasSize(2);
        assertThat(h.periods).hasSize(2);
        assertThat(h.events).extracting(amendmentEventAppend -> amendmentEventAppend.eventType())
                .containsExactly(
                        DocumentBlockedUnitRecoveryService.EVENT_RECOVERY_COMMITTED,
                        DocumentBlockedUnitRecoveryService.EVENT_DOCUMENT_RECOVERY_FINALIZED);

        // Repeated call returns deterministic REPLAYED with zero duplicate effects
        RecoveryCommitResult replayed = h.service.recover(h.command(2));
        assertThat(replayed.outcome()).isEqualTo(RecoveryOutcome.REPLAYED);
        assertThat(replayed.replayed()).isTrue();
        assertThat(h.ledger).hasSize(2);
        assertThat(h.periods).hasSize(2);
        assertThat(h.events).hasSize(2);
    }

    @Test
    @DisplayName("rejects foreign tenant (404), invalid states (409), unsupported target (422), changed digest (409), and invalid actor (403)")
    void negativeSecurityValidationAndConflictGuards() {
        RecoveryHarness h = new RecoveryHarness(true);
        h.seedPartialDocument("TARGET_CONTRACT_UNSET");

        // Blank / generic actor -> 403 ACTOR_REQUIRED
        assertThatThrownBy(() -> h.service.dryRun(new RecoveryCommand(
                h.document.getId(), 2, h.tenantId, " ", "ROLE_INTERNAL_INVOKE", "corr-1")))
                .isInstanceOfSatisfying(DocumentApplyException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(DocumentBlockedUnitRecoveryService.ACTOR_REQUIRED);
                });
        assertThatThrownBy(() -> h.service.recover(new RecoveryCommand(
                h.document.getId(), 2, h.tenantId, "system", "ROLE_INTERNAL_INVOKE", "corr-1")))
                .isInstanceOfSatisfying(DocumentApplyException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(DocumentBlockedUnitRecoveryService.ACTOR_REQUIRED);
                });

        // Foreign tenant -> 404
        assertThatThrownBy(() -> h.service.dryRun(new RecoveryCommand(
                h.document.getId(), 2, UUID.randomUUID(), "ops-svc", "ROLE_INTERNAL_INVOKE", "corr-1")))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> h.service.recover(new RecoveryCommand(
                h.document.getId(), 2, UUID.randomUUID(), "ops-svc", "ROLE_INTERNAL_INVOKE", "corr-1")))
                .isInstanceOf(ResourceNotFoundException.class);

        // Already-APPLIED non-recovered sibling -> 409 RECOVERY_INVALID_STATE
        assertThatThrownBy(() -> h.service.recover(h.command(1)))
                .isInstanceOfSatisfying(DocumentApplyException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(DocumentBlockedUnitRecoveryService.RECOVERY_INVALID_STATE);
                });

        // Changed signed content -> 409 DIGEST_CONFLICT
        h.lines.set(1, new ApplyLine(h.lines.get(1).id(), 2, 2, ActionCode.ADD, null,
                new BigDecimal("99"), START, END, "pb-1", "prod", BigDecimal.TEN));
        assertThatThrownBy(() -> h.service.recover(h.command(2)))
                .isInstanceOfSatisfying(DocumentApplyException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(DocumentBlockedUnitRecoveryService.DIGEST_CONFLICT);
                });

        // Unsupported target type -> 422 UNSUPPORTED_TARGET_TYPE
        h.unit(2).setTargetType(ApplyTargetType.ENTITLEMENT);
        assertThatThrownBy(() -> h.service.dryRun(h.command(2)))
                .isInstanceOfSatisfying(DocumentApplyException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(DocumentBlockedUnitRecoveryService.UNSUPPORTED_TARGET_TYPE);
                });

        // Invalid document status (EXECUTED) -> 409 RECOVERY_INVALID_STATE
        h.unit(2).setTargetType(ApplyTargetType.SUBSCRIPTION);
        h.document.setStatus(AmendmentDocumentStatus.EXECUTED);
        assertThatThrownBy(() -> h.service.dryRun(h.command(2)))
                .isInstanceOfSatisfying(DocumentApplyException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(DocumentBlockedUnitRecoveryService.RECOVERY_INVALID_STATE);
                });
    }

    private static final class RecoveryHarness {
        final UUID tenantId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        final AmendmentDocument document;
        final List<AmendmentApplicationUnit> units = new ArrayList<>();
        final List<ApplyLine> lines = new ArrayList<>();
        final List<SubscriptionRatePeriod> periods = new ArrayList<>();
        final ConcurrentHashMap<String, DocumentApplyLedgerEntry> ledger = new ConcurrentHashMap<>();
        final List<AmendmentEventAppend> events = new ArrayList<>();
        final DocumentApplyGateway gateway;
        final DocumentBlockedUnitRecoveryService service;
        private final ConcurrentHashMap<Long, Subscription> subs = new ConcurrentHashMap<>();
        private final AtomicLong periodIds = new AtomicLong(100);

        RecoveryHarness(boolean assetLifecycleReady) {
            document = AmendmentDocument.builder()
                    .id(UUID.randomUUID())
                    .tenantId(tenantId)
                    .contractId(UUID.randomUUID())
                    .status(AmendmentDocumentStatus.PARTIALLY_APPLIED)
                    .currentRevisionNo(1)
                    .executedRevisionNo(1)
                    .createdBy("creator")
                    .build();

            AmendmentDocumentRepository docRepo = mock(AmendmentDocumentRepository.class);
            AmendmentApplicationUnitRepository unitRepo = mock(AmendmentApplicationUnitRepository.class);
            DocumentApplyLedgerRepository ledgerRepo = mock(DocumentApplyLedgerRepository.class);
            SubscriptionRepository subRepo = mock(SubscriptionRepository.class);
            SubscriptionRatePeriodRepository rateRepo = mock(SubscriptionRatePeriodRepository.class);
            AmendmentEventWriter writer = mock(AmendmentEventWriter.class);
            gateway = mock(DocumentApplyGateway.class);
            EntityManager em = mock(EntityManager.class);
            AssetLifecycleReadiness readiness = mock(AssetLifecycleReadiness.class);
            when(readiness.isReady()).thenReturn(assetLifecycleReady);
            when(readiness.isTenantScoped()).thenReturn(false);

            when(docRepo.findById(any())).thenAnswer(inv ->
                    document.getId().equals(inv.getArgument(0)) ? Optional.of(document) : Optional.empty());
            when(docRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(unitRepo.findByDocumentIdOrderByDependencyOrderAscUnitNoAsc(any())).thenAnswer(_ ->
                    units.stream().sorted(Comparator.comparing((AmendmentApplicationUnit unit) -> unit.getDependencyOrder())
                            .thenComparing(unit -> unit.getUnitNo())).toList());
            when(unitRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(ledgerRepo.findById(any())).thenAnswer(inv -> {
                DocumentApplyLedgerEntry.Key k = inv.getArgument(0);
                return Optional.ofNullable(ledger.get(k.getDocumentId() + ":" + k.getUnitNo()));
            });
            when(ledgerRepo.findByTenantIdAndDocumentIdAndUnitNo(any(), any(), any())).thenAnswer(inv -> {
                UUID tid = inv.getArgument(0);
                UUID docId = inv.getArgument(1);
                Integer unitNo = inv.getArgument(2);
                return Optional.ofNullable(ledger.get(docId + ":" + unitNo))
                        .filter(e -> tid.equals(e.getTenantId()));
            });
            when(ledgerRepo.save(any())).thenAnswer(inv -> {
                DocumentApplyLedgerEntry e = inv.getArgument(0);
                ledger.put(e.getDocumentId() + ":" + e.getUnitNo(), e);
                return e;
            });
            when(subRepo.findById(anyLong())).thenAnswer(inv -> Optional.ofNullable(subs.get(inv.getArgument(0))));
            when(subRepo.findByIdForUpdate(anyLong())).thenAnswer(inv -> Optional.ofNullable(subs.get(inv.getArgument(0))));
            when(subRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(rateRepo.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(anyLong()))
                    .thenAnswer(inv -> {
                        Long subId = inv.getArgument(0);
                        return periods.stream().filter(p -> subId.equals(p.getSubscriptionId()) && !p.isDeleted()).toList();
                    });
            when(rateRepo.save(any())).thenAnswer(inv -> {
                SubscriptionRatePeriod p = inv.getArgument(0);
                if (p.getId() == null) {
                    p.setId(periodIds.incrementAndGet());
                    periods.add(p);
                }
                return p;
            });
            when(rateRepo.saveAndFlush(any())).thenAnswer(inv -> rateRepo.save(inv.getArgument(0)));
            doAnswer(inv -> {
                events.add(inv.getArgument(0));
                return null;
            }).when(writer).appendApplyDecision(any());

            when(gateway.lines(any(), anyInt())).thenAnswer(_ -> List.copyOf(lines));
            when(gateway.subscription(any())).thenAnswer(inv -> {
                String uuid = inv.getArgument(0);
                return subs.values().stream()
                        .filter(s -> uuid.equals(s.getUuid()))
                        .findFirst()
                        .map(s -> new ApplyTarget(s.getId(), s.getUuid(), s.getCommercialRevision()));
            });
            when(gateway.targetContractMembership(anyLong(), any(), any())).thenReturn(TargetContractMembership.MATCHED);
            when(gateway.contractTenantBlock(anyLong())).thenReturn(null);
            when(gateway.contractCustomerAccountBlock(anyLong())).thenReturn(null);

            AbstractPlatformTransactionManager txManager = new AbstractPlatformTransactionManager() {
                @Override
                protected Object doGetTransaction() {
                    return new Object();
                }

                @Override
                protected void doBegin(Object transaction, TransactionDefinition definition) {
                }

                @Override
                protected void doCommit(DefaultTransactionStatus status) {
                }

                @Override
                protected void doRollback(DefaultTransactionStatus status) {
                }
            };

            service = new DocumentBlockedUnitRecoveryService(
                    docRepo, unitRepo, ledgerRepo, subRepo, rateRepo, writer, gateway, txManager, em, readiness);
        }

        void seedPartialDocument(String unit2BlockReason) {
            Subscription sub1 = Subscription.builder()
                    .id(1L).uuid(UUID.randomUUID().toString()).commercialRevision(1L)
                    .contractId(document.getContractId()).tenantId(tenantId)
                    .status(SubscriptionStatus.ACTIVE).startDate(START).endDate(END).build();
            Subscription sub2 = Subscription.builder()
                    .id(2L).uuid(UUID.randomUUID().toString()).commercialRevision(0L)
                    .contractId(document.getContractId()).tenantId(tenantId)
                    .status(SubscriptionStatus.ACTIVE).startDate(START).endDate(END).build();
            subs.put(1L, sub1);
            subs.put(2L, sub2);

            ApplyLine line1 = new ApplyLine(UUID.randomUUID(), 1, 1, ActionCode.ADD, null,
                    BigDecimal.ONE, START, END, "pb-1", "prod", BigDecimal.TEN);
            ApplyLine line2 = new ApplyLine(UUID.randomUUID(), 2, 2, ActionCode.ADD, null,
                    BigDecimal.ONE, START, END, "pb-1", "prod", BigDecimal.TEN);
            lines.add(line1);
            lines.add(line2);

            AmendmentApplicationUnit u1 = AmendmentApplicationUnit.builder()
                    .documentId(document.getId()).unitNo(1).tenantId(tenantId).dependencyOrder(1)
                    .targetType(ApplyTargetType.SUBSCRIPTION).targetRef(sub1.getUuid())
                    .observedCommercialRevision(0L).appliedCommercialRevision(1L)
                    .status(ApplicationUnitStatus.APPLIED).attemptRevisionNo(1).build();
            AmendmentApplicationUnit u2 = AmendmentApplicationUnit.builder()
                    .documentId(document.getId()).unitNo(2).tenantId(tenantId).dependencyOrder(2)
                    .targetType(ApplyTargetType.SUBSCRIPTION).targetRef(sub2.getUuid())
                    .observedCommercialRevision(0L)
                    .status(ApplicationUnitStatus.BLOCKED).blockReason(unit2BlockReason)
                    .attemptRevisionNo(1).build();

            ApplyCommand applyCmd = command(2).toApplyCommand();
            String d1 = DocumentApplyDigest.unitDigest(document.getId(), u1, List.of(line1));
            String d2 = DocumentApplyDigest.unitDigest(document.getId(), u2, List.of(line2));
            u1.setApplyKeyDigest(d1);
            u1.setAttemptPinFingerprint(DocumentApplyOrchestrator.pinFingerprint(document, u1, applyCmd));
            u2.setApplyKeyDigest(d2);
            u2.setAttemptPinFingerprint(DocumentApplyOrchestrator.pinFingerprint(document, u2, applyCmd));
            units.add(u1);
            units.add(u2);

            ledger.put(document.getId() + ":1", DocumentApplyLedgerEntry.builder()
                    .documentId(document.getId()).unitNo(1).tenantId(tenantId)
                    .applyKeyDigest(d1).createdBy("quote-service").build());
            periods.add(SubscriptionRatePeriod.builder()
                    .id(1L).subscriptionId(1L).acceptedLineUuid("acc-1").sequence(1)
                    .startDate(START).endDate(END).effectiveEndDate(END).quantity(BigDecimal.ONE).build());
        }

        AmendmentApplicationUnit unit(int unitNo) {
            return units.stream().filter(u -> u.getUnitNo() == unitNo).findFirst().orElseThrow();
        }

        RecoveryCommand command(int unitNo) {
            return new RecoveryCommand(document.getId(), unitNo, tenantId, "ops-svc",
                    "ROLE_INTERNAL_INVOKE", "corr-rec");
        }
    }
}
