package com.opencrm.contract.documents.apply;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.ApplicationUnitStatus;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-582 Wave 11 closure tests: AC-S4-10 creator-cannot-apply SoD on Admin apply,
 * optional BC-20 AuditTrailService refusal audit outside unitTransaction, and AC-S4-5 CO_TERM_MISMATCH.
 */
@Tag("unit")
class DocumentApplySodAndCoTermTest {

    private static final LocalDate START = LocalDate.of(2026, 1, 1);
    private static final LocalDate END = LocalDate.of(2026, 12, 31);
    private static final LocalDate DAY = LocalDate.of(2026, 4, 1);

    @Test
    void creatorCannotApplyOwnDocumentExactMatch() {
        ApplyFixture fixture = new ApplyFixture();
        Subscription subscription = fixture.subscription(1L, 1L, START, END);
        var unit = fixture.unit(1, subscription, 1L);
        fixture.line(1, ActionCode.ADD, null, new BigDecimal("2.0000"), DAY, END, "pb-1");

        AuditTrailService auditTrailService = mock(AuditTrailService.class);
        AtomicBoolean txActiveDuringAudit = new AtomicBoolean(true);
        when(auditTrailService.append(any())).thenAnswer(invocation -> {
            txActiveDuringAudit.set(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        });
        fixture.orchestrator.setAuditTrailService(auditTrailService);

        ApplyCommand adminSelfApply = new ApplyCommand(
                fixture.document.getId(),
                fixture.tenantId,
                "document-creator",
                "ROLE_ADMIN",
                "corr-sod-exact",
                Map.of(),
                true);

        DocumentApplyException ex = catchThrowableOfType(
                () -> fixture.orchestrator.apply(adminSelfApply),
                DocumentApplyException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(ex.getErrorCode()).isEqualTo("CREATOR_CANNOT_APPLY");
        assertThat(txActiveDuringAudit.get()).isFalse();

        assertThat(unit.getStatus()).isEqualTo(ApplicationUnitStatus.PENDING);
        assertThat(fixture.ledger).isEmpty();
        assertThat(fixture.periods).isEmpty();
        assertThat(fixture.document.getStatus()).isEqualTo(AmendmentDocumentStatus.EXECUTED);

        assertThat(fixture.events).hasSize(1);
        assertThat(fixture.events.get(0).eventType()).isEqualTo(DocumentApplyOrchestrator.EVENT_REFUSED);
        assertThat(fixture.events.get(0).reasonCode()).isEqualTo("CREATOR_CANNOT_APPLY");
        assertThat(fixture.events.get(0).payloadRef()).contains("amendment creator cannot apply their own document");

        ArgumentCaptor<AppendAuditEntryCommand> captor = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
        verify(auditTrailService).append(captor.capture());
        AppendAuditEntryCommand auditEntry = captor.getValue();
        assertThat(auditEntry.tenantId()).isEqualTo(fixture.tenantId.toString());
        assertThat(auditEntry.aggregateType()).isEqualTo("AmendmentDocument");
        assertThat(auditEntry.aggregateId()).isEqualTo(fixture.document.getId().toString());
        assertThat(auditEntry.principal()).isEqualTo("document-creator");
        assertThat(auditEntry.action()).isEqualTo(DocumentApplyOrchestrator.EVENT_REFUSED);
        assertThat(auditEntry.details())
                .contains("reason=CREATOR_CANNOT_APPLY")
                .contains("authorities=ROLE_ADMIN")
                .contains("correlationId=corr-sod-exact")
                .contains("detail=amendment creator cannot apply their own document");
        assertThat(auditEntry.occurredAt()).isNotNull();
        assertThat(auditEntry.occurredAt().getNano() % 1_000).isZero();
    }

    @Test
    void creatorCannotApplyMatchesCaseInsensitiveAndTrimmedPrincipal() {
        ApplyFixture fixture = new ApplyFixture();
        Subscription subscription = fixture.subscription(1L, 1L, START, END);
        var unit = fixture.unit(1, subscription, 1L);
        fixture.line(1, ActionCode.ADD, null, new BigDecimal("2.0000"), DAY, END, "pb-1");

        AuditTrailService auditTrailService = mock(AuditTrailService.class);
        fixture.orchestrator.setAuditTrailService(auditTrailService);

        ApplyCommand adminSelfApply = new ApplyCommand(
                fixture.document.getId(),
                fixture.tenantId,
                "  DOCUMENT-CREATOR  ",
                "ROLE_ADMIN",
                "corr-sod-trim",
                Map.of(),
                true);

        DocumentApplyException ex = catchThrowableOfType(
                () -> fixture.orchestrator.apply(adminSelfApply),
                DocumentApplyException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(ex.getErrorCode()).isEqualTo("CREATOR_CANNOT_APPLY");
        assertThat(unit.getStatus()).isEqualTo(ApplicationUnitStatus.PENDING);
        assertThat(fixture.ledger).isEmpty();
        assertThat(fixture.document.getStatus()).isEqualTo(AmendmentDocumentStatus.EXECUTED);
        verify(auditTrailService).append(any());
    }

    @Test
    void nonCreatorAdminSucceeds() {
        ApplyFixture fixture = new ApplyFixture();
        Subscription subscription = fixture.subscription(1L, 1L, START, END);
        fixture.unit(1, subscription, 1L);
        fixture.line(1, ActionCode.ADD, null, new BigDecimal("2.0000"), DAY, END, "pb-1");

        AuditTrailService auditTrailService = mock(AuditTrailService.class);
        fixture.orchestrator.setAuditTrailService(auditTrailService);

        ApplyCommand nonCreatorAdmin = new ApplyCommand(
                fixture.document.getId(),
                fixture.tenantId,
                "ops-admin-2",
                "ROLE_ADMIN",
                "corr-sod-pass",
                Map.of(),
                true);

        ApplyResult result = fixture.orchestrator.apply(nonCreatorAdmin);

        assertThat(result.status()).isEqualTo(AmendmentDocumentStatus.APPLIED);
        assertThat(fixture.ledger).hasSize(1);
        assertThat(fixture.periods).hasSize(1);
        assertThat(fixture.eventsOfType(DocumentApplyOrchestrator.EVENT_REFUSED)).isZero();
        verifyNoInteractions(auditTrailService);
    }

    @Test
    void internalInvokeIsExemptFromCreatorSeparationEvenWhenCallerMatchesCreator() {
        ApplyFixture fixture = new ApplyFixture();
        Subscription subscription = fixture.subscription(1L, 1L, START, END);
        fixture.unit(1, subscription, 1L);
        fixture.line(1, ActionCode.ADD, null, new BigDecimal("2.0000"), DAY, END, "pb-1");

        AuditTrailService auditTrailService = mock(AuditTrailService.class);
        fixture.orchestrator.setAuditTrailService(auditTrailService);

        ApplyCommand internalCommand = new ApplyCommand(
                fixture.document.getId(),
                fixture.tenantId,
                "document-creator",
                "ROLE_INTERNAL_INVOKE",
                "corr-internal-exempt",
                Map.of());

        assertThat(internalCommand.enforceCreatorSeparation()).isFalse();
        ApplyResult result = fixture.orchestrator.apply(internalCommand);

        assertThat(result.status()).isEqualTo(AmendmentDocumentStatus.APPLIED);
        assertThat(fixture.ledger).hasSize(1);
        assertThat(fixture.periods).hasSize(1);
        verifyNoInteractions(auditTrailService);
    }

    @Test
    void notExecutedRefusalAuditsOutsideUnitTransactionWithMicrosPrecision() {
        ApplyFixture fixture = new ApplyFixture();
        fixture.document.setStatus(AmendmentDocumentStatus.DRAFT);
        Subscription subscription = fixture.subscription(1L, 1L, START, END);
        fixture.unit(1, subscription, 1L);
        fixture.line(1, ActionCode.ADD, null, new BigDecimal("2.0000"), DAY, END, "pb-1");

        AuditTrailService auditTrailService = mock(AuditTrailService.class);
        AtomicBoolean txActiveDuringAudit = new AtomicBoolean(true);
        when(auditTrailService.append(any())).thenAnswer(invocation -> {
            txActiveDuringAudit.set(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        });
        fixture.orchestrator.setAuditTrailService(auditTrailService);

        ApplyCommand adminApply = new ApplyCommand(
                fixture.document.getId(),
                fixture.tenantId,
                "ops-admin-2",
                "ROLE_ADMIN",
                "corr-not-exec",
                Map.of(),
                true);

        DocumentApplyException ex = catchThrowableOfType(
                () -> fixture.orchestrator.apply(adminApply),
                DocumentApplyException.class);

        assertThat(ex).isNotNull();
        assertThat(txActiveDuringAudit.get()).isFalse();
        ArgumentCaptor<AppendAuditEntryCommand> captor = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
        verify(auditTrailService).append(captor.capture());
        assertThat(captor.getValue().details()).contains("reason=NOT_EXECUTED").contains("correlationId=corr-not-exec");
        assertThat(captor.getValue().occurredAt().getNano() % 1_000).isZero();
    }

    @Test
    void coTermMismatchRecordsBlockedDecisionWithExplicitDetail() {
        ApplyFixture fixture = new ApplyFixture();
        Subscription subscription = fixture.subscription(1L, 1L, START, END);
        fixture.unit(1, subscription, 1L);
        when(fixture.gateway.contractEndDate(fixture.document.getContractId())).thenReturn(Optional.of(END));
        fixture.line(1, ActionCode.ADD, null, new BigDecimal("5.0000"), DAY, LocalDate.of(2026, 9, 30), "pb-1");

        ApplyResult result = fixture.apply();

        assertThat(result.status()).isEqualTo(AmendmentDocumentStatus.APPLY_BLOCKED);
        assertThat(result.unitOutcomes()).containsExactly(
                new ApplyResult.UnitOutcome(1, ApplicationUnitStatus.BLOCKED.name(), "CO_TERM_MISMATCH"));
        assertThat(DocumentApplyPeriods.detail("CO_TERM_MISMATCH"))
                .isEqualTo("the new period effective_to does not match the contract end date");
        assertThat(fixture.events)
                .filteredOn(event -> DocumentApplyOrchestrator.EVENT_UNIT_BLOCKED.equals(event.eventType()))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.reasonCode()).isEqualTo("CO_TERM_MISMATCH");
                    assertThat(event.payloadRef())
                            .isEqualTo("apply:CO_TERM_MISMATCH:the new period effective_to does not match the contract end date");
                });
        assertThat(fixture.periods).isEmpty();
        assertThat(fixture.ledger).isEmpty();
    }

    @Test
    void coTermMissingTakesPrecedenceWhenAddEffectiveToIsNull() {
        ApplyFixture fixture = new ApplyFixture();
        Subscription subscription = fixture.subscription(1L, 1L, START, END);
        var unit = fixture.unit(1, subscription, 1L);
        when(fixture.gateway.contractEndDate(fixture.document.getContractId())).thenReturn(Optional.of(END));
        fixture.line(1, ActionCode.ADD, null, new BigDecimal("5.0000"), DAY, null, "pb-1");

        ApplyResult result = fixture.apply();

        assertThat(result.status()).isEqualTo(AmendmentDocumentStatus.APPLY_BLOCKED);
        assertThat(unit.getBlockReason()).isEqualTo("CO_TERM_MISSING");
        assertThat(fixture.periods).isEmpty();
        assertThat(fixture.ledger).isEmpty();
    }
}
