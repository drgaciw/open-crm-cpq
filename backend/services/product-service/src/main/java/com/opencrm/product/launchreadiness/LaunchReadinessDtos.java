package com.opencrm.product.launchreadiness;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * DTOs for DRG-1064 (N2.1..N2.2) channel/market launch readiness evaluation, atomic promotion,
 * digest-drift invalidation, and signed verdict binding verification.
 */
public final class LaunchReadinessDtos {

    private LaunchReadinessDtos() {
    }

    public record ReadinessCheckInput(
            String checkCategory,
            boolean mandatory,
            ReadinessCheckStatus status,
            String ownerId,
            String evidenceLink,
            String justification) {
    }

    public record ScopeReadinessRequest(
            String releaseId,
            String releaseDigest,
            String targetSku,
            String market,
            String channel,
            String locale,
            int proposalScore,
            List<ReadinessCheckInput> checks) {
    }

    public record ReadinessCheckResult(
            String checkCategory,
            boolean mandatory,
            ReadinessCheckStatus status,
            String ownerId,
            String evidenceLink,
            String justification,
            String boundDigest,
            String scopeKey) {
    }

    public record ScopeReadinessEvaluationDto(
            String releaseId,
            String releaseDigest,
            String targetSku,
            String market,
            String channel,
            String locale,
            String scopeKey,
            boolean mandatoryChecksPassed,
            BigDecimal completenessPercent,
            int proposalScore,
            List<ReadinessCheckResult> checks,
            List<ReadinessCheckResult> blockingChecks) {
    }

    public record PromoteScopesRequest(
            String releaseId,
            String releaseDigest,
            String proposerId,
            String reviewerId,
            int proposalScore,
            List<ScopeReadinessRequest> scopes) {
    }

    public record VerdictAuditDto(
            String releaseId,
            String releaseDigest,
            String scopeKey,
            String market,
            String channel,
            String locale,
            String proposerId,
            String reviewerId,
            ReadinessVerdictStatus verdictStatus,
            String verdictSignature,
            String invalidatedByDigest,
            Instant recordedAt) {
        public static VerdictAuditDto from(LaunchReadinessVerdict v) {
            return new VerdictAuditDto(
                    v.getReleaseId(),
                    v.getReleaseDigest(),
                    v.getScopeKey(),
                    v.getMarket(),
                    v.getChannel(),
                    v.getLocale(),
                    v.getProposerId(),
                    v.getReviewerId(),
                    v.getVerdictStatus(),
                    v.getVerdictSignature(),
                    v.getInvalidatedByDigest(),
                    v.getRecordedAt());
        }
    }

    public record PromotionResultDto(
            String releaseId,
            String releaseDigest,
            boolean promoted,
            boolean atomicFailure,
            List<String> promotedScopes,
            List<ScopeReadinessEvaluationDto> scopeEvaluations,
            List<ReadinessCheckResult> allBlockers,
            List<VerdictAuditDto> recordedVerdicts) {
    }

    public record DriftInvalidationRequest(
            String releaseId,
            String priorDigest,
            String newDigest,
            String market,
            String channel,
            String locale,
            String targetSku,
            String changeReason,
            List<String> affectedCheckCategories) {
    }

    public record DriftInvalidationResultDto(
            String releaseId,
            String priorDigest,
            String newDigest,
            boolean priorVerdictInvalidated,
            List<ReadinessCheckResult> staleChecks,
            VerdictAuditDto invalidationRecord) {
    }

    public record VerifyVerdictBindingRequest(
            String releaseId,
            String expectedDigest,
            String expectedMarket,
            String expectedChannel,
            String expectedLocale,
            String verdictSignature) {
    }

    public record VerdictBindingCheckDto(
            boolean valid,
            String reasonCode,
            String boundDigest,
            String boundScopeKey) {
    }
}
