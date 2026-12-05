package com.opencrm.crm.retention;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.LegalHoldPlacedEvent;
import com.opencrm.security.CurrentActor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * PlaceLegalHold and ReleaseLegalHold (DRG-313 / BC-20-05), plus the purge guard every future purge must call.
 *
 * <p>A new hold writes its row and the {@code LegalHoldPlaced} outbox event in one transaction. Placing a hold the
 * record already has returns that hold and emits nothing. Releasing keeps the row (the table refuses DELETE) and
 * records who released it and why.
 *
 * <p>{@link EventContractRegistry#LEGAL_HOLD_PLACED_V1} is published from this class only (ADR-018 D9).
 */
@Service
public class LegalHoldService {

    /** The outcome of a placement: the active hold, and whether this call created it. */
    public record PlaceResult(LegalHoldStore.HoldRow hold, boolean created) {
    }

    private final LegalHoldStore store;
    private final OutboxEventPublisher outboxEventPublisher;
    private final CurrentActor currentActor;
    private final Clock clock;

    public LegalHoldService(LegalHoldStore store, OutboxEventPublisher outboxEventPublisher,
                            CurrentActor currentActor,
                            Clock clock) {
        this.store = store;
        this.outboxEventPublisher = outboxEventPublisher;
        this.currentActor = currentActor;
        this.clock = clock;
    }

    @Transactional
    public PlaceResult place(String tenant, LegalHoldRequest request) {
        RetentionRecordType type = RetentionRecordType.parse(request.recordType());
        String recordId = requireRecordUuid(request.recordId());
        String actor = RetentionActors.require(currentActor);
        LegalHoldStore.HoldRow candidate = new LegalHoldStore.HoldRow(UUID.randomUUID().toString(), tenant, type,
                recordId, request.reason().strip(), actor, clock.instant(), null, null, null);

        return store.insertIfAbsent(candidate)
                .map(created -> {
                    outboxEventPublisher.publish(
                            "LegalHold",
                            created.holdId(),
                            EventContractRegistry.LEGAL_HOLD_PLACED_V1,
                            new LegalHoldPlacedEvent(created.holdId(), created.tenant(), created.recordType().name(),
                                    created.recordId(), created.placedBy(), created.placedAt()));
                    return new PlaceResult(created, true);
                })
                .orElseGet(() -> new PlaceResult(store.findActive(tenant, type, recordId)
                        .orElseThrow(() -> new BusinessException(
                                "The record's hold changed while it was being placed; retry",
                                HttpStatus.CONFLICT, "LEGAL_HOLD_CONCURRENT_CHANGE")), false));
    }

    @Transactional
    public LegalHoldResponse release(String tenant, String holdId, LegalHoldReleaseRequest request) {
        LegalHoldStore.HoldRow hold = store.findByHoldId(tenant, holdId)
                .orElseThrow(() -> new ResourceNotFoundException("Legal hold", holdId));
        if (!hold.active()) {
            return LegalHoldResponse.of(hold);
        }
        String actor = RetentionActors.require(currentActor);
        return store.release(tenant, holdId, actor, request.reason().strip(), clock.instant())
                .or(() -> store.findByHoldId(tenant, holdId))
                .map(LegalHoldResponse::of)
                .orElseThrow(() -> new ResourceNotFoundException("Legal hold", holdId));
    }

    @Transactional(readOnly = true)
    public List<LegalHoldResponse> list(String tenant, boolean activeOnly) {
        return store.list(tenant, activeOnly).stream().map(LegalHoldResponse::of).toList();
    }

    /** The subset of {@code recordIds} under an active hold in the tenant. */
    @Transactional(readOnly = true)
    public Set<String> heldRecordIds(String tenant, RetentionRecordType type, Collection<String> recordIds) {
        return store.activeRecordIds(tenant, type, recordIds);
    }

    /**
     * Purge guard. Throws 409 {@code LEGAL_HOLD_ACTIVE} when the record has an active hold. A purge must call this
     * inside the transaction that deletes, and should also delete with a {@code NOT EXISTS} hold predicate so a hold
     * placed between check and delete still wins (see the DRG-313 brief).
     */
    @Transactional(readOnly = true)
    public void assertPurgeAllowed(String tenant, RetentionRecordType type, String recordId) {
        if (store.findActive(tenant, type, recordId).isPresent()) {
            throw new BusinessException("The record is under legal hold and cannot be purged",
                    HttpStatus.CONFLICT, "LEGAL_HOLD_ACTIVE");
        }
    }

    private static String requireRecordUuid(String raw) {
        try {
            return UUID.fromString(raw.strip()).toString();
        } catch (RuntimeException ex) {
            throw new BusinessException("recordId must be the record's public UUID",
                    HttpStatus.BAD_REQUEST, "RETENTION_RECORD_ID_INVALID");
        }
    }
}
