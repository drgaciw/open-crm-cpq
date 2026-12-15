package com.opencrm.approval.service;

import com.opencrm.approval.domain.ApprovalMatrix;
import com.opencrm.approval.domain.ApprovalMatrixRule;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.domain.MatrixStatus;
import com.opencrm.approval.domain.MatrixStepMode;
import com.opencrm.approval.domain.QuoteApprovalTier;
import com.opencrm.approval.dto.ApprovalMatrixDto;
import com.opencrm.approval.dto.ApprovalRequestDto;
import com.opencrm.approval.dto.DefineApprovalMatrixRequest;
import com.opencrm.approval.domain.PolicyVerdict;
import com.opencrm.approval.dto.MatrixRuleDto;
import com.opencrm.approval.dto.MatrixRuleRequest;
import com.opencrm.approval.dto.MatrixStepDto;
import com.opencrm.approval.dto.PolicyBreachRequest;
import com.opencrm.approval.dto.SubmitForApprovalRequest;
import com.opencrm.approval.mapper.ApprovalRequestMapper;
import com.opencrm.approval.pooling.PoolApprovalRouting;
import com.opencrm.approval.repository.ApprovalMatrixRepository;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ApprovalRequestedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.web.EntraRoleAuthorities;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * {@code DefineApprovalMatrix}, {@code SubmitForApproval} and {@code ListPendingApprovals} (BC-04-03, DRG-443).
 * Steps resolve to the existing quote tiers. {@link ApprovalAuthority} remains the only decider rule.
 * Amendment {@code CONTRACT_MODIFICATION} routing stays on the open OQ-560 questions; this service does not add it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ApprovalMatrixService {

    private static final String DEAL_DESK = EntraRoleAuthorities.authorityFor("DealDesk");
    private static final String SALES_VP = EntraRoleAuthorities.authorityFor("SalesVP");
    private static final String CFO = EntraRoleAuthorities.authorityFor("CFO");
    private static final String ADMIN = EntraRoleAuthorities.authorityFor("Admin");

    private static final Set<String> DEFINERS = Set.of(DEAL_DESK, SALES_VP, CFO, ADMIN);
    private static final Set<ApprovalStatus> OPEN = EnumSet.of(ApprovalStatus.PENDING);
    private static final Set<ApprovalStatus> APPROVED = EnumSet.of(ApprovalStatus.APPROVED);

    private final ApprovalMatrixRepository approvalMatrixRepository;
    private final ApprovalRequestRepository approvalRequestRepository;
    private final ApprovalRequestMapper approvalRequestMapper;
    private final OutboxEventPublisher outboxEventPublisher;
    private final CurrentActor currentActor;

    /** Same setting as {@link ApprovalService}. */
    @Value("${opencrm.approvals.sla-window:PT24H}")
    private String slaWindowText = "PT24H";

    public ApprovalMatrixDto define(DefineApprovalMatrixRequest request) {
        Caller.User user = requireUser("Defining an approval matrix");
        requireRole(user, DEFINERS, "MATRIX_ROLE_REQUIRED", "Defining an approval matrix");
        String tenantId = requireTenant();
        validateRules(request.getRules());

        ApprovalMatrix predecessor = null;
        int nextVersion = 1;
        if (request.getSupersedesMatrixId() != null) {
            predecessor = requireTenantMatrix(request.getSupersedesMatrixId(), tenantId);
            if (predecessor.getStatus() != MatrixStatus.ACTIVE) {
                throw new BusinessException("Only an ACTIVE matrix version can be revised",
                        HttpStatus.CONFLICT, "MATRIX_NOT_ACTIVE");
            }
            nextVersion = (predecessor.getMatrixVersion() == null ? 1 : predecessor.getMatrixVersion()) + 1;
        }

        ApprovalMatrix matrix = ApprovalMatrix.builder()
                .name(request.getName().trim())
                .status(MatrixStatus.ACTIVE)
                .matrixVersion(nextVersion)
                .supersedesId(predecessor == null ? null : predecessor.getId())
                .tenantId(tenantId)
                .build();
        for (MatrixRuleRequest rule : request.getRules()) {
            matrix.addRule(toRule(rule));
        }
        ApprovalMatrix saved = approvalMatrixRepository.save(matrix);
        if (predecessor != null) {
            predecessor.deprecate();
            approvalMatrixRepository.save(predecessor);
        }
        log.info("Defined approval matrix id={} version={} tenant={}", saved.getId(), saved.getMatrixVersion(), tenantId);
        return toDto(saved);
    }

    @Transactional(readOnly = true)
    public ApprovalMatrixDto getById(Long id) {
        Caller.User user = requireUser("Reading an approval matrix");
        requireRole(user, DEFINERS, "MATRIX_ROLE_REQUIRED", "Reading an approval matrix");
        ApprovalMatrix matrix = requireTenantMatrix(id, requireTenant());
        return toDto(matrix);
    }

    /**
     * {@code SubmitForApproval}. Matrix and pool requirements are combined before any write.
     * A commercial pass creates nothing unless pool governance independently requires approval.
     * Blocked is refused. RequiresApproval creates one {@link ApprovalStatus#PENDING} request per resolved role,
     * including later steps, which stay unlisted and undecidable until the earlier ones are approved
     * ({@link MatrixRoute}). Only the first step's SLA window opens here.
     */
    public List<ApprovalRequestDto> submitForApproval(SubmitForApprovalRequest request) {
        // DRG-980: the caller is the allowlisted service (the chain checks Internal.Invoke and the client id). The
        // requester is the person it names; a tenant that is not the token's tenant is a quote we do not have.
        Optional<Caller> caller = requireSubmittingCaller();
        String tenantId = requireTenant();
        if (!tenantId.equals(request.getQuoteTenantId().trim())) {
            throw crossTenant();
        }
        String requesterId = requireActingUser(caller, request.getActingUserId());
        String quoteId = request.getQuoteId().trim();
        String quoteVersion = request.getQuoteVersion().trim();
        ApprovalMatrix matrix = selectMatrix(tenantId, request.getMatrixId(), request.getMatrixVersion());
        var pool = request.getPoolFacts() == null ? null : PoolApprovalRouting.evaluate(request.getPoolFacts());
        boolean needsPoolApproval = pool != null && pool.verdict() == PolicyVerdict.REQUIRES_APPROVAL;
        if (request.getVerdict() == PolicyVerdict.BLOCKED || (pool != null && pool.verdict() == PolicyVerdict.BLOCKED)) {
            throw new BusinessException("The verdict is Blocked; the quote is not routed for approval",
                    HttpStatus.CONFLICT, "POLICY_BLOCKED");
        }
        if (request.getVerdict() == PolicyVerdict.PASS && !needsPoolApproval) return List.of();
        if (request.getVerdict() != PolicyVerdict.REQUIRES_APPROVAL && request.getVerdict() != PolicyVerdict.PASS) {
            throw new BusinessException("Unsupported verdict", "INVALID_VERDICT");
        }

        String quoteAccountId = blankToNull(request.getQuoteAccountId());
        String policyVersion = blankToNull(request.getPolicyVersion());
        String lifecycleRevision = blankToNull(request.getLifecycleRevision());
        String calculationDigest = blankToNull(request.getCalculationDigest());
        String evaluatedPeriodsJson = blankToNull(request.getEvaluatedPeriodsJson());

        List<ApprovalRequest> open = approvalRequestRepository
                .findByQuoteIdAndDeletedFalseAndStatusIn(quoteId, OPEN).stream()
                .filter(row -> tenantId.equals(row.getTenantId()))
                .filter(row -> row.getApprovalType() != ApprovalType.CONTRACT_MODIFICATION)
                .filter(row -> !cancelIfRouteRejected(row))
                .toList();
        if (!open.isEmpty()) {
            boolean sameVersionAndBinding = open.stream().allMatch(row ->
                    quoteVersion.equals(row.getQuoteVersion())
                    && bindingMatches(row, policyVersion, lifecycleRevision, calculationDigest));
            if (!sameVersionAndBinding) {
                throw new BusinessException("An approval route is already open for this quote",
                        HttpStatus.CONFLICT, "APPROVAL_ALREADY_OPEN");
            }
            if (!needsPoolApproval) return approvalRequestMapper.toDtoList(open);
        }

        List<ApprovalRequest> existing = new ArrayList<>(open);
        if (calculationDigest != null) {
            existing.addAll(approvalRequestRepository
                    .findByQuoteIdAndDeletedFalseAndStatusIn(quoteId, APPROVED).stream()
                    .filter(row -> tenantId.equals(row.getTenantId()))
                    .filter(row -> row.getApprovalType() != ApprovalType.CONTRACT_MODIFICATION)
                    .filter(row -> quoteVersion.equals(row.getQuoteVersion()))
                    .filter(row -> quoteAccountId == null || quoteAccountId.equals(row.getAccountId()))
                    .filter(row -> bindingMatches(row, policyVersion, lifecycleRevision, calculationDigest))
                    .toList());
        }
        if (!existing.isEmpty() && !needsPoolApproval) return approvalRequestMapper.toDtoList(existing);

        ApprovalMatrixResolver.ResolvedRoute route = request.getVerdict() == PolicyVerdict.PASS
                ? new ApprovalMatrixResolver.ResolvedRoute(matrix.getId(), matrix.getMatrixVersion(), List.of())
                : ApprovalMatrixResolver.resolve(matrix.getId(), matrix.getMatrixVersion(),
                        matrix.getRules().stream().map(ApprovalMatrixService::toResolverRule).toList(),
                        toBreaches(request.getBreaches()));
        if (needsPoolApproval) route = PoolApprovalRouting.union(route, pool, request.getPoolFacts());

        // A matching digest alone cannot stand in for a missing reviewer, even on retry.
        if (!existing.isEmpty()) {
            var history = MatrixRoute.rows(approvalRequestRepository, existing.getFirst());
            var matching = existing.stream()
                    .filter(MatrixRoute::routed)
                    .filter(row -> matrix.getId().equals(row.getMatrixId()))
                    .filter(row -> matrix.getMatrixVersion().equals(row.getMatrixVersion()))
                    .filter(row -> !MatrixRoute.rejected(row, history))
                    .toList();
            var covered = matching.stream().map(ApprovalRequest::getApprovalTier).toList();
            if (!matching.containsAll(open) || route.requiredTiers().stream().anyMatch(role -> !covered.contains(role.name()))) {
                throw new BusinessException("Existing approval route lacks required pool coverage",
                        HttpStatus.CONFLICT, "POOL_APPROVAL_INCOMPLETE");
            }
            return approvalRequestMapper.toDtoList(matching);
        }

        List<ApprovalRequest> created = new ArrayList<>();
        Instant submittedAt = Instant.now();
        int firstStep = route.steps().get(0).order();
        Instant firstDeadline = submittedAt.plus(Duration.parse(slaWindowText.trim()));
        for (ApprovalMatrixResolver.ResolvedStep step : route.steps()) {
            String breaches = String.join(",", step.breachTypes());
            for (QuoteApprovalTier role : step.roles()) {
                QuoteApprovalTierMapper.MappedApproval mapped = QuoteApprovalTierMapper.map(role);
                ApprovalRequest entity = ApprovalRequest.builder()
                        .quoteId(quoteId)
                        .quoteVersion(quoteVersion)
                        .approvalType(mapped.approvalType())
                        .status(ApprovalStatus.PENDING)
                        .tenantId(tenantId)
                        .accountId(quoteAccountId)
                        .policyVersion(policyVersion)
                        .lifecycleRevision(lifecycleRevision)
                        .calculationDigest(calculationDigest)
                        .evaluatedPeriodsJson(evaluatedPeriodsJson)
                        .matrixId(matrix.getId())
                        .matrixVersion(matrix.getMatrixVersion())
                        .routingStep(step.order())
                        .stepMode(step.mode())
                        .breachTypes(breaches)
                        .approvalTier(mapped.approvalTier())
                        .requesterId(requesterId)
                        .submittedAt(submittedAt)
                        .slaDeadline(step.order() == firstStep ? firstDeadline : null)
                        .escalationPath(EscalationPath.defaultPath(mapped.approvalTier()))
                        .reason("Matrix v" + matrix.getMatrixVersion() + " step " + step.order()
                                + " " + step.mode() + ": " + breaches)
                        .build();
                created.add(approvalRequestRepository.save(entity));
            }
        }

        publishRequested(quoteId, quoteVersion, matrix, created);
        log.info("Submitted quote {} version {} on matrix {} v{} as {} requests",
                quoteId, quoteVersion, matrix.getId(), matrix.getMatrixVersion(), created.size());
        return approvalRequestMapper.toDtoList(created);
    }

    /**
     * DRG-442..444 (A2.1 / A2.3): additive helper producing an {@link com.opencrm.approval.domain.AuthorityComparisonSnapshot}
     * from a resolved matrix route, policy decision, and optional advisory signal without altering binding routing.
     */
    public com.opencrm.approval.domain.AuthorityComparisonSnapshot buildAuthorityComparison(
            com.opencrm.approval.domain.QuotePolicyDecision policyDecision,
            ApprovalMatrixResolver.ResolvedRoute resolvedRoute,
            CommercialAuthorityPolicyService.AdvisorySignal advisory,
            String humanDisposition) {
        return new CommercialAuthorityPolicyService()
                .evaluateAuthority(policyDecision, resolvedRoute, advisory, humanDisposition);
    }

    /**
     * {@code ListPendingApprovals(approver)}. The queue is that role's pending rows only. A higher role does not
     * see another role's items. The caller is not choosing a tier for a new route.
     */
    @Transactional(readOnly = true)
    public List<ApprovalRequestDto> listPendingApprovals(QuoteApprovalTier approver) {
        if (approver == null) {
            throw new BusinessException("Approver role is required", "APPROVER_ROLE_REQUIRED");
        }
        String tenantId = ApprovalTenancy.currentTenantId();
        String accountId = ApprovalPrincipal.current().accountId();
        List<ApprovalRequest> rows = tenantId == null
                ? approvalRequestRepository.findByStatus(ApprovalStatus.PENDING)
                : approvalRequestRepository.findPendingVisibleToTenant(tenantId);
        List<ApprovalRequest> mine = rows.stream()
                .filter(row -> row.getApprovalType() != ApprovalType.CONTRACT_MODIFICATION)
                .filter(row -> approver.name().equals(row.getApprovalTier()))
                .filter(row -> tenantId == null || tenantId.equals(row.getTenantId()))
                .filter(row -> accountId == null || accountId.equals(row.getAccountId()))
                .sorted(Comparator.comparing((ApprovalRequest approvalRequest) -> approvalRequest.getId(), Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        return approvalRequestMapper.toDtoList(MatrixRoute.actionable(approvalRequestRepository, mine));
    }

    /**
     * Caller inbox. A person sees pending rows only for the approver roles they hold, in their tenant.
     * Holding a higher role does not reveal another role's queue. Asking for a role they do not hold is refused.
     * In local {@code dev} mode with no JWT ({@link CurrentActor#unverifiedCallersAllowed()}), returns actionable
     * pending quote approvals unscoped, matching {@link ApprovalService#getPendingApprovals()}.
     */
    @Transactional(readOnly = true)
    public List<ApprovalRequestDto> listPendingApprovals(String tier, String requestedTenantId) {
        if (currentActor.unverifiedCallersAllowed()
                && currentActor.caller().isEmpty()
                && !ApprovalPrincipal.current().jwtPresent()) {
            String requested = tier == null || tier.isBlank() ? null : tier.trim().toUpperCase(Locale.ROOT);
            List<ApprovalRequest> rows = approvalRequestRepository.findByStatus(ApprovalStatus.PENDING);
            List<ApprovalRequest> mine = rows.stream()
                    .filter(row -> row.getApprovalType() != ApprovalType.CONTRACT_MODIFICATION)
                    .filter(row -> requested == null || requested.equals(row.getApprovalTier()))
                    .sorted(Comparator.comparing((ApprovalRequest approvalRequest) -> approvalRequest.getSubmittedAt(), Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparing(approvalRequest -> approvalRequest.getId(), Comparator.nullsLast(Comparator.naturalOrder())))
                    .toList();
            return approvalRequestMapper.toDtoList(MatrixRoute.actionable(approvalRequestRepository, mine));
        }
        Caller.User user = requireUser("Listing pending approvals");
        String tenantId = requireTenant();
        if (requestedTenantId != null && !requestedTenantId.isBlank() && !tenantId.equals(requestedTenantId.trim())) {
            // quote-service never sends this parameter, so the 404 convention applies here (hub, 2026-12-06).
            throw new ResourceNotFoundException("ApprovalRequest", "inbox of another tenant");
        }
        Set<String> held = exactRoles(user);
        if (tier != null && !tier.isBlank() && !held.contains(tier.trim().toUpperCase(Locale.ROOT))) {
            throw new BusinessException("Listing a " + tier.trim() + " queue needs that approver role",
                    HttpStatus.FORBIDDEN, "APPROVER_ROLE_REQUIRED");
        }
        String requested = tier == null || tier.isBlank() ? null : tier.trim().toUpperCase(Locale.ROOT);
        String accountId = ApprovalPrincipal.current().accountId();
        List<ApprovalRequest> rows = approvalRequestRepository.findPendingVisibleToTenant(tenantId);
        List<ApprovalRequest> mine = rows.stream()
                .filter(row -> row.getApprovalType() != ApprovalType.CONTRACT_MODIFICATION)
                .filter(row -> tenantId.equals(row.getTenantId()))
                .filter(row -> accountId == null || accountId.equals(row.getAccountId()))
                .filter(row -> held.contains(row.getApprovalTier()))
                .filter(row -> requested == null || requested.equals(row.getApprovalTier()))
                .sorted(Comparator.comparing((ApprovalRequest approvalRequest) -> approvalRequest.getSubmittedAt(), Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(approvalRequest -> approvalRequest.getId(), Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        return approvalRequestMapper.toDtoList(MatrixRoute.actionable(approvalRequestRepository, mine));
    }

    /** A pending row left behind by a rejected route does not hold the quote open: it is cancelled here. */
    private boolean cancelIfRouteRejected(ApprovalRequest row) {
        if (!MatrixRoute.routed(row) || !MatrixRoute.rejected(row, MatrixRoute.rows(approvalRequestRepository, row))) {
            return false;
        }
        row.cancel();
        approvalRequestRepository.save(row);
        return true;
    }

    private ApprovalMatrix selectMatrix(String tenantId, Long matrixId, Integer matrixVersion) {
        ApprovalMatrix matrix = selectMatrix(tenantId, matrixId);
        if (matrixVersion != null && !matrixVersion.equals(matrix.getMatrixVersion())) {
            throw new BusinessException("Approval matrix version does not match",
                    HttpStatus.CONFLICT, "MATRIX_VERSION_MISMATCH");
        }
        return matrix;
    }

    private ApprovalMatrix selectMatrix(String tenantId, Long matrixId) {
        if (matrixId != null) {
            ApprovalMatrix matrix = requireTenantMatrix(matrixId, tenantId);
            if (matrix.getStatus() != MatrixStatus.ACTIVE) {
                throw new BusinessException("Approval matrix " + matrixId + " is not active",
                        HttpStatus.CONFLICT, "MATRIX_NOT_ACTIVE");
            }
            return matrix;
        }
        List<ApprovalMatrix> active = approvalMatrixRepository
                .findByTenantIdAndStatusAndDeletedFalse(tenantId, MatrixStatus.ACTIVE);
        if (active.isEmpty()) {
            throw new ResourceNotFoundException("ApprovalMatrix", "active for tenant");
        }
        if (active.size() > 1) {
            log.warn("MATRIX_AMBIGUOUS: tenant {} has {} active approval matrices and the submission named none",
                    tenantId, active.size());
            throw new BusinessException("More than one active approval matrix; name the matrix to bind",
                    HttpStatus.CONFLICT, "MATRIX_AMBIGUOUS");
        }
        return active.get(0);
    }

    private void publishRequested(String quoteId, String quoteVersion, ApprovalMatrix matrix, List<ApprovalRequest> created) {
        List<Long> ids = created.stream().map(approvalRequest -> approvalRequest.getId()).toList();
        List<ApprovalRequestedEvent.RequestedStep> steps = created.stream()
                .map(row -> new ApprovalRequestedEvent.RequestedStep(
                        row.getId(),
                        row.getRoutingStep(),
                        row.getStepMode().name(),
                        row.getApprovalTier(),
                        row.getStatus().name(),
                        row.getBreachTypes()))
                .toList();
        ApprovalRequestedEvent event = new ApprovalRequestedEvent(
                quoteId,
                quoteVersion,
                matrix.getId(),
                matrix.getMatrixVersion(),
                matrix.getTenantId(),
                ids,
                steps);
        outboxEventPublisher.publish(
                "ApprovalRequest",
                quoteId,
                EventContractRegistry.APPROVAL_REQUESTED_V1,
                event);
    }

    private static Set<String> exactRoles(Caller.User user) {
        Set<String> held = new LinkedHashSet<>();
        if (user.authorities().contains(DEAL_DESK)) {
            held.add("DEAL_DESK");
        }
        if (user.authorities().contains(SALES_VP)) {
            held.add("SALES_VP");
        }
        if (user.authorities().contains(CFO)) {
            held.add("CFO");
        }
        return held;
    }

    /**
     * The matrix with this id in the caller's tenant. A matrix of another tenant answers exactly like a missing id
     * (404), so a matrix id lookup is not an oracle for which ids exist in other tenants (H4 owner decision,
     * 2026-11-24). A submit for a quote tenant that is not the token's is 404 too (DRG-980): see
     * {@link #crossTenant()}.
     */
    private ApprovalMatrix requireTenantMatrix(Long id, String tenantId) {
        return approvalMatrixRepository.findByIdAndDeletedFalse(id)
                .filter(matrix -> tenantId.equals(matrix.getTenantId()))
                .orElseThrow(() -> new ResourceNotFoundException("ApprovalMatrix", id));
    }

    private Caller.User requireUser(String action) {
        return currentActor.caller()
                .filter(Caller.User.class::isInstance)
                .map(Caller.User.class::cast)
                .orElseThrow(() -> new BusinessException(action + " is done by a person, not by a service",
                        currentActor.caller().isEmpty() ? HttpStatus.UNAUTHORIZED : HttpStatus.FORBIDDEN,
                        currentActor.caller().isEmpty() ? "AUTHENTICATION_REQUIRED" : "REQUESTER_MUST_BE_A_USER"));
    }

    private static void requireRole(Caller.User user, Set<String> allowed, String code, String action) {
        if (user.authorities().stream().noneMatch(allowed::contains)) {
            throw new BusinessException(action + " needs one of the roles " + allowed,
                    HttpStatus.FORBIDDEN, code);
        }
    }

    /** DRG-998 / D14 parity: an authenticated token lacking {@code tid} is refused with 403 {@code TENANT_REQUIRED}. */
    private static String requireTenant() {
        String tenantId = ApprovalTenancy.currentTenantId();
        if (tenantId == null) {
            throw new BusinessException("A tenant claim is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return tenantId;
    }

    /**
     * For a tenant request parameter that differs from the token tenant. It touches no stored row. Stays 403: the
     * quote BFF client turns only 401, 403 and 409 into a refusal, so a 404 here would surface as a 502 there. The
     * 404 convention can switch once quote-service treats 404 as a refusal (follow-up, DRG-960).
     */
    private static ResourceNotFoundException crossTenant() {
        return new ResourceNotFoundException("Quote", "of another tenant");
    }

    /** DRG-980 / DRG-998: verify caller authentication and service caller type before tenant checks. */
    private Optional<Caller> requireSubmittingCaller() {
        Optional<Caller> caller = currentActor.caller();
        if (caller.isEmpty() && !currentActor.unverifiedCallersAllowed()) {
            throw new BusinessException("An authenticated service is required to submit approvals",
                    HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
        }
        if (caller.isPresent() && !(caller.get() instanceof Caller.Service)) {
            throw new BusinessException("Approvals are submitted by the quote service, not directly",
                    HttpStatus.FORBIDDEN, "SERVICE_CALLER_REQUIRED");
        }
        return caller;
    }

    /** DRG-980: a service submits for a named person (an {@code oid}, never a service actor). */
    private String requireActingUser(Optional<Caller> caller, String actingUserId) {
        String person = ActingUser.require(actingUserId);
        log.info("Matrix submit by {} on behalf of {}", caller.map(item -> item.actorId()).orElse("dev"), person);
        return person;
    }

    private static void validateRules(List<MatrixRuleRequest> rules) {
        if (rules == null || rules.isEmpty()) {
            throw new BusinessException("At least one matrix rule is required", "EMPTY_APPROVAL_MATRIX");
        }
        for (int i = 0; i < rules.size(); i++) {
            MatrixRuleRequest rule = rules.get(i);
            if (rule.getAmountMin() != null && rule.getAmountMax() != null
                    && rule.getAmountMin().compareTo(rule.getAmountMax()) >= 0) {
                throw new BusinessException("amountMin must be less than amountMax", "INVALID_MATRIX_BAND");
            }
            if (rule.getStepMode() == MatrixStepMode.SERIAL) {
                long siblings = rules.stream()
                        .filter(other -> sameBand(rule, other) && rule.getStepOrder().equals(other.getStepOrder()))
                        .count();
                if (siblings > 1) {
                    throw new BusinessException("A serial step has one role", "MATRIX_STEP_CONFLICT");
                }
            }
            for (int j = i + 1; j < rules.size(); j++) {
                MatrixRuleRequest other = rules.get(j);
                if (rule.getBreachType() != other.getBreachType()) {
                    continue;
                }
                if (ApprovalMatrixResolver.bandsOverlap(rule.getAmountMin(), rule.getAmountMax(),
                        other.getAmountMin(), other.getAmountMax())
                        && !(sameBand(rule, other))) {
                    throw new BusinessException("Amount bands overlap for " + rule.getBreachType(),
                            "MATRIX_BAND_OVERLAP");
                }
                if (sameBand(rule, other) && rule.getStepOrder().equals(other.getStepOrder())
                        && rule.getStepMode() != other.getStepMode()) {
                    throw new BusinessException("Step " + rule.getStepOrder() + " mixes serial and parallel",
                            "MATRIX_STEP_CONFLICT");
                }
            }
        }
    }

    private static boolean sameBand(MatrixRuleRequest left, MatrixRuleRequest right) {
        return left.getBreachType() == right.getBreachType()
                && compare(left.getAmountMin(), right.getAmountMin())
                && compare(left.getAmountMax(), right.getAmountMax());
    }

    private static boolean compare(BigDecimal left, BigDecimal right) {
        if (left == null || right == null) {
            return left == null && right == null;
        }
        return left.compareTo(right) == 0;
    }

    private static ApprovalMatrixRule toRule(MatrixRuleRequest request) {
        return ApprovalMatrixRule.builder()
                .breachType(request.getBreachType().name())
                .amountMin(request.getAmountMin())
                .amountMax(request.getAmountMax())
                .stepOrder(request.getStepOrder())
                .stepMode(request.getStepMode())
                .approverRole(request.getApproverRole())
                .build();
    }

    private static ApprovalMatrixResolver.Rule toResolverRule(ApprovalMatrixRule rule) {
        return new ApprovalMatrixResolver.Rule(
                rule.getBreachType(),
                rule.getAmountMin(),
                rule.getAmountMax(),
                rule.getStepOrder(),
                rule.getStepMode(),
                rule.getApproverRole());
    }

    private static List<ApprovalMatrixResolver.RoutedBreach> toBreaches(List<PolicyBreachRequest> breaches) {
        if (breaches == null) {
            return List.of();
        }
        return breaches.stream()
                .map(row -> new ApprovalMatrixResolver.RoutedBreach(row.getBreachType(), row.getAmount()))
                .toList();
    }

    private static ApprovalMatrixDto toDto(ApprovalMatrix matrix) {
        List<MatrixRuleDto> rules = matrix.getRules() == null ? List.of() : matrix.getRules().stream()
                .map(rule -> MatrixRuleDto.builder()
                        .id(rule.getId())
                        .breachType(rule.getBreachType())
                        .amountMin(rule.getAmountMin())
                        .amountMax(rule.getAmountMax())
                        .stepOrder(rule.getStepOrder())
                        .stepMode(rule.getStepMode())
                        .approverRole(rule.getApproverRole())
                        .build())
                .toList();
        return ApprovalMatrixDto.builder()
                .id(matrix.getId())
                .uuid(matrix.getUuid())
                .name(matrix.getName())
                .status(matrix.getStatus())
                .matrixVersion(matrix.getMatrixVersion())
                .supersedesMatrixId(matrix.getSupersedesId())
                .tenantId(matrix.getTenantId())
                .rules(rules)
                .steps(groupSteps(matrix.getRules()))
                .createdAt(matrix.getCreatedAt())
                .build();
    }

    private static List<MatrixStepDto> groupSteps(List<ApprovalMatrixRule> rules) {
        List<MatrixStepDto> steps = new ArrayList<>();
        if (rules == null) {
            return steps;
        }
        for (ApprovalMatrixRule rule : rules) {
            MatrixStepDto current = steps.isEmpty() ? null : steps.get(steps.size() - 1);
            if (current != null
                    && current.getSequence().equals(rule.getStepOrder())
                    && current.getMode() == rule.getStepMode()
                    && sameAmount(current.getMinAmountInclusive(), rule.getAmountMin())
                    && sameAmount(current.getMaxAmountExclusive(), rule.getAmountMax())) {
                current.getRoles().add(rule.getApproverRole());
            } else {
                List<QuoteApprovalTier> roles = new ArrayList<>();
                roles.add(rule.getApproverRole());
                steps.add(MatrixStepDto.builder()
                        .sequence(rule.getStepOrder())
                        .mode(rule.getStepMode())
                        .roles(roles)
                        .minAmountInclusive(rule.getAmountMin())
                        .maxAmountExclusive(rule.getAmountMax())
                        .build());
            }
        }
        return steps;
    }

    private static boolean sameAmount(BigDecimal left, BigDecimal right) {
        if (left == null || right == null) {
            return left == null && right == null;
        }
        return left.compareTo(right) == 0;
    }

    private static boolean bindingMatches(ApprovalRequest row, String policyVersion,
                                          String lifecycleRevision, String calculationDigest) {
        return java.util.Objects.equals(blankToNull(row.getPolicyVersion()), policyVersion)
                && java.util.Objects.equals(blankToNull(row.getLifecycleRevision()), lifecycleRevision)
                && java.util.Objects.equals(blankToNull(row.getCalculationDigest()), calculationDigest);
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
