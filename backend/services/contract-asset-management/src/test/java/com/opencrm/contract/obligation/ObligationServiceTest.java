package com.opencrm.contract.obligation;

import com.opencrm.common.event.dto.ObligationFulfilledEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** DRG-463 / BC-07-06. RecordObligation and FulfilObligation rules. */
@Tag("unit")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DRG-463: obligation tracking service")
class ObligationServiceTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID OTHER_TENANT = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final UUID CONTRACT = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc");
    private static final UUID OBLIGATION = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd");

    @Mock
    private ObligationRepository obligations;
    @Mock
    private ContractHeaderRepository contracts;
    @Mock
    private ObligationEventPublisher events;

    private ObligationService service;

    @BeforeEach
    void setUp() {
        service = new ObligationService(obligations, contracts, events);
        when(contracts.findById(CONTRACT)).thenReturn(Optional.of(ContractHeader.builder()
                .id(CONTRACT).tenantId(TENANT).build()));
        when(obligations.saveAndFlush(any(Obligation.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    @DisplayName("AC1: the statuses are exactly OPEN, FULFILLED and BREACHED")
    void statusesAreExactlyTheThreeOfTheStory() {
        assertThat(ObligationStatus.values()).containsExactly(
                ObligationStatus.OPEN, ObligationStatus.FULFILLED, ObligationStatus.BREACHED);
    }

    @Test
    void recordCreatesAnOpenObligationForTheCallersTenant() {
        ObligationDto recorded = service.record(TENANT, "person-1", CONTRACT,
                new RecordObligationRequest("SLA", " Respond within 4h ", null, LocalDate.parse("2027-01-31")));

        assertThat(recorded.status()).isEqualTo(ObligationStatus.OPEN);
        assertThat(recorded.type()).isEqualTo(ObligationType.SLA);
        assertThat(recorded.title()).isEqualTo("Respond within 4h");
        assertThat(recorded.contractId()).isEqualTo(CONTRACT);
        assertThat(recorded.fulfilledAt()).isNull();
        ArgumentCaptor<Obligation> saved = ArgumentCaptor.forClass(Obligation.class);
        verify(obligations).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getTenantId()).isEqualTo(TENANT);
        assertThat(saved.getValue().getCreatedBy()).isEqualTo("person-1");
        verifyNoInteractions(events);
    }

    @Test
    void anotherTenantsContractIsNotFound() {
        assertThatThrownBy(() -> service.record(OTHER_TENANT, "person-2", CONTRACT,
                new RecordObligationRequest("SLA", "x", null, null)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.list(OTHER_TENANT, CONTRACT))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(obligations, never()).saveAndFlush(any());
    }

    @Test
    void recordRejectsInvalidInput() {
        for (RecordObligationRequest bad : new RecordObligationRequest[] {
                new RecordObligationRequest(null, "x", null, null),
                new RecordObligationRequest("PENALTY", "x", null, null),
                new RecordObligationRequest("SLA", " ", null, null),
                new RecordObligationRequest("SLA", "x".repeat(256), null, null),
                new RecordObligationRequest("SLA", "x", "y".repeat(2001), null)}) {
            assertThatThrownBy(() -> service.record(TENANT, "person-1", CONTRACT, bad))
                    .isInstanceOfSatisfying(BusinessException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo("VALIDATION_REJECTED"));
        }
        verify(obligations, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("AC2: fulfilling an open obligation publishes ObligationFulfilled once")
    void fulfilMarksFulfilledAndPublishes() {
        Obligation open = obligation(ObligationStatus.OPEN);
        when(obligations.findForUpdate(OBLIGATION, TENANT)).thenReturn(Optional.of(open));

        ObligationDto fulfilled = service.fulfil(TENANT, "person-1", OBLIGATION);

        assertThat(fulfilled.status()).isEqualTo(ObligationStatus.FULFILLED);
        assertThat(fulfilled.fulfilledBy()).isEqualTo("person-1");
        assertThat(fulfilled.fulfilledAt()).isNotNull();
        ArgumentCaptor<ObligationFulfilledEvent> event = ArgumentCaptor.forClass(ObligationFulfilledEvent.class);
        verify(events).publishFulfilled(event.capture());
        assertThat(event.getValue().obligationId()).isEqualTo(OBLIGATION.toString());
        assertThat(event.getValue().contractId()).isEqualTo(CONTRACT.toString());
        assertThat(event.getValue().tenantId()).isEqualTo(TENANT.toString());
        assertThat(event.getValue().obligationType()).isEqualTo("DELIVERABLE");
        assertThat(event.getValue().fulfilledBy()).isEqualTo("person-1");
        assertThat(event.getValue().fulfilledAt()).isEqualTo(fulfilled.fulfilledAt());
    }

    @ParameterizedTest
    @EnumSource(value = ObligationStatus.class, names = {"FULFILLED", "BREACHED"})
    void onlyAnOpenObligationCanBeFulfilled(ObligationStatus status) {
        when(obligations.findForUpdate(OBLIGATION, TENANT)).thenReturn(Optional.of(obligation(status)));

        assertThatThrownBy(() -> service.fulfil(TENANT, "person-1", OBLIGATION))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("INVALID_STATE_TRANSITION"));
        verifyNoInteractions(events);
    }

    @Test
    void anUnknownObligationIsNotFound() {
        when(obligations.findForUpdate(OBLIGATION, OTHER_TENANT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.fulfil(OTHER_TENANT, "person-2", OBLIGATION))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(events);
    }

    private static Obligation obligation(ObligationStatus status) {
        return Obligation.builder()
                .id(OBLIGATION)
                .tenantId(TENANT)
                .contractId(CONTRACT)
                .type(ObligationType.DELIVERABLE)
                .title("Ship the onboarding pack")
                .status(status)
                .createdBy("person-0")
                .build();
    }
}
