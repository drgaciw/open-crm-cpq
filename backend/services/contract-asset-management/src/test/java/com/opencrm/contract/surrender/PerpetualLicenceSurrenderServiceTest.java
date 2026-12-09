package com.opencrm.contract.surrender;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentLine;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.repository.documents.AmendmentDocumentLineRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.opencrm.contract.surrender.LicenceSurrenderDtos.ConfirmRevocationRequest;
import com.opencrm.contract.surrender.LicenceSurrenderDtos.PerpetualLicenceSurrenderDto;
import com.opencrm.contract.surrender.LicenceSurrenderDtos.ScheduleSurrenderRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for DRG-574 {@link PerpetualLicenceSurrenderService}.
 */
@Tag("unit")
@ExtendWith(MockitoExtension.class)
class PerpetualLicenceSurrenderServiceTest {

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final Instant FIXED_NOW = Instant.parse("2026-07-01T12:00:00Z");

    @Mock
    private PerpetualLicenceSurrenderRepository repository;
    @Mock
    private ContractHeaderRepository contractHeaderRepository;
    @Mock
    private AmendmentDocumentRepository amendmentDocumentRepository;
    @Mock
    private AmendmentDocumentLineRepository amendmentDocumentLineRepository;

    private PerpetualLicenceSurrenderService service;

