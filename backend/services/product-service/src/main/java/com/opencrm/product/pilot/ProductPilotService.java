package com.opencrm.product.pilot;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.product.eligibility.EligibilityVerdict;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.CandidateEligibilityResult;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityResponse;
import com.opencrm.product.eligibility.ScopedEligibilityService;
import com.opencrm.product.pilot.PilotDtos.GuaranteedQuoteCheckRequest;
import com.opencrm.product.pilot.PilotDtos.GuaranteedQuoteCheckResult;
import com.opencrm.product.pilot.PilotDtos.PilotLaunchRequest;
import com.opencrm.product.pilot.PilotDtos.PilotLaunchResultDto;
import com.opencrm.product.pilot.PilotDtos.ProposalDto;
import com.opencrm.product.pilot.PilotDtos.ProposalIntakeRequest;
import com.opencrm.product.pilot.PilotDtos.ScaleDecisionRequest;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * DRG-1067 (N5.1..N5.2): Tracks product proposals through intake consolidation, completeness gating,
 * eligibility-scoped controlled pilots, expiry isolation preserving valid guaranteed quotes, and
 * independently reviewed scale promotion.
 */
@Service
public class ProductPilotService {

    public static final String ERR_PROPOSAL_INCOMPLETE = "PROPOSAL_INCOMPLETE";
    public static final String ERR_SELF_APPROVAL_FORBIDDEN = "SELF_APPROVAL_FORBIDDEN";
    public static final String ERR_SCALE_RELEASE_PROMOTION_REQUIRED = "SCALE_RELEASE_PROMOTION_REQUIRED";

    private static final JsonMapper CANONICAL = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final ProductProposalRepository proposalRepository;
    private final ProductPilotEnrollmentRepository enrollmentRepository;
    private final ScopedEligibilityService eligibilityService;
    private final Clock clock;

    @Autowired
    public ProductPilotService(
            ProductProposalRepository proposalRepository,
            ProductPilotEnrollmentRepository enrollmentRepository,
            ScopedEligibilityService eligibilityService) {
        this(proposalRepository, enrollmentRepository, eligibilityService, Clock.systemUTC());
    }

