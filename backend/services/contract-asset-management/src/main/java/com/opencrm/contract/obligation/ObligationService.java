package com.opencrm.contract.obligation;

import com.opencrm.common.event.dto.ObligationFulfilledEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/**
 * DRG-463 / BC-07-06. RecordObligation and FulfilObligation. The tenant is the caller's verified tenant; another
 * tenant's contract or obligation is reported exactly like a missing one.
 */
@Service
public class ObligationService {

    private static final int MAX_TITLE = 255;
    private static final int MAX_DESCRIPTION = 2000;

    private final ObligationRepository obligations;
    private final ContractHeaderRepository contracts;
    private final ObligationEventPublisher events;

    public ObligationService(ObligationRepository obligations, ContractHeaderRepository contracts,
                             ObligationEventPublisher events) {
        this.obligations = obligations;
        this.contracts = contracts;
        this.events = events;
    }

    @Transactional
    public ObligationDto record(UUID tenantId, String actor, UUID contractId, RecordObligationRequest request) {
        requireContract(tenantId, contractId);
        ObligationType type = parseType(request.type());
        String title = request.title() == null ? "" : request.title().trim();
        if (title.isEmpty() || title.length() > MAX_TITLE) {
            throw rejected("title is required and may be at most " + MAX_TITLE + " characters");
        }
        if (request.description() != null && request.description().length() > MAX_DESCRIPTION) {
            throw rejected("description may be at most " + MAX_DESCRIPTION + " characters");
        }
        return ObligationDto.from(obligations.saveAndFlush(Obligation.builder()
                .tenantId(tenantId)
                .createdBy(actor)
                .contractId(contractId)
                .type(type)
                .title(title)
                .description(request.description())
                .dueDate(request.dueDate())
                .status(ObligationStatus.OPEN)
                .build()));
    }

    @Transactional(readOnly = true)
    public List<ObligationDto> list(UUID tenantId, UUID contractId) {
        requireContract(tenantId, contractId);
        return obligations.findByTenantIdAndContractIdOrderByCreatedAtAscIdAsc(tenantId, contractId).stream()
                .map(ObligationDto::from)
                .toList();
    }

    @Transactional
    public ObligationDto fulfil(UUID tenantId, String actor, UUID obligationId) {
        Obligation obligation = obligations.findForUpdate(obligationId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Obligation", obligationId.toString()));
        if (obligation.getStatus() != ObligationStatus.OPEN) {
            throw new BusinessException("Only an OPEN obligation can be fulfilled; this one is "
                    + obligation.getStatus(), HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION");
        }
        // Microseconds: what timestamptz keeps, so the response, the row and the event agree.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        obligation.setStatus(ObligationStatus.FULFILLED);
        obligation.setFulfilledAt(now);
        obligation.setFulfilledBy(actor);
        obligation.setUpdatedAt(now);
        obligation.setUpdatedBy(actor);
        Obligation saved = obligations.saveAndFlush(obligation);
        events.publishFulfilled(new ObligationFulfilledEvent(saved.getId().toString(),
                saved.getContractId().toString(), saved.getTenantId().toString(), saved.getType().name(),
                saved.getDueDate(), actor, now));
        return ObligationDto.from(saved);
    }

    private void requireContract(UUID tenantId, UUID contractId) {
        contracts.findById(contractId)
                .filter(contract -> contract.getTenantId().equals(tenantId))
                .orElseThrow(() -> new ResourceNotFoundException("Contract", contractId.toString()));
    }

    private static ObligationType parseType(String raw) {
        for (ObligationType type : ObligationType.values()) {
            if (type.name().equals(raw)) {
                return type;
            }
        }
        throw rejected("type must be SLA or DELIVERABLE");
    }

    private static BusinessException rejected(String message) {
        return new BusinessException(message, HttpStatus.BAD_REQUEST, "VALIDATION_REJECTED");
    }
}
