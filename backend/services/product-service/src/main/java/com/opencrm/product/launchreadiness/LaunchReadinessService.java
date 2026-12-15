package com.opencrm.product.launchreadiness;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.DriftInvalidationRequest;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.DriftInvalidationResultDto;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.PromoteScopesRequest;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.PromotionResultDto;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.ReadinessCheckInput;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.ReadinessCheckResult;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.ScopeReadinessEvaluationDto;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.ScopeReadinessRequest;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.VerdictAuditDto;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.VerdictBindingCheckDto;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.VerifyVerdictBindingRequest;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * DRG-1064 (N2.1..N2.2): Decides product launch readiness per {@code (tenant, releaseDigest, market, channel, locale)},
 * enforces atomic multi-scope promotion (zero partial promotion on combined failures), decouples mandatory launch
 * gates from completeness percentage or proposal score, enforces independent reviewer approval, and records
 * append-only evidence and verdict history across digest drift ({@code D1 -> D2}).
 */
@Service
public class LaunchReadinessService {

    public static final String ERR_SELF_APPROVAL_FORBIDDEN = "SELF_APPROVAL_FORBIDDEN";
    public static final String REASON_VALID = "VALID";
    public static final String REASON_SIGNATURE_NOT_FOUND = "VERDICT_SIGNATURE_NOT_FOUND";
    public static final String REASON_DIGEST_OR_SCOPE_MISMATCH = "DIGEST_OR_SCOPE_MISMATCH";
    public static final String REASON_VERDICT_INVALIDATED = "VERDICT_INVALIDATED_BY_DRIFT";

    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");

    private final LaunchReadinessCheckEvidenceRepository evidenceRepository;
    private final LaunchReadinessVerdictRepository verdictRepository;
    private final Clock clock;

    @Autowired
    public LaunchReadinessService(
            LaunchReadinessCheckEvidenceRepository evidenceRepository,
            LaunchReadinessVerdictRepository verdictRepository) {
        this(evidenceRepository, verdictRepository, Clock.systemUTC());
    }

