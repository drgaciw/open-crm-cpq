package com.opencrm.contract.commitment;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

import java.sql.SQLException;
import java.util.Map;

import static com.opencrm.contract.commitment.MinimumSpendServiceTest.TENANT;
import static com.opencrm.contract.commitment.MinimumSpendTest.START;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CommitmentCloseAuditorTest {
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final AuditTrailService trail = mock(AuditTrailService.class);
    private final CommitmentCloseAuditor auditor = new CommitmentCloseAuditor(
            new StaticListableBeanFactory(Map.of("trail", trail)).getBeanProvider(AuditTrailService.class),
            transactions);

    @Test
    void rollbackPrecedesIndependentSerializableRefusalAndLongIdentifiersSurviveInDetails() {
        var close = new SimpleTransactionStatus();
        var refusal = new SimpleTransactionStatus();
        when(transactions.getTransaction(any())).thenReturn(close, refusal);
        var request = new ClosePeriod("x".repeat(255), 4, START, 1, null, "unverified");
        var conflict = CommitmentLedger.conflict();
        assertThatThrownBy(() -> auditor.close(TENANT, "caller", request, () -> { throw conflict; }))
                .isSameAs(conflict).hasMessage("Conflicting period, revision or source");

        var entry = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
        var order = inOrder(transactions, trail);
        order.verify(transactions).getTransaction(argThat(CommitmentCloseAuditorTest::independentSerializable));
        order.verify(transactions).rollback(close);
        order.verify(transactions).getTransaction(argThat(CommitmentCloseAuditorTest::independentSerializable));
        order.verify(trail).append(entry.capture());
        order.verify(transactions).commit(refusal);
        assertThat(entry.getValue().aggregateId()).isNotBlank().hasSizeLessThanOrEqualTo(100);
        var details = JsonMapper.builder().build().readTree(entry.getValue().details());
        assertThat(details.path("agreementId").asString()).isEqualTo(request.agreementId());
        assertThat(details.path("agreementVersion").asInt()).isEqualTo(4);
        assertThat(details.path("periodStart").asString()).isEqualTo(START.toString());
        assertThat(entry.getValue().details()).doesNotContain("unverified");
    }

    private static boolean independentSerializable(TransactionDefinition definition) {
        return definition.getIsolationLevel() == TransactionDefinition.ISOLATION_SERIALIZABLE
                && definition.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW;
    }

    @Test
    void serializationFailureAtCommitRestartsTheWholeAttempt() {
        var first = new SimpleTransactionStatus();
        var second = new SimpleTransactionStatus();
        when(transactions.getTransaction(any())).thenReturn(first, second);
        doThrow(new IllegalStateException(new SQLException("retry", "40001"))).when(transactions).commit(first);
        var ledger = mock(CommitmentLedger.class);
        when(ledger.recorded(any(), any(), anyInt(), any())).thenReturn(
                java.util.Optional.of(MinimumSpendServiceTest.RECORDED));
        var service = new MinimumSpendService(ledger, new CommitmentProperties(true), auditor);
        var row = service.close(TENANT, "caller", MinimumSpendServiceTest.input("invoice-1", 1, null));
        verify(ledger, times(2)).lock(TENANT, "A");
        verify(transactions).commit(second);
        verify(ledger).append(row);
    }

    @Test
    void auditFailureRollsBackSuccessAndIsObservableOnRefusal() {
        var failure = new IllegalStateException("audit unavailable");
        when(trail.append(any())).thenThrow(failure);
        var status = new SimpleTransactionStatus();
        when(transactions.getTransaction(any())).thenReturn(status);
        var ledger = mock(CommitmentLedger.class);
        when(ledger.recorded(any(), any(), anyInt(), any())).thenReturn(
                java.util.Optional.of(MinimumSpendServiceTest.RECORDED));
        var service = new MinimumSpendService(ledger, new CommitmentProperties(true), auditor);
        assertThatThrownBy(() -> service.close(TENANT, "caller", MinimumSpendServiceTest.input("invoice-1", 1, null)))
                .hasCause(failure).hasMessage("Commitment close audit failed");
        verify(transactions).rollback(status);
        assertThatThrownBy(() -> service.close(TENANT, "caller", null))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(e.getSuppressed()).singleElement().satisfies(
                        auditError -> assertThat(auditError).hasCause(failure)));
        verify(transactions, never()).commit(any());
    }

    @Test
    void missingIdentityCannotCreateAnAuditEntry() {
        auditor.malformed(null, "caller");
        auditor.malformed(TENANT, " ");
        verifyNoInteractions(trail, transactions);
    }

    @Test
    void embeddedNulCannotReachAPostgresTextParameter() {
        var ledger = mock(CommitmentLedger.class);
        var service = new MinimumSpendService(ledger, new CommitmentProperties(true), auditor);
        var request = new ClosePeriod("a\0b", 4, START, 1, null, null);
        assertThatThrownBy(() -> service.close(TENANT, "caller", request))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("INVALID_MINIMUM_SPEND"));
        verifyNoInteractions(ledger);
        verify(trail).append(argThat(entry -> !entry.aggregateId().contains("\0")
                && !entry.details().contains("\0")));
    }
}
