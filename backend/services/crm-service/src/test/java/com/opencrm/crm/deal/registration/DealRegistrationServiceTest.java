package com.opencrm.crm.deal.registration;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.DealRegisteredEvent;
import com.opencrm.common.event.dto.RegistrationApprovedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.ApproveRegistrationRequest;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.DealRegistrationResponse;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.RegisterDealRequest;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.RejectRegistrationRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-498 DealRegistrationService unit tests")
class DealRegistrationServiceTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String TENANT_B = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    private static final String PARTNER_USER = "11111111-1111-4111-8111-111111111111";
    private static final String CHANNEL_APPROVER = "22222222-2222-4222-8222-222222222222";
    private static final Instant FIXED_NOW = Instant.parse("2026-12-09T18:00:00Z");

    private DealRegistrationRepository repository;
    private DealRegistrationAccountLookup accountLookup;
    private OutboxEventPublisher outbox;
    private DealRegistrationService service;

    @BeforeEach
    void setUp() {
        repository = mock(DealRegistrationRepository.class);
        accountLookup = accountId -> Set.of(42L, 99L).contains(accountId);
        outbox = mock(OutboxEventPublisher.class);
        service = new DealRegistrationService(
                repository, accountLookup, outbox, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
        when(repository.saveAndFlush(any(DealRegistration.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("first registration on an active account submits cleanly and publishes DealRegistered outbox event")
    void firstRegistrationSubmitsCleanlyAndPublishesOutbox() {
        signInUser(TENANT_A, PARTNER_USER);
        when(repository.findByTenantIdAndAccountIdAndDeletedFalseAndStatusInOrderByRegisteredAtAscIdAsc(
                eq(TENANT_A), eq(42L), any())).thenReturn(List.of());

        DealRegistrationResponse resp = service.registerDeal(new RegisterDealRequest(
                42L, "partner-007", "Acme Enterprise Expansion", new BigDecimal("125000.00"), "eur"));

        assertThat(resp.id()).isNotNull();
        assertThat(resp.tenantId()).isEqualTo(TENANT_A);
        assertThat(resp.accountId()).isEqualTo(42L);
        assertThat(resp.partnerId()).isEqualTo("partner-007");
        assertThat(resp.currencyCode()).isEqualTo("EUR");
        assertThat(resp.status()).isEqualTo(DealRegistrationStatus.SUBMITTED);
        assertThat(resp.conflictFlagged()).isFalse();
        assertThat(resp.conflictingRegistrationIds()).isEmpty();
        assertThat(resp.registeredBy()).isEqualTo(PARTNER_USER);
        assertThat(resp.registeredAt()).isEqualTo(FIXED_NOW);

        ArgumentCaptor<DealRegisteredEvent> eventCaptor = ArgumentCaptor.forClass(DealRegisteredEvent.class);
        verify(outbox).publish(
                eq("DealRegistration"),
                eq(resp.id().toString()),
                eq(EventContractRegistry.DEAL_REGISTERED_V1),
                eventCaptor.capture());
        DealRegisteredEvent event = eventCaptor.getValue();
        assertThat(event.registrationId()).isEqualTo(resp.id());
        assertThat(event.tenantId()).isEqualTo(TENANT_A);
        assertThat(event.accountId()).isEqualTo(42L);
        assertThat(event.partnerId()).isEqualTo("partner-007");
        assertThat(event.conflictFlagged()).isFalse();
        assertThat(event.registeredBy()).isEqualTo(PARTNER_USER);
    }

    @Test
    @DisplayName("second registration on same account flags CONFLICT_FLAGGED with existing active registration IDs")
    void duplicateAccountRegistrationFlagsConflict() {
        signInUser(TENANT_A, PARTNER_USER);
        UUID existingId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001");
        DealRegistration existing = DealRegistration.builder()
                .id(existingId)
                .tenantId(TENANT_A)
                .accountId(42L)
                .partnerId("partner-001")
                .dealName("Existing Deal")
                .status(DealRegistrationStatus.SUBMITTED)
                .registeredBy(PARTNER_USER)
                .registeredAt(FIXED_NOW.minusSeconds(60))
                .createdAt(FIXED_NOW.minusSeconds(60))
                .build();
        when(repository.findByTenantIdAndAccountIdAndDeletedFalseAndStatusInOrderByRegisteredAtAscIdAsc(
                eq(TENANT_A), eq(42L), any())).thenReturn(List.of(existing));

        DealRegistrationResponse resp = service.registerDeal(new RegisterDealRequest(
                42L, "partner-002", "Competing Deal", new BigDecimal("50000.00"), null));

        assertThat(resp.status()).isEqualTo(DealRegistrationStatus.CONFLICT_FLAGGED);
        assertThat(resp.conflictFlagged()).isTrue();
        assertThat(resp.conflictingRegistrationIds()).containsExactly(existingId);
        assertThat(resp.currencyCode()).isEqualTo("USD");

        ArgumentCaptor<DealRegisteredEvent> eventCaptor = ArgumentCaptor.forClass(DealRegisteredEvent.class);
        verify(outbox).publish(
                eq("DealRegistration"),
                eq(resp.id().toString()),
                eq(EventContractRegistry.DEAL_REGISTERED_V1),
                eventCaptor.capture());
        assertThat(eventCaptor.getValue().conflictFlagged()).isTrue();
    }

    @Test
    @DisplayName("missing account returns 404 without persisting or publishing")
    void missingAccountReturns404() {
        signInUser(TENANT_A, PARTNER_USER);
        assertThatThrownBy(() -> service.registerDeal(new RegisterDealRequest(
                999L, "partner-007", "Ghost Account Deal", BigDecimal.TEN, "USD")))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).saveAndFlush(any());
        verify(outbox, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("approveRegistration requires conflict-resolution notes for CONFLICT_FLAGGED and publishes RegistrationApproved")
    void approveConflictRequiresNotesThenPublishesRegistrationApproved() {
        signInUser(TENANT_A, CHANNEL_APPROVER);
        UUID regId = UUID.randomUUID();
        DealRegistration flagged = DealRegistration.builder()
                .id(regId)
                .tenantId(TENANT_A)
                .accountId(42L)
                .partnerId("partner-002")
                .dealName("Competing Deal")
                .currencyCode("USD")
                .status(DealRegistrationStatus.CONFLICT_FLAGGED)
                .conflictFlagged(true)
                .conflictingRegistrationIds("aaaaaaaa-0000-4000-8000-000000000001")
                .registeredBy(PARTNER_USER)
                .registeredAt(FIXED_NOW.minusSeconds(300))
                .createdAt(FIXED_NOW.minusSeconds(300))
                .build();
        when(repository.findByIdAndTenantIdAndDeletedFalse(regId, TENANT_A)).thenReturn(Optional.of(flagged));

        assertThatThrownBy(() -> service.approveRegistration(regId, new ApproveRegistrationRequest("   ")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getErrorCode()).isEqualTo(DealRegistrationService.CONFLICT_NOTES_REQUIRED);
                });
        verify(repository, never()).saveAndFlush(any());
        verify(outbox, never()).publish(any(), any(), any(), any());

        DealRegistrationResponse approved = service.approveRegistration(
                regId, new ApproveRegistrationRequest("Partner 002 owns the separate EMEA subsidiary scope"));
        assertThat(approved.status()).isEqualTo(DealRegistrationStatus.APPROVED);
        assertThat(approved.approvedBy()).isEqualTo(CHANNEL_APPROVER);
        assertThat(approved.decisionNotes()).isEqualTo("Partner 002 owns the separate EMEA subsidiary scope");
        assertThat(approved.decidedAt()).isEqualTo(FIXED_NOW);

        ArgumentCaptor<RegistrationApprovedEvent> eventCaptor = ArgumentCaptor.forClass(RegistrationApprovedEvent.class);
        verify(outbox).publish(
                eq("DealRegistration"),
                eq(regId.toString()),
                eq(EventContractRegistry.REGISTRATION_APPROVED_V1),
                eventCaptor.capture());
        RegistrationApprovedEvent event = eventCaptor.getValue();
        assertThat(event.registrationId()).isEqualTo(regId);
        assertThat(event.approvedBy()).isEqualTo(CHANNEL_APPROVER);
        assertThat(event.notes()).isEqualTo("Partner 002 owns the separate EMEA subsidiary scope");
    }

    @Test
    @DisplayName("approve and reject fail with 409 INVALID_REGISTRATION_STATE once finalized and 404 cross-tenant")
    void finalizedReturns409AndCrossTenantReturns404() {
        signInUser(TENANT_A, CHANNEL_APPROVER);
        UUID approvedId = UUID.randomUUID();
        DealRegistration alreadyApproved = DealRegistration.builder()
                .id(approvedId)
                .tenantId(TENANT_A)
                .accountId(42L)
                .partnerId("partner-001")
                .dealName("Done")
                .currencyCode("USD")
                .status(DealRegistrationStatus.APPROVED)
                .registeredBy(PARTNER_USER)
                .approvedBy(CHANNEL_APPROVER)
                .registeredAt(FIXED_NOW.minusSeconds(60))
                .createdAt(FIXED_NOW.minusSeconds(60))
                .build();
        when(repository.findByIdAndTenantIdAndDeletedFalse(approvedId, TENANT_A))
                .thenReturn(Optional.of(alreadyApproved));

        assertThatThrownBy(() -> service.approveRegistration(approvedId, new ApproveRegistrationRequest("again")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(DealRegistrationService.INVALID_REGISTRATION_STATE);
                });
        assertThatThrownBy(() -> service.rejectRegistration(approvedId, new RejectRegistrationRequest("too late")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(DealRegistrationService.INVALID_REGISTRATION_STATE);
                });

        signInUser(TENANT_B, CHANNEL_APPROVER);
        when(repository.findByIdAndTenantIdAndDeletedFalse(approvedId, TENANT_B)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getRegistration(approvedId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("rejectRegistration transitions to REJECTED without emitting RegistrationApproved")
    void rejectTransitionsWithoutEmittingApprovalEvent() {
        signInUser(TENANT_A, CHANNEL_APPROVER);
        UUID regId = UUID.randomUUID();
        DealRegistration pending = DealRegistration.builder()
                .id(regId)
                .tenantId(TENANT_A)
                .accountId(42L)
                .partnerId("partner-002")
                .dealName("Duplicate Deal")
                .currencyCode("USD")
                .status(DealRegistrationStatus.CONFLICT_FLAGGED)
                .conflictFlagged(true)
                .registeredBy(PARTNER_USER)
                .registeredAt(FIXED_NOW.minusSeconds(60))
                .createdAt(FIXED_NOW.minusSeconds(60))
                .build();
        when(repository.findByIdAndTenantIdAndDeletedFalse(regId, TENANT_A)).thenReturn(Optional.of(pending));

        DealRegistrationResponse rejected = service.rejectRegistration(
                regId, new RejectRegistrationRequest("Active direct opportunity already engaged"));
        assertThat(rejected.status()).isEqualTo(DealRegistrationStatus.REJECTED);
        assertThat(rejected.approvedBy()).isNull();
        assertThat(rejected.decisionNotes()).isEqualTo("Active direct opportunity already engaged");
        verify(outbox, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("unauthenticated and missing-tenant tokens fail closed")
    void unauthenticatedAndMissingTenantFailClosed() {
        assertThatThrownBy(() -> service.listRegistrations(null, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));

        Jwt noTenantJwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(PARTNER_USER)
                .claim("oid", PARTNER_USER)
                .claim("scp", "user")
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(noTenantJwt, List.of()));

        assertThatThrownBy(() -> service.listRegistrations(null, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(DealRegistrationService.TENANT_REQUIRED);
                });
    }

    private static void signInUser(String tenantId, String oid) {
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(oid)
                .claim("oid", oid)
                .claim("tid", tenantId)
                .claim("scp", "user")
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }
}
