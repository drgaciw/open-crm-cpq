package com.opencrm.product.eligibility;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.catalog.Product;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductStatus;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.CandidateEligibilityResult;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.CreateRuleRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityResponse;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.PriorEligibilityAssertion;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.ReEvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.ReEvaluateEligibilityResponse;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.ReEvaluatedCandidateResult;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.RuleResponse;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.UpdateRuleRequest;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * DRG-422 (BC-01-05, A1.1..A1.2) fail-closed catalog scoped eligibility service.
 *
 * <p>Evaluates candidate offers per {@code (tenant, product, account, segment, region, sellingChannel, intent,
 * releaseVersion, asOf)}:
 * <ul>
 *   <li>Absent, expired/stale, or unconfigured scope rules return {@link EligibilityVerdict#UNDETERMINED}
 *       (never implicitly {@link EligibilityVerdict#ELIGIBLE}).</li>
 *   <li>Explicit {@link EligibilityVerdict#INELIGIBLE} rules block fail-closed with an authorized reason code.</li>
 *   <li>Re-evaluation detects assignment changes against a previously captured {@code eligibilityRevision} and
 *       returns {@link EligibilityVerdict#INELIGIBLE} with an authorized reason code when eligibility no longer holds.</li>
 *   <li>Enforces strict tenant isolation: rules and products from another tenant are never visible.</li>
 * </ul>
 */
@Service
public class ScopedEligibilityService {

    static final String ADMIN_AUTHORITY = EntraRoleAuthorities.authorityFor("Admin");
    public static final String ERR_WRITE_FORBIDDEN = "ELIGIBILITY_WRITE_FORBIDDEN";

    private final ScopedEligibilityRuleRepository ruleRepository;
    private final ProductRepository productRepository;
    private final Clock clock;

    @Autowired
    public ScopedEligibilityService(
            ScopedEligibilityRuleRepository ruleRepository,
            ProductRepository productRepository) {
        this(ruleRepository, productRepository, Clock.systemUTC());
    }

    ScopedEligibilityService(
            ScopedEligibilityRuleRepository ruleRepository,
            ProductRepository productRepository,
            Clock clock) {
        this.ruleRepository = ruleRepository;
        this.productRepository = productRepository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional
    public RuleResponse createRule(CreateRuleRequest request) {
        requireAdminForWrite();
        String tenantId = requireUserTenant();
        if (request == null || request.productId() == null || request.productId() <= 0L) {
            throw new BusinessException("productId must be positive", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        if (request.verdict() == null) {
            throw new BusinessException("verdict is required", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        if (request.effectiveFrom() == null) {
            throw new BusinessException("effectiveFrom is required", HttpStatus.UNPROCESSABLE_CONTENT, "EFFECTIVE_DATE_REQUIRED");
        }
        if (request.effectiveTo() != null && request.effectiveTo().isBefore(request.effectiveFrom())) {
            throw new BusinessException("effectiveTo must be on or after effectiveFrom",
                    HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_EFFECTIVE_DATE_RANGE");
        }
        int policyVersion = request.policyVersion() == null ? 1 : request.policyVersion();
        if (policyVersion < 1) {
            throw new BusinessException("policyVersion must be >= 1", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }

        String normalizedReason = resolveDefaultReason(request.verdict(), request.reasonCode(),
                request.accountId(), request.region(), request.segment(), request.sellingChannel(), request.intent());

        ScopedEligibilityRule entity = ScopedEligibilityRule.builder()
                .tenantId(tenantId)
                .productId(request.productId())
                .accountId(normalizeNullable(request.accountId()))
                .segment(normalizeUpperNullable(request.segment()))
                .region(normalizeUpperNullable(request.region()))
                .sellingChannel(normalizeUpperNullable(request.sellingChannel()))
                .intent(normalizeUpperNullable(request.intent()))
                .releaseVersion(normalizeNullable(request.releaseVersion()))
                .verdict(request.verdict())
                .effectiveFrom(request.effectiveFrom())
                .effectiveTo(request.effectiveTo())
                .reasonCode(normalizedReason)
                .policyVersion(policyVersion)
                .active(true)
                .createdBy(currentActorId())
                .build();
        return RuleResponse.from(ruleRepository.save(entity));
    }

    @Transactional
    public RuleResponse updateRule(Long id, UpdateRuleRequest request) {
        requireAdminForWrite();
        String tenantId = requireUserTenant();
        ScopedEligibilityRule rule = ruleRepository.findByIdAndTenantIdAndDeletedFalse(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ScopedEligibilityRule", id));
        if (request == null) {
            throw new BusinessException("Request body is required", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        LocalDate nextFrom = request.effectiveFrom() != null ? request.effectiveFrom() : rule.getEffectiveFrom();
        LocalDate nextTo = request.effectiveTo() != null ? request.effectiveTo() : rule.getEffectiveTo();
        if (nextTo != null && nextTo.isBefore(nextFrom)) {
            throw new BusinessException("effectiveTo must be on or after effectiveFrom",
                    HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_EFFECTIVE_DATE_RANGE");
        }
        if (request.verdict() != null) {
            rule.setVerdict(request.verdict());
        }
        rule.setEffectiveFrom(nextFrom);
        rule.setEffectiveTo(nextTo);
        if (request.reasonCode() != null && !request.reasonCode().isBlank()) {
            rule.setReasonCode(request.reasonCode().trim().toUpperCase(Locale.ROOT));
        }
        if (request.active() != null) {
            rule.setActive(request.active());
        }
        rule.setPolicyVersion(rule.getPolicyVersion() + 1);
        rule.setUpdatedBy(currentActorId());
        return RuleResponse.from(ruleRepository.save(rule));
    }

    @Transactional
    public void deleteRule(Long id) {
        requireAdminForWrite();
        String tenantId = requireUserTenant();
        ScopedEligibilityRule rule = ruleRepository.findByIdAndTenantIdAndDeletedFalse(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ScopedEligibilityRule", id));
        rule.setActive(false);
        rule.setDeleted(true);
        rule.setUpdatedBy(currentActorId());
        ruleRepository.save(rule);
    }

    @Transactional(readOnly = true)
    public List<RuleResponse> listRules() {
        String tenantId = requireUserTenant();
        return ruleRepository.findByTenantIdAndDeletedFalseOrderByProductIdAscPolicyVersionDescIdDesc(tenantId)
                .stream()
                .map(RuleResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public EvaluateEligibilityResponse evaluate(EvaluateEligibilityRequest request) {
        if (request == null) {
            throw new BusinessException("Request body is required", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = resolveEvaluationTenant(request.tenantId());
        Instant evaluatedAt = clock.instant();
        LocalDate asOf = request.asOf() != null ? request.asOf() : LocalDate.ofInstant(evaluatedAt, clock.getZone());

        List<Long> productIds = request.productIds() == null ? List.of() : request.productIds();
        List<CandidateEligibilityResult> results = new ArrayList<>(productIds.size());
        for (Long productId : productIds) {
            results.add(evaluateCandidate(
                    tenantId, productId,
                    request.accountId(), request.segment(), request.region(),
                    request.sellingChannel(), request.intent(), request.releaseVersion(),
                    asOf, evaluatedAt));
        }
        return new EvaluateEligibilityResponse(tenantId, asOf, evaluatedAt, List.copyOf(results));
    }

    @Transactional(readOnly = true)
    public ReEvaluateEligibilityResponse reEvaluate(ReEvaluateEligibilityRequest request) {
        if (request == null) {
            throw new BusinessException("Request body is required", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = resolveEvaluationTenant(request.tenantId());
        Instant evaluatedAt = clock.instant();
        LocalDate asOf = request.asOf() != null ? request.asOf() : LocalDate.ofInstant(evaluatedAt, clock.getZone());

        List<PriorEligibilityAssertion> priors = request.priorAssertions() == null
                ? List.of() : request.priorAssertions();
        List<ReEvaluatedCandidateResult> results = new ArrayList<>(priors.size());

        for (PriorEligibilityAssertion prior : priors) {
            if (prior == null || prior.productId() == null) {
                continue;
            }
            CandidateEligibilityResult current = evaluateCandidate(
                    tenantId, prior.productId(),
                    request.accountId(), request.segment(), request.region(),
                    request.sellingChannel(), request.intent(), request.releaseVersion(),
                    asOf, evaluatedAt);

            boolean changed = !Objects.equals(prior.eligibilityRevision(), current.eligibilityRevision());
            EligibilityVerdict effectiveVerdict = current.verdict();
            String effectiveReason = current.reasonCode();

            // A1.2: when a previously captured eligibility assignment changed and no longer confers ELIGIBLE,
            // return INELIGIBLE with an authorized reason code (preserving specific restriction reason when present).
            if (changed && effectiveVerdict == EligibilityVerdict.UNDETERMINED) {
                effectiveVerdict = EligibilityVerdict.INELIGIBLE;
                effectiveReason = EligibilityReasonCode.ELIGIBILITY_ASSIGNMENT_CHANGED;
            }

            results.add(new ReEvaluatedCandidateResult(
                    prior.productId(),
                    effectiveVerdict,
                    effectiveReason,
                    changed,
                    prior.eligibilityRevision(),
                    current.eligibilityRevision(),
                    evaluatedAt,
                    current.matchedRuleId(),
                    current.matchedPolicyVersion()));
        }
        return new ReEvaluateEligibilityResponse(tenantId, asOf, evaluatedAt, List.copyOf(results));
    }

    private CandidateEligibilityResult evaluateCandidate(
            String tenantId,
            Long productId,
            String accountId,
            String segment,
            String region,
            String sellingChannel,
            String intent,
            String releaseVersion,
            LocalDate asOf,
            Instant evaluatedAt) {
        if (productId == null || productId <= 0L) {
            String rev = computeRevision(tenantId, productId, EligibilityVerdict.UNDETERMINED,
                    EligibilityReasonCode.RULE_STALE_OR_MISSING, "NONE", List.of());
            return new CandidateEligibilityResult(
                    productId, EligibilityVerdict.UNDETERMINED, EligibilityReasonCode.RULE_STALE_OR_MISSING,
                    rev, evaluatedAt, null, null);
        }

        Optional<Product> productOpt = productRepository.findByIdAndDeletedFalse(productId);
        if (productOpt.isEmpty() || !Objects.equals(productOpt.get().getTenantId(), tenantId)) {
            String rev = computeRevision(tenantId, productId, EligibilityVerdict.INELIGIBLE,
                    EligibilityReasonCode.PRODUCT_NOT_SELLABLE, "MISSING_OR_FOREIGN", List.of());
            return new CandidateEligibilityResult(
                    productId, EligibilityVerdict.INELIGIBLE, EligibilityReasonCode.PRODUCT_NOT_SELLABLE,
                    rev, evaluatedAt, null, null);
        }

        Product product = productOpt.get();
        if (product.getStatus() != ProductStatus.ACTIVE) {
            String rev = computeRevision(tenantId, productId, EligibilityVerdict.INELIGIBLE,
                    EligibilityReasonCode.PRODUCT_NOT_SELLABLE, product.getStatus().name(), List.of());
            return new CandidateEligibilityResult(
                    productId, EligibilityVerdict.INELIGIBLE, EligibilityReasonCode.PRODUCT_NOT_SELLABLE,
                    rev, evaluatedAt, null, null);
        }

        List<ScopedEligibilityRule> activeRules = ruleRepository
                .findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(tenantId, productId);

        List<ScopedEligibilityRule> effectiveRules = activeRules.stream()
                .filter(rule -> isEffectiveOn(rule, asOf))
                .toList();

        if (effectiveRules.isEmpty()) {
            String rev = computeRevision(tenantId, productId, EligibilityVerdict.UNDETERMINED,
                    EligibilityReasonCode.RULE_STALE_OR_MISSING, product.getStatus().name(), effectiveRules);
            return new CandidateEligibilityResult(
                    productId, EligibilityVerdict.UNDETERMINED, EligibilityReasonCode.RULE_STALE_OR_MISSING,
                    rev, evaluatedAt, null, null);
        }

        List<ScopedEligibilityRule> matchedAll = new ArrayList<>();
        boolean hadReleaseOnlyMismatch = false;
        for (ScopedEligibilityRule rule : effectiveRules) {
            boolean scopeMatchesWithoutRelease = matchesDimension(rule.getAccountId(), accountId)
                    && matchesDimension(rule.getSegment(), segment)
                    && matchesDimension(rule.getRegion(), region)
                    && matchesDimension(rule.getSellingChannel(), sellingChannel)
                    && matchesDimension(rule.getIntent(), intent);
            if (!scopeMatchesWithoutRelease) {
                continue;
            }
            if (matchesDimension(rule.getReleaseVersion(), releaseVersion)) {
                matchedAll.add(rule);
            } else {
                hadReleaseOnlyMismatch = true;
            }
        }

        if (matchedAll.isEmpty()) {
            String reason = hadReleaseOnlyMismatch
                    ? EligibilityReasonCode.RELEASE_MISMATCH
                    : EligibilityReasonCode.RULE_STALE_OR_MISSING;
            String rev = computeRevision(tenantId, productId, EligibilityVerdict.UNDETERMINED,
                    reason, product.getStatus().name(), effectiveRules);
            return new CandidateEligibilityResult(
                    productId, EligibilityVerdict.UNDETERMINED, reason,
                    rev, evaluatedAt, null, null);
        }

        Comparator<ScopedEligibilityRule> specificityDesc = Comparator
                .comparingInt(ScopedEligibilityService::specificityScore).reversed()
                .thenComparing(Comparator.comparingInt((ScopedEligibilityRule scopedEligibilityRule) -> scopedEligibilityRule.getPolicyVersion()).reversed())
                .thenComparing(Comparator.comparingLong((ScopedEligibilityRule r) -> r.getId() == null ? 0L : r.getId()).reversed());

        // Fail-closed: any matching active INELIGIBLE rule blocks eligibility with its authorized reason code.
        Optional<ScopedEligibilityRule> blockingRule = matchedAll.stream()
                .filter(r -> r.getVerdict() == EligibilityVerdict.INELIGIBLE)
                .sorted(specificityDesc)
                .findFirst();
        if (blockingRule.isPresent()) {
            ScopedEligibilityRule winner = blockingRule.get();
            String reason = resolveDefaultReason(EligibilityVerdict.INELIGIBLE, winner.getReasonCode(),
                    winner.getAccountId(), winner.getRegion(), winner.getSegment(),
                    winner.getSellingChannel(), winner.getIntent());
            String rev = computeRevision(tenantId, productId, EligibilityVerdict.INELIGIBLE,
                    reason, product.getStatus().name(), matchedAll);
            return new CandidateEligibilityResult(
                    productId, EligibilityVerdict.INELIGIBLE, reason,
                    rev, evaluatedAt, winner.getId(), winner.getPolicyVersion());
        }

        Optional<ScopedEligibilityRule> allowRule = matchedAll.stream()
                .filter(r -> r.getVerdict() == EligibilityVerdict.ELIGIBLE)
                .sorted(specificityDesc)
                .findFirst();
        if (allowRule.isPresent()) {
            ScopedEligibilityRule winner = allowRule.get();
            String reason = winner.getReasonCode() != null && !winner.getReasonCode().isBlank()
                    ? winner.getReasonCode()
                    : EligibilityReasonCode.ELIGIBLE;
            String rev = computeRevision(tenantId, productId, EligibilityVerdict.ELIGIBLE,
                    reason, product.getStatus().name(), matchedAll);
            return new CandidateEligibilityResult(
                    productId, EligibilityVerdict.ELIGIBLE, reason,
                    rev, evaluatedAt, winner.getId(), winner.getPolicyVersion());
        }

        ScopedEligibilityRule undeterminedWinner = matchedAll.stream().sorted(specificityDesc).findFirst().orElseThrow();
        String reason = undeterminedWinner.getReasonCode() != null && !undeterminedWinner.getReasonCode().isBlank()
                ? undeterminedWinner.getReasonCode()
                : EligibilityReasonCode.RULE_STALE_OR_MISSING;
        String rev = computeRevision(tenantId, productId, EligibilityVerdict.UNDETERMINED,
                reason, product.getStatus().name(), matchedAll);
        return new CandidateEligibilityResult(
                productId, EligibilityVerdict.UNDETERMINED, reason,
                rev, evaluatedAt, undeterminedWinner.getId(), undeterminedWinner.getPolicyVersion());
    }

    private static boolean isEffectiveOn(ScopedEligibilityRule rule, LocalDate asOf) {
        if (rule.getEffectiveFrom() == null || asOf == null) {
            return false;
        }
        if (asOf.isBefore(rule.getEffectiveFrom())) {
            return false;
        }
        return rule.getEffectiveTo() == null || !asOf.isAfter(rule.getEffectiveTo());
    }

    private static boolean matchesDimension(String ruleConstraint, String candidateValue) {
        if (ruleConstraint == null || ruleConstraint.isBlank()) {
            return true;
        }
        if (candidateValue == null || candidateValue.isBlank()) {
            return false;
        }
        return ruleConstraint.trim().equalsIgnoreCase(candidateValue.trim());
    }

    private static int specificityScore(ScopedEligibilityRule rule) {
        int score = 0;
        if (rule.getAccountId() != null && !rule.getAccountId().isBlank()) score += 32;
        if (rule.getSellingChannel() != null && !rule.getSellingChannel().isBlank()) score += 16;
        if (rule.getSegment() != null && !rule.getSegment().isBlank()) score += 8;
        if (rule.getRegion() != null && !rule.getRegion().isBlank()) score += 4;
        if (rule.getIntent() != null && !rule.getIntent().isBlank()) score += 2;
        if (rule.getReleaseVersion() != null && !rule.getReleaseVersion().isBlank()) score += 1;
        return score;
    }

    private static String resolveDefaultReason(
            EligibilityVerdict verdict,
            String explicitReason,
            String accountId,
            String region,
            String segment,
            String sellingChannel,
            String intent) {
        if (explicitReason != null && !explicitReason.isBlank()) {
            return explicitReason.trim().toUpperCase(Locale.ROOT);
        }
        if (verdict == EligibilityVerdict.ELIGIBLE) {
            return EligibilityReasonCode.ELIGIBLE;
        }
        if (verdict == EligibilityVerdict.UNDETERMINED) {
            return EligibilityReasonCode.RULE_STALE_OR_MISSING;
        }
        if (accountId != null && !accountId.isBlank()) return EligibilityReasonCode.ACCOUNT_RESTRICTED;
        if (region != null && !region.isBlank()) return EligibilityReasonCode.REGION_RESTRICTED;
        if (segment != null && !segment.isBlank()) return EligibilityReasonCode.SEGMENT_RESTRICTED;
        if (sellingChannel != null && !sellingChannel.isBlank()) return EligibilityReasonCode.CHANNEL_RESTRICTED;
        if (intent != null && !intent.isBlank()) return EligibilityReasonCode.INTENT_RESTRICTED;
        return EligibilityReasonCode.RULE_STALE_OR_MISSING;
    }

    private static String computeRevision(
            String tenantId,
            Long productId,
            EligibilityVerdict verdict,
            String reasonCode,
            String productState,
            List<ScopedEligibilityRule> rules) {
        StringBuilder sb = new StringBuilder();
        sb.append(tenantId).append('|').append(productId).append('|')
                .append(verdict.name()).append('|').append(reasonCode).append('|').append(productState);
        rules.stream()
                .sorted(Comparator.comparing(r -> r.getId() == null ? 0L : r.getId()))
                .forEach(r -> sb.append('|')
                        .append(r.getId()).append(':')
                        .append(r.getPolicyVersion()).append(':')
                        .append(r.getVerdict()).append(':')
                        .append(r.getReasonCode()).append(':')
                        .append(r.getEffectiveFrom()).append(':')
                        .append(r.getEffectiveTo()));
        return "elig:" + sha256Hex(sb.toString()).substring(0, 24);
    }

    private static String resolveEvaluationTenant(String internalTenantParam) {
        if (SecurityUtils.getCurrentUser().isPresent()) {
            // User caller: NEVER trust body tenantId — always enforce verified JWT tid claim.
            return ProductTenantResolver.currentTenantId();
        }
        if (internalTenantParam == null || internalTenantParam.isBlank()) {
            throw new BusinessException("tenantId is required for internal eligibility evaluation",
                    HttpStatus.UNPROCESSABLE_CONTENT, "TENANT_REQUIRED");
        }
        return internalTenantParam.strip();
    }

    private static String requireUserTenant() {
        String tenant = ProductTenantResolver.currentTenantId();
        if (tenant == null || tenant.isBlank()) {
            throw new BusinessException("Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return tenant;
    }

    private static void requireAdminForWrite() {
        Optional<Caller> caller = SecurityUtils.getCurrentCaller();
        if (caller.isEmpty() || !caller.get().authorities().contains(ADMIN_AUTHORITY)) {
            throw new BusinessException("Admin role is required to manage scoped eligibility rules",
                    HttpStatus.FORBIDDEN, ERR_WRITE_FORBIDDEN);
        }
    }

    private static String currentActorId() {
        return SecurityUtils.getCurrentCaller()
                .map(item -> item.actorId())
                .filter(id -> !id.isBlank())
                .orElse("service:product-service");
    }

    private static String normalizeNullable(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String normalizeUpperNullable(String value) {
        return value == null || value.isBlank() ? null : value.trim().toUpperCase(Locale.ROOT);
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
