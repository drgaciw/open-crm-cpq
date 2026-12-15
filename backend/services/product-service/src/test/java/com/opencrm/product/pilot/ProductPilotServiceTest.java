package com.opencrm.product.pilot;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.eligibility.EligibilityReasonCode;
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
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-1067 (N5.1..N5.2): Consolidated product proposals, completeness gate, 10-account pilot eligibility & expiry quote preservation")
class ProductPilotServiceTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

    private ProductProposalRepository proposalRepo;
    private ProductPilotEnrollmentRepository enrollmentRepo;
    private ScopedEligibilityService eligibilityService;
    private ProductPilotService service;

    private final AtomicLong seq = new AtomicLong(10);
    private Map<Long, ProductProposal> proposals;
    private List<ProductPilotEnrollment> enrollments;

    @BeforeEach
    void setUp() {
        proposalRepo = mock(ProductProposalRepository.class);
        enrollmentRepo = mock(ProductPilotEnrollmentRepository.class);
        eligibilityService = mock(ScopedEligibilityService.class);
        proposals = new LinkedHashMap<>();
        enrollments = new ArrayList<>();

        when(proposalRepo.save(any(ProductProposal.class))).thenAnswer(inv -> {
            ProductProposal p = inv.getArgument(0);
            if (p.getId() == null) p.setId(seq.incrementAndGet());
            proposals.put(p.getId(), p);
            return p;
        });
        when(proposalRepo.findByTenantIdAndCapabilityKeyAndDeletedFalse(any(), any())).thenAnswer(inv ->
                proposals.values().stream()
                        .filter(p -> inv.getArgument(0).equals(p.getTenantId())
                                && inv.getArgument(1).equals(p.getCapabilityKey()) && !p.isDeleted())
                        .findFirst());
        when(proposalRepo.findByIdAndTenantIdAndDeletedFalse(any(), any())).thenAnswer(inv ->
                Optional.ofNullable(proposals.get(inv.getArgument(0)))
                        .filter(p -> inv.getArgument(1).equals(p.getTenantId()) && !p.isDeleted()));
        when(enrollmentRepo.save(any(ProductPilotEnrollment.class))).thenAnswer(inv -> {
            ProductPilotEnrollment e = inv.getArgument(0);
            if (e.getId() == null) e.setId(seq.incrementAndGet());
            enrollments.add(e);
            return e;
        });
        when(enrollmentRepo.findByTenantIdAndProposalIdAndDeletedFalse(any(), any())).thenAnswer(inv ->
                enrollments.stream()
                        .filter(e -> inv.getArgument(0).equals(e.getTenantId())
                                && inv.getArgument(1).equals(e.getProposalId()) && !e.isDeleted())
                        .toList());

        service = new ProductPilotService(proposalRepo, enrollmentRepo, eligibilityService, Clock.fixed(NOW, ZoneOffset.UTC));
        signIn("pm-1", TENANT_A, "Admin");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("N5.1: Consolidates two teams' requests onto 1 proposal retaining both source refs, creates zero sellable SKUs, and blocks pilot until all required fields are present")
    void n5_1_consolidatesTwoRequestsBlocksIncompletePilotAndCreatesZeroSellableSkus() {
        // Team 1 omits targetSegment & successMetric
        ProposalDto first = service.submitIntake(new ProposalIntakeRequest(
                "CAP-AI-QUOTE", "SKU-BASE-1", "Slow manual discounting", "OPP-TEAM-1",
                "owner-pm", null, "SEAT_ADDON", null, null, null, null));
        assertThat(first.sellableSkuCreated()).isFalse();
        assertThat(first.sourceReferences()).containsExactly("OPP-TEAM-1");

        // Team 2 supplies targetSegment & successMetric for the SAME capability
        ProposalDto consolidated = service.submitIntake(new ProposalIntakeRequest(
                "CAP-AI-QUOTE", "SKU-BASE-1", "Need guided approval hints", "OPP-TEAM-2",
                "owner-pm", "ENTERPRISE_NA", "SEAT_ADDON", "Cut quote cycle by 25%", null, null, null));
        assertThat(consolidated.id()).isEqualTo(first.id());
        assertThat(consolidated.sourceReferences()).containsExactly("OPP-TEAM-1", "OPP-TEAM-2");
        assertThat(consolidated.sellableSkuCreated()).isFalse();

        // Pilot approval MUST block until baseline, reviewDate, and stopCondition are supplied
        assertThatThrownBy(() -> service.launchPilot(consolidated.id(), new PilotLaunchRequest(
                100L, List.of("ACC-1"), "ENTERPRISE", "NA", "DIRECT", "2026.5",
                LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 31))))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(ProductPilotService.ERR_PROPOSAL_INCOMPLETE);
                    assertThat(ex.getMessage()).contains("baseline").contains("reviewDate").contains("stopCondition");
                });
    }

    @Test
    @DisplayName("N5.2: 10-account pilot enrolls 9 eligible & rejects 1 ineligible; expiry blocks new starts while preserving valid guaranteed quote; SCALE requires independent review & release promotion")
    void n5_2_tenAccountPilotExcludesIneligiblePreservesGuaranteedQuotesAfterExpiryAndGatesScale() {
        ProposalDto complete = service.submitIntake(new ProposalIntakeRequest(
                "CAP-PILOT-10", "SKU-BASE-10", "Enterprise usage pack", "OPP-10",
                "owner-pm", "ENTERPRISE_NA", "USAGE_PACK", "15% attach rate",
                "0% baseline", LocalDate.of(2027, 1, 15), "Stop if attach < 5%"));

        // 10 accounts: ACC-1..ACC-9 ELIGIBLE, ACC-10 INELIGIBLE
        List<String> tenAccounts = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            tenAccounts.add("ACC-" + i);
        }
        when(eligibilityService.evaluate(any(EvaluateEligibilityRequest.class))).thenAnswer(inv -> {
            EvaluateEligibilityRequest req = inv.getArgument(0);
            boolean eligible = !"ACC-10".equals(req.accountId());
            return new EvaluateEligibilityResponse(TENANT_A, req.asOf(), NOW, List.of(
                    new CandidateEligibilityResult(100L,
                            eligible ? EligibilityVerdict.ELIGIBLE : EligibilityVerdict.INELIGIBLE,
                            eligible ? EligibilityReasonCode.ELIGIBLE : EligibilityReasonCode.ACCOUNT_RESTRICTED,
                            "rev-1", NOW, 1L, 1)));
        });

        PilotLaunchResultDto launched = service.launchPilot(complete.id(), new PilotLaunchRequest(
                100L, tenAccounts, "ENTERPRISE", "NA", "DIRECT", "2026.5",
                LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 31)));

        assertThat(launched.enrolledAccounts()).hasSize(9).doesNotContain("ACC-10");
        assertThat(launched.rejectedAccounts()).containsExactly("ACC-10");

        // During pilot: ACC-1 permitted, ACC-10 rejected
        assertThat(service.canStartPilot(complete.id(), "ACC-1", LocalDate.of(2026, 12, 20))).isTrue();
        assertThat(service.canStartPilot(complete.id(), "ACC-10", LocalDate.of(2026, 12, 20))).isFalse();

        // After pilot expiry (2027-01-05): new pilot starts blocked, valid guaranteed quote preserved intact!
        LocalDate afterExpiry = LocalDate.of(2027, 1, 5);
        assertThat(service.canStartPilot(complete.id(), "ACC-1", afterExpiry)).isFalse();

        GuaranteedQuoteCheckResult guaranteed = service.evaluateGuaranteedQuote(complete.id(),
                new GuaranteedQuoteCheckRequest("Q-GUAR-1", "ACC-1", afterExpiry, LocalDate.of(2027, 1, 20)));
        assertThat(guaranteed.newPilotStartsAllowed()).isFalse();
        assertThat(guaranteed.guaranteedQuotePreserved()).isTrue();
        assertThat(guaranteed.termsRewritten()).isFalse();
        assertThat(guaranteed.silentExtensionPerformed()).isFalse();

        // Scaling (PILOT -> SCALE) rejects self-review & missing release promotion, then succeeds with independent reviewer + release
        assertThatThrownBy(() -> service.approveScale(complete.id(), new ScaleDecisionRequest(
                "owner-pm", "owner-pm", "rel-2027.1-ga", "Met 18% attach")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(ProductPilotService.ERR_SELF_APPROVAL_FORBIDDEN);
                });
        assertThatThrownBy(() -> service.approveScale(complete.id(), new ScaleDecisionRequest(
                "owner-pm", "vp-product", "", "Met 18% attach")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(ProductPilotService.ERR_SCALE_RELEASE_PROMOTION_REQUIRED);
                });

        ProposalDto scaled = service.approveScale(complete.id(), new ScaleDecisionRequest(
                "owner-pm", "vp-product", "rel-2027.1-ga", "Met 18% attach"));
        assertThat(scaled.decision()).isEqualTo(ProposalDecision.SCALE);
    }

    private static void signIn(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok-" + oid).header("alg", "none").subject(oid)
                .claim("oid", oid).claim("tid", tenantId).issuedAt(NOW).expiresAt(NOW.plusSeconds(3600)).build();
        List<SimpleGrantedAuthority> auths = java.util.Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, auths, oid));
    }
}