    @BeforeEach
    void setUp() {
        service = new PerpetualLicenceSurrenderService(
                repository,
                contractHeaderRepository,
                amendmentDocumentRepository,
                amendmentDocumentLineRepository,
                null,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("scheduleSurrender requires wire TERMINATE (no SURRENDER action) and non-null entitlementEndDate")
    void scheduleValidationGuards() {
        UUID contractId = UUID.randomUUID();
        UUID docId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();

        // Wire actionCode=SURRENDER rejected -> 422 TERMINATE_ACTION_REQUIRED
        ScheduleSurrenderRequest nonTerminate = new ScheduleSurrenderRequest(
                contractId, docId, lineId, "SURRENDER", TerminationDisposition.PERPETUAL_SURRENDER,
                LocalDate.of(2026, 6, 30), List.of("line-old-1"));
        assertThatThrownBy(() -> service.scheduleSurrender(TENANT_A, "oid-rep-1", nonTerminate))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(PerpetualLicenceSurrenderService.TERMINATE_ACTION_REQUIRED);
                });

        // Missing entitlementEndDate rejected -> 422 ENTITLEMENT_END_DATE_REQUIRED
        ScheduleSurrenderRequest missingDate = new ScheduleSurrenderRequest(
                contractId, docId, lineId, "TERMINATE", TerminationDisposition.PERPETUAL_SURRENDER,
                null, List.of("line-old-1"));
        assertThatThrownBy(() -> service.scheduleSurrender(TENANT_A, "oid-rep-1", missingDate))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(PerpetualLicenceSurrenderService.ENTITLEMENT_END_DATE_REQUIRED);
                });

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("schedule persists SURRENDER_PENDING/SCHEDULED with notBefore=entitlementEndDate and replays idempotently")
    void schedulePersistsPendingAndReplaysIdempotently() {
        UUID contractId = UUID.randomUUID();
        UUID docId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        LocalDate endDate = LocalDate.of(2026, 6, 30);

        when(contractHeaderRepository.findByIdAndTenantId(contractId, TENANT_A))
                .thenReturn(Optional.of(ContractHeader.builder().id(contractId).tenantId(TENANT_A).build()));
        when(amendmentDocumentRepository.findById(docId))
                .thenReturn(Optional.of(AmendmentDocument.builder()
                        .id(docId).tenantId(TENANT_A).contractId(contractId)
                        .status(AmendmentDocumentStatus.EXECUTED).executedRevisionNo(1).currentRevisionNo(1).build()));
        when(amendmentDocumentLineRepository.findById(lineId))
                .thenReturn(Optional.of(AmendmentDocumentLine.builder()
                        .id(lineId).tenantId(TENANT_A).documentId(docId).revisionNo(1)
                        .actionCode(ActionCode.TERMINATE)
                        .terminationDisposition(TerminationDisposition.PERPETUAL_SURRENDER)
                        .entitlementEndDate(endDate).build()));
        when(repository.findByTenantIdAndDocumentIdAndSourceLineId(TENANT_A, docId, lineId))
                .thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(PerpetualLicenceSurrender.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        ScheduleSurrenderRequest req = new ScheduleSurrenderRequest(
                contractId, docId, lineId, "TERMINATE", TerminationDisposition.PERPETUAL_SURRENDER,
                endDate, List.of("SRC-1", "SRC-2"));

        PerpetualLicenceSurrenderDto created = service.scheduleSurrender(TENANT_A, "oid-rep-1", req);
        assertThat(created.actionCode()).isEqualTo(ActionCode.TERMINATE);
        assertThat(created.terminationDisposition()).isEqualTo(TerminationDisposition.PERPETUAL_SURRENDER);
        assertThat(created.commitmentStatus()).isEqualTo(SurrenderCommitmentStatus.SURRENDER_PENDING);
        assertThat(created.revokeStatus()).isEqualTo(RevokeScheduleStatus.SCHEDULED);
        assertThat(created.notBefore()).isEqualTo(endDate);
        assertThat(created.commercialRightsEndDate()).isEqualTo(endDate);
        assertThat(created.replacementConfirmed()).isFalse();
        assertThat(created.convertedFromLineIds()).isEqualTo("SRC-1,SRC-2");
        assertThat(created.idempotentReplay()).isFalse();

        PerpetualLicenceSurrender stored = PerpetualLicenceSurrender.builder()
                .id(created.id())
                .tenantId(TENANT_A)
                .contractId(contractId)
                .documentId(docId)
                .sourceLineId(lineId)
                .actionCode(ActionCode.TERMINATE)
                .terminationDisposition(TerminationDisposition.PERPETUAL_SURRENDER)
                .entitlementEndDate(endDate)
                .notBefore(endDate)
                .convertedFromLineIds("SRC-1,SRC-2")
                .commitmentStatus(SurrenderCommitmentStatus.SURRENDER_PENDING)
                .revokeStatus(RevokeScheduleStatus.SCHEDULED)
                .replacementConfirmed(false)
                .createdAt(FIXED_NOW)
                .createdBy("oid-rep-1")
                .build();
        when(repository.findByTenantIdAndDocumentIdAndSourceLineId(TENANT_A, docId, lineId))
                .thenReturn(Optional.of(stored));

        PerpetualLicenceSurrenderDto replayed = service.scheduleSurrender(TENANT_A, "oid-rep-1", req);
        assertThat(replayed.idempotentReplay()).isTrue();
        assertThat(replayed.id()).isEqualTo(created.id());
    }

    @Test
    @DisplayName("confirmRevocation enforces evidence, replacementConfirmed, and notBefore before transitioning to SURRENDERED")
    void confirmRevocationGuardsAndTransition() {
        UUID surrenderId = UUID.randomUUID();
        LocalDate notBefore = LocalDate.of(2026, 6, 30);
        PerpetualLicenceSurrender pending = PerpetualLicenceSurrender.builder()
                .id(surrenderId)
                .tenantId(TENANT_A)
                .contractId(UUID.randomUUID())
                .documentId(UUID.randomUUID())
                .sourceLineId(UUID.randomUUID())
                .actionCode(ActionCode.TERMINATE)
                .terminationDisposition(TerminationDisposition.PERPETUAL_SURRENDER)
                .entitlementEndDate(notBefore)
                .notBefore(notBefore)
                .commitmentStatus(SurrenderCommitmentStatus.SURRENDER_PENDING)
                .revokeStatus(RevokeScheduleStatus.SCHEDULED)
                .replacementConfirmed(false)
                .createdAt(FIXED_NOW)
                .createdBy("oid-rep-1")
                .build();

        when(repository.findByIdAndTenantId(surrenderId, TENANT_A)).thenReturn(Optional.of(pending));

        // 1. Blank evidence -> 422 REVOCATION_EVIDENCE_REQUIRED
        assertThatThrownBy(() -> service.confirmRevocation(TENANT_A, "oid-ops-1", surrenderId,
                new ConfirmRevocationRequest(true, "  ", LocalDate.of(2026, 7, 1))))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(PerpetualLicenceSurrenderService.REVOCATION_EVIDENCE_REQUIRED);
                });

        // 2. replacementConfirmed=false -> 409 REPLACEMENT_NOT_CONFIRMED
        assertThatThrownBy(() -> service.confirmRevocation(TENANT_A, "oid-ops-1", surrenderId,
                new ConfirmRevocationRequest(false, "REV-TICKET-99", LocalDate.of(2026, 7, 1))))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(PerpetualLicenceSurrenderService.REPLACEMENT_NOT_CONFIRMED);
                });

        // 3. effectiveAt < notBefore -> 409 REVOCATION_BEFORE_NOT_BEFORE
        assertThatThrownBy(() -> service.confirmRevocation(TENANT_A, "oid-ops-1", surrenderId,
                new ConfirmRevocationRequest(true, "REV-TICKET-99", LocalDate.of(2026, 6, 29))))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(PerpetualLicenceSurrenderService.REVOCATION_BEFORE_NOT_BEFORE);
                });

        // 4. Valid confirmation -> SURRENDERED + CONFIRMED
        when(repository.saveAndFlush(any(PerpetualLicenceSurrender.class))).thenAnswer(inv -> inv.getArgument(0));
        PerpetualLicenceSurrenderDto confirmed = service.confirmRevocation(TENANT_A, "oid-ops-1", surrenderId,
                new ConfirmRevocationRequest(true, "REV-TICKET-99", LocalDate.of(2026, 6, 30)));
        assertThat(confirmed.commitmentStatus()).isEqualTo(SurrenderCommitmentStatus.SURRENDERED);
        assertThat(confirmed.revokeStatus()).isEqualTo(RevokeScheduleStatus.CONFIRMED);
        assertThat(confirmed.replacementConfirmed()).isTrue();
        assertThat(confirmed.revocationEvidenceRef()).isEqualTo("REV-TICKET-99");
        assertThat(confirmed.revokedBy()).isEqualTo("oid-ops-1");

        // 5. Cross-tenant getById -> 404
        UUID otherTenant = UUID.randomUUID();
        when(repository.findByIdAndTenantId(surrenderId, otherTenant)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getById(otherTenant, surrenderId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("DRG-1016: confirmRevocation rejects caller-supplied future effectiveAt when server Clock is still before notBefore")
    void confirmRevocationRejectsPrematureClockEvenWithFutureCallerEffectiveAt() {
        PerpetualLicenceSurrenderService earlyClockService = new PerpetualLicenceSurrenderService(
                repository,
                contractHeaderRepository,
                amendmentDocumentRepository,
                amendmentDocumentLineRepository,
                null,
                Clock.fixed(Instant.parse("2026-06-15T12:00:00Z"), ZoneOffset.UTC));

        UUID surrenderId = UUID.randomUUID();
        LocalDate notBefore = LocalDate.of(2026, 6, 30);
        PerpetualLicenceSurrender pending = PerpetualLicenceSurrender.builder()
                .id(surrenderId)
                .tenantId(TENANT_A)
                .contractId(UUID.randomUUID())
                .documentId(UUID.randomUUID())
                .sourceLineId(UUID.randomUUID())
                .actionCode(ActionCode.TERMINATE)
                .terminationDisposition(TerminationDisposition.PERPETUAL_SURRENDER)
                .entitlementEndDate(notBefore)
                .notBefore(notBefore)
                .commitmentStatus(SurrenderCommitmentStatus.SURRENDER_PENDING)
                .revokeStatus(RevokeScheduleStatus.SCHEDULED)
                .replacementConfirmed(false)
                .createdAt(Instant.parse("2026-06-10T10:00:00Z"))
                .createdBy("oid-rep-1")
                .build();
        when(repository.findByIdAndTenantId(surrenderId, TENANT_A)).thenReturn(Optional.of(pending));

        assertThatThrownBy(() -> earlyClockService.confirmRevocation(TENANT_A, "oid-ops-1", surrenderId,
                new ConfirmRevocationRequest(true, "EV-PREMATURE", LocalDate.of(2026, 6, 30))))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(PerpetualLicenceSurrenderService.REVOCATION_BEFORE_NOT_BEFORE);
                });
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("DRG-1016/1017: scheduleSurrender rejects DRAFT document, ineligible sourceLine, and recovers from unique conflict cleanly")
    void scheduleRejectsDraftAndIneligibleLineAndRecoversOnUniqueConflict() {
        UUID contractId = UUID.randomUUID();
        UUID docId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        LocalDate endDate = LocalDate.of(2026, 6, 30);

        when(contractHeaderRepository.findByIdAndTenantId(contractId, TENANT_A))
                .thenReturn(Optional.of(ContractHeader.builder().id(contractId).tenantId(TENANT_A).build()));
        when(amendmentDocumentRepository.findById(docId))
                .thenReturn(Optional.of(AmendmentDocument.builder()
                        .id(docId).tenantId(TENANT_A).contractId(contractId)
                        .status(AmendmentDocumentStatus.DRAFT).currentRevisionNo(1).build()));

        ScheduleSurrenderRequest req = new ScheduleSurrenderRequest(
                contractId, docId, lineId, "TERMINATE", TerminationDisposition.PERPETUAL_SURRENDER,
                endDate, List.of("SRC-1"));

        // 1. DRAFT document -> 409 DOCUMENT_NOT_ELIGIBLE
        assertThatThrownBy(() -> service.scheduleSurrender(TENANT_A, "oid-rep-1", req))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(PerpetualLicenceSurrenderService.DOCUMENT_NOT_ELIGIBLE);
                });

        // 2. EXECUTED document with non-TERMINATE source line -> 422 TERMINATE_ACTION_REQUIRED
        when(amendmentDocumentRepository.findById(docId))
                .thenReturn(Optional.of(AmendmentDocument.builder()
                        .id(docId).tenantId(TENANT_A).contractId(contractId)
                        .status(AmendmentDocumentStatus.EXECUTED).executedRevisionNo(1).currentRevisionNo(1).build()));
        when(amendmentDocumentLineRepository.findById(lineId))
                .thenReturn(Optional.of(AmendmentDocumentLine.builder()
                        .id(lineId).tenantId(TENANT_A).documentId(docId).revisionNo(1)
                        .actionCode(ActionCode.UPDATE)
                        .terminationDisposition(TerminationDisposition.PERPETUAL_SURRENDER)
                        .entitlementEndDate(endDate).build()));
        assertThatThrownBy(() -> service.scheduleSurrender(TENANT_A, "oid-rep-1", req))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(PerpetualLicenceSurrenderService.TERMINATE_ACTION_REQUIRED);
                });

        // 3. Unique constraint race -> recovers cleanly with idempotentReplay=true, or 409 IDEMPOTENCY_CONFLICT on mismatch
        when(amendmentDocumentLineRepository.findById(lineId))
                .thenReturn(Optional.of(AmendmentDocumentLine.builder()
                        .id(lineId).tenantId(TENANT_A).documentId(docId).revisionNo(1)
                        .actionCode(ActionCode.TERMINATE)
                        .terminationDisposition(TerminationDisposition.PERPETUAL_SURRENDER)
                        .entitlementEndDate(endDate).build()));
        PerpetualLicenceSurrender winner = PerpetualLicenceSurrender.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).contractId(contractId).documentId(docId).sourceLineId(lineId)
                .actionCode(ActionCode.TERMINATE).terminationDisposition(TerminationDisposition.PERPETUAL_SURRENDER)
                .entitlementEndDate(endDate).notBefore(endDate).convertedFromLineIds("SRC-1")
                .commitmentStatus(SurrenderCommitmentStatus.SURRENDER_PENDING)
                .revokeStatus(RevokeScheduleStatus.SCHEDULED)
                .replacementConfirmed(false).createdAt(FIXED_NOW).createdBy("oid-rep-other").build();
        when(repository.findByTenantIdAndDocumentIdAndSourceLineId(TENANT_A, docId, lineId))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winner));
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        PerpetualLicenceSurrenderDto replayed = service.scheduleSurrender(TENANT_A, "oid-rep-1", req);
        assertThat(replayed.idempotentReplay()).isTrue();
        assertThat(replayed.id()).isEqualTo(winner.getId());

        ScheduleSurrenderRequest conflictingReq = new ScheduleSurrenderRequest(
                contractId, docId, lineId, "TERMINATE", TerminationDisposition.PERPETUAL_SURRENDER,
                endDate, List.of("SRC-DIFFERENT"));
        when(repository.findByTenantIdAndDocumentIdAndSourceLineId(TENANT_A, docId, lineId))
                .thenReturn(Optional.of(winner));
        assertThatThrownBy(() -> service.scheduleSurrender(TENANT_A, "oid-rep-1", conflictingReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(PerpetualLicenceSurrenderService.IDEMPOTENCY_CONFLICT);
                });
    }
}