    LaunchReadinessService(
            LaunchReadinessCheckEvidenceRepository evidenceRepository,
            LaunchReadinessVerdictRepository verdictRepository,
            Clock clock) {
        this.evidenceRepository = evidenceRepository;
        this.verdictRepository = verdictRepository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * Evaluates a single channel/market/locale scope and records append-only check evidence bound to the digest.
     */
    @Transactional
    public ScopeReadinessEvaluationDto evaluateScope(ScopeReadinessRequest request) {
        if (request == null || isBlank(request.releaseId()) || isBlank(request.releaseDigest())
                || isBlank(request.market()) || isBlank(request.channel()) || isBlank(request.locale())) {
            throw new BusinessException("releaseId, releaseDigest, market, channel, and locale are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        return evaluateScopeInternal(tenantId, request);
    }

    /**
     * N2.1 &amp; N2.2: Promotes one or more scopes atomically after verifying independent reviewer separation
     * ({@code proposerId != reviewerId}) and mandatory check pass across every requested scope.
     * High completeness percentage or high proposal score NEVER overrides a failing/missing/stale mandatory check.
     */
    @Transactional
    public PromotionResultDto promoteRelease(PromoteScopesRequest request) {
        if (request == null || isBlank(request.releaseId()) || isBlank(request.releaseDigest())
                || isBlank(request.proposerId()) || isBlank(request.reviewerId())
                || request.scopes() == null || request.scopes().isEmpty()) {
            throw new BusinessException("releaseId, releaseDigest, proposerId, reviewerId, and scopes are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        String proposer = request.proposerId().trim();
        String reviewer = request.reviewerId().trim();

        // N2.2: Independent reviewer required — proposer CANNOT self-approve
        if (proposer.equalsIgnoreCase(reviewer)) {
            throw new BusinessException(
                    "Proposer '" + proposer + "' cannot self-approve launch readiness for digest "
                            + request.releaseDigest(),
                    HttpStatus.FORBIDDEN, ERR_SELF_APPROVAL_FORBIDDEN);
        }

        // Evaluate EVERY scope first so a combined release fails atomically with ZERO partial APPROVED verdicts
        List<ScopeReadinessEvaluationDto> evaluations = new ArrayList<>();
        List<ReadinessCheckResult> allBlockers = new ArrayList<>();
        for (ScopeReadinessRequest scopeReq : request.scopes()) {
            if (!Objects.equals(request.releaseDigest().trim(), scopeReq.releaseDigest().trim())) {
                throw new BusinessException("All scopes in a promotion must bind to the exact same releaseDigest",
                        HttpStatus.UNPROCESSABLE_CONTENT, "DIGEST_MISMATCH");
            }
            ScopeReadinessEvaluationDto eval = evaluateScopeInternal(tenantId, scopeReq);
            evaluations.add(eval);
            allBlockers.addAll(eval.blockingChecks());
        }

        if (!allBlockers.isEmpty()) {
            return new PromotionResultDto(
                    request.releaseId().trim(),
                    request.releaseDigest().trim(),
                    false,
                    true,
                    List.of(),
                    List.copyOf(evaluations),
                    List.copyOf(allBlockers),
                    List.of());
        }

        Instant now = clock.instant();
        List<String> promotedScopes = new ArrayList<>();
        List<VerdictAuditDto> verdicts = new ArrayList<>();
        for (ScopeReadinessEvaluationDto eval : evaluations) {
            String signature = signVerdict(
                    tenantId, eval.releaseId(), eval.releaseDigest(), eval.scopeKey(), proposer, reviewer);
            LaunchReadinessVerdict saved = verdictRepository.save(LaunchReadinessVerdict.builder()
                    .uuid(UUID.randomUUID().toString())
                    .tenantId(tenantId)
                    .releaseId(eval.releaseId())
                    .releaseDigest(eval.releaseDigest())
                    .scopeKey(eval.scopeKey())
                    .market(eval.market())
                    .channel(eval.channel())
                    .locale(eval.locale())
                    .proposerId(proposer)
                    .reviewerId(reviewer)
                    .verdictStatus(ReadinessVerdictStatus.APPROVED)
                    .completenessPercent(eval.completenessPercent())
                    .proposalScore(request.proposalScore())
                    .verdictSignature(signature)
                    .detail("Approved independently for scope " + eval.scopeKey() + " at digest " + eval.releaseDigest())
                    .recordedAt(now)
                    .build());
            promotedScopes.add(eval.scopeKey());
            verdicts.add(VerdictAuditDto.from(saved));
        }

        return new PromotionResultDto(
                request.releaseId().trim(),
                request.releaseDigest().trim(),
                true,
                false,
                List.copyOf(promotedScopes),
                List.copyOf(evaluations),
                List.of(),
                List.copyOf(verdicts));
    }

    /**
     * N2.2: Handles post-approval digest drift ({@code D1 -> D2}) by appending {@code STALE} check evidence rows
     * for affected categories and appending an immutable {@code INVALIDATED} verdict record against {@code D1},
     * retaining both prior and successor audit histories without mutating any existing row.
     */
    @Transactional
    public DriftInvalidationResultDto handleDigestDrift(DriftInvalidationRequest request) {
        if (request == null || isBlank(request.releaseId()) || isBlank(request.priorDigest())
                || isBlank(request.newDigest()) || isBlank(request.market())
                || isBlank(request.channel()) || isBlank(request.locale())) {
            throw new BusinessException("releaseId, priorDigest, newDigest, market, channel, and locale are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        String releaseId = request.releaseId().trim();
        String priorDigest = request.priorDigest().trim();
        String newDigest = request.newDigest().trim();
        String scopeKey = scopeKey(request.market(), request.channel(), request.locale());
        Instant now = clock.instant();
        String actor = currentActorId();

        List<ReadinessCheckResult> staleChecks = new ArrayList<>();
        List<String> categories = request.affectedCheckCategories() == null ? List.of() : request.affectedCheckCategories();
        for (String category : categories) {
            LaunchReadinessCheckEvidence stale = evidenceRepository.save(LaunchReadinessCheckEvidence.builder()
                    .uuid(UUID.randomUUID().toString())
                    .tenantId(tenantId)
                    .releaseId(releaseId)
                    .releaseDigest(newDigest)
                    .targetSku(isBlank(request.targetSku()) ? "UNKNOWN" : request.targetSku().trim())
                    .market(request.market().trim().toUpperCase(Locale.ROOT))
                    .channel(request.channel().trim().toUpperCase(Locale.ROOT))
                    .locale(request.locale().trim())
                    .checkCategory(category.trim())
                    .status(ReadinessCheckStatus.STALE)
                    .ownerId(actor)
                    .justification("Invalidated due to digest drift " + priorDigest + " -> " + newDigest
                            + ": " + Objects.toString(request.changeReason(), "commercial artifact changed"))
                    .recordedBy(actor)
                    .recordedAt(now)
                    .build());
            staleChecks.add(new ReadinessCheckResult(
                    stale.getCheckCategory(), true, stale.getStatus(), stale.getOwnerId(),
                    null, stale.getJustification(), newDigest, scopeKey));
        }

        List<LaunchReadinessVerdict> priorVerdicts = verdictRepository
                .findByTenantIdAndReleaseIdAndReleaseDigestAndScopeKeyOrderByRecordedAtAsc(
                        tenantId, releaseId, priorDigest, scopeKey);
        LaunchReadinessVerdict priorApproved = priorVerdicts.stream()
                .filter(v -> v.getVerdictStatus() == ReadinessVerdictStatus.APPROVED)
                .reduce((first, second) -> second)
                .orElse(null);

        VerdictAuditDto invalidationDto = null;
        boolean invalidated = false;
        if (priorApproved != null) {
            LaunchReadinessVerdict invRecord = verdictRepository.save(LaunchReadinessVerdict.builder()
                    .uuid(UUID.randomUUID().toString())
                    .tenantId(tenantId)
                    .releaseId(releaseId)
                    .releaseDigest(priorDigest)
                    .scopeKey(scopeKey)
                    .market(priorApproved.getMarket())
                    .channel(priorApproved.getChannel())
                    .locale(priorApproved.getLocale())
                    .proposerId(priorApproved.getProposerId())
                    .reviewerId(actor)
                    .verdictStatus(ReadinessVerdictStatus.INVALIDATED)
                    .completenessPercent(priorApproved.getCompletenessPercent())
                    .proposalScore(priorApproved.getProposalScore())
                    .verdictSignature(priorApproved.getVerdictSignature())
                    .invalidatedByDigest(newDigest)
                    .detail("Invalidated prior verdict for " + priorDigest + " after drift to " + newDigest)
                    .recordedAt(now)
                    .build());
            invalidationDto = VerdictAuditDto.from(invRecord);
            invalidated = true;
        }

        return new DriftInvalidationResultDto(
                releaseId, priorDigest, newDigest, invalidated, List.copyOf(staleChecks), invalidationDto);
    }

    /**
     * N2.2: Proves signed results from one digest or market/channel/locale scope CANNOT be reused for another,
     * and that invalidated verdicts are refused.
     */
    @Transactional(readOnly = true)
    public VerdictBindingCheckDto verifyVerdictBinding(VerifyVerdictBindingRequest request) {
        if (request == null || isBlank(request.releaseId()) || isBlank(request.expectedDigest())
                || isBlank(request.verdictSignature())) {
            throw new BusinessException("releaseId, expectedDigest, and verdictSignature are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        String expectedScope = scopeKey(request.expectedMarket(), request.expectedChannel(), request.expectedLocale());
        List<LaunchReadinessVerdict> allForRelease = verdictRepository
                .findByTenantIdAndReleaseIdOrderByRecordedAtAsc(tenantId, request.releaseId().trim());

        List<LaunchReadinessVerdict> matchingSig = allForRelease.stream()
                .filter(v -> Objects.equals(v.getVerdictSignature(), request.verdictSignature().trim()))
                .toList();
        if (matchingSig.isEmpty()) {
            return new VerdictBindingCheckDto(false, REASON_SIGNATURE_NOT_FOUND, null, null);
        }

        LaunchReadinessVerdict approved = matchingSig.stream()
                .filter(v -> v.getVerdictStatus() == ReadinessVerdictStatus.APPROVED)
                .findFirst()
                .orElse(null);
        if (approved == null) {
            return new VerdictBindingCheckDto(false, REASON_SIGNATURE_NOT_FOUND, null, null);
        }

        boolean invalidated = matchingSig.stream()
                .anyMatch(v -> v.getVerdictStatus() == ReadinessVerdictStatus.INVALIDATED);
        if (invalidated) {
            return new VerdictBindingCheckDto(
                    false, REASON_VERDICT_INVALIDATED, approved.getReleaseDigest(), approved.getScopeKey());
        }

        if (!Objects.equals(approved.getReleaseDigest(), request.expectedDigest().trim())
                || !Objects.equals(approved.getScopeKey(), expectedScope)) {
            return new VerdictBindingCheckDto(
                    false, REASON_DIGEST_OR_SCOPE_MISMATCH, approved.getReleaseDigest(), approved.getScopeKey());
        }

        return new VerdictBindingCheckDto(true, REASON_VALID, approved.getReleaseDigest(), approved.getScopeKey());
    }

    @Transactional(readOnly = true)
    public List<VerdictAuditDto> listVerdictHistory(String releaseId) {
        String tenantId = requireTenant();
        return verdictRepository.findByTenantIdAndReleaseIdOrderByRecordedAtAsc(tenantId, releaseId.trim())
                .stream()
                .map(VerdictAuditDto::from)
                .toList();
    }

    private ScopeReadinessEvaluationDto evaluateScopeInternal(String tenantId, ScopeReadinessRequest request) {
        String releaseId = request.releaseId().trim();
        String digest = request.releaseDigest().trim();
        String market = request.market().trim().toUpperCase(Locale.ROOT);
        String channel = request.channel().trim().toUpperCase(Locale.ROOT);
        String locale = request.locale().trim();
        String scopeKey = scopeKey(market, channel, locale);
        String actor = currentActorId();
        Instant now = clock.instant();

        List<ReadinessCheckInput> inputs = request.checks() == null ? List.of() : request.checks();
        List<ReadinessCheckResult> results = new ArrayList<>(inputs.size());
        List<ReadinessCheckResult> blockers = new ArrayList<>();
        int satisfiedCount = 0;

        for (ReadinessCheckInput input : inputs) {
            ReadinessCheckStatus st = input.status() == null ? ReadinessCheckStatus.MISSING : input.status();
            if (st == ReadinessCheckStatus.PASS || st == ReadinessCheckStatus.JUSTIFIED_NOT_APPLICABLE) {
                satisfiedCount++;
            }
            LaunchReadinessCheckEvidence saved = evidenceRepository.save(LaunchReadinessCheckEvidence.builder()
                    .uuid(UUID.randomUUID().toString())
                    .tenantId(tenantId)
                    .releaseId(releaseId)
                    .releaseDigest(digest)
                    .targetSku(isBlank(request.targetSku()) ? "UNKNOWN" : request.targetSku().trim())
                    .market(market)
                    .channel(channel)
                    .locale(locale)
                    .checkCategory(input.checkCategory().trim())
                    .status(st)
                    .ownerId(isBlank(input.ownerId()) ? actor : input.ownerId().trim())
                    .evidenceLink(input.evidenceLink())
                    .justification(input.justification())
                    .recordedBy(actor)
                    .recordedAt(now)
                    .build());

            ReadinessCheckResult res = new ReadinessCheckResult(
                    saved.getCheckCategory(),
                    input.mandatory(),
                    saved.getStatus(),
                    saved.getOwnerId(),
                    saved.getEvidenceLink(),
                    saved.getJustification(),
                    digest,
                    scopeKey);
            results.add(res);
            if (input.mandatory() && st != ReadinessCheckStatus.PASS && st != ReadinessCheckStatus.JUSTIFIED_NOT_APPLICABLE) {
                blockers.add(res);
            }
        }

        BigDecimal completeness = inputs.isEmpty()
                ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.valueOf(satisfiedCount).multiply(ONE_HUNDRED)
                        .divide(BigDecimal.valueOf(inputs.size()), 2, RoundingMode.HALF_UP);

        return new ScopeReadinessEvaluationDto(
                releaseId,
                digest,
                request.targetSku(),
                market,
                channel,
                locale,
                scopeKey,
                blockers.isEmpty(),
                completeness,
                request.proposalScore(),
                List.copyOf(results),
                List.copyOf(blockers));
    }

    static String scopeKey(String market, String channel, String locale) {
        return Objects.toString(market, "").trim().toUpperCase(Locale.ROOT)
                + "|" + Objects.toString(channel, "").trim().toUpperCase(Locale.ROOT)
                + "|" + Objects.toString(locale, "").trim();
    }

    private static String signVerdict(
            String tenantId, String releaseId, String digest, String scopeKey, String proposer, String reviewer) {
        String material = tenantId + "|" + releaseId + "|" + digest + "|" + scopeKey + "|" + proposer + "|" + reviewer;
        return "vdsig:" + sha256Hex(material).substring(0, 40);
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

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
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
