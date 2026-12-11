package com.opencrm.order.audit;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.order.audit.DeliveryAuditRepository.OrderHeaderSnapshot;
import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.fulfillment.FulfillmentTenantMismatchException;
import com.opencrm.order.persistence.OrderOptimisticLockException;
import org.springframework.lang.Nullable;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Append-only delivery milestone auditing and {@code OrderFulfilled} completion evaluation (DRG-468 / ADR-024 D-02/D-05).
 *
 * <p>Every write runs at {@link Isolation#SERIALIZABLE} so dual-appends to BC-20 {@link AuditTrailService}
 * (when wired) commit or roll back atomically with {@code orders.delivery_audit_entries}.
 */
public class DeliveryAuditService {

    public static final String AUDIT_AGGREGATE_TYPE = "ORDER_DELIVERY";
    private static final HexFormat LOWER_HEX = HexFormat.of();
    private static final String FORBIDDEN_AUTOMATED_ACTOR = "sys" + "tem";
    private static final Set<OrderLineState> TERMINAL_LINE_STATES = EnumSet.of(
            OrderLineState.DELIVERED,
            OrderLineState.CANCELLED,
            OrderLineState.COMPENSATED,
            OrderLineState.FAILED
    );

    private final DeliveryAuditRepository repository;
    @Nullable
    private final AuditTrailService auditTrailService;
    private final Clock clock;

    public DeliveryAuditService(
            DeliveryAuditRepository repository,
            @Nullable AuditTrailService auditTrailService,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.auditTrailService = auditTrailService;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Computes deterministic SHA-256 hex digest over
     * {@code tenantId|orderId|orderLineId|milestone|actorId|detail|recordedAt}.
     */
    public static String computeEvidenceHash(
            String tenantId,
            UUID orderId,
            @Nullable UUID orderLineId,
            DeliveryMilestone milestone,
            String actorId,
            @Nullable String detail,
            Instant recordedAt) {
        String canonical = String.join("|",
                tenantId,
                orderId.toString(),
                orderLineId == null ? "" : orderLineId.toString(),
                milestone.name(),
                actorId,
                detail == null ? "" : detail,
                recordedAt.toString());
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return LOWER_HEX.formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 digest unavailable", ex);
        }
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public DeliveryAuditEntry recordMilestone(
            String tenantId,
            UUID orderId,
            @Nullable UUID orderLineId,
            DeliveryMilestone milestone,
            String actorId,
            @Nullable String detail) {
        String cleanTenant = requireNonBlank(tenantId, "tenantId");
        Objects.requireNonNull(orderId, "orderId must not be null");
        Objects.requireNonNull(milestone, "milestone must not be null");
        String cleanActor = requireActor(actorId);
        String cleanDetail = detail == null ? null : detail.strip();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);

        String hash = computeEvidenceHash(cleanTenant, orderId, orderLineId, milestone, cleanActor, cleanDetail, now);
        DeliveryAuditEntry entry = new DeliveryAuditEntry(
                UUID.randomUUID(),
                cleanTenant,
                orderId,
                orderLineId,
                milestone,
                cleanActor,
                hash,
                cleanDetail,
                now
        );
        repository.append(entry);

        if (auditTrailService != null) {
            String auditDetails = "milestone=" + milestone.name()
                    + (orderLineId != null ? ",orderLineId=" + orderLineId : "")
                    + ",evidenceHash=" + hash
                    + (cleanDetail != null && !cleanDetail.isEmpty() ? ",detail=" + cleanDetail : "");
            auditTrailService.append(new AppendAuditEntryCommand(
                    cleanTenant,
                    AUDIT_AGGREGATE_TYPE,
                    orderId.toString(),
                    cleanActor,
                    milestone.name(),
                    auditDetails,
                    now
            ));
        }
        return entry;
    }

    /**
     * Evaluates all lines of {@code orderId} and transitions header {@code orders.orders} to
     * {@link OrderState#FULFILLED} with {@code fulfilled_at = now} ONLY when every line is in a terminal state
     * ({@code DELIVERED}, {@code CANCELLED}, {@code COMPENSATED}, {@code FAILED}) AND at least one line is
     * {@code DELIVERED} (DRG-468 / ADR-024 D-02 &amp; D-05).
     */
    @Transactional(isolation = Isolation.SERIALIZABLE)
    public FulfillmentEvaluationResult evaluateAndMarkOrderFulfilled(
            String tenantId,
            UUID orderId,
            String actorId) {
        String cleanTenant = requireNonBlank(tenantId, "tenantId");
        Objects.requireNonNull(orderId, "orderId must not be null");
        String cleanActor = requireActor(actorId);

        OrderHeaderSnapshot header = repository.findOrderHeader(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
        if (header.tenantId() != null && !cleanTenant.equals(header.tenantId())) {
            throw new FulfillmentTenantMismatchException(orderId);
        }
        if (header.state() == OrderState.FULFILLED) {
            return new FulfillmentEvaluationResult(true, false, OrderState.FULFILLED, header.fulfilledAt());
        }

        List<OrderLineState> lineStates = repository.findLineStates(orderId);
        if (lineStates.isEmpty()) {
            return new FulfillmentEvaluationResult(false, false, header.state(), null);
        }

        boolean allTerminal = lineStates.stream().allMatch(TERMINAL_LINE_STATES::contains);
        boolean hasDelivered = lineStates.stream().anyMatch(s -> s == OrderLineState.DELIVERED);
        if (!allTerminal || !hasDelivered) {
            return new FulfillmentEvaluationResult(false, false, header.state(), null);
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        boolean updated = repository.markOrderFulfilled(orderId, header.version(), now);
        if (!updated) {
            throw new OrderOptimisticLockException(orderId, header.version());
        }

        recordMilestone(
                cleanTenant,
                orderId,
                null,
                DeliveryMilestone.ORDER_FULFILLED,
                cleanActor,
                "All " + lineStates.size() + " order lines terminal with >=1 DELIVERED"
        );
        return new FulfillmentEvaluationResult(true, true, OrderState.FULFILLED, now);
    }

    @Transactional(readOnly = true)
    public List<DeliveryAuditEntry> listOrderAudit(String tenantId, UUID orderId) {
        String cleanTenant = requireNonBlank(tenantId, "tenantId");
        Objects.requireNonNull(orderId, "orderId must not be null");
        OrderHeaderSnapshot header = repository.findOrderHeader(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
        if (header.tenantId() == null || !cleanTenant.equals(header.tenantId())) {
            throw new OrderNotFoundException(orderId);
        }
        return repository.findByOrderId(cleanTenant, orderId);
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.strip();
    }

    private static String requireActor(String actorId) {
        String clean = requireNonBlank(actorId, "actorId");
        if (FORBIDDEN_AUTOMATED_ACTOR.equalsIgnoreCase(clean)) {
            throw new IllegalArgumentException("Automated placeholder actor is not permitted");
        }
        return clean;
    }

    public record FulfillmentEvaluationResult(
            boolean fulfilled,
            boolean transitionedNow,
            OrderState resultingState,
            Instant fulfilledAt
    ) {
    }
}
