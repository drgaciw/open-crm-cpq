package com.opencrm.contract.surrender;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.opencrm.contract.surrender.LicenceSurrenderDtos.ConfirmRevocationRequest;
import com.opencrm.contract.surrender.LicenceSurrenderDtos.PerpetualLicenceSurrenderDto;
import com.opencrm.contract.surrender.LicenceSurrenderDtos.ScheduleSurrenderRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * DRG-574 perpetual licence surrender & entitlement revocation service.
 *
 * <p>Enforces:
 * <ul>
 *   <li>Wire action remains {@link ActionCode#TERMINATE} ({@code 422 TERMINATE_ACTION_REQUIRED};
 *       no separate wire surrender action).</li>
 *   <li>{@link TerminationDisposition#PERPETUAL_SURRENDER} requires a non-null {@code entitlementEndDate}
 *       ({@code 422 ENTITLEMENT_END_DATE_REQUIRED}).</li>
 *   <li>Durable post-commit schedule starts in {@code SURRENDER_PENDING} / {@code SCHEDULED} with
 *       {@code notBefore = entitlementEndDate = commercialRightsEndDate} (never prematurely {@code SURRENDERED}).</li>
 *   <li>Transition to {@code SURRENDERED} / {@code CONFIRMED} requires non-blank {@code revocationEvidenceRef}
 *       ({@code 422 REVOCATION_EVIDENCE_REQUIRED}), {@code replacementConfirmed = true}
 *       ({@code 409 REPLACEMENT_NOT_CONFIRMED}), and {@code effectiveAt >= notBefore}
 *       ({@code 409 REVOCATION_BEFORE_NOT_BEFORE}).</li>
 *   <li>Zero outbound HTTP calls to licence servers and zero messaging/event publication.</li>
 * </ul>
 */
@Service
public class PerpetualLicenceSurrenderService {

    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";
    public static final String TERMINATE_ACTION_REQUIRED = "TERMINATE_ACTION_REQUIRED";
    public static final String PERPETUAL_SURRENDER_DISPOSITION_REQUIRED = "PERPETUAL_SURRENDER_DISPOSITION_REQUIRED";
    public static final String ENTITLEMENT_END_DATE_REQUIRED = "ENTITLEMENT_END_DATE_REQUIRED";
    public static final String REVOCATION_EVIDENCE_REQUIRED = "REVOCATION_EVIDENCE_REQUIRED";
    public static final String REPLACEMENT_NOT_CONFIRMED = "REPLACEMENT_NOT_CONFIRMED";
    public static final String REVOCATION_BEFORE_NOT_BEFORE = "REVOCATION_BEFORE_NOT_BEFORE";
    public static final String ALREADY_SURRENDERED = "ALREADY_SURRENDERED";
    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";

    private static final String FORBIDDEN_GENERIC_ACTOR = "SYSTEM";

    private final PerpetualLicenceSurrenderRepository repository;
    private final ContractHeaderRepository contractHeaderRepository;
    private final AmendmentDocumentRepository amendmentDocumentRepository;
    private final Clock clock;

    @Autowired
    public PerpetualLicenceSurrenderService(
            PerpetualLicenceSurrenderRepository repository,
            ContractHeaderRepository contractHeaderRepository,
            AmendmentDocumentRepository amendmentDocumentRepository) {
        this(repository, contractHeaderRepository, amendmentDocumentRepository, Clock.systemUTC());
    }

    PerpetualLicenceSurrenderService(
            PerpetualLicenceSurrenderRepository repository,
            ContractHeaderRepository contractHeaderRepository,
            AmendmentDocumentRepository amendmentDocumentRepository,
            Clock clock) {
        this.repository = repository;
        this.contractHeaderRepository = contractHeaderRepository;
        this.amendmentDocumentRepository = amendmentDocumentRepository;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public PerpetualLicenceSurrenderDto scheduleSurrender(
            UUID tenantId,
            String actorId,
            ScheduleSurrenderRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        String verifiedActor = requireActor(actorId);
        if (request == null || request.contractId() == null
                || request.documentId() == null || request.sourceLineId() == null) {
            throw new BusinessException("contractId, documentId, and sourceLineId are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }

        // A1 / OQ-574-1: wire action must remain ActionCode.TERMINATE (no SURRENDER wire token)
        if (request.actionCode() == null || !ActionCode.TERMINATE.name().equals(request.actionCode().trim())) {
            throw new BusinessException("Perpetual licence surrender requires wire actionCode=TERMINATE",
                    HttpStatus.UNPROCESSABLE_CONTENT, TERMINATE_ACTION_REQUIRED);
        }

        if (request.terminationDisposition() != TerminationDisposition.PERPETUAL_SURRENDER) {
            throw new BusinessException("terminationDisposition must be PERPETUAL_SURRENDER",
                    HttpStatus.UNPROCESSABLE_CONTENT, PERPETUAL_SURRENDER_DISPOSITION_REQUIRED);
        }

        // A4 / OQ-574-4: non-null entitlementEndDate mandatory on perpetual surrender
        if (request.entitlementEndDate() == null) {
            throw new BusinessException("entitlementEndDate is required for PERPETUAL_SURRENDER",
                    HttpStatus.UNPROCESSABLE_CONTENT, ENTITLEMENT_END_DATE_REQUIRED);
        }

        // Tenant ownership checks for contractId and documentId (404 on missing/cross-tenant)
        contractHeaderRepository.findByIdAndTenantId(request.contractId(), verifiedTenant)
                .orElseThrow(() -> new ResourceNotFoundException("ContractHeader", String.valueOf(request.contractId())));

        AmendmentDocument document = amendmentDocumentRepository.findById(request.documentId())
                .filter(d -> verifiedTenant.equals(d.getTenantId()))
                .filter(d -> request.contractId().equals(d.getContractId()))
                .orElseThrow(() -> new ResourceNotFoundException("AmendmentDocument", String.valueOf(request.documentId())));

        Optional<PerpetualLicenceSurrender> existing = repository.findByTenantIdAndDocumentIdAndSourceLineId(
                verifiedTenant, document.getId(), request.sourceLineId());
        if (existing.isPresent()) {
            return toDto(existing.get(), true);
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String convertedIds = serializeConvertedFromLineIds(request.convertedFromLineIds());

        PerpetualLicenceSurrender entity = PerpetualLicenceSurrender.builder()
                .id(UUID.randomUUID())
                .tenantId(verifiedTenant)
                .contractId(request.contractId())
                .documentId(document.getId())
                .sourceLineId(request.sourceLineId())
                .actionCode(ActionCode.TERMINATE)
                .terminationDisposition(TerminationDisposition.PERPETUAL_SURRENDER)
                .entitlementEndDate(request.entitlementEndDate())
                .convertedFromLineIds(convertedIds)
                .commitmentStatus(SurrenderCommitmentStatus.SURRENDER_PENDING)
                .revokeStatus(RevokeScheduleStatus.SCHEDULED)
                .notBefore(request.entitlementEndDate())
                .replacementConfirmed(false)
                .createdAt(now)
                .createdBy(verifiedActor)
                .build();

        try {
            PerpetualLicenceSurrender saved = repository.saveAndFlush(entity);
            return toDto(saved, false);
        } catch (DataIntegrityViolationException ex) {
            Optional<PerpetualLicenceSurrender> raced = repository.findByTenantIdAndDocumentIdAndSourceLineId(
                    verifiedTenant, document.getId(), request.sourceLineId());
            if (raced.isPresent()) {
                return toDto(raced.get(), true);
            }
            throw ex;
        }
    }

    @Transactional
    public PerpetualLicenceSurrenderDto confirmRevocation(
            UUID tenantId,
            String actorId,
            UUID surrenderId,
            ConfirmRevocationRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        String verifiedActor = requireActor(actorId);
        if (request == null) {
            throw new BusinessException("Revocation confirmation request is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }

        PerpetualLicenceSurrender entity = repository.findByIdAndTenantId(surrenderId, verifiedTenant)
                .orElseThrow(() -> new ResourceNotFoundException("PerpetualLicenceSurrender", String.valueOf(surrenderId)));

        // A2 / OQ-574-5: non-blank revocation evidence mandatory
        if (request.revocationEvidenceRef() == null || request.revocationEvidenceRef().isBlank()) {
            throw new BusinessException("revocationEvidenceRef is required to confirm revocation",
                    HttpStatus.UNPROCESSABLE_CONTENT, REVOCATION_EVIDENCE_REQUIRED);
        }
        String evidenceRef = request.revocationEvidenceRef().trim();

        if (entity.getCommitmentStatus() == SurrenderCommitmentStatus.SURRENDERED) {
            if (evidenceRef.equals(entity.getRevocationEvidenceRef())) {
                return toDto(entity, true);
            }
            throw new BusinessException("Perpetual licence surrender is already confirmed with different evidence",
                    HttpStatus.CONFLICT, ALREADY_SURRENDERED);
        }

        // A5 / OQ-574-6: replacement must be confirmed before revocation
        if (!Boolean.TRUE.equals(request.replacementConfirmed())) {
            throw new BusinessException("Replacement subscription confirmation is required before revoking entitlement",
                    HttpStatus.CONFLICT, REPLACEMENT_NOT_CONFIRMED);
        }

        // A5 / A6: cannot revoke before notBefore (= entitlementEndDate)
        LocalDate effectiveDate = request.effectiveAt() != null
                ? request.effectiveAt()
                : LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (effectiveDate.isBefore(entity.getNotBefore())) {
            throw new BusinessException(
                    "Revocation effective date " + effectiveDate + " is before notBefore " + entity.getNotBefore(),
                    HttpStatus.CONFLICT, REVOCATION_BEFORE_NOT_BEFORE);
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        entity.setReplacementConfirmed(true);
        entity.setRevocationEvidenceRef(evidenceRef);
        entity.setCommitmentStatus(SurrenderCommitmentStatus.SURRENDERED);
        entity.setRevokeStatus(RevokeScheduleStatus.CONFIRMED);
        entity.setRevokedAt(now);
        entity.setRevokedBy(verifiedActor);
        entity.setUpdatedAt(now);
        entity.setUpdatedBy(verifiedActor);

        PerpetualLicenceSurrender saved = repository.saveAndFlush(entity);
        return toDto(saved, false);
    }

    @Transactional(readOnly = true)
    public PerpetualLicenceSurrenderDto getById(UUID tenantId, UUID surrenderId) {
        UUID verifiedTenant = requireTenant(tenantId);
        PerpetualLicenceSurrender entity = repository.findByIdAndTenantId(surrenderId, verifiedTenant)
                .orElseThrow(() -> new ResourceNotFoundException("PerpetualLicenceSurrender", String.valueOf(surrenderId)));
        return toDto(entity, false);
    }

    private static String serializeConvertedFromLineIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return null;
        }
        String joined = ids.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .collect(Collectors.joining(","));
        return joined.isEmpty() ? null : joined;
    }

    private static PerpetualLicenceSurrenderDto toDto(PerpetualLicenceSurrender e, boolean replay) {
        return new PerpetualLicenceSurrenderDto(
                e.getId(),
                e.getTenantId(),
                e.getContractId(),
                e.getDocumentId(),
                e.getSourceLineId(),
                e.getActionCode(),
                e.getTerminationDisposition(),
                e.getEntitlementEndDate(),
                e.getEntitlementEndDate(),
                e.getNotBefore(),
                e.getConvertedFromLineIds(),
                e.getCommitmentStatus(),
                e.getRevokeStatus(),
                e.isReplacementConfirmed(),
                e.getRevocationEvidenceRef(),
                e.getRevokedAt(),
                e.getRevokedBy(),
                e.getCreatedAt(),
                e.getCreatedBy(),
                replay
        );
    }

    private static UUID requireTenant(UUID tenantId) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
        return tenantId;
    }

    private static String requireActor(String actorId) {
        if (actorId == null || actorId.isBlank() || FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(actorId.trim())) {
            throw new BusinessException("Verified principal actor is required",
                    HttpStatus.FORBIDDEN, ACTOR_REQUIRED);
        }
        return actorId.trim();
    }
}
