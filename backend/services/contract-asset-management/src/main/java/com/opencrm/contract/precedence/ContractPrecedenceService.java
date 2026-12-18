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
import com.opencrm.contract.precedence.ContractPrecedenceDtos.ContractPrecedenceChainItemDto;
import com.opencrm.contract.precedence.ContractPrecedenceDtos.ContractPrecedenceStateDto;
import com.opencrm.contract.precedence.ContractPrecedenceDtos.TransferPrecedenceRequest;
import com.opencrm.contract.precedence.ContractPrecedenceDtos.TransferPrecedenceResponse;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-592 contract precedence service.
 *
 * <p>Executes inside {@link Isolation#SERIALIZABLE} so successor creation, precedence transfer,
 * subscription retargeting, and BC-20 hash-chained {@link AuditTrailService} entries commit
 * atomically without violating {@code AuditTrailService}'s {@code SERIALIZABLE} isolation contract.
 * Keeps the original contract header {@code ACTIVE} open as reference (never {@code EXPIRED} or
 * {@code TERMINATED}) and emits zero new Kafka topics.
 */
@Service
public class ContractPrecedenceService {

    public static final String CONTRACT_NOT_FOUND = "CONTRACT_NOT_FOUND";
    public static final String AMENDMENT_NOT_FOUND = "AMENDMENT_NOT_FOUND";
    public static final String AMENDMENT_CONTRACT_MISMATCH = "AMENDMENT_CONTRACT_MISMATCH";
    public static final String AMENDMENT_MODE_NOT_NEW_CONTRACT = "AMENDMENT_MODE_NOT_NEW_CONTRACT";
    public static final String AMENDMENT_NOT_EXECUTED = "AMENDMENT_NOT_EXECUTED";
    public static final String PRECEDENCE_CONFLICT = "PRECEDENCE_CONFLICT";
    public static final String CONTRACT_NUMBER_ALREADY_EXISTS = "CONTRACT_NUMBER_ALREADY_EXISTS";
    public static final String INVALID_CONTRACT_DATES = "INVALID_CONTRACT_DATES";
    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";

    public static final String AUDIT_ACTION_PRECEDENCE_ESTABLISHED = "PRECEDENCE_ESTABLISHED";
    public static final String AUDIT_ACTION_PRECEDENCE_TRANSFERRED = "PRECEDENCE_TRANSFERRED";
    private static final String AUDIT_ENTITY_TYPE = "ContractHeader";

    private static final String RETARGET_SUBSCRIPTIONS_SQL = """
            UPDATE subscriptions
               SET contract_id = ?,
                   updated_at = ?,
                   version = version + 1
             WHERE tenant_id = ?
               AND contract_id = ?
               AND is_deleted = false
            """;

    private final ContractHeaderRepository contractHeaderRepository;
    private final AmendmentDocumentRepository amendmentDocumentRepository;
    private final JdbcTemplate jdbcTemplate;
    private final AuditTrailService auditTrailService;
    private final Clock clock;

    @Autowired
    public ContractPrecedenceService(
            ContractHeaderRepository contractHeaderRepository,
            AmendmentDocumentRepository amendmentDocumentRepository,
            JdbcTemplate jdbcTemplate,
            AuditTrailService auditTrailService) {
        this(contractHeaderRepository, amendmentDocumentRepository, jdbcTemplate, auditTrailService, Clock.systemUTC());
    }

    ContractPrecedenceService(
            ContractHeaderRepository contractHeaderRepository,
            AmendmentDocumentRepository amendmentDocumentRepository,
            JdbcTemplate jdbcTemplate,
            AuditTrailService auditTrailService,
            Clock clock) {
        this.contractHeaderRepository = contractHeaderRepository;
        this.amendmentDocumentRepository = amendmentDocumentRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.auditTrailService = auditTrailService;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public TransferPrecedenceResponse establishNewContractPrecedence(
            UUID tenantId,
            String actorId,
            UUID originalContractId,
            TransferPrecedenceRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        String verifiedActor = requireActor(actorId);
        if (originalContractId == null || request == null) {
            throw new BusinessException("Contract id and request are required",
                    HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        if (request.amendmentDocumentId() == null) {
            throw new BusinessException("amendmentDocumentId is required",
                    HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        String successorNumber = requireText(request.successorContractNumber(), "successorContractNumber");

        ContractHeader original = contractHeaderRepository.findByIdAndTenantId(originalContractId, verifiedTenant)
                .orElseThrow(() -> new BusinessException(
                        "Contract not found: " + originalContractId, HttpStatus.NOT_FOUND, CONTRACT_NOT_FOUND));

        AmendmentDocument amendment = amendmentDocumentRepository.findById(request.amendmentDocumentId())
                .filter(doc -> verifiedTenant.equals(doc.getTenantId()) && !doc.isDeleted())
                .orElseThrow(() -> new BusinessException(
                        "Amendment document not found: " + request.amendmentDocumentId(),
                        HttpStatus.NOT_FOUND, AMENDMENT_NOT_FOUND));

        if (!original.getId().equals(amendment.getContractId())) {
            throw new BusinessException(
                    "Amendment document does not belong to contract " + original.getId(),
                    HttpStatus.CONFLICT, AMENDMENT_CONTRACT_MISMATCH);
        }

        // Mode gate: AMEND_IN_PLACE leaves precedence_flag=false and never creates a successor header
        if (amendment.getAmendmentMode() != AmendmentMode.NEW_CONTRACT) {
            throw new BusinessException(
                    "Precedence transfer requires amendmentMode=NEW_CONTRACT (actual: " + amendment.getAmendmentMode() + ")",
                    HttpStatus.CONFLICT, AMENDMENT_MODE_NOT_NEW_CONTRACT);
        }

        // Strictly EXECUTED gate (DEC-020)
        if (amendment.getStatus() != AmendmentDocumentStatus.EXECUTED) {
            throw new BusinessException(
                    "Amendment document must be EXECUTED before establishing new-contract precedence (actual: "
                            + amendment.getStatus() + ")",
                    HttpStatus.CONFLICT, AMENDMENT_NOT_EXECUTED);
        }

        // Fail closed if chain already has two precedence_flag=true headers or a successor already holds precedence
        List<ContractHeader> chain = collectChain(verifiedTenant, original);
        long truePrecedenceCount = chain.stream().filter(contractHeader -> contractHeader.isPrecedenceFlag()).count();
        if (truePrecedenceCount >= 2) {
            throw new BusinessException(
                    "Precedence chain invariant violated: multiple headers carry precedence_flag=true",
                    HttpStatus.CONFLICT, PRECEDENCE_CONFLICT);
        }
        boolean otherHeaderHoldsPrecedence = chain.stream()
                .anyMatch(c -> c.isPrecedenceFlag() && !c.getId().equals(original.getId()));
        if (otherHeaderHoldsPrecedence) {
            throw new BusinessException(
                    "Another contract header in this precedence chain already holds precedence_flag=true",
                    HttpStatus.CONFLICT, PRECEDENCE_CONFLICT);
        }

        if (contractHeaderRepository.findByTenantIdAndContractNumber(verifiedTenant, successorNumber).isPresent()) {
            throw new BusinessException(
                    "Contract number already exists: " + successorNumber,
                    HttpStatus.CONFLICT, CONTRACT_NUMBER_ALREADY_EXISTS);
        }

        LocalDate startDate = request.successorStartDate() != null
                ? request.successorStartDate()
                : amendment.getContractEffectiveDate();
        LocalDate endDate = request.successorEndDate() != null
                ? request.successorEndDate()
                : original.getEndDate();
        validateDates(original.getTermModel(), startDate, endDate);

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String governingRef = request.governingAgreementRef() != null && !request.governingAgreementRef().isBlank()
                ? request.governingAgreementRef().trim()
                : original.getGoverningAgreementRef();

        ContractHeader successor = ContractHeader.builder()
                .id(UUID.randomUUID())
                .tenantId(verifiedTenant)
                .contractNumber(successorNumber)
                .customerAccountId(original.getCustomerAccountId())
                .termModel(original.getTermModel())
                .startDate(startDate)
                .endDate(endDate)
                .governingAgreementRef(governingRef)
                .status(ContractStatus.ACTIVE)
                .lastExecutedSeq(0)
                .priorContractId(original.getId())
                .precedenceFlag(true)
                .createdAt(now)
                .createdBy(verifiedActor)
                .build();
        ContractHeader savedSuccessor = contractHeaderRepository.saveAndFlush(successor);

        // Keep original ACTIVE open as reference (NEVER EXPIRED or TERMINATED!) and clear precedenceFlag
        boolean priorHeldPrecedence = original.isPrecedenceFlag();
        original.setPrecedenceFlag(false);
        original.setUpdatedAt(now);
        original.setUpdatedBy(verifiedActor);
        ContractHeader savedOriginal = contractHeaderRepository.saveAndFlush(original);

        int retargetedCount = jdbcTemplate.update(
                RETARGET_SUBSCRIPTIONS_SQL,
                savedSuccessor.getId(),
                Timestamp.from(now),
                verifiedTenant,
                savedOriginal.getId());

        String reasonSuffix = request.reason() != null && !request.reason().isBlank()
                ? ";reason=" + request.reason().trim()
                : "";

        AuditEntryDto establishedEntry = auditTrailService.append(new AppendAuditEntryCommand(
                verifiedTenant.toString(),
                AUDIT_ENTITY_TYPE,
                savedSuccessor.getId().toString(),
                verifiedActor,
                AUDIT_ACTION_PRECEDENCE_ESTABLISHED,
                "amendmentId=" + amendment.getId()
                        + ";priorContractId=" + savedOriginal.getId()
                        + ";successorContractNumber=" + savedSuccessor.getContractNumber()
                        + ";retargetedSubscriptions=" + retargetedCount
                        + reasonSuffix,
                now));

        AuditEntryDto transferredEntry = auditTrailService.append(new AppendAuditEntryCommand(
                verifiedTenant.toString(),
                AUDIT_ENTITY_TYPE,
                savedOriginal.getId().toString(),
                verifiedActor,
                AUDIT_ACTION_PRECEDENCE_TRANSFERRED,
                "amendmentId=" + amendment.getId()
                        + ";successorContractId=" + savedSuccessor.getId()
                        + ";originalStatus=" + savedOriginal.getStatus()
                        + ";previousPrecedenceFlag=" + priorHeldPrecedence
                        + ";retargetedSubscriptions=" + retargetedCount
                        + reasonSuffix,
                now));

        return new TransferPrecedenceResponse(
                amendment.getId(),
                amendment.getAmendmentMode(),
                savedOriginal.getId(),
                savedOriginal.getContractNumber(),
                savedOriginal.getStatus(),
                savedOriginal.isPrecedenceFlag(),
                savedSuccessor.getId(),
                savedSuccessor.getContractNumber(),
                savedSuccessor.getStatus(),
                savedSuccessor.isPrecedenceFlag(),
                savedSuccessor.getPriorContractId(),
                retargetedCount,
                establishedEntry != null ? establishedEntry.getEntryHash() : null,
                transferredEntry != null ? transferredEntry.getEntryHash() : null
        );
    }

    @Transactional(readOnly = true)
    public ContractPrecedenceStateDto getPrecedenceState(UUID tenantId, UUID contractId) {
        UUID verifiedTenant = requireTenant(tenantId);
        ContractHeader target = contractHeaderRepository.findByIdAndTenantId(contractId, verifiedTenant)
                .orElseThrow(() -> new BusinessException(
                        "Contract not found: " + contractId, HttpStatus.NOT_FOUND, CONTRACT_NOT_FOUND));

        List<ContractPrecedenceChainItemDto> chain = collectChain(verifiedTenant, target).stream()
                .map(c -> new ContractPrecedenceChainItemDto(
                        c.getId(),
                        c.getContractNumber(),
                        c.getStatus(),
                        c.isPrecedenceFlag(),
                        c.getPriorContractId(),
                        c.getStartDate(),
                        c.getEndDate()))
                .toList();

        return new ContractPrecedenceStateDto(
                target.getId(),
                target.getContractNumber(),
                target.getStatus(),
                target.isPrecedenceFlag(),
                target.getPriorContractId(),
                chain
        );
    }

    private List<ContractHeader> collectChain(UUID tenantId, ContractHeader anchor) {
        Map<UUID, ContractHeader> visited = new LinkedHashMap<>();
        Deque<ContractHeader> queue = new ArrayDeque<>();
        queue.add(anchor);
        Set<UUID> seenIds = new HashSet<>();
        seenIds.add(anchor.getId());

        while (!queue.isEmpty()) {
            ContractHeader current = queue.poll();
            visited.put(current.getId(), current);

            if (current.getPriorContractId() != null && seenIds.add(current.getPriorContractId())) {
                contractHeaderRepository.findByIdAndTenantId(current.getPriorContractId(), tenantId)
                        .ifPresent(queue::add);
            }
            for (ContractHeader child : contractHeaderRepository.findByTenantIdAndPriorContractId(tenantId, current.getId())) {
                if (seenIds.add(child.getId())) {
                    queue.add(child);
                }
            }
        }

        List<ContractHeader> result = new ArrayList<>(visited.values());
        result.sort(Comparator.comparing((ContractHeader contractHeader) -> contractHeader.getStartDate())
                .thenComparing(contractHeader -> contractHeader.getContractNumber()));
        return result;
    }

    private static void validateDates(TermModel termModel, LocalDate startDate, LocalDate endDate) {
        if (startDate == null) {
            throw new BusinessException("successorStartDate is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_CONTRACT_DATES);
        }
        if (termModel == TermModel.EVERGREEN) {
            if (endDate != null) {
                throw new BusinessException("EVERGREEN contracts must not specify endDate",
                        HttpStatus.UNPROCESSABLE_CONTENT, INVALID_CONTRACT_DATES);
            }
        } else if (endDate == null || endDate.isBefore(startDate)) {
            throw new BusinessException("endDate must be non-null and on or after startDate for " + termModel,
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_CONTRACT_DATES);
        }
    }

    private static UUID requireTenant(UUID tenantId) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return tenantId;
    }

    private static String requireActor(String actorId) {
        if (actorId == null || actorId.isBlank()) {
            throw new BusinessException("Authenticated actor is required",
                    HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
        }
        return actorId.trim();
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(field + " is required", HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        return value.trim();
    }
}
