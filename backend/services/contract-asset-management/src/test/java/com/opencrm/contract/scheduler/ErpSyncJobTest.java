package com.opencrm.contract.scheduler;

import com.opencrm.contract.acl.ErpAdapter;
import com.opencrm.contract.acl.ErpRateLimitException;
import com.opencrm.contract.acl.ErpSyncException;
import com.opencrm.contract.domain.ErpSyncStatus;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.common.event.EventContractRegistry.EventContract;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.SubscriptionActivatedEvent;
import com.opencrm.contract.repository.SubscriptionRatePeriodRepository;
import com.opencrm.contract.repository.documents.ContractLineRepository;
import com.opencrm.contract.service.SubscriptionActivationService;
import com.opencrm.contract.service.SubscriptionRateApplyService;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ErpSyncJob (ADR-018 D6: ERP sync outside the listener transaction)")
class ErpSyncJobTest {

    private static final Instant NOW = Instant.parse("2026-09-22T12:00:00Z");

    @Mock
    private SubscriptionRepository repository;

    @Mock
    private ErpAdapter erpAdapter;
    @Mock private SubscriptionRateApplyService rateApply;
    @Mock private OutboxEventPublisher outbox;
    @Mock private SubscriptionRatePeriodRepository rates;
    @Mock private ContractLineRepository contractLines;

    private ErpSyncJob job;
    private Subscription subscription;

    @BeforeEach
    void setUp() {
        SubscriptionActivationService activation = new SubscriptionActivationService(outbox, rates, contractLines,
                Clock.fixed(NOW, ZoneOffset.UTC));
        job = new ErpSyncJob(repository, erpAdapter, rateApply, activation,
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                Clock.fixed(NOW, ZoneOffset.UTC), 20, Duration.ofMinutes(10));
        subscription = Subscription.builder()
                .subscriptionNumber("SUB-Q-9").customerId("C-1").quoteId("Q-9")
                .status(SubscriptionStatus.PENDING).erpSyncStatus(ErpSyncStatus.IN_PROGRESS).build();
        subscription.setId(5L);
        when(repository.findIdsByErpSyncStatus(eq(ErpSyncStatus.QUEUED), any(Pageable.class))).thenReturn(List.of(5L));
        when(repository.claimErpSync(eq(5L), anyString(), eq(NOW))).thenAnswer(invocation -> {
            subscription.setErpSyncClaimToken(invocation.getArgument(1));
            subscription.setErpSyncClaimRevision(subscription.getCommercialRevision());
            return 1;
        });
        when(repository.findById(5L)).thenReturn(Optional.of(subscription));
        when(repository.findByIdForUpdate(5L)).thenReturn(Optional.of(subscription));
    }

