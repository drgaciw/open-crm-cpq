package com.opencrm.product.adoption;

import com.opencrm.product.adoption.AdoptionDtos.AdoptionEvent;
import com.opencrm.product.adoption.AdoptionDtos.AdoptionFunnelRequest;
import com.opencrm.product.adoption.AdoptionDtos.AdoptionFunnelResultDto;
import com.opencrm.product.adoption.AdoptionDtos.AdoptionStage;
import com.opencrm.product.adoption.AdoptionDtos.ProposalAction;
import com.opencrm.product.adoption.AdoptionDtos.RenewalContractImpact;
import com.opencrm.product.adoption.AdoptionDtos.RetirementProposalRequest;
import com.opencrm.product.adoption.AdoptionDtos.RetirementProposalResultDto;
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
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-1068 (N6.1..N6.2): Idempotent funnel replay + late arrival lag & single deduplicated 12-renewal / 2-contested retirement proposal")
class ProductAdoptionServiceTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

    private ProductAdoptionReviewProposalRepository proposalRepo;
    private ProductAdoptionService service;
    private final AtomicLong seq = new AtomicLong(1);
    private Map<String, ProductAdoptionReviewProposal> store;

    @BeforeEach
    void setUp() {
        proposalRepo = mock(ProductAdoptionReviewProposalRepository.class);
        store = new LinkedHashMap<>();
        when(proposalRepo.save(any(ProductAdoptionReviewProposal.class))).thenAnswer(inv -> {
            ProductAdoptionReviewProposal p = inv.getArgument(0);
            if (p.getId() == null) p.setId(seq.incrementAndGet());
            store.put(p.getTenantId() + "|" + p.getDedupKey(), p);
            return p;
        });
        when(proposalRepo.findByTenantIdAndDedupKeyAndDeletedFalse(any(), any())).thenAnswer(inv ->
                Optional.ofNullable(store.get(inv.getArgument(0) + "|" + inv.getArgument(1))));

        service = new ProductAdoptionService(proposalRepo, Clock.fixed(NOW, ZoneOffset.UTC));
        signIn("admin-1", TENANT_A, "Admin");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("N6.1: Replaying all 258 events + 1 late activation keeps exact 100/70/50/20/18, 40.00% & 90.00%, dated cohorts, lag & separate missingDataCategory count")
    void n6_1_fullReplayAndLateArrivalPreserveExactCountsRatiosCohortsLagAndMissingDataCategory() {
        List<AdoptionEvent> baseEvents = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            String cohort = i <= 50 ? "2026-11" : "2026-12";
            baseEvents.add(new AdoptionEvent("s-" + i, "SESS-" + i, AdoptionStage.START, cohort,
                    NOW.minusSeconds(3600), NOW.minusSeconds(3595), null));
        }
        for (int i = 1; i <= 70; i++) {
            String cohort = i <= 50 ? "2026-11" : "2026-12";
            baseEvents.add(new AdoptionEvent("c-" + i, "SESS-" + i, AdoptionStage.CONFIGURE, cohort,
                    NOW.minusSeconds(3200), NOW.minusSeconds(3195), null));
        }
        for (int i = 1; i <= 50; i++) {
            baseEvents.add(new AdoptionEvent("q-" + i, "SESS-" + i, AdoptionStage.QUOTE, "2026-11",
                    NOW.minusSeconds(3000), NOW.minusSeconds(2995), null));
        }
        for (int i = 1; i <= 20; i++) {
            baseEvents.add(new AdoptionEvent("a-" + i, "SESS-" + i, AdoptionStage.ACCEPT, "2026-11",
                    NOW.minusSeconds(2800), NOW.minusSeconds(2795), null));
        }
        for (int i = 1; i <= 17; i++) {
            baseEvents.add(new AdoptionEvent("act-" + i, "SESS-" + i, AdoptionStage.ACTIVATE, "2026-11",
                    NOW.minusSeconds(2750), NOW.minusSeconds(2745), null));
        }

        // Replay ALL events AND deliver activation #18 late by 2,700 seconds (45 min) + 3 missing-cohort events
        List<AdoptionEvent> stream = new ArrayList<>();
        stream.addAll(baseEvents);
        stream.addAll(baseEvents); // full replay!
        stream.add(new AdoptionEvent("act-18", "SESS-18", AdoptionStage.ACTIVATE, "2026-11",
                NOW.minusSeconds(2700), NOW, null));
        stream.add(new AdoptionEvent("act-18-dup", "SESS-18", AdoptionStage.ACTIVATE, "2026-11",
                NOW.minusSeconds(2700), NOW, null));
        for (int m = 1; m <= 3; m++) {
            stream.add(new AdoptionEvent("miss-" + m, "MISS-" + m, AdoptionStage.START, null,
                    NOW.minusSeconds(100), NOW.minusSeconds(90), "UNATTRIBUTED_COHORT"));
        }

        AdoptionFunnelResultDto res = service.measureAdoptionFunnel(new AdoptionFunnelRequest(
                "rel-2026.5", "SKU-OFFER-1", stream));

        assertThat(res.uniqueStarts()).isEqualTo(100);
        assertThat(res.uniqueConfigurations()).isEqualTo(70);
        assertThat(res.uniqueQuotes()).isEqualTo(50);
        assertThat(res.uniqueAccepts()).isEqualTo(20);
        assertThat(res.uniqueActivations()).isEqualTo(18);
        assertThat(res.quoteToAcceptPercent()).isEqualByComparingTo("40.00");
        assertThat(res.acceptToActivatePercent()).isEqualByComparingTo("90.00");
        assertThat(res.cohortCounts()).containsKeys("2026-11", "2026-12");
        assertThat(res.maxLateArrivalLagSeconds()).isEqualTo(2700L);
        assertThat(res.missingDataCategoryCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("N6.2: Underperforming offer creates <=1 deduplicated retirement proposal ordering 12 renewals by date, surfacing 2 MAPPING_CONTESTED holds, zero migration jobs & zero lifecycle mutations")
    void n6_2_retirementProposalDeduplicatesOrders12RenewalsSurfaces2ContestedHoldsWithZeroAutoJobs() {
        List<RenewalContractImpact> contracts = new ArrayList<>();
        // Supply in reverse date order to prove chronological ordering
        for (int i = 12; i >= 1; i--) {
            boolean contested = (i == 3 || i == 9);
            contracts.add(new RenewalContractImpact(
                    String.format("CTR-%02d", i),
                    "ACC-" + i,
                    LocalDate.of(2027, i, 15),
                    new BigDecimal("1000.00"),
                    "USD",
                    contested,
                    contested ? "MAPPING_CONTESTED" : null,
                    true));
        }

        RetirementProposalRequest req = new RetirementProposalRequest(
                "rel-2026.5", "SKU-UNDERPERF-1", ProposalAction.SUNSET,
                new BigDecimal("12.00"), new BigDecimal("35.00"),
                List.of("SKU-SUCCESSOR-V3"), contracts);

        RetirementProposalResultDto first = service.proposeRetirementReview(req);
        assertThat(first.idempotentReplay()).isFalse();
        assertThat(first.proposalAction()).isEqualTo(ProposalAction.SUNSET);
        assertThat(first.orderedRenewals()).hasSize(12);
        assertThat(first.orderedRenewals().getFirst().renewalDate()).isEqualTo(LocalDate.of(2027, 1, 15));
        assertThat(first.orderedRenewals().getLast().renewalDate()).isEqualTo(LocalDate.of(2027, 12, 15));
        assertThat(first.contestedMappingHolds()).hasSize(2);
        assertThat(first.contestedMappingHolds()).extracting(RenewalContractImpact::contractId)
                .containsExactly("CTR-03", "CTR-09");
        assertThat(first.eligibleSuccessors()).containsExactly("SKU-SUCCESSOR-V3");
        assertThat(first.existingAgreementsPreserved()).isTrue();
        assertThat(first.migrationJobsCreated()).isZero();
        assertThat(first.productLifecycleMutated()).isFalse();

        // Repeated trigger creates ZERO duplicate proposals (at most 1 deduplicated review proposal!)
        RetirementProposalResultDto second = service.proposeRetirementReview(req);
        assertThat(second.idempotentReplay()).isTrue();
        assertThat(second.proposalId()).isEqualTo(first.proposalId());
        verify(proposalRepo, times(1)).save(any(ProductAdoptionReviewProposal.class));
    }

    private static void signIn(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok-" + oid).header("alg", "none").subject(oid)
                .claim("oid", oid).claim("tid", tenantId).issuedAt(NOW).expiresAt(NOW.plusSeconds(3600)).build();
        List<SimpleGrantedAuthority> auths = java.util.Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, auths, oid));
    }
}
