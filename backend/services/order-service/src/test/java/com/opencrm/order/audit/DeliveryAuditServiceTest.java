package com.opencrm.order.audit;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.order.audit.DeliveryAuditRepository.OrderHeaderSnapshot;
import com.opencrm.order.audit.DeliveryAuditService.FulfillmentEvaluationResult;
import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.saga.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
@DisplayName("DRG-468 DeliveryAuditService & OrderFulfilled evaluation unit tests")
class DeliveryAuditServiceTest {

    private static final String TENANT_A = "tenant-a";
    private static final Instant NOW = Instant.parse("2026-12-11T12:35:00Z");

    @Mock
    private DeliveryAuditRepository repository;
    @Mock
    private AuditTrailService auditTrailService;

    private DeliveryAuditService service;
    private UUID orderId;

    @BeforeEach
    void setUp() {
        service = new DeliveryAuditService(repository, auditTrailService, new MutableClock(NOW));
        orderId = UUID.randomUUID();
    }

    @Test
    @DisplayName("recordMilestone computes deterministic 64-char SHA-256 evidenceHash and dual-appends to BC-20")
    void recordMilestoneComputesSha256EvidenceHashAndDualAppends() {
        UUID lineId = UUID.randomUUID();
        DeliveryAuditEntry entry = service.recordMilestone(
                TENANT_A, orderId, lineId, DeliveryMilestone.DELIVERED, "user:oid-1", "activation confirmed");

        String expectedHash = DeliveryAuditService.computeEvidenceHash(
                TENANT_A, orderId, lineId, DeliveryMilestone.DELIVERED, "user:oid-1", "activation confirmed", NOW);
        assertThat(entry.evidenceHash()).isEqualTo(expectedHash).matches("^[0-9a-f]{64}$");
        verify(repository).append(entry);

        ArgumentCaptor<AppendAuditEntryCommand> captor = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
        verify(auditTrailService).append(captor.capture());
        assertThat(captor.getValue().aggregateType()).isEqualTo(DeliveryAuditService.AUDIT_AGGREGATE_TYPE);
        assertThat(captor.getValue().action()).isEqualTo("DELIVERED");
        assertThat(captor.getValue().details()).contains(expectedHash);
    }

    @Test
    @DisplayName("evaluateAndMarkOrderFulfilled transitions ONLY when all lines terminal and >=1 DELIVERED")
    void evaluateAndMarkOrderFulfilledEnforcesTerminalAndDeliveredInvariants() {
        when(repository.findOrderHeader(orderId)).thenReturn(Optional.of(
                new OrderHeaderSnapshot(orderId, TENANT_A, OrderState.IN_FULFILLMENT, 2L, null)));

        // Still has PENDING line -> NOT fulfilled
        when(repository.findLineStates(orderId)).thenReturn(List.of(OrderLineState.DELIVERED, OrderLineState.PENDING));
        FulfillmentEvaluationResult withPending = service.evaluateAndMarkOrderFulfilled(TENANT_A, orderId, "user:oid-1");
        assertThat(withPending.fulfilled()).isFalse();
        assertThat(withPending.transitionedNow()).isFalse();
        verify(repository, never()).markOrderFulfilled(any(), any(Long.class), any());

        // All lines terminal, but ZERO DELIVERED -> NOT fulfilled
        when(repository.findLineStates(orderId)).thenReturn(List.of(OrderLineState.CANCELLED, OrderLineState.FAILED));
        FulfillmentEvaluationResult zeroDelivered = service.evaluateAndMarkOrderFulfilled(TENANT_A, orderId, "user:oid-1");
        assertThat(zeroDelivered.fulfilled()).isFalse();
        verify(repository, never()).markOrderFulfilled(any(), any(Long.class), any());

        // All lines terminal AND >=1 DELIVERED -> transitions to FULFILLED & records ORDER_FULFILLED
        when(repository.findLineStates(orderId)).thenReturn(List.of(OrderLineState.DELIVERED, OrderLineState.CANCELLED));
        when(repository.markOrderFulfilled(orderId, 2L, NOW)).thenReturn(true);
        FulfillmentEvaluationResult fulfilled = service.evaluateAndMarkOrderFulfilled(TENANT_A, orderId, "user:oid-1");
        assertThat(fulfilled.fulfilled()).isTrue();
        assertThat(fulfilled.transitionedNow()).isTrue();
        assertThat(fulfilled.resultingState()).isEqualTo(OrderState.FULFILLED);
        assertThat(fulfilled.fulfilledAt()).isEqualTo(NOW);
        verify(repository).markOrderFulfilled(orderId, 2L, NOW);
        verify(repository).append(any(DeliveryAuditEntry.class));
        verify(auditTrailService).append(any(AppendAuditEntryCommand.class));
    }

    @Test
    @DisplayName("evaluateAndMarkOrderFulfilled is idempotent when already FULFILLED")
    void evaluateAndMarkOrderFulfilledIsIdempotent() {
        Instant prior = NOW.minusSeconds(60);
        when(repository.findOrderHeader(orderId)).thenReturn(Optional.of(
                new OrderHeaderSnapshot(orderId, TENANT_A, OrderState.FULFILLED, 5L, prior)));

        FulfillmentEvaluationResult result = service.evaluateAndMarkOrderFulfilled(TENANT_A, orderId, "user:oid-1");
        assertThat(result.fulfilled()).isTrue();
        assertThat(result.transitionedNow()).isFalse();
        assertThat(result.fulfilledAt()).isEqualTo(prior);
        verifyNoInteractions(auditTrailService);
        verify(repository, never()).markOrderFulfilled(any(), any(Long.class), any());
    }

    @Test
    @DisplayName("listOrderAudit hides foreign-tenant orders behind OrderNotFoundException (404)")
    void listOrderAuditHidesCrossTenantOrders() {
        when(repository.findOrderHeader(orderId)).thenReturn(Optional.of(
                new OrderHeaderSnapshot(orderId, "tenant-other", OrderState.FULFILLED, 1L, NOW)));

        assertThatThrownBy(() -> service.listOrderAudit(TENANT_A, orderId))
                .isInstanceOf(OrderNotFoundException.class);
        verify(repository, never()).findByOrderId(any(), any());
    }
}
