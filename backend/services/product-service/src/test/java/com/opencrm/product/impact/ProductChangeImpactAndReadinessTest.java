package com.opencrm.product.impact;

import com.opencrm.product.impact.ChangeImpactDtos.AffectedParentPath;
import com.opencrm.product.impact.ChangeImpactDtos.ChangeImpactPreviewDto;
import com.opencrm.product.impact.ChangeImpactDtos.ChangeImpactPreviewRequest;
import com.opencrm.product.impact.ChangeImpactDtos.DocumentExcerptClaim;
import com.opencrm.product.impact.ChangeImpactDtos.FunnelAdoptionResultDto;
import com.opencrm.product.impact.ChangeImpactDtos.FunnelEvaluationRequest;
import com.opencrm.product.impact.ChangeImpactDtos.FunnelEvent;
import com.opencrm.product.impact.ChangeImpactDtos.FunnelStage;
import com.opencrm.product.impact.ChangeImpactDtos.InstalledSubscriptionExposure;
import com.opencrm.product.impact.ChangeImpactDtos.LaunchReadinessResultDto;
import com.opencrm.product.impact.ChangeImpactDtos.PipelineOfferExposure;
import com.opencrm.product.impact.ChangeImpactDtos.ReleaseScopeGateInput;
import com.opencrm.product.impact.ChangeImpactDtos.SourceFreshness;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-1063 (N1.1..N1.2, A8.1..A8.3): Product change impact preview, unavailable source blocking, launch readiness & funnel dedup")
class ProductChangeImpactAndReadinessTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final Instant NOW = Instant.parse("2026-12-12T16:00:00Z");

    private ProductChangeImpactPreviewRepository previewRepo;
    private ReleaseReadinessDiscrepancyRepository discrepancyRepo;
    private ProductChangeImpactService service;

    @BeforeEach
    void setUp() {
        previewRepo = mock(ProductChangeImpactPreviewRepository.class);
        discrepancyRepo = mock(ReleaseReadinessDiscrepancyRepository.class);
        when(previewRepo.save(any(ProductChangeImpactPreview.class))).thenAnswer(inv -> inv.getArgument(0));
        when(discrepancyRepo.save(any(ReleaseReadinessDiscrepancy.class))).thenAnswer(inv -> inv.getArgument(0));
        service = new ProductChangeImpactService(previewRepo, discrepancyRepo, Clock.fixed(NOW, ZoneOffset.UTC));
        signIn("admin-1", TENANT_A, "Admin");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("N1.1: Multi-path component C deduplicates USD 1,200 subscription across both paths + EUR 800 separately; flags open draft and protects guaranteed proposal")
    void n1_1_deduplicatesMultiPathSubscriptionAndSeparatesCurrenciesAndPipelineFromRecurring() {
        AffectedParentPath path1 = new AffectedParentPath(List.of("SUITE-A", "MOD-B1", "COMP-C"), "Suite A / Mod B1");
        AffectedParentPath path2 = new AffectedParentPath(List.of("SUITE-A", "MOD-B2", "COMP-C"), "Suite A / Mod B2");

        // Subscription SUB-USD-1 appears via BOTH parent paths -> MUST be counted ONCE at USD 1,200!
        List<InstalledSubscriptionExposure> subs = List.of(
                new InstalledSubscriptionExposure("SUB-USD-1", "ACC-1", "USD", new BigDecimal("1200.00"),
                        "2026-Q4", "owner-na", List.of("SUITE-A", "MOD-B1", "COMP-C")),
                new InstalledSubscriptionExposure("SUB-USD-1", "ACC-1", "USD", new BigDecimal("1200.00"),
                        "2026-Q4", "owner-na", List.of("SUITE-A", "MOD-B2", "COMP-C")),
                new InstalledSubscriptionExposure("SUB-EUR-2", "ACC-2", "EUR", new BigDecimal("800.00"),
                        "2026-Q4", "owner-eu", List.of("SUITE-A", "MOD-B1", "COMP-C")));

        List<PipelineOfferExposure> pipeline = List.of(
                new PipelineOfferExposure("DRAFT-10", "OPEN_DRAFT", "USD", new BigDecimal("500.00"), "2026-Q4", "rep-1"),
                new PipelineOfferExposure("PROP-20", "GUARANTEED_PROPOSAL", "EUR", new BigDecimal("950.00"), "2026-Q4", "rep-2"));

        List<SourceFreshness> sources = List.of(
                new SourceFreshness("installed-base-projection", true, NOW.minusSeconds(30), null),
                new SourceFreshness("quote-pipeline-projection", true, NOW.minusSeconds(15), null));

        ChangeImpactPreviewDto preview = service.previewChangeImpact(new ChangeImpactPreviewRequest(
                "COMP-C", "v7", "v8", "BUNDLE_CHANGE",
                List.of(path1, path2),
                List.of("RULE-ENT-1", "PB-NA-USD", "PB-EU-EUR"),
                subs, pipeline, sources, false, "Admin"));

        assertThat(preview.parentPaths()).hasSize(2);
        assertThat(preview.exposureKnown()).isTrue();
        assertThat(preview.coverageComplete()).isTrue();
        assertThat(preview.distinctSubscriptionCount()).isEqualTo(2);
        assertThat(preview.recurringRevenueByCurrency())
                .containsEntry("USD", new BigDecimal("1200.00"))
                .containsEntry("EUR", new BigDecimal("800.00"));
        // Pipeline exposure kept strictly separate from recurring revenue
        assertThat(preview.pipelineExposureByCurrency())
                .containsEntry("USD", new BigDecimal("500.00"))
                .containsEntry("EUR", new BigDecimal("950.00"));
        assertThat(preview.pipelineItems())
                .anyMatch(i -> "DRAFT-10".equals(i.offerId()) && "REVIEW_REQUIRED".equals(i.status()))
                .anyMatch(i -> "PROP-20".equals(i.offerId()) && "PROTECTED".equals(i.status()));
    }

    @Test
    @DisplayName("N1.2: Unavailable installed-base source marks coverage incomplete with sourceId & lastGoodAt, NEVER shows 0 exposure, blocks retirement with zero live mutations")
    void n1_2_unavailableInstalledBaseBlocksRetirementNeverDisplaysZeroExposure() {
        Instant lastGood = Instant.parse("2026-12-12T14:30:00Z");
        List<SourceFreshness> sources = List.of(
                new SourceFreshness("installed-base-projection", false, lastGood, "Connection refused"),
                new SourceFreshness("quote-pipeline-projection", true, NOW.minusSeconds(10), null));

        ChangeImpactPreviewDto preview = service.previewChangeImpact(new ChangeImpactPreviewRequest(
                "SKU-RET-1", "v7", "v8-sunset", "RETIREMENT",
                List.of(), List.of("PB-NA-USD"), List.of(), List.of(), sources, true, "Admin"));

        assertThat(preview.coverageComplete()).isFalse();
        assertThat(preview.exposureKnown()).isFalse();
        assertThat(preview.recurringRevenueByCurrency()).isNull();
        assertThat(preview.distinctSubscriptionCount()).isNull();
        assertThat(preview.unavailableSources()).hasSize(1);
        assertThat(preview.unavailableSources().getFirst().sourceId()).isEqualTo("installed-base-projection");
        assertThat(preview.unavailableSources().getFirst().lastGoodAt()).isEqualTo(lastGood);
        assertThat(preview.retirementBlocked()).isTrue();
        assertThat(preview.liveRecordsMutated()).isFalse();
        assertThat(preview.blockReason()).contains("INCOMPLETE_INSTALLED_BASE_COVERAGE");
    }

    @Test
    @DisplayName("A8.1 & A8.3: Canadian pilot missing fr-CA + CAD blocks CA & combined US+CA while US proceeds; approved PDF excerpt records discrepancy and NEVER creates price book or satisfies approval")
    void a8_1_and_a8_3_canadaBlockersIsolateUsReleaseAndPdfExcerptRecordsDiscrepancyWithoutSatisfyingApproval() {
        ReleaseScopeGateInput usScope = new ReleaseScopeGateInput(
                "rel-2026.4", "US_DIRECT", "en-US", "USD",
                Set.of("en-US"), Set.of("USD"), "owner-content-us", "owner-pricing-us", List.of());

        ReleaseScopeGateInput caPartnerScope = new ReleaseScopeGateInput(
                "rel-2026.4", "CA_PARTNER", "fr-CA", "CAD",
                Set.of("en-CA"), Set.of("USD"), "owner-content-ca", "owner-pricing-ca",
                List.of(new DocumentExcerptClaim(
                        "pdf://approved-2026-ca-pricing-deck.pdf#page=4",
                        "Proposed CAD partner pricing list $149 CAD",
                        "CAD", true)));

        // 1. Standalone US release can proceed
        LaunchReadinessResultDto usOnly = service.evaluateLaunchReadiness("rel-2026.4-us", 95, "pm-lead", List.of(usScope));
        assertThat(usOnly.canProceed()).isTrue();
        assertThat(usOnly.mandatoryChecksPassed()).isTrue();
        assertThat(usOnly.blockers()).isEmpty();

        // 2. Combined US+CA release is BLOCKED with BOTH blockers + responsible owners + PDF discrepancy!
        LaunchReadinessResultDto combined = service.evaluateLaunchReadiness(
                "rel-2026.4-na", 98, "pm-lead", List.of(usScope, caPartnerScope));
        assertThat(combined.proposalRankScore()).isEqualTo(98);
        assertThat(combined.canProceed()).isFalse();
        assertThat(combined.combinedReleaseBlocked()).isTrue();
        assertThat(combined.mandatoryChecksPassed()).isFalse();
        assertThat(combined.blockers())
                .anyMatch(b -> "MISSING_LOCALE_CONTENT".equals(b.blockerCode()) && "owner-content-ca".equals(b.responsibleOwner()))
                .anyMatch(b -> "MISSING_EFFECTIVE_PRICE_BOOK".equals(b.blockerCode()) && "owner-pricing-ca".equals(b.responsibleOwner()));

        // A8.3: PDF excerpt recorded as explicit discrepancy; NEVER creates price book or satisfies approval
        assertThat(combined.discrepancies()).hasSize(1);
        assertThat(combined.discrepancies().getFirst().productOwner()).isEqualTo("pm-lead");
        assertThat(combined.discrepancies().getFirst().discrepancyCode()).isEqualTo("PDF_EXCERPT_PRICE_BOOK_MISMATCH");
        assertThat(combined.discrepancies().getFirst().priceBookCreated()).isFalse();
        assertThat(combined.discrepancies().getFirst().approvalSatisfied()).isFalse();
        verify(discrepancyRepo, times(1)).save(any(ReleaseReadinessDiscrepancy.class));
    }

    @Test
    @DisplayName("A8.2: Adoption funnel deduplicates repeated events -> exact 40% quote-to-accept & 90% accept-to-activate, late/missing flags, <=1 review proposal, zero auto rollout/sunset")
    void a8_2_adoptionFunnelDeduplicatesEventsReports40And90PercentWithAtMostOneProposal() {
        List<FunnelEvent> events = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            events.add(new FunnelEvent("ev-s-" + i, "DEAL-" + i, FunnelStage.START, NOW.minusSeconds(500), false));
        }
        // Inject 5 duplicate START events
        for (int i = 1; i <= 5; i++) {
            events.add(new FunnelEvent("ev-s-dup-" + i, "DEAL-" + i, FunnelStage.START, NOW.minusSeconds(490), false));
        }
        for (int i = 1; i <= 70; i++) {
            events.add(new FunnelEvent("ev-c-" + i, "DEAL-" + i, FunnelStage.CONFIGURE, NOW.minusSeconds(400), false));
        }
        for (int i = 1; i <= 50; i++) {
            events.add(new FunnelEvent("ev-q-" + i, "DEAL-" + i, FunnelStage.QUOTE, NOW.minusSeconds(300), false));
        }
        // Duplicate QUOTE events
        events.add(new FunnelEvent("ev-q-1", "DEAL-1", FunnelStage.QUOTE, NOW.minusSeconds(295), false));
        events.add(new FunnelEvent("ev-q-dup-2", "DEAL-2", FunnelStage.QUOTE, NOW.minusSeconds(290), false));

        for (int i = 1; i <= 20; i++) {
            events.add(new FunnelEvent("ev-a-" + i, "DEAL-" + i, FunnelStage.ACCEPT, NOW.minusSeconds(200), false));
        }
        for (int i = 1; i <= 18; i++) {
            events.add(new FunnelEvent("ev-act-" + i, "DEAL-" + i, FunnelStage.ACTIVATE, NOW.minusSeconds(100), i == 18));
        }
        // Duplicate ACTIVATE event
        events.add(new FunnelEvent("ev-act-dup-1", "DEAL-1", FunnelStage.ACTIVATE, NOW.minusSeconds(90), false));

        FunnelAdoptionResultDto result = service.evaluateAdoptionFunnel(new FunnelEvaluationRequest(
                "rel-2026.4", events, List.of("partner-telemetry-lag")));

        assertThat(result.uniqueStarts()).isEqualTo(100);
        assertThat(result.uniqueConfigurations()).isEqualTo(70);
        assertThat(result.uniqueQuotes()).isEqualTo(50);
        assertThat(result.uniqueAccepts()).isEqualTo(20);
        assertThat(result.uniqueActivations()).isEqualTo(18);
        assertThat(result.duplicateEventsIgnored()).isEqualTo(8);
        assertThat(result.quoteToAcceptPercent()).isEqualByComparingTo("40.00");
        assertThat(result.acceptToActivatePercent()).isEqualByComparingTo("90.00");
        assertThat(result.hasLateData()).isTrue();
        assertThat(result.missingDataIndicators()).containsExactly("partner-telemetry-lag");
        assertThat(result.proposals()).hasSizeLessThanOrEqualTo(1);
        assertThat(result.automaticRolloutTriggered()).isFalse();
        assertThat(result.automaticSunsetTriggered()).isFalse();
    }

    private static void signIn(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok-" + oid).header("alg", "none").subject(oid)
                .claim("oid", oid).claim("tid", tenantId).issuedAt(NOW).expiresAt(NOW.plusSeconds(3600)).build();
        List<SimpleGrantedAuthority> auths = java.util.Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, auths, oid));
    }
}