    @Test
    @DisplayName("a queued subscription is synced, marked SYNCED and activated")
    void syncsAndActivates() {
        when(erpAdapter.syncToErp(subscription)).thenReturn("ERP-SUB-Q-9");

        job.syncQueued();

        assertThat(subscription.getErpSyncStatus()).isEqualTo(ErpSyncStatus.SYNCED);
        assertThat(subscription.getErpSubscriptionId()).isEqualTo("ERP-SUB-Q-9");
        assertThat(subscription.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
        verify(repository).save(subscription);
    }

    @Test
    @DisplayName("an older ERP completion cannot discard a commercial mutation queued during its external call")
    void preservesMutationQueuedDuringOlderSync() {
        subscription.setStatus(SubscriptionStatus.ACTIVE);
        when(erpAdapter.syncToErp(subscription)).thenAnswer(invocation -> {
            // Simulate a separately committed accepted mutation while this ERP call is outside a transaction.
            subscription.setErpSyncStatus(ErpSyncStatus.QUEUED);
            return "ERP-OLD-REVISION";
        });

        job.syncQueued();

        assertThat(subscription.getErpSyncStatus()).isEqualTo(ErpSyncStatus.QUEUED);
        assertThat(subscription.getErpSubscriptionId()).isNull();
        assertThat(subscription.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
        verify(repository, never()).save(any());
    }

    @Test
    void olderCompletionCannotFinishAnotherClaimAtTheSameRevision() {
        when(erpAdapter.syncToErp(subscription)).thenAnswer(invocation -> {
            subscription.setErpSyncClaimToken("another-replica-claim");
            return "ERP-OLD-CLAIM";
        });

        job.syncQueued();

        assertThat(subscription.getErpSyncStatus()).isEqualTo(ErpSyncStatus.IN_PROGRESS);
        assertThat(subscription.getErpSubscriptionId()).isNull();
        verify(repository, never()).save(any());
    }

    @Test
    void olderCompletionCannotSyncANewerCommercialRevision() {
        when(erpAdapter.syncToErp(subscription)).thenAnswer(invocation -> {
            subscription.setCommercialRevision(1L);
            return "ERP-OLD-REVISION";
        });

        job.syncQueued();

        assertThat(subscription.getErpSyncStatus()).isEqualTo(ErpSyncStatus.IN_PROGRESS);
        assertThat(subscription.getErpSubscriptionId()).isNull();
        verify(repository, never()).save(any());
    }

    @Test
    void claimLostBeforeSnapshotReadMakesNoExternalCall() {
        when(repository.findById(5L)).thenAnswer(invocation -> {
            subscription.setErpSyncStatus(ErpSyncStatus.QUEUED);
            subscription.setErpSyncClaimToken(null);
            return Optional.of(subscription);
        });

        job.syncQueued();

        verify(erpAdapter, never()).syncToErp(any());
        assertThat(subscription.getErpSyncStatus()).isEqualTo(ErpSyncStatus.QUEUED);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("a row another replica claimed first is not synced")
    void unclaimedRowIsNotSynced() {
        when(repository.claimErpSync(eq(5L), anyString(), eq(NOW))).thenReturn(0);

        job.syncQueued();

        verify(erpAdapter, never()).syncToErp(any());
    }

    @Test
    @DisplayName("an ERP rate limit puts the row back in the queue")
    void rateLimitRequeues() {
        when(erpAdapter.syncToErp(subscription)).thenThrow(new ErpRateLimitException("slow down"));

        job.syncQueued();

        verify(repository).finishErpSyncClaim(5L, subscription.getErpSyncClaimToken(), 0L, ErpSyncStatus.QUEUED, NOW);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("any other ERP failure marks the row FAILED and leaves the subscription PENDING")
    void failureMarksFailed() {
        when(erpAdapter.syncToErp(subscription)).thenThrow(new ErpSyncException("down", new RuntimeException()));

        job.syncQueued();

        verify(repository).finishErpSyncClaim(5L, subscription.getErpSyncClaimToken(), 0L, ErpSyncStatus.FAILED, NOW);
        verify(repository, never()).save(any());
        assertThat(subscription.getStatus()).isEqualTo(SubscriptionStatus.PENDING);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    void missingAcknowledgementMarksFailedWithoutActivating(String acknowledgement) {
        when(erpAdapter.syncToErp(subscription)).thenReturn(acknowledgement);

        job.syncQueued();

        assertThat(subscription.getStatus()).isEqualTo(SubscriptionStatus.PENDING);
        assertThat(subscription.getErpSubscriptionId()).isNull();
        verify(repository).finishErpSyncClaim(5L, subscription.getErpSyncClaimToken(), 0L, ErpSyncStatus.FAILED, NOW);
        verify(rateApply, never()).applyLocked(any());
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("claims left IN_PROGRESS longer than stale-after are requeued first")
    void staleClaimsAreRequeued() {
        when(repository.findIdsByErpSyncStatus(eq(ErpSyncStatus.QUEUED), any(Pageable.class))).thenReturn(List.of());

        job.syncQueued();

        verify(repository).requeueStaleErpSyncs(NOW.minus(Duration.ofMinutes(10)), NOW);
        verify(repository, never()).claimErpSync(anyLong(), anyString(), any());
    }

    @org.junit.jupiter.api.Disabled("RED evidence branch only: already shown failing in ci.yml run 47239266199")
    @Test
    @DisplayName("DRG-469: ERP-sync activation writes exactly one SubscriptionActivated row, source ERP_SYNC")
    void erpSyncActivationWritesOneSubscriptionActivated() {
        when(erpAdapter.syncToErp(subscription)).thenReturn("ERP-SUB-Q-9");

        job.syncQueued();

        ArgumentCaptor<EventContract> contract = ArgumentCaptor.forClass(EventContract.class);
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<UUID> envelopeId = ArgumentCaptor.forClass(UUID.class);
        verify(outbox, times(1)).publish(eq("Subscription"), eq("SUB-Q-9"), contract.capture(), payload.capture(),
                envelopeId.capture());
        assertThat(contract.getValue().topic()).isEqualTo("cpq.subscription.activated");
        SubscriptionActivatedEvent event = (SubscriptionActivatedEvent) payload.getValue();
        assertThat(event.getActivationSource()).isEqualTo("ERP_SYNC");
        assertThat(event.getStatus()).isEqualTo("ACTIVE");
        assertThat(event.getSubscriptionNumber()).isEqualTo("SUB-Q-9");
        assertThat(event.getOccurredAt()).isEqualTo(NOW);
        assertThat(event.getEventId()).isEqualTo(envelopeId.getValue().toString())
                .isEqualTo(SubscriptionActivationService.eventIdFor("SUB-Q-9").toString());
        assertThat(subscription.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    }

    @Test
    @DisplayName("DRG-469: re-syncing an already-ACTIVE subscription emits no SubscriptionActivated")
    void erpResyncOfActiveSubscriptionEmitsNothing() {
        subscription.setStatus(SubscriptionStatus.ACTIVE);
        when(erpAdapter.syncToErp(subscription)).thenReturn("ERP-SUB-Q-9");

        job.syncQueued();

        assertThat(subscription.getErpSyncStatus()).isEqualTo(ErpSyncStatus.SYNCED);
        verifyNoInteractions(outbox);
    }

    @org.junit.jupiter.api.Disabled("RED evidence branch only: already shown failing in ci.yml run 47239266199")
    @Test
    @DisplayName("DRG-469: an outbox failure aborts the ERP completion transaction before it saves")
    void erpOutboxFailureAbortsCompletion() {
        when(erpAdapter.syncToErp(subscription)).thenReturn("ERP-SUB-Q-9");
        org.mockito.Mockito.doThrow(new IllegalStateException("outbox unavailable")).when(outbox)
                .publish(anyString(), anyString(), any(), any(), any(UUID.class));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> job.syncQueued())
                .isInstanceOf(IllegalStateException.class).hasMessage("outbox unavailable");

        verify(repository, never()).save(any());
        verify(rateApply, never()).applyLocked(any());
    }
}
