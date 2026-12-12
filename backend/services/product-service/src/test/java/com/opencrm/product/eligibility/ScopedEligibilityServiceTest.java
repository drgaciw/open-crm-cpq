package com.opencrm.product.eligibility;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.catalog.Product;
import com.opencrm.product.catalog.ProductCategory;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductStatus;
import com.opencrm.product.catalog.ProductType;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.CandidateEligibilityResult;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.CreateRuleRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityResponse;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.PriorEligibilityAssertion;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.ReEvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.ReEvaluateEligibilityResponse;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.ReEvaluatedCandidateResult;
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
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-422 A1.1..A1.2: ScopedEligibilityService fail-closed evaluation, re-evaluation, and tenant isolation")
class ScopedEligibilityServiceTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-12T18:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate AS_OF = LocalDate.of(2026, 6, 15);

    private ScopedEligibilityRuleRepository ruleRepository;
    private ProductRepository productRepository;
    private ScopedEligibilityService service;

    @BeforeEach
    void setUp() {
        ruleRepository = mock(ScopedEligibilityRuleRepository.class);
        productRepository = mock(ProductRepository.class);
        service = new ScopedEligibilityService(ruleRepository, productRepository, FIXED_CLOCK);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("A1.1: explicit ELIGIBLE, explicit INELIGIBLE, and fail-closed UNDETERMINED on missing/stale/release-mismatch/unconfigured scope")
    void evaluatesExplicitEligibleIneligibleAndUndeterminedFailClosed() {
        authenticateAs("rep-1", TENANT_A, "CPQ.User");

        Product activeOffer = product(100L, TENANT_A, ProductStatus.ACTIVE);
        Product retiredOffer = product(101L, TENANT_A, ProductStatus.RETIRED);
        Product noRuleOffer = product(102L, TENANT_A, ProductStatus.ACTIVE);
        Product staleRuleOffer = product(103L, TENANT_A, ProductStatus.ACTIVE);
        Product releaseOnlyOffer = product(104L, TENANT_A, ProductStatus.ACTIVE);

        when(productRepository.findByIdAndDeletedFalse(100L)).thenReturn(Optional.of(activeOffer));
        when(productRepository.findByIdAndDeletedFalse(101L)).thenReturn(Optional.of(retiredOffer));
        when(productRepository.findByIdAndDeletedFalse(102L)).thenReturn(Optional.of(noRuleOffer));
        when(productRepository.findByIdAndDeletedFalse(103L)).thenReturn(Optional.of(staleRuleOffer));
        when(productRepository.findByIdAndDeletedFalse(104L)).thenReturn(Optional.of(releaseOnlyOffer));

        ScopedEligibilityRule eligibleRule = rule(1L, TENANT_A, 100L, null, "ENTERPRISE", "NA", "DIRECT",
                "NEW_BUSINESS", "2026.2", EligibilityVerdict.ELIGIBLE,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31),
                EligibilityReasonCode.ELIGIBLE, 1, true);
        ScopedEligibilityRule staleRule = rule(2L, TENANT_A, 103L, null, "ENTERPRISE", "NA", "DIRECT",
                "NEW_BUSINESS", "2026.2", EligibilityVerdict.ELIGIBLE,
                LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31),
                EligibilityReasonCode.ELIGIBLE, 1, true);
        ScopedEligibilityRule newerReleaseRule = rule(3L, TENANT_A, 104L, null, "ENTERPRISE", "NA", "DIRECT",
                "NEW_BUSINESS", "2027.1", EligibilityVerdict.ELIGIBLE,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31),
                EligibilityReasonCode.ELIGIBLE, 1, true);

        when(ruleRepository.findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(TENANT_A, 100L))
                .thenReturn(List.of(eligibleRule));
        when(ruleRepository.findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(TENANT_A, 102L))
                .thenReturn(List.of());
        when(ruleRepository.findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(TENANT_A, 103L))
                .thenReturn(List.of(staleRule));
        when(ruleRepository.findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(TENANT_A, 104L))
                .thenReturn(List.of(newerReleaseRule));

        EvaluateEligibilityResponse response = service.evaluate(new EvaluateEligibilityRequest(
                List.of(100L, 101L, 102L, 103L, 104L),
                "ACCT-1", "ENTERPRISE", "NA", "DIRECT", "NEW_BUSINESS", "2026.2", AS_OF, null));

        assertThat(response.tenantId()).isEqualTo(TENANT_A);
        assertThat(response.evaluatedAt()).isEqualTo(FIXED_CLOCK.instant());
        assertThat(response.results()).hasSize(5);

        CandidateEligibilityResult r100 = byId(response.results(), 100L);
        assertThat(r100.verdict()).isEqualTo(EligibilityVerdict.ELIGIBLE);
        assertThat(r100.reasonCode()).isEqualTo(EligibilityReasonCode.ELIGIBLE);
        assertThat(r100.eligibilityRevision()).startsWith("elig:");
        assertThat(r100.matchedRuleId()).isEqualTo(1L);

        CandidateEligibilityResult r101 = byId(response.results(), 101L);
        assertThat(r101.verdict()).isEqualTo(EligibilityVerdict.INELIGIBLE);
        assertThat(r101.reasonCode()).isEqualTo(EligibilityReasonCode.PRODUCT_NOT_SELLABLE);

        CandidateEligibilityResult r102 = byId(response.results(), 102L);
        assertThat(r102.verdict()).isEqualTo(EligibilityVerdict.UNDETERMINED);
        assertThat(r102.reasonCode()).isEqualTo(EligibilityReasonCode.RULE_STALE_OR_MISSING);

        CandidateEligibilityResult r103 = byId(response.results(), 103L);
        assertThat(r103.verdict()).isEqualTo(EligibilityVerdict.UNDETERMINED);
        assertThat(r103.reasonCode()).isEqualTo(EligibilityReasonCode.RULE_STALE_OR_MISSING);

        CandidateEligibilityResult r104 = byId(response.results(), 104L);
        assertThat(r104.verdict()).isEqualTo(EligibilityVerdict.UNDETERMINED);
        assertThat(r104.reasonCode()).isEqualTo(EligibilityReasonCode.RELEASE_MISMATCH);

        // Omitted product IDs never confer eligibility
        EvaluateEligibilityResponse emptyBatch = service.evaluate(new EvaluateEligibilityRequest(
                List.of(), "ACCT-1", "ENTERPRISE", "NA", "DIRECT", "NEW_BUSINESS", "2026.2", AS_OF, null));
        assertThat(emptyBatch.results()).isEmpty();
    }

    @Test
    @DisplayName("A1.1: explicit INELIGIBLE restriction overrides broader ELIGIBLE rule with specific authorized reason")
    void explicitRestrictionBlocksBroadEligibleRuleFailClosed() {
        authenticateAs("rep-1", TENANT_A, "CPQ.User");
        when(productRepository.findByIdAndDeletedFalse(200L)).thenReturn(Optional.of(product(200L, TENANT_A, ProductStatus.ACTIVE)));

        ScopedEligibilityRule broadAllow = rule(10L, TENANT_A, 200L, null, null, null, null,
                null, null, EligibilityVerdict.ELIGIBLE,
                LocalDate.of(2026, 1, 1), null, EligibilityReasonCode.ELIGIBLE, 1, true);
        ScopedEligibilityRule regionBlock = rule(11L, TENANT_A, 200L, null, null, "EMEA", null,
                null, null, EligibilityVerdict.INELIGIBLE,
                LocalDate.of(2026, 1, 1), null, EligibilityReasonCode.REGION_RESTRICTED, 2, true);

        when(ruleRepository.findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(TENANT_A, 200L))
                .thenReturn(List.of(regionBlock, broadAllow));

        EvaluateEligibilityResponse emeaResp = service.evaluate(new EvaluateEligibilityRequest(
                List.of(200L), "ACCT-9", "MIDMARKET", "EMEA", "PARTNER", "NEW_BUSINESS", "2026.2", AS_OF, null));
        CandidateEligibilityResult emea = emeaResp.results().get(0);
        assertThat(emea.verdict()).isEqualTo(EligibilityVerdict.INELIGIBLE);
        assertThat(emea.reasonCode()).isEqualTo(EligibilityReasonCode.REGION_RESTRICTED);
        assertThat(emea.matchedRuleId()).isEqualTo(11L);

        EvaluateEligibilityResponse naResp = service.evaluate(new EvaluateEligibilityRequest(
                List.of(200L), "ACCT-9", "MIDMARKET", "NA", "PARTNER", "NEW_BUSINESS", "2026.2", AS_OF, null));
        assertThat(naResp.results().get(0).verdict()).isEqualTo(EligibilityVerdict.ELIGIBLE);
    }

    @Test
    @DisplayName("A1.2: re-evaluation after assignment change returns INELIGIBLE with authorized reason and updated revision")
    void reEvaluationDetectsRegionRestrictionAndRuleRemovalReturningIneligibleWithAuthorizedReason() {
        authenticateAs("rep-1", TENANT_A, "CPQ.User");
        when(productRepository.findByIdAndDeletedFalse(300L)).thenReturn(Optional.of(product(300L, TENANT_A, ProductStatus.ACTIVE)));
        when(productRepository.findByIdAndDeletedFalse(301L)).thenReturn(Optional.of(product(301L, TENANT_A, ProductStatus.ACTIVE)));

        ScopedEligibilityRule initialAllow300 = rule(20L, TENANT_A, 300L, null, "ENTERPRISE", null, "DIRECT",
                "NEW_BUSINESS", "2026.2", EligibilityVerdict.ELIGIBLE,
                LocalDate.of(2026, 1, 1), null, EligibilityReasonCode.ELIGIBLE, 1, true);
        ScopedEligibilityRule initialAllow301 = rule(21L, TENANT_A, 301L, null, "ENTERPRISE", "EMEA", "DIRECT",
                "NEW_BUSINESS", "2026.2", EligibilityVerdict.ELIGIBLE,
                LocalDate.of(2026, 1, 1), null, EligibilityReasonCode.ELIGIBLE, 1, true);

        when(ruleRepository.findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(TENANT_A, 300L))
                .thenReturn(List.of(initialAllow300));
        when(ruleRepository.findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(TENANT_A, 301L))
                .thenReturn(List.of(initialAllow301));

        // Initial capture: both 300 and 301 are ELIGIBLE
        EvaluateEligibilityResponse initial = service.evaluate(new EvaluateEligibilityRequest(
                List.of(300L, 301L), "ACCT-1", "ENTERPRISE", "EMEA", "DIRECT", "NEW_BUSINESS", "2026.2", AS_OF, null));
        String rev300 = byId(initial.results(), 300L).eligibilityRevision();
        String rev301 = byId(initial.results(), 301L).eligibilityRevision();
        assertThat(byId(initial.results(), 300L).verdict()).isEqualTo(EligibilityVerdict.ELIGIBLE);
        assertThat(byId(initial.results(), 301L).verdict()).isEqualTo(EligibilityVerdict.ELIGIBLE);

        // Assignment changes:
        // - 300 gets an explicit EMEA restriction added
        // - 301's rule is deactivated/superseded (no active matching rule left)
        ScopedEligibilityRule emeaBlock300 = rule(22L, TENANT_A, 300L, null, null, "EMEA", null,
                null, null, EligibilityVerdict.INELIGIBLE,
                LocalDate.of(2026, 6, 1), null, EligibilityReasonCode.REGION_RESTRICTED, 2, true);
        when(ruleRepository.findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(TENANT_A, 300L))
                .thenReturn(List.of(emeaBlock300, initialAllow300));
        when(ruleRepository.findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(TENANT_A, 301L))
                .thenReturn(List.of());

        ReEvaluateEligibilityResponse rechecked = service.reEvaluate(new ReEvaluateEligibilityRequest(
                List.of(new PriorEligibilityAssertion(300L, rev300), new PriorEligibilityAssertion(301L, rev301)),
                "ACCT-1", "ENTERPRISE", "EMEA", "DIRECT", "NEW_BUSINESS", "2026.2", AS_OF, null));

        ReEvaluatedCandidateResult r300 = rechecked.results().stream().filter(r -> r.productId().equals(300L)).findFirst().orElseThrow();
        assertThat(r300.verdict()).isEqualTo(EligibilityVerdict.INELIGIBLE);
        assertThat(r300.reasonCode()).isEqualTo(EligibilityReasonCode.REGION_RESTRICTED);
        assertThat(r300.assignmentChanged()).isTrue();
        assertThat(r300.priorEligibilityRevision()).isEqualTo(rev300);
        assertThat(r300.currentEligibilityRevision()).isNotEqualTo(rev300);

        ReEvaluatedCandidateResult r301 = rechecked.results().stream().filter(r -> r.productId().equals(301L)).findFirst().orElseThrow();
        assertThat(r301.verdict()).isEqualTo(EligibilityVerdict.INELIGIBLE);
        assertThat(r301.reasonCode()).isEqualTo(EligibilityReasonCode.ELIGIBILITY_ASSIGNMENT_CHANGED);
        assertThat(r301.assignmentChanged()).isTrue();
        assertThat(r301.currentEligibilityRevision()).isNotEqualTo(rev301);
    }

    @Test
    @DisplayName("Tenant isolation: rules from tenant B are strictly invisible when evaluating for tenant A")
    void enforcesStrictTenantIsolationAcrossRulesAndProducts() {
        authenticateAs("rep-a", TENANT_A, "CPQ.User");

        when(productRepository.findByIdAndDeletedFalse(400L)).thenReturn(Optional.of(product(400L, TENANT_A, ProductStatus.ACTIVE)));
        when(productRepository.findByIdAndDeletedFalse(401L)).thenReturn(Optional.of(product(401L, TENANT_B, ProductStatus.ACTIVE)));
        when(ruleRepository.findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(TENANT_A, 400L))
                .thenReturn(List.of());
        when(ruleRepository.findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(TENANT_B, 400L))
                .thenReturn(List.of(rule(99L, TENANT_B, 400L, null, null, null, null, null, null,
                        EligibilityVerdict.ELIGIBLE, LocalDate.of(2026, 1, 1), null, EligibilityReasonCode.ELIGIBLE, 1, true)));

        // Caller passes spoofed tenantId=TENANT_B in body — service MUST ignore it and enforce verified tid TENANT_A
        EvaluateEligibilityResponse response = service.evaluate(new EvaluateEligibilityRequest(
                List.of(400L, 401L), "ACCT-1", "ENTERPRISE", "NA", "DIRECT", "NEW_BUSINESS", "2026.2", AS_OF, TENANT_B));

        assertThat(response.tenantId()).isEqualTo(TENANT_A);
        assertThat(byId(response.results(), 400L).verdict()).isEqualTo(EligibilityVerdict.UNDETERMINED);
        assertThat(byId(response.results(), 400L).reasonCode()).isEqualTo(EligibilityReasonCode.RULE_STALE_OR_MISSING);
        assertThat(byId(response.results(), 401L).verdict()).isEqualTo(EligibilityVerdict.INELIGIBLE);
        assertThat(byId(response.results(), 401L).reasonCode()).isEqualTo(EligibilityReasonCode.PRODUCT_NOT_SELLABLE);
    }

    @Test
    @DisplayName("Rule creation enforces Admin role and valid effective date range")
    void createRuleEnforcesAdminAndDateRange() {
        authenticateAs("sales-1", TENANT_A, "CPQ.User");
        CreateRuleRequest req = new CreateRuleRequest(
                100L, null, "ENTERPRISE", "NA", "DIRECT", "NEW_BUSINESS", "2026.2",
                EligibilityVerdict.ELIGIBLE, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31),
                EligibilityReasonCode.ELIGIBLE, 1);

        assertThatThrownBy(() -> service.createRule(req))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo("ELIGIBILITY_WRITE_FORBIDDEN");
                });

        authenticateAs("admin-1", TENANT_A, "Admin");
        CreateRuleRequest badDates = new CreateRuleRequest(
                100L, null, "ENTERPRISE", "NA", "DIRECT", "NEW_BUSINESS", "2026.2",
                EligibilityVerdict.ELIGIBLE, LocalDate.of(2026, 12, 31), LocalDate.of(2026, 1, 1),
                EligibilityReasonCode.ELIGIBLE, 1);
        assertThatThrownBy(() -> service.createRule(badDates))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("INVALID_EFFECTIVE_DATE_RANGE");
                });

        when(ruleRepository.save(any(ScopedEligibilityRule.class))).thenAnswer(inv -> {
            ScopedEligibilityRule r = inv.getArgument(0);
            r.setId(55L);
            return r;
        });
        var saved = service.createRule(req);
        assertThat(saved.id()).isEqualTo(55L);
        assertThat(saved.tenantId()).isEqualTo(TENANT_A);
        assertThat(saved.verdict()).isEqualTo(EligibilityVerdict.ELIGIBLE);
    }

    private static CandidateEligibilityResult byId(List<CandidateEligibilityResult> results, Long productId) {
        return results.stream().filter(r -> r.productId().equals(productId)).findFirst().orElseThrow();
    }

    private static Product product(Long id, String tenantId, ProductStatus status) {
        Product p = Product.builder()
                .sku("SKU-" + id)
                .name("Offer " + id)
                .productType(ProductType.SAAS_SEAT_NAMED)
                .category(ProductCategory.SUBSCRIPTION)
                .status(status)
                .tenantId(tenantId)
                .build();
        p.setId(id);
        p.setUuid(UUID.randomUUID().toString());
        return p;
    }

    private static ScopedEligibilityRule rule(
            Long id, String tenantId, Long productId, String accountId, String segment, String region,
            String channel, String intent, String releaseVersion, EligibilityVerdict verdict,
            LocalDate from, LocalDate to, String reasonCode, int policyVersion, boolean active) {
        ScopedEligibilityRule r = ScopedEligibilityRule.builder()
                .tenantId(tenantId)
                .productId(productId)
                .accountId(accountId)
                .segment(segment)
                .region(region)
                .sellingChannel(channel)
                .intent(intent)
                .releaseVersion(releaseVersion)
                .verdict(verdict)
                .effectiveFrom(from)
                .effectiveTo(to)
                .reasonCode(reasonCode)
                .policyVersion(policyVersion)
                .active(active)
                .build();
        r.setId(id);
        r.setUuid("rule-" + id);
        return r;
    }

    private static void authenticateAs(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok-" + oid)
                .header("alg", "RS256")
                .subject(oid)
                .claim("oid", oid)
                .claim("tid", tenantId)
                .issuedAt(FIXED_CLOCK.instant())
                .expiresAt(FIXED_CLOCK.instant().plusSeconds(300))
                .build();
        List<SimpleGrantedAuthority> authorities = Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor)
                .map(SimpleGrantedAuthority::new)
                .toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, authorities, oid));
    }
}