    ProductPilotService(
            ProductProposalRepository proposalRepository,
            ProductPilotEnrollmentRepository enrollmentRepository,
            ScopedEligibilityService eligibilityService,
            Clock clock) {
        this.proposalRepository = proposalRepository;
        this.enrollmentRepository = enrollmentRepository;
        this.eligibilityService = eligibilityService;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * N5.1: Consolidates multi-team requests for the same {@code capabilityKey} onto ONE proposal retaining
     * all source references without creating any sellable SKU.
     */
    @Transactional
    public ProposalDto submitIntake(ProposalIntakeRequest request) {
        if (request == null || isBlank(request.capabilityKey()) || isBlank(request.customerProblem())) {
            throw new BusinessException("capabilityKey and customerProblem are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        String key = request.capabilityKey().trim();
        String actor = currentActorId();

        Optional<ProductProposal> existingOpt = proposalRepository
                .findByTenantIdAndCapabilityKeyAndDeletedFalse(tenantId, key);

        ProductProposal entity;
        Set<String> sourceRefs = new LinkedHashSet<>();
        if (existingOpt.isPresent()) {
            entity = existingOpt.get();
            sourceRefs.addAll(readList(entity.getSourceReferencesJson()));
            if (!isBlank(request.sourceReference())) {
                sourceRefs.add(request.sourceReference().trim());
            }
            if (!isBlank(request.linkedSku())) entity.setLinkedSku(request.linkedSku().trim());
            if (!isBlank(request.ownerId())) entity.setOwnerId(request.ownerId().trim());
            if (!isBlank(request.targetSegment())) entity.setTargetSegment(request.targetSegment().trim());
            if (!isBlank(request.proposedCommercialModel())) {
                entity.setProposedCommercialModel(request.proposedCommercialModel().trim());
            }
            if (!isBlank(request.successMetric())) entity.setSuccessMetric(request.successMetric().trim());
            if (!isBlank(request.baseline())) entity.setBaseline(request.baseline().trim());
            if (request.reviewDate() != null) entity.setReviewDate(request.reviewDate());
            if (!isBlank(request.stopCondition())) entity.setStopCondition(request.stopCondition().trim());
            entity.setSourceReferencesJson(CANONICAL.writeValueAsString(List.copyOf(sourceRefs)));
            entity.setUpdatedBy(actor);
        } else {
            if (!isBlank(request.sourceReference())) {
                sourceRefs.add(request.sourceReference().trim());
            }
            entity = ProductProposal.builder()
                    .tenantId(tenantId)
                    .capabilityKey(key)
                    .linkedSku(isBlank(request.linkedSku()) ? null : request.linkedSku().trim())
                    .customerProblem(request.customerProblem().trim())
                    .ownerId(isBlank(request.ownerId()) ? null : request.ownerId().trim())
                    .targetSegment(isBlank(request.targetSegment()) ? null : request.targetSegment().trim())
                    .proposedCommercialModel(isBlank(request.proposedCommercialModel())
                            ? null : request.proposedCommercialModel().trim())
                    .successMetric(isBlank(request.successMetric()) ? null : request.successMetric().trim())
                    .baseline(isBlank(request.baseline()) ? null : request.baseline().trim())
                    .reviewDate(request.reviewDate())
                    .stopCondition(isBlank(request.stopCondition()) ? null : request.stopCondition().trim())
                    .decision(ProposalDecision.INTAKE)
                    .sourceReferencesJson(CANONICAL.writeValueAsString(List.copyOf(sourceRefs)))
                    .build();
            entity.setCreatedBy(actor);
        }

        return toDto(proposalRepository.save(entity));
    }

    /**
     * N5.1 &amp; N5.2: Enforces mandatory proposal completeness ({@code owner}, {@code targetSegment},
     * {@code successMetric}, {@code baseline}, {@code reviewDate}, {@code stopCondition}) and filters
     * requested pilot accounts strictly through DRG-422 {@link ScopedEligibilityService}.
     */
    @Transactional
    public PilotLaunchResultDto launchPilot(Long proposalId, PilotLaunchRequest request) {
        if (request == null || request.candidateProductId() == null
                || request.pilotStartDate() == null || request.pilotEndDate() == null
                || request.pilotEndDate().isBefore(request.pilotStartDate())) {
            throw new BusinessException("candidateProductId and valid pilotStartDate..pilotEndDate are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        ProductProposal proposal = proposalRepository.findByIdAndTenantIdAndDeletedFalse(proposalId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductProposal", proposalId));

        List<String> missingFields = findMissingRequiredFields(proposal);
        if (!missingFields.isEmpty()) {
            throw new BusinessException(
                    "Cannot approve pilot; proposal is missing required fields: " + String.join(", ", missingFields),
                    HttpStatus.UNPROCESSABLE_CONTENT, ERR_PROPOSAL_INCOMPLETE);
        }

        List<String> enrolled = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        String actor = currentActorId();

        List<String> requestedAccounts = request.requestedAccountIds() == null
                ? List.of() : request.requestedAccountIds();
        for (String accountId : requestedAccounts) {
            boolean eligible = isAccountEligible(tenantId, request, accountId);
            ProductPilotEnrollment enrollment = ProductPilotEnrollment.builder()
                    .tenantId(tenantId)
                    .proposalId(proposal.getId())
                    .accountId(accountId)
                    .eligible(eligible)
                    .pilotStartDate(request.pilotStartDate())
                    .pilotEndDate(request.pilotEndDate())
                    .status(eligible ? "ENROLLED" : "REJECTED")
                    .build();
            enrollment.setCreatedBy(actor);
            enrollmentRepository.save(enrollment);
            if (eligible) {
                enrolled.add(accountId);
            } else {
                rejected.add(accountId);
            }
        }

        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("pilotStartDate", request.pilotStartDate().toString());
        scope.put("pilotEndDate", request.pilotEndDate().toString());
        scope.put("enrolledCount", enrolled.size());
        scope.put("rejectedCount", rejected.size());
        proposal.setPilotScopeJson(CANONICAL.writeValueAsString(scope));
        proposal.setDecision(ProposalDecision.PILOT);
        proposal.setUpdatedBy(actor);
        proposalRepository.save(proposal);

        return new PilotLaunchResultDto(
                proposal.getId(),
                proposal.getDecision(),
                request.pilotStartDate(),
                request.pilotEndDate(),
                List.copyOf(enrolled),
                List.copyOf(rejected));
    }

    @Transactional(readOnly = true)
    public boolean canStartPilot(Long proposalId, String accountId, LocalDate asOf) {
        String tenantId = requireTenant();
        LocalDate effectiveDate = asOf != null ? asOf : LocalDate.now(clock);
        return enrollmentRepository.findByTenantIdAndProposalIdAndDeletedFalse(tenantId, proposalId).stream()
                .filter(e -> e.getAccountId().equals(accountId))
                .filter(ProductPilotEnrollment::isEligible)
                .filter(e -> "ENROLLED".equals(e.getStatus()))
                .anyMatch(e -> !effectiveDate.isBefore(e.getPilotStartDate())
                        && !effectiveDate.isAfter(e.getPilotEndDate()));
    }

    /**
     * N5.2: Evaluates an existing guaranteed quote after pilot expiry: blocks all new pilot starts while
     * preserving valid quotes inside their price guarantee window with zero term rewrite or silent extension.
     */
    @Transactional(readOnly = true)
    public GuaranteedQuoteCheckResult evaluateGuaranteedQuote(Long proposalId, GuaranteedQuoteCheckRequest request) {
        if (request == null || isBlank(request.quoteId()) || isBlank(request.accountId())
                || request.quotePriceGuaranteeEndDate() == null) {
            throw new BusinessException("quoteId, accountId, and quotePriceGuaranteeEndDate are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        LocalDate asOf = request.asOf() != null ? request.asOf() : LocalDate.now(clock);
        boolean newStartsAllowed = canStartPilot(proposalId, request.accountId(), asOf);
        boolean withinGuarantee = !asOf.isAfter(request.quotePriceGuaranteeEndDate());
        return new GuaranteedQuoteCheckResult(
                request.quoteId().trim(),
                newStartsAllowed,
                withinGuarantee,
                false,
                false,
                withinGuarantee
                        ? "Pilot expiry blocks new starts while preserving valid guaranteed quote intact"
                        : "Quote price guarantee window has expired");
    }

    /**
     * N5.2: Scales a proposal ({@code PILOT -> SCALE}) strictly after independent review ({@code proposer != reviewer})
     * and an explicit catalog release promotion reference.
     */
    @Transactional
    public ProposalDto approveScale(Long proposalId, ScaleDecisionRequest request) {
        if (request == null || isBlank(request.proposerId()) || isBlank(request.independentReviewerId())) {
            throw new BusinessException("proposerId and independentReviewerId are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        if (request.proposerId().trim().equalsIgnoreCase(request.independentReviewerId().trim())) {
            throw new BusinessException("Proposer cannot self-approve PILOT -> SCALE promotion",
                    HttpStatus.FORBIDDEN, ERR_SELF_APPROVAL_FORBIDDEN);
        }
        if (isBlank(request.releasePromotionId())) {
            throw new BusinessException("Scaling a pilot requires an explicit new catalog release promotion ID",
                    HttpStatus.UNPROCESSABLE_CONTENT, ERR_SCALE_RELEASE_PROMOTION_REQUIRED);
        }
        String tenantId = requireTenant();
        ProductProposal proposal = proposalRepository.findByIdAndTenantIdAndDeletedFalse(proposalId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductProposal", proposalId));

        proposal.setDecision(ProposalDecision.SCALE);
        proposal.setUpdatedBy(currentActorId());
        return toDto(proposalRepository.save(proposal));
    }

    private boolean isAccountEligible(String tenantId, PilotLaunchRequest request, String accountId) {
        EvaluateEligibilityResponse eval = eligibilityService.evaluate(new EvaluateEligibilityRequest(
                List.of(request.candidateProductId()),
                accountId,
                request.segment(),
                request.region(),
                request.sellingChannel(),
                "PILOT",
                request.releaseVersion(),
                request.pilotStartDate(),
                tenantId));
        if (eval == null || eval.results() == null) {
            return false;
        }
        return eval.results().stream()
                .filter(r -> request.candidateProductId().equals(r.productId()))
                .map(CandidateEligibilityResult::verdict)
                .anyMatch(v -> v == EligibilityVerdict.ELIGIBLE);
    }

    private static List<String> findMissingRequiredFields(ProductProposal p) {
        List<String> missing = new ArrayList<>();
        if (isBlank(p.getOwnerId())) missing.add("owner");
        if (isBlank(p.getTargetSegment())) missing.add("targetSegment");
        if (isBlank(p.getSuccessMetric())) missing.add("successMetric");
        if (isBlank(p.getBaseline())) missing.add("baseline");
        if (p.getReviewDate() == null) missing.add("reviewDate");
        if (isBlank(p.getStopCondition())) missing.add("stopCondition");
        return missing;
    }

    private ProposalDto toDto(ProductProposal p) {
        return new ProposalDto(
                p.getId(),
                p.getCapabilityKey(),
                p.getLinkedSku(),
                p.getCustomerProblem(),
                p.getOwnerId(),
                p.getTargetSegment(),
                p.getProposedCommercialModel(),
                p.getSuccessMetric(),
                p.getBaseline(),
                p.getReviewDate(),
                p.getStopCondition(),
                p.getDecision(),
                readList(p.getSourceReferencesJson()),
                false);
    }

    private static List<String> readList(String json) {
        if (isBlank(json)) {
            return List.of();
        }
        return CANONICAL.readValue(json, STRING_LIST);
    }

    private static String requireTenant() {
        String tenantId = ProductTenantResolver.currentTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return tenantId;
    }

    private static String currentActorId() {
        return SecurityUtils.getCurrentCaller()
                .map(Caller::actorId)
                .filter(id -> !id.isBlank())
                .orElse("service:product-service");
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
