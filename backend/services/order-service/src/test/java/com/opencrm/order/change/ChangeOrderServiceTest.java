package com.opencrm.order.change;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.order.audit.DeliveryAuditEntry;
import com.opencrm.order.audit.DeliveryAuditRepository;
import com.opencrm.order.audit.DeliveryAuditService;
import com.opencrm.order.audit.DeliveryMilestone;
import com.opencrm.order.change.ChangeOrderRepository.OrderHeaderRecord;
import com.opencrm.order.change.ChangeOrderRepository.OrderLineRecord;
import com.opencrm.order.change.ChangeOrderService.ChangeOrderLineInput;
import com.opencrm.order.change.ChangeOrderService.CreateChangeOrderRequest;
import com.opencrm.order.change.ChangeOrderService.InFlightLineRevisionRequest;
import com.opencrm.order.change.ChangeOrderService.InFlightRevisionResult;
import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.domain.OrderSourceType;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.fulfillment.FulfillmentOrchestratorService;
import com.opencrm.order.fulfillment.FulfillmentRepository;
import com.opencrm.order.fulfillment.FulfillmentRequest;
import com.opencrm.order.fulfillment.FulfillmentSagaState;
import com.opencrm.order.fulfillment.FulfillmentStep;
import com.opencrm.order.fulfillment.FulfillmentTenantMismatchException;
import com.opencrm.order.saga.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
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
@DisplayName("DRG-467 ChangeOrderService unit tests")
class ChangeOrderServiceTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final Instant NOW = Instant.parse("2026-12-11T12:30:00Z");

    @Mock
    private ChangeOrderRepository changeOrderRepository;
    @Mock
    private FulfillmentRepository fulfillmentRepository;
    @Mock
    private FulfillmentOrchestratorService fulfillmentOrchestrator;
    @Mock
    private DeliveryAuditRepository deliveryAuditRepository;
    @Mock
    private AuditTrailService auditTrailService;

    private DeliveryAuditService deliveryAuditService;
    private ChangeOrderService service;
    private UUID orderId;
    private UUID lineId;

    @BeforeEach
    void setUp() {
        MutableClock clock = new MutableClock(NOW);
        deliveryAuditService = new DeliveryAuditService(deliveryAuditRepository, auditTrailService, clock);
        service = new ChangeOrderService(
                changeOrderRepository, fulfillmentRepository, fulfillmentOrchestrator, deliveryAuditService, clock);
        orderId = UUID.randomUUID();
        lineId = UUID.randomUUID();
    }

    @Test
    @DisplayName("pre-PNR in-flight cancel triggers reverse compensation and appends IN_FLIGHT_REVISED audit")
    void prePnrCancelTriggersCompensationAndAudit() {
        OrderHeaderRecord order = sampleOrder(orderId, TENANT_A, OrderState.IN_FULFILLMENT);
        OrderLineRecord line = sampleLine(lineId, orderId, TENANT_A, OrderLineState.DISPATCHED, null, null);
        UUID reqId = UUID.randomUUID();
        FulfillmentRequest running = new FulfillmentRequest(
                reqId, TENANT_A, orderId, lineId, FulfillmentSagaState.RUNNING,
                FulfillmentStep.PROVISION_TENANT_RESOURCE, null, null, 1L, NOW, NOW);
        FulfillmentRequest compensating = new FulfillmentRequest(
                reqId, TENANT_A, orderId, lineId, FulfillmentSagaState.COMPENSATING,
                FulfillmentStep.RESERVE_ENTITLEMENT, null, "In-flight cancel: customer requested", 2L, NOW, NOW);

        when(changeOrderRepository.findOrderById(orderId)).thenReturn(Optional.of(order));
        when(changeOrderRepository.findOrderLine(orderId, lineId)).thenReturn(Optional.of(line));
        when(fulfillmentRepository.findByTenantAndLine(TENANT_A, lineId)).thenReturn(Optional.of(running));
        when(fulfillmentOrchestrator.handleStepFailure(
                eq(TENANT_A), eq(reqId), eq(FulfillmentStep.PROVISION_TENANT_RESOURCE), eq(false), any()))
                .thenReturn(compensating);

        InFlightRevisionResult result = service.reviseOrCancelInFlightLine(
                new InFlightLineRevisionRequest(TENANT_A, orderId, lineId, true, null, null, "customer requested", "user:oid-1"));

        assertThat(result.cancelled()).isTrue();
        assertThat(result.compensationTriggered()).isTrue();
        verify(fulfillmentOrchestrator).handleStepFailure(
                eq(TENANT_A), eq(reqId), eq(FulfillmentStep.PROVISION_TENANT_RESOURCE), eq(false), any());
        ArgumentCaptor<DeliveryAuditEntry> auditCaptor = ArgumentCaptor.forClass(DeliveryAuditEntry.class);
        verify(deliveryAuditRepository).append(auditCaptor.capture());
        assertThat(auditCaptor.getValue().milestone()).isEqualTo(DeliveryMilestone.IN_FLIGHT_REVISED);
        assertThat(auditCaptor.getValue().orderLineId()).isEqualTo(lineId);
    }

    @Test
    @DisplayName("pre-PNR in-flight revision updates quantity and net amount")
    void prePnrRevisionUpdatesQuantityAndLogsMilestone() {
        OrderHeaderRecord order = sampleOrder(orderId, TENANT_A, OrderState.SUBMITTED);
        OrderLineRecord line = sampleLine(lineId, orderId, TENANT_A, OrderLineState.PENDING, null, null);
        when(changeOrderRepository.findOrderById(orderId)).thenReturn(Optional.of(order));
        when(changeOrderRepository.findOrderLine(orderId, lineId)).thenReturn(Optional.of(line));
        when(fulfillmentRepository.findByTenantAndLine(TENANT_A, lineId)).thenReturn(Optional.empty());

        InFlightRevisionResult result = service.reviseOrCancelInFlightLine(
                new InFlightLineRevisionRequest(TENANT_A, orderId, lineId, false, 5, null, "increase seats", "user:oid-1"));

        assertThat(result.cancelled()).isFalse();
        assertThat(result.resultingQuantity()).isEqualTo(5);
        verify(changeOrderRepository).updateInFlightLineRevision(
                eq(lineId), eq(5), eq(new BigDecimal("100.00")), eq(new BigDecimal("500.00")), eq(NOW));
        verify(deliveryAuditRepository).append(any(DeliveryAuditEntry.class));
    }

    @Test
    @DisplayName("post-PNR in-flight mutation is refused with HTTP 409 PNR_CROSSED and mutates nothing")
    void postPnrInFlightMutationRefusedWith409PnrCrossed() {
        OrderHeaderRecord order = sampleOrder(orderId, TENANT_A, OrderState.IN_FULFILLMENT);
        OrderLineRecord postPnrLine = sampleLine(
                lineId, orderId, TENANT_A, OrderLineState.DISPATCHED, NOW.minusSeconds(30), "DISPATCH_ACTIVATION");
        when(changeOrderRepository.findOrderById(orderId)).thenReturn(Optional.of(order));
        when(changeOrderRepository.findOrderLine(orderId, lineId)).thenReturn(Optional.of(postPnrLine));
        when(fulfillmentRepository.findByTenantAndLine(TENANT_A, lineId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.reviseOrCancelInFlightLine(
                new InFlightLineRevisionRequest(TENANT_A, orderId, lineId, true, null, null, "too late", "user:oid-1")))
                .isInstanceOf(PnrCrossedException.class)
                .satisfies(ex -> {
                    PnrCrossedException pnr = (PnrCrossedException) ex;
                    assertThat(pnr.httpStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(pnr.errorCode()).isEqualTo("PNR_CROSSED");
                    assertThat(pnr.pnrStep()).isEqualTo("DISPATCH_ACTIVATION");
                });

        verifyNoInteractions(fulfillmentOrchestrator, deliveryAuditRepository, auditTrailService);
        verify(changeOrderRepository, never()).cancelInFlightLine(any(), any());
        verify(changeOrderRepository, never()).updateInFlightLineRevision(any(), any(Integer.class), any(), any(), any());
    }

    @Test
    @DisplayName("post-PNR createChangeOrder creates new linked Order for all 6 actions leaving original lines untouched")
    void createChangeOrderLinksParentOrderAndAuditsWithoutMutatingParent() {
        OrderHeaderRecord parent = sampleOrder(orderId, TENANT_A, OrderState.FULFILLED);
        when(changeOrderRepository.findOrderById(orderId)).thenReturn(Optional.of(parent));
        when(changeOrderRepository.findOrderBySource(eq(TENANT_A), eq(OrderSourceType.QUOTE), eq("quote-1"), any(Integer.class)))
                .thenReturn(Optional.empty());
        when(changeOrderRepository.insertChangeOrderIfAbsent(any())).thenReturn(true);

        int amendmentNo = 1;
        List<OrderHeaderRecord> createdOrders = new ArrayList<>();
        for (ChangeOrderAction action : ChangeOrderAction.values()) {
            OrderHeaderRecord created = service.createChangeOrder(new CreateChangeOrderRequest(
                    TENANT_A,
                    orderId,
                    action,
                    amendmentNo++,
                    "Post-PNR " + action.name(),
                    "user:oid-2",
                    List.of(new ChangeOrderLineInput("ql-chg", "SKU-1", "Pro Plan", 2, new BigDecimal("250.00"), null))
            ));
            assertThat(created.id()).isNotEqualTo(orderId);
            assertThat(created.parentOrderId()).isEqualTo(orderId);
            assertThat(created.changeAction()).isEqualTo(action);
            assertThat(created.state()).isEqualTo(OrderState.SUBMITTED);
            assertThat(created.totalAmount()).isEqualByComparingTo(new BigDecimal("500.00"));
            createdOrders.add(created);
        }

        assertThat(createdOrders).hasSize(6);
        verify(changeOrderRepository, never()).cancelInFlightLine(any(), any());
        verify(changeOrderRepository, never()).updateInFlightLineRevision(any(), any(Integer.class), any(), any(), any());
        ArgumentCaptor<AppendAuditEntryCommand> bc20Captor = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
        verify(auditTrailService, org.mockito.Mockito.times(6)).append(bc20Captor.capture());
        assertThat(bc20Captor.getAllValues()).allSatisfy(cmd ->
                assertThat(cmd.action()).isEqualTo(DeliveryMilestone.CHANGE_ORDER_CREATED.name()));
    }

    @Test
    @DisplayName("cross-tenant change order request is refused with FulfillmentTenantMismatchException")
    void crossTenantChangeOrderRefused() {
        OrderHeaderRecord parent = sampleOrder(orderId, TENANT_A, OrderState.FULFILLED);
        when(changeOrderRepository.findOrderById(orderId)).thenReturn(Optional.of(parent));

        assertThatThrownBy(() -> service.createChangeOrder(new CreateChangeOrderRequest(
                TENANT_B, orderId, ChangeOrderAction.MODIFY, 1, "hijack", "user:oid-3",
                List.of(new ChangeOrderLineInput("ql-1", "SKU-1", "Plan", 1, BigDecimal.TEN, BigDecimal.TEN)))))
                .isInstanceOf(FulfillmentTenantMismatchException.class);
    }

    private static OrderHeaderRecord sampleOrder(UUID id, String tenant, OrderState state) {
        return new OrderHeaderRecord(
                id, tenant, OrderSourceType.QUOTE, "quote-1", 0, "cust-1", "USD",
                new BigDecimal("100.00"), state, null, null, null, 0L, NOW, NOW);
    }

    private static OrderLineRecord sampleLine(
            UUID id, UUID orderId, String tenant, OrderLineState state, Instant pnrAt, String pnrStep) {
        return new OrderLineRecord(
                id, orderId, tenant, 1, "SKU-1", "Pro Plan", 1,
                new BigDecimal("100.00"), new BigDecimal("100.00"), state, pnrAt, pnrStep);
    }
}
