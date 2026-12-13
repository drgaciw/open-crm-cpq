package com.opencrm.product.launchreadiness;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.DriftInvalidationRequest;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.DriftInvalidationResultDto;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.PromoteScopesRequest;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.PromotionResultDto;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.ReadinessCheckInput;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.ScopeReadinessRequest;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.VerdictBindingCheckDto;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.VerifyVerdictBindingRequest;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-1064 (N2.1..N2.2): Scoped channel/market launch readiness, atomic combined failure, completeness non-override & digest drift invalidation")
class LaunchReadinessServiceTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

    private LaunchReadinessCheckEvidenceRepository evidenceRepo;
    private LaunchReadinessVerdictRepository verdictRepo;
    private LaunchReadinessService service;
    private List<LaunchReadinessCheckEvidence> evidenceLedger;
    private List<LaunchReadinessVerdict> verdictLedger;

    @BeforeEach
    void setUp() {
        evidenceRepo = mock(LaunchReadinessCheckEvidenceRepository.class);
        verdictRepo = mock(LaunchReadinessVerdictRepository.class);
        evidenceLedger = new ArrayList<>();
        verdictLedger = new ArrayList<>();

        when(evidenceRepo.save(any(LaunchReadinessCheckEvidence.class))).thenAnswer(inv -> {
            LaunchReadinessCheckEvidence e = inv.getArgument(0);
            evidenceLedger.add(e);
            return e;
        });
        when(verdictRepo.save(any(LaunchReadinessVerdict.class))).thenAnswer(inv -> {
            LaunchReadinessVerdict v = inv.getArgument(0);
            verdictLedger.add(v);
            return v;
        });
        when(verdictRepo.findByTenantIdAndReleaseIdOrderByRecordedAtAsc(any(), any())).thenAnswer(inv -> {
            String tid = inv.getArgument(0);
            String rid = inv.getArgument(1);
            return verdictLedger.stream()
                    .filter(v -> tid.equals(v.getTenantId()) && rid.equals(v.getReleaseId()))
                    .toList();
        });
        when(verdictRepo.findByTenantIdAndReleaseIdAndReleaseDigestAndScopeKeyOrderByRecordedAtAsc(
                any(), any(), any(), any())).thenAnswer(inv -> {
            String tid = inv.getArgument(0);
            String rid = inv.getArgument(1);
            String dig = inv.getArgument(2);
            String scope = inv.getArgument(3);
            return verdictLedger.stream()
                    .filter(v -> tid.equals(v.getTenantId()) && rid.equals(v.getReleaseId())
                            && dig.equals(v.getReleaseDigest()) && scope.equals(v.getScopeKey()))
                    .toList();
        });

        service = new LaunchReadinessService(evidenceRepo, verdictRepo, Clock.fixed(NOW, ZoneOffset.UTC));
        signIn("reviewer-2", TENANT_A, "Admin");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("N2.1: US direct passes; CA partner missing fr-CA & CAD blocks combined release atomically even at 90% completeness / 99 score while US-only succeeds")
    void n2_1_usOnlyPromotesWhileCombinedUsCanadaFailsAtomicallyEvenWithHighCompletenessAndScore() {
        ScopeReadinessRequest usDirect = new ScopeReadinessRequest(
                "rel-2026.5", "sha256:D1", "SKU-CORE-1", "US", "DIRECT", "en-US", 99,
                List.of(
                        new ReadinessCheckInput("CONTENT_LOCALE", true, ReadinessCheckStatus.PASS, "owner-content-us", "https://docs/us", null),
                        new ReadinessCheckInput("PRICE_BOOK_COVERAGE", true, ReadinessCheckStatus.PASS, "owner-pricing-us", "https://pb/us-usd", null),
                        new ReadinessCheckInput("FULFILLMENT", true, ReadinessCheckStatus.PASS, "owner-ops-us", "https://ops/us", null),
                        new ReadinessCheckInput("EXPORT_CONTROL", false, ReadinessCheckStatus.JUSTIFIED_NOT_APPLICABLE, "owner-legal", null, "Domestic SaaS only")));

        // 18 passing checks + 2 missing mandatory checks => 90% completeness & 99 score, MUST STILL FAIL!
        List<ReadinessCheckInput> caChecks = new ArrayList<>();
        for (int i = 1; i <= 18; i++) {
            caChecks.add(new ReadinessCheckInput("CHECK_" + i, true, ReadinessCheckStatus.PASS, "owner-ca-" + i, "https://ev/" + i, null));
        }
        caChecks.add(new ReadinessCheckInput("CONTENT_LOCALE_FR_CA", true, ReadinessCheckStatus.MISSING, "owner-content-ca", null, null));
        caChecks.add(new ReadinessCheckInput("PRICE_BOOK_CAD", true, ReadinessCheckStatus.MISSING, "owner-pricing-ca", null, null));

        ScopeReadinessRequest caPartner = new ScopeReadinessRequest(
                "rel-2026.5", "sha256:D1", "SKU-CORE-1", "CA", "PARTNER", "fr-CA", 99, caChecks);

        // 1. Combined (US + CA) release MUST fail atomically (zero partial APPROVED verdicts)
        PromotionResultDto combined = service.promoteRelease(new PromoteScopesRequest(
                "rel-2026.5", "sha256:D1", "proposer-1", "reviewer-2", 99, List.of(usDirect, caPartner)));
        assertThat(combined.promoted()).isFalse();
        assertThat(combined.atomicFailure()).isTrue();
        assertThat(combined.promotedScopes()).isEmpty();
        assertThat(combined.allBlockers()).hasSize(2);
        assertThat(combined.allBlockers())
                .anyMatch(b -> "CONTENT_LOCALE_FR_CA".equals(b.checkCategory())
                        && "owner-content-ca".equals(b.ownerId())
                        && b.status() == ReadinessCheckStatus.MISSING)
                .anyMatch(b -> "PRICE_BOOK_CAD".equals(b.checkCategory())
                        && "owner-pricing-ca".equals(b.ownerId())
                        && b.status() == ReadinessCheckStatus.MISSING);
        // Verify completeness was 90.00% yet did NOT override mandatory failure
        assertThat(combined.scopeEvaluations().get(1).completenessPercent()).isEqualByComparingTo("90.00");
        assertThat(combined.scopeEvaluations().get(1).mandatoryChecksPassed()).isFalse();
        assertThat(verdictLedger).noneMatch(v -> v.getVerdictStatus() == ReadinessVerdictStatus.APPROVED);

        // 2. Explicitly US-only promotion succeeds after independent approval
        PromotionResultDto usOnly = service.promoteRelease(new PromoteScopesRequest(
                "rel-2026.5", "sha256:D1", "proposer-1", "reviewer-2", 99, List.of(usDirect)));
        assertThat(usOnly.promoted()).isTrue();
        assertThat(usOnly.atomicFailure()).isFalse();
        assertThat(usOnly.promotedScopes()).containsExactly("US|DIRECT|en-US");
        assertThat(usOnly.recordedVerdicts()).hasSize(1);
        assertThat(usOnly.recordedVerdicts().getFirst().verdictStatus()).isEqualTo(ReadinessVerdictStatus.APPROVED);
    }

    @Test
    @DisplayName("N2.2: Digest drift D1->D2 marks evidence STALE & invalidates D1, blocks proposer self-approval (403), requires independent D2 approval, retains both D1 & D2 immutably, prevents signature reuse")
    void n2_2_digestDriftInvalidatesD1BlocksSelfApprovalRequiresIndependentD2AndPreventsReuse() {
        ScopeReadinessRequest usD1 = new ScopeReadinessRequest(
                "rel-2026.5", "sha256:D1", "SKU-CORE-1", "US", "DIRECT", "en-US", 95,
                List.of(
                        new ReadinessCheckInput("CONTENT_LOCALE", true, ReadinessCheckStatus.PASS, "owner-content-us", "https://docs/us", null),
                        new ReadinessCheckInput("PRICE_BOOK_COVERAGE", true, ReadinessCheckStatus.PASS, "owner-pricing-us", "https://pb/us-usd", null)));

        // 1. Approve D1 with independent reviewer
        PromotionResultDto d1Approved = service.promoteRelease(new PromoteScopesRequest(
                "rel-2026.5", "sha256:D1", "proposer-1", "reviewer-2", 95, List.of(usD1)));
        String d1Signature = d1Approved.recordedVerdicts().getFirst().verdictSignature();

        // 2. Signed D1/US verdict is valid for D1/US, NEVER valid for CA or D2
        assertThat(service.verifyVerdictBinding(new VerifyVerdictBindingRequest(
                "rel-2026.5", "sha256:D1", "US", "DIRECT", "en-US", d1Signature)).valid()).isTrue();
        VerdictBindingCheckDto wrongMarket = service.verifyVerdictBinding(new VerifyVerdictBindingRequest(
                "rel-2026.5", "sha256:D1", "CA", "PARTNER", "fr-CA", d1Signature));
        assertThat(wrongMarket.valid()).isFalse();

        // 3. Price book changes -> digest drifts D1 -> D2: mark PRICE_BOOK_COVERAGE STALE & invalidate D1
        DriftInvalidationResultDto drift = service.handleDigestDrift(new DriftInvalidationRequest(
                "rel-2026.5", "sha256:D1", "sha256:D2", "US", "DIRECT", "en-US", "SKU-CORE-1",
                "USD price book updated", List.of("PRICE_BOOK_COVERAGE")));
        assertThat(drift.priorVerdictInvalidated()).isTrue();
        assertThat(drift.staleChecks()).hasSize(1);
        assertThat(drift.staleChecks().getFirst().status()).isEqualTo(ReadinessCheckStatus.STALE);
        assertThat(drift.invalidationRecord().verdictStatus()).isEqualTo(ReadinessVerdictStatus.INVALIDATED);
        assertThat(drift.invalidationRecord().invalidatedByDigest()).isEqualTo("sha256:D2");

        // D1 signature is now invalid for BOTH D1 (invalidated) and D2 (digest mismatch)
        assertThat(service.verifyVerdictBinding(new VerifyVerdictBindingRequest(
                "rel-2026.5", "sha256:D1", "US", "DIRECT", "en-US", d1Signature)).valid()).isFalse();
        assertThat(service.verifyVerdictBinding(new VerifyVerdictBindingRequest(
                "rel-2026.5", "sha256:D2", "US", "DIRECT", "en-US", d1Signature)).valid()).isFalse();

        // 4. Proposer attempts self-approval for D2 -> rejected with 403 SELF_APPROVAL_FORBIDDEN
        ScopeReadinessRequest usD2 = new ScopeReadinessRequest(
                "rel-2026.5", "sha256:D2", "SKU-CORE-1", "US", "DIRECT", "en-US", 95,
                List.of(
                        new ReadinessCheckInput("CONTENT_LOCALE", true, ReadinessCheckStatus.PASS, "owner-content-us", "https://docs/us", null),
                        new ReadinessCheckInput("PRICE_BOOK_COVERAGE", true, ReadinessCheckStatus.PASS, "owner-pricing-us", "https://pb/us-usd-v2", null)));

        assertThatThrownBy(() -> service.promoteRelease(new PromoteScopesRequest(
                "rel-2026.5", "sha256:D2", "proposer-1", "proposer-1", 95, List.of(usD2))))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(LaunchReadinessService.ERR_SELF_APPROVAL_FORBIDDEN);
                });

        // 5. Independent reviewer approves D2 with fresh checks -> BOTH D1 and D2 histories retained immutably!
        PromotionResultDto d2Approved = service.promoteRelease(new PromoteScopesRequest(
                "rel-2026.5", "sha256:D2", "proposer-1", "reviewer-3", 95, List.of(usD2)));
        assertThat(d2Approved.promoted()).isTrue();
        String d2Signature = d2Approved.recordedVerdicts().getFirst().verdictSignature();
        assertThat(d2Signature).isNotEqualTo(d1Signature);
        assertThat(service.verifyVerdictBinding(new VerifyVerdictBindingRequest(
                "rel-2026.5", "sha256:D2", "US", "DIRECT", "en-US", d2Signature)).valid()).isTrue();

        // Verify immutable append-only history contains D1 APPROVED, D1 INVALIDATED, and D2 APPROVED
        List<LaunchReadinessVerdict> history = verdictLedger.stream()
                .filter(v -> "rel-2026.5".equals(v.getReleaseId())).toList();
        assertThat(history).hasSize(3);
        assertThat(history).anyMatch(v -> "sha256:D1".equals(v.getReleaseDigest()) && v.getVerdictStatus() == ReadinessVerdictStatus.APPROVED);
        assertThat(history).anyMatch(v -> "sha256:D1".equals(v.getReleaseDigest()) && v.getVerdictStatus() == ReadinessVerdictStatus.INVALIDATED);
        assertThat(history).anyMatch(v -> "sha256:D2".equals(v.getReleaseDigest()) && v.getVerdictStatus() == ReadinessVerdictStatus.APPROVED);
        assertThat(evidenceLedger).anyMatch(e -> "sha256:D1".equals(e.getReleaseDigest()) && e.getStatus() == ReadinessCheckStatus.PASS);
        assertThat(evidenceLedger).anyMatch(e -> "sha256:D2".equals(e.getReleaseDigest()) && e.getStatus() == ReadinessCheckStatus.STALE);
        assertThat(evidenceLedger).anyMatch(e -> "sha256:D2".equals(e.getReleaseDigest()) && e.getStatus() == ReadinessCheckStatus.PASS);
    }

    private static void signIn(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok-" + oid).header("alg", "none").subject(oid)
                .claim("oid", oid).claim("tid", tenantId).issuedAt(NOW).expiresAt(NOW.plusSeconds(3600)).build();
        List<SimpleGrantedAuthority> auths = java.util.Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, auths, oid));
    }
}
