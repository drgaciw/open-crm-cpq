package com.opencrm.contract.precedence;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.audit.dto.AuditEntryDto;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.AmendmentMode;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.TermModel;
import com.opencrm.contract.precedence.ContractPrecedenceDtos.TransferPrecedenceRequest;
import com.opencrm.contract.precedence.ContractPrecedenceDtos.TransferPrecedenceResponse;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for DRG-592 {@link ContractPrecedenceService}.
 */
@Tag("unit")
class ContractPrecedenceServiceTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final Instant FIXED_NOW = Instant.parse("2026-06-15T12:00:00Z");

    private ContractHeaderRepository contractRepo;
    private AmendmentDocumentRepository amendmentRepo;
    private JdbcTemplate jdbcTemplate;
    private AuditTrailService auditTrailService;
    private ContractPrecedenceService service;

    @BeforeEach
    void setUp() {
        contractRepo = mock(ContractHeaderRepository.class);
        amendmentRepo = mock(AmendmentDocumentRepository.class);
        jdbcTemplate = mock(JdbcTemplate.class);
        auditTrailService = mock(AuditTrailService.class);
        service = new ContractPrecedenceService(
                contractRepo, amendmentRepo, jdbcTemplate, auditTrailService,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
        when(contractRepo.saveAndFlush(any(ContractHeader.class))).thenAnswer(inv -> inv.getArgument(0));
        when(auditTrailService.append(any(AppendAuditEntryCommand.class))).thenAnswer(inv -> {
            AppendAuditEntryCommand cmd = inv.getArgument(0);
            return AuditEntryDto.builder()
                    .action(cmd.action())
                    .entryHash("hash-" + cmd.action())
                    .build();
        });
    }

    @Test
    void executedNewContractCreatesSuccessorKeepsOriginalActiveRetargetsSubscriptionsAndAudits() {
        ContractHeader original = header("C-100", true, null);
        AmendmentDocument executedDoc = amendment(original.getId(), AmendmentMode.NEW_CONTRACT, AmendmentDocumentStatus.EXECUTED);

        when(contractRepo.findByIdAndTenantId(original.getId(), TENANT)).thenReturn(Optional.of(original));
        when(amendmentRepo.findById(executedDoc.getId())).thenReturn(Optional.of(executedDoc));
        when(contractRepo.findByTenantIdAndPriorContractId(TENANT, original.getId())).thenReturn(List.of());
        when(contractRepo.findByTenantIdAndContractNumber(TENANT, "C-200")).thenReturn(Optional.empty());
        when(jdbcTemplate.update(anyString(), any(), any(), any(), any())).thenReturn(3);

        TransferPrecedenceResponse resp = service.establishNewContractPrecedence(
                TENANT, "admin-oid", original.getId(),
                new TransferPrecedenceRequest(executedDoc.getId(), "C-200", null, null, null, "Restructure to new master"));

        // Original remains ACTIVE open as reference (NEVER EXPIRED/TERMINATED) with precedenceFlag=false
        assertThat(resp.originalContractStatus()).isEqualTo(ContractStatus.ACTIVE);
        assertThat(resp.originalPrecedenceFlag()).isFalse();
        assertThat(original.getStatus()).isEqualTo(ContractStatus.ACTIVE);
        assertThat(original.isPrecedenceFlag()).isFalse();

        // Successor is ACTIVE with precedenceFlag=true and priorContractId=original.id
        assertThat(resp.successorContractNumber()).isEqualTo("C-200");
        assertThat(resp.successorContractStatus()).isEqualTo(ContractStatus.ACTIVE);
        assertThat(resp.successorPrecedenceFlag()).isTrue();
        assertThat(resp.successorPriorContractId()).isEqualTo(original.getId());
        assertThat(resp.retargetedSubscriptionsCount()).isEqualTo(3);
        assertThat(resp.establishedAuditEntryHash()).isEqualTo("hash-PRECEDENCE_ESTABLISHED");
        assertThat(resp.transferredAuditEntryHash()).isEqualTo("hash-PRECEDENCE_TRANSFERRED");

        ArgumentCaptor<AppendAuditEntryCommand> auditCaptor = ArgumentCaptor.forClass(AppendAuditEntryCommand.class);
        verify(auditTrailService, times(2)).append(auditCaptor.capture());
        assertThat(auditCaptor.getAllValues()).extracting(appendAuditEntryCommand -> appendAuditEntryCommand.action())
                .containsExactly("PRECEDENCE_ESTABLISHED", "PRECEDENCE_TRANSFERRED");
    }

    @Test
    void amendInPlaceRejectsTransferAndLeavesPrecedenceFlagFalse() {
        ContractHeader original = header("C-100", false, null);
        AmendmentDocument inPlaceDoc = amendment(original.getId(), AmendmentMode.AMEND_IN_PLACE, AmendmentDocumentStatus.EXECUTED);

        when(contractRepo.findByIdAndTenantId(original.getId(), TENANT)).thenReturn(Optional.of(original));
        when(amendmentRepo.findById(inPlaceDoc.getId())).thenReturn(Optional.of(inPlaceDoc));

        assertThatThrownBy(() -> service.establishNewContractPrecedence(
                TENANT, "admin-oid", original.getId(),
                new TransferPrecedenceRequest(inPlaceDoc.getId(), "C-200", null, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(ContractPrecedenceService.AMENDMENT_MODE_NOT_NEW_CONTRACT);
                });

        assertThat(original.isPrecedenceFlag()).isFalse();
        verify(contractRepo, never()).saveAndFlush(any());
        verify(auditTrailService, never()).append(any());
    }

    @Test
    void nonExecutedAmendmentFailsClosedWith409AmendmentNotExecuted() {
        ContractHeader original = header("C-100", false, null);
        AmendmentDocument draftDoc = amendment(original.getId(), AmendmentMode.NEW_CONTRACT, AmendmentDocumentStatus.APPROVED);

        when(contractRepo.findByIdAndTenantId(original.getId(), TENANT)).thenReturn(Optional.of(original));
        when(amendmentRepo.findById(draftDoc.getId())).thenReturn(Optional.of(draftDoc));

        assertThatThrownBy(() -> service.establishNewContractPrecedence(
                TENANT, "admin-oid", original.getId(),
                new TransferPrecedenceRequest(draftDoc.getId(), "C-200", null, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(ContractPrecedenceService.AMENDMENT_NOT_EXECUTED);
                });
    }

    @Test
    void twoTrueFlagsInChainFailClosedWith409PrecedenceConflict() {
        ContractHeader original = header("C-100", true, null);
        ContractHeader rogueChild = header("C-101", true, original.getId());
        AmendmentDocument executedDoc = amendment(original.getId(), AmendmentMode.NEW_CONTRACT, AmendmentDocumentStatus.EXECUTED);

        when(contractRepo.findByIdAndTenantId(original.getId(), TENANT)).thenReturn(Optional.of(original));
        when(amendmentRepo.findById(executedDoc.getId())).thenReturn(Optional.of(executedDoc));
        when(contractRepo.findByTenantIdAndPriorContractId(TENANT, original.getId())).thenReturn(List.of(rogueChild));
        when(contractRepo.findByTenantIdAndPriorContractId(TENANT, rogueChild.getId())).thenReturn(List.of());

        assertThatThrownBy(() -> service.establishNewContractPrecedence(
                TENANT, "admin-oid", original.getId(),
                new TransferPrecedenceRequest(executedDoc.getId(), "C-200", null, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(ContractPrecedenceService.PRECEDENCE_CONFLICT);
                });
    }

    private static ContractHeader header(String number, boolean precedenceFlag, UUID priorId) {
        return ContractHeader.builder()
                .id(UUID.randomUUID())
                .tenantId(TENANT)
                .contractNumber(number)
                .customerAccountId(ACCOUNT)
                .termModel(TermModel.TERMED)
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2026, 12, 31))
                .status(ContractStatus.ACTIVE)
                .lastExecutedSeq(0)
                .priorContractId(priorId)
                .precedenceFlag(precedenceFlag)
                .createdBy("seed")
                .build();
    }

    private static AmendmentDocument amendment(UUID contractId, AmendmentMode mode, AmendmentDocumentStatus status) {
        return AmendmentDocument.builder()
                .id(UUID.randomUUID())
                .tenantId(TENANT)
                .contractId(contractId)
                .amendmentMode(mode)
                .status(status)
                .contractEffectiveDate(LocalDate.of(2026, 6, 15))
                .deleted(false)
                .build();
    }
}
