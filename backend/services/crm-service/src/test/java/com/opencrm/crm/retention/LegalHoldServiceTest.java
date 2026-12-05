package com.opencrm.crm.retention;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.LegalHoldPlacedEvent;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class LegalHoldServiceTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final String RECORD = "3f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f";
    private static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");

    @Mock
    private LegalHoldStore store;
    @Mock
    private OutboxEventPublisher domainEvents;
    @Mock
    private CurrentActor currentActor;

    private LegalHoldService service;

    @BeforeEach
    void setUp() {
        service = new LegalHoldService(store, domainEvents, currentActor, Clock.fixed(NOW, ZoneOffset.UTC));
        lenient().when(currentActor.id()).thenReturn("user:alice");
    }

    @Test
    void placingANewHoldStoresItAndEmitsLegalHoldPlacedOnce() {
        when(store.insertIfAbsent(any())).thenAnswer(invocation -> Optional.of(invocation.getArgument(0)));

        LegalHoldService.PlaceResult result = service.place(TENANT_A,
                new LegalHoldRequest("contact", RECORD, "Litigation matter 7"));

        assertThat(result.created()).isTrue();
        assertThat(result.hold().recordType()).isEqualTo(RetentionRecordType.CONTACT);
        assertThat(result.hold().recordId()).isEqualTo(RECORD);
        assertThat(result.hold().placedBy()).isEqualTo("user:alice");
        assertThat(result.hold().placedAt()).isEqualTo(NOW);
        assertThat(result.hold().active()).isTrue();
        verify(domainEvents).publish("LegalHold", result.hold().holdId(), EventContractRegistry.LEGAL_HOLD_PLACED_V1,
                new LegalHoldPlacedEvent(result.hold().holdId(), TENANT_A, "CONTACT", RECORD, "user:alice", NOW));
    }

    @Test
    void placingAHoldThatIsAlreadyActiveReturnsItAndEmitsNothing() {
        LegalHoldStore.HoldRow existing = activeHold(TENANT_A, "h-1");
        when(store.insertIfAbsent(any())).thenReturn(Optional.empty());
        when(store.findActive(TENANT_A, RetentionRecordType.CONTACT, RECORD)).thenReturn(Optional.of(existing));

        LegalHoldService.PlaceResult result = service.place(TENANT_A,
                new LegalHoldRequest("CONTACT", RECORD, "Second request"));

        assertThat(result.created()).isFalse();
        assertThat(result.hold().holdId()).isEqualTo("h-1");
        verify(domainEvents, never()).publish(any(), any(), any(), any());
    }

    @Test
    void theAuditTrailIsNotAHoldOrRetentionSubject() {
        assertThatThrownBy(() -> service.place(TENANT_A, new LegalHoldRequest("AUDIT_ENTRY", RECORD, "x")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException business = (BusinessException) ex;
                    assertThat(business.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(business.getErrorCode()).isEqualTo("RETENTION_RECORD_TYPE_UNSUPPORTED");
                });
        verifyNoInteractions(store, domainEvents);
    }

    @Test
    void aRecordIdMustBeTheRecordsPublicUuid() {
        assertThatThrownBy(() -> service.place(TENANT_A, new LegalHoldRequest("DEAL", "42", "x")))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("RETENTION_RECORD_ID_INVALID");
        verifyNoInteractions(store, domainEvents);
    }

    @Test
    void releasingAnotherTenantsHoldLooksLikeAMissingHold() {
        when(store.findByHoldId(TENANT_B, "h-1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.release(TENANT_B, "h-1", new LegalHoldReleaseRequest("done")))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(store, never()).release(anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    void releasingRecordsWhoAndWhyAndKeepsTheRow() {
        LegalHoldStore.HoldRow active = activeHold(TENANT_A, "h-1");
        LegalHoldStore.HoldRow released = active.released("user:alice", NOW, "Matter closed");
        when(store.findByHoldId(TENANT_A, "h-1")).thenReturn(Optional.of(active));
        when(store.release(TENANT_A, "h-1", "user:alice", "Matter closed", NOW)).thenReturn(Optional.of(released));

        LegalHoldResponse response = service.release(TENANT_A, "h-1", new LegalHoldReleaseRequest("Matter closed"));

        assertThat(response.active()).isFalse();
        assertThat(response.releasedBy()).isEqualTo("user:alice");
        assertThat(response.releaseReason()).isEqualTo("Matter closed");
    }

    @Test
    void releasingAnAlreadyReleasedHoldChangesNothing() {
        LegalHoldStore.HoldRow released = activeHold(TENANT_A, "h-1").released("user:bob", NOW, "earlier");
        when(store.findByHoldId(TENANT_A, "h-1")).thenReturn(Optional.of(released));

        LegalHoldResponse response = service.release(TENANT_A, "h-1", new LegalHoldReleaseRequest("again"));

        assertThat(response.releasedBy()).isEqualTo("user:bob");
        verify(store, never()).release(anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    void aHeldRecordCannotBePurged() {
        when(store.findActive(TENANT_A, RetentionRecordType.ORGANIZATION, RECORD))
                .thenReturn(Optional.of(activeHold(TENANT_A, "h-1")));

        assertThatThrownBy(() -> service.assertPurgeAllowed(TENANT_A, RetentionRecordType.ORGANIZATION, RECORD))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException business = (BusinessException) ex;
                    assertThat(business.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(business.getErrorCode()).isEqualTo("LEGAL_HOLD_ACTIVE");
                });
    }

    @Test
    void anUnheldRecordPassesThePurgeGuard() {
        when(store.findActive(TENANT_A, RetentionRecordType.ORGANIZATION, RECORD)).thenReturn(Optional.empty());

        service.assertPurgeAllowed(TENANT_A, RetentionRecordType.ORGANIZATION, RECORD);
    }

    @Test
    void aHoldNeedsAnIdentifiedActor() {
        when(currentActor.id()).thenReturn(null);

        assertThatThrownBy(() -> service.place(TENANT_A, new LegalHoldRequest("LEAD", RECORD, "x")))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("ACTOR_REQUIRED");
        verifyNoInteractions(store, domainEvents);
    }

    private static LegalHoldStore.HoldRow activeHold(String tenant, String holdId) {
        return new LegalHoldStore.HoldRow(holdId, tenant, RetentionRecordType.CONTACT, RECORD, "reason",
                "user:alice", NOW.minusSeconds(60), null, null, null);
    }
}
