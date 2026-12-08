package com.opencrm.contract.precedence;

import com.opencrm.contract.domain.documents.AmendmentMode;
import com.opencrm.contract.domain.documents.ContractStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * DRG-592 contract precedence DTOs. Zero caller-identity fields on requests (ADR-016 D6).
 */
public final class ContractPrecedenceDtos {

    private ContractPrecedenceDtos() {
    }

    public record TransferPrecedenceRequest(
            @NotNull UUID amendmentDocumentId,
            @NotBlank String successorContractNumber,
            LocalDate successorStartDate,
            LocalDate successorEndDate,
            String governingAgreementRef,
            String reason
    ) {
    }

    public record ContractPrecedenceChainItemDto(
            UUID contractId,
            String contractNumber,
            ContractStatus status,
            boolean precedenceFlag,
            UUID priorContractId,
            LocalDate startDate,
            LocalDate endDate
    ) {
    }

    public record TransferPrecedenceResponse(
            UUID amendmentDocumentId,
            AmendmentMode amendmentMode,
            UUID originalContractId,
            String originalContractNumber,
            ContractStatus originalContractStatus,
            boolean originalPrecedenceFlag,
            UUID successorContractId,
            String successorContractNumber,
            ContractStatus successorContractStatus,
            boolean successorPrecedenceFlag,
            UUID successorPriorContractId,
            int retargetedSubscriptionsCount,
            String establishedAuditEntryHash,
            String transferredAuditEntryHash
    ) {
    }

    public record ContractPrecedenceStateDto(
            UUID contractId,
            String contractNumber,
            ContractStatus status,
            boolean precedenceFlag,
            UUID priorContractId,
            List<ContractPrecedenceChainItemDto> chain
    ) {
    }
}
