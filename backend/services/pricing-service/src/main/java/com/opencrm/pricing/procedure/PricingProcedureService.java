package com.opencrm.pricing.procedure;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.PricingProcedureReleasedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.temporal.ChronoUnit;

/** DefinePricingProcedure and ReleasePricingProcedure (DRG-432). */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class PricingProcedureService {

    private final PricingProcedureRepository repository;
    private final OutboxEventPublisher outboxEventPublisher;
    private final Clock clock;

    /** Records the next DRAFT version for the key. */
    public PricingProcedureDto define(DefinePricingProcedureRequest request) {
        try {
            ProcedureDefinition.validate(request.stages());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ex.getMessage(), "PRICING_PROCEDURE_INVALID");
        }
        PricingProcedure draft = PricingProcedure.builder()
                .procedureKey(request.procedureKey())
                .versionNumber(repository.highestVersion(request.procedureKey()) + 1)
                .name(request.name().trim())
                .stages(java.util.List.copyOf(request.stages()))
                .status(ProcedureStatus.DRAFT)
                .build();
        try {
            return PricingProcedureDto.from(repository.saveAndFlush(draft));
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException("Another version of " + request.procedureKey()
                    + " was defined at the same time; retry", HttpStatus.CONFLICT, "PRICING_PROCEDURE_VERSION_CONFLICT");
        }
    }

    /** Releases a draft and writes PricingProcedureReleased to the outbox in the same transaction. */
    public PricingProcedureDto release(String procedureKey, int versionNumber) {
        PricingProcedure procedure = repository.findForRelease(procedureKey, versionNumber)
                .orElseThrow(() -> notFound(procedureKey, versionNumber));
        if (procedure.getStatus() == ProcedureStatus.RELEASED) {
            throw new BusinessException("Pricing procedure " + procedureKey + " version " + versionNumber
                    + " is already released", "PRICING_PROCEDURE_ALREADY_RELEASED");
        }
        procedure.release(clock.instant().truncatedTo(ChronoUnit.MICROS));
        PricingProcedure saved = repository.save(procedure);
        outboxEventPublisher.publish("PricingProcedure", saved.getUuid(),
                EventContractRegistry.PRICING_PROCEDURE_RELEASED_V1,
                new PricingProcedureReleasedEvent(saved.getId(), saved.getUuid(), saved.getProcedureKey(),
                        saved.getVersionNumber(), saved.getStages().stream().map(item -> item.name()).toList(),
                        saved.getReleasedAt()));
        log.info("Released pricing procedure {} version {}", procedureKey, versionNumber);
        return PricingProcedureDto.from(saved);
    }

    @Transactional(readOnly = true)
    public PricingProcedureDto get(String procedureKey, int versionNumber) {
        return repository.findByProcedureKeyAndVersionNumberAndDeletedFalse(procedureKey, versionNumber)
                .map(PricingProcedureDto::from)
                .orElseThrow(() -> notFound(procedureKey, versionNumber));
    }

    /** The highest released version of the key. */
    @Transactional(readOnly = true)
    public PricingProcedureDto getReleased(String procedureKey) {
        return repository
                .findFirstByProcedureKeyAndStatusAndDeletedFalseOrderByVersionNumberDesc(
                        procedureKey, ProcedureStatus.RELEASED)
                .map(PricingProcedureDto::from)
                .orElseThrow(() -> new ResourceNotFoundException("Released pricing procedure " + procedureKey));
    }

    private static ResourceNotFoundException notFound(String procedureKey, int versionNumber) {
        return new ResourceNotFoundException("Pricing procedure " + procedureKey + " version " + versionNumber);
    }
}
