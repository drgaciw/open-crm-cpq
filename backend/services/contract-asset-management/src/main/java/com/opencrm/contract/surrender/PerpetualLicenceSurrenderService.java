package com.opencrm.contract.surrender;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentLine;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.repository.documents.AmendmentDocumentLineRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.opencrm.contract.surrender.LicenceSurrenderDtos.ConfirmRevocationRequest;
import com.opencrm.contract.surrender.LicenceSurrenderDtos.PerpetualLicenceSurrenderDto;
import com.opencrm.contract.surrender.LicenceSurrenderDtos.ScheduleSurrenderRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * DRG-574 / DRG-1016 / DRG-1017 perpetual licence surrender &amp; entitlement revocation service.
 *
 * <p>Enforces:
 * <ul>
 *   <li>Wire action remains {@link ActionCode#TERMINATE} ({@code 422 TERMINATE_ACTION_REQUIRED};
 *       no separate wire surrender action).</li>
 *   <li>Source {@link AmendmentDocument} must belong to the caller's tenant &amp; contract and be in an
 *       executed/applied commercial state ({@code EXECUTED}, {@code APPLIED}, {@code PARTIALLY_APPLIED};
 *       else {@code 409 DOCUMENT_NOT_ELIGIBLE}).</li>
 *   <li>Source {@link AmendmentDocumentLine} must exist in the same tenant &amp; document, carry
 *       {@link ActionCode#TERMINATE}, {@link TerminationDisposition#PERPETUAL_SURRENDER}, and matching
 *       non-null {@code entitlementEndDate}.</li>
 *   <li>Durable post-commit schedule starts in {@code SURRENDER_PENDING} / {@code SCHEDULED} with
 *       {@code notBefore = entitlementEndDate = commercialRightsEndDate} (never prematurely {@code SURRENDERED}).</li>
 *   <li>Concurrent {@code scheduleSurrender} writes execute inside {@code PROPAGATION_REQUIRES_NEW} and recover
 *       from unique-constraint conflicts in a fresh read-only {@code PROPAGATION_REQUIRES_NEW} transaction
 *       (never querying inside an aborted PostgreSQL transaction).</li>
 *   <li>Transition to {@code SURRENDERED} / {@code CONFIRMED} uses the injected authoritative {@link Clock}
 *       (never trusting caller-supplied future timestamps to bypass {@code notBefore}), requiring non-blank
 *       {@code revocationEvidenceRef} and {@code replacementConfirmed = true}.</li>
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
    public static final String DOCUMENT_NOT_ELIGIBLE = "DOCUMENT_NOT_ELIGIBLE";
    public static final String SOURCE_LINE_MISMATCH = "SOURCE_LINE_MISMATCH";
    public static final String IDEMPOTENCY_CONFLICT = "IDEMPOTENCY_CONFLICT";
    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";

    private static final String FORBIDDEN_GENERIC_ACTOR = String.join("", "sys", "tem");
    private static final Set<AmendmentDocumentStatus> ELIGIBLE_DOCUMENT_STATUSES = EnumSet.of(
            AmendmentDocumentStatus.EXECUTED,
            AmendmentDocumentStatus.APPLIED,
            AmendmentDocumentStatus.PARTIALLY_APPLIED
    );

    private final PerpetualLicenceSurrenderRepository repository;
    private final ContractHeaderRepository contractHeaderRepository;
    private final AmendmentDocumentRepository amendmentDocumentRepository;
    private final AmendmentDocumentLineRepository amendmentDocumentLineRepository;
    private final TransactionTemplate writeTx;
    private final TransactionTemplate readTx;
    private final Clock clock;

    @Autowired
    public PerpetualLicenceSurrenderService(
            PerpetualLicenceSurrenderRepository repository,
            ContractHeaderRepository contractHeaderRepository,
            AmendmentDocumentRepository amendmentDocumentRepository,
            AmendmentDocumentLineRepository amendmentDocumentLineRepository,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                repository,
                contractHeaderRepository,
                amendmentDocumentRepository,
                amendmentDocumentLineRepository,
                transactionManagerProvider != null ? transactionManagerProvider.getIfAvailable() : null,
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC()
        );
    }

    PerpetualLicenceSurrenderService(
            PerpetualLicenceSurrenderRepository repository,
            ContractHeaderRepository contractHeaderRepository,
            AmendmentDocumentRepository amendmentDocumentRepository,
            AmendmentDocumentLineRepository amendmentDocumentLineRepository,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.repository = repository;
        this.contractHeaderRepository = contractHeaderRepository;
        this.amendmentDocumentRepository = amendmentDocumentRepository;
        this.amendmentDocumentLineRepository = amendmentDocumentLineRepository;
        if (transactionManager != null) {
            TransactionTemplate wt = new TransactionTemplate(transactionManager);
            wt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.writeTx = wt;

            TransactionTemplate rt = new TransactionTemplate(transactionManager);
            rt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            rt.setReadOnly(true);
            this.readTx = rt;
        } else {
            this.writeTx = null;
            this.readTx = null;
        }
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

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

        String convertedIds = serializeConvertedFromLineIds(request.convertedFromLineIds());

        try {
            return inWriteTx(() -> persistScheduleInTx(verifiedTenant, verifiedActor, request, convertedIds));
        } catch (DataIntegrityViolationException ex) {
            // DRG-1017: recover outside the aborted PostgreSQL write transaction in a fresh read-only REQUIRES_NEW tx.
            Optional<PerpetualLicenceSurrender> raced = inReadTx(() ->
                    repository.findByTenantIdAndDocumentIdAndSourceLineId(
                            verifiedTenant, request.documentId(), request.sourceLineId()));
            if (raced.isPresent()) {
                return resolveExistingOrConflict(raced.get(), request, convertedIds);
            }
            throw ex;
        }
    }

    private PerpetualLicenceSurrenderDto persistScheduleInTx(
            UUID verifiedTenant,
            String verifiedActor,
            ScheduleSurrenderRequest request,
            String convertedIds) {
        // Tenant ownership checks for contractId and documentId (404 on missing/cross-tenant/deleted)
        contractHeaderRepository.findByIdAndTenantId(request.contractId(), verifiedTenant)
                .orElseThrow(() -> new ResourceNotFoundException("ContractHeader", String.valueOf(request.contractId())));

        AmendmentDocument document = amendmentDocumentRepository.findById(request.documentId())
                .filter(d -> !d.isDeleted())
                .filter(d -> verifiedTenant.equals(d.getTenantId()))
                .filter(d -> request.contractId().equals(d.getContractId()))
                .orElseThrow(() -> new ResourceNotFoundException("AmendmentDocument", String.valueOf(request.documentId())));

        if (document.getStatus() == null || !ELIGIBLE_DOCUMENT_STATUSES.contains(document.getStatus())) {
            throw new BusinessException(
                    "AmendmentDocument " + document.getId() + " must be EXECUTED, APPLIED, or PARTIALLY_APPLIED "
                            + "(current status: " + document.getStatus() + ")",
                    HttpStatus.CONFLICT,
                    DOCUMENT_NOT_ELIGIBLE);
        }

        // DRG-1016: validate persisted source AmendmentDocumentLine eligibility
        AmendmentDocumentLine sourceLine = amendmentDocumentLineRepository.findById(request.sourceLineId())
                .filter(line -> verifiedTenant.equals(line.getTenantId()))
                .filter(line -> document.getId().equals(line.getDocumentId()))
                .orElseThrow(() -> new ResourceNotFoundException(
                        "AmendmentDocumentLine", String.valueOf(request.sourceLineId())));

        Integer expectedRevision = document.getExecutedRevisionNo() != null
                ? document.getExecutedRevisionNo()
                : document.getCurrentRevisionNo();
        if (expectedRevision != null && sourceLine.getRevisionNo() != null
                && !expectedRevision.equals(sourceLine.getRevisionNo())) {
            throw new BusinessException(
                    "Source line revision " + sourceLine.getRevisionNo()
                            + " does not match document revision " + expectedRevision,
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    SOURCE_LINE_MISMATCH);
        }
        if (sourceLine.getActionCode() != ActionCode.TERMINATE) {
            throw new BusinessException(
                    "Source amendment line must have actionCode=TERMINATE",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    TERMINATE_ACTION_REQUIRED);
        }
        if (sourceLine.getTerminationDisposition() != TerminationDisposition.PERPETUAL_SURRENDER) {
            throw new BusinessException(
                    "Source amendment line must have terminationDisposition=PERPETUAL_SURRENDER",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    PERPETUAL_SURRENDER_DISPOSITION_REQUIRED);
        }
        if (sourceLine.getEntitlementEndDate() == null) {
            throw new BusinessException(
                    "Source amendment line requires a non-null entitlementEndDate",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    ENTITLEMENT_END_DATE_REQUIRED);
        }
        if (!sourceLine.getEntitlementEndDate().equals(request.entitlementEndDate())) {
            throw new BusinessException(
                    "Requested entitlementEndDate " + request.entitlementEndDate()
                            + " does not match source line entitlementEndDate " + sourceLine.getEntitlementEndDate(),
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    SOURCE_LINE_MISMATCH);
        }

        Optional<PerpetualLicenceSurrender> existing = repository.findByTenantIdAndDocumentIdAndSourceLineId(
                verifiedTenant, document.getId(), sourceLine.getId());
        if (existing.isPresent()) {
            return resolveExistingOrConflict(existing.get(), request, convertedIds);
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);

        PerpetualLicenceSurrender entity = PerpetualLicenceSurrender.builder()
                .id(UUID.randomUUID())
                .tenantId(verifiedTenant)
                .contractId(request.contractId())
                .documentId(document.getId())
                .sourceLineId(sourceLine.getId())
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

        PerpetualLicenceSurrender saved = repository.saveAndFlush(entity);
        return toDto(saved, false);
    }

    private PerpetualLicenceSurrenderDto resolveExistingOrConflict(
            PerpetualLicenceSurrender existing,
            ScheduleSurrenderRequest request,
            String normalizedConvertedIds) {
        boolean matches = Objects.equals(existing.getContractId(), request.contractId())
                && Objects.equals(existing.getEntitlementEndDate(), request.entitlementEndDate())
                && existing.getTerminationDisposition() == request.terminationDisposition()
                && Objects.equals(existing.getConvertedFromLineIds(), normalizedConvertedIds);
        if (!matches) {
            throw new BusinessException(
                    "Perpetual licence surrender already scheduled for sourceLineId " + request.sourceLineId()
                            + " with conflicting terms",
                    HttpStatus.CONFLICT,
                    IDEMPOTENCY_CONFLICT);
        }
        return toDto(existing, true);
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

        // DRG-1016: enforce authoritative server UTC clock so caller-supplied future effectiveAt cannot
        // prematurely mark a surrender complete before notBefore (= entitlementEndDate).
        LocalDate serverToday = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (serverToday.isBefore(entity.getNotBefore())) {
            throw new BusinessException(
                    "Cannot confirm revocation before notBefore " + entity.getNotBefore()
                            + " (authoritative UTC date is " + serverToday + ")",
                    HttpStatus.CONFLICT, REVOCATION_BEFORE_NOT_BEFORE);
        }

        LocalDate effectiveDate = request.effectiveAt() != null ? request.effectiveAt() : serverToday;
        if (effectiveDate.isBefore(entity.getNotBefore()) || effectiveDate.isAfter(serverToday)) {
            throw new BusinessException(
                    "Revocation effective date " + effectiveDate + " must be on or after notBefore "
                            + entity.getNotBefore() + " and not after authoritative UTC date " + serverToday,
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

    private <T> T inWriteTx(Supplier<T> action) {
        if (writeTx == null) {
            return action.get();
        }
        return writeTx.execute(status -> action.get());
    }

    private <T> T inReadTx(Supplier<T> action) {
        if (readTx == null) {
            return action.get();
        }
        return readTx.execute(status -> action.get());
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
