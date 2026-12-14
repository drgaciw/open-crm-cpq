package com.opencrm.crm.recommendation;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.deal.Deal;
import com.opencrm.crm.deal.DealRepository;
import com.opencrm.crm.deal.DealStage;
import com.opencrm.crm.deal.DealType;
import com.opencrm.crm.organization.Organization;
import com.opencrm.crm.organization.OrganizationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DRG-488 (A1.1): TDD proof of fail-closed eligibility gate replacing PermissiveEligibilityGate default.
 */
@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("DRG-488 A1.1: fail-closed eligibility gate, pre-ranking exclusion, direct-entry refusal, and non-disclosing retry")
class FailClosedEligibilityGateAndRecommendationTest {

    private static final long DEAL_ID = 488L;

    @Mock
    private DealRepository dealRepository;
    @Mock
    private OrganizationRepository organizationRepository;
    @Mock
    private RecommendationEvidenceRepository evidenceRepository;

    private final DeterministicProductRanker ranker = new DeterministicProductRanker();
    private Deal deal;
    private Organization organization;

    @BeforeEach
    void setUp() {
        organization = Organization.builder()
                .id(77L)
                .name("Globex")
                .industry("Software")
                .deleted(false)
                .build();
        deal = Deal.builder()
                .id(DEAL_ID)
                .name("Analytics platform expansion")
                .stage(DealStage.PROPOSAL)
                .type(DealType.NEW_BUSINESS)
                .amount(new BigDecimal("120000"))
                .organization(organization)
                .deleted(false)
                .build();
    }

    @Test
    @DisplayName("A1.1: restricted 0.95 offer omitted by catalog client is excluded before ranking/counts/alternatives/explanations & direct entry while verified eligible alternatives remain")
    void restrictedHighRankOfferOmittedByClientIsExcludedEverywhereAndEligibleAlternativesPreserved() {
        when(dealRepository.findById(DEAL_ID)).thenReturn(Optional.of(deal));
        when(organizationRepository.findById(77L)).thenReturn(Optional.of(organization));

        CatalogEligibilityClient omittingClient = new CatalogEligibilityClient() {
            @Override
            public Set<String> ineligibleProductIds(RecommendationSubject subject, Collection<String> ids) {
                return Set.of();
            }

            @Override
            public ScopedEligibilityDecision.ScopedEligibilityResult evaluateScoped(
                    RecommendationSubject subject,
                    ScopedEligibilityDecision.EligibilityScope scope,
                    Collection<String> candidateProductIds) {
                // Intentionally OMITS "sku-restricted-top" (rank 0.95); explicitly verifies alt-1 & alt-2 ELIGIBLE
                return ScopedEligibilityDecision.ScopedEligibilityResult.verified(
                        "elig-rev-1",
                        Map.of(
                                "sku-eligible-a", new ScopedEligibilityDecision.CandidateDecision(
                                        "sku-eligible-a", ScopedEligibilityDecision.Status.ELIGIBLE, null, "elig-rev-1"),
                                "sku-eligible-b", new ScopedEligibilityDecision.CandidateDecision(
                                        "sku-eligible-b", ScopedEligibilityDecision.Status.ELIGIBLE, null, "elig-rev-1")));
            }
        };

        RecommendedProductsService service = new RecommendedProductsService(
                dealRepository, organizationRepository, evidenceRepository,
                new FailClosedEligibilityGate(omittingClient), ranker);

        ScopedEligibilityDecision.EligibilityScope scope =
                ScopedEligibilityDecision.EligibilityScope.of("77", "DIRECT", "CROSS_SELL", "rel-2026.12");

        List<RecommendedProductDto> candidatePool = List.of(
                new RecommendedProductDto("sku-restricted-top", "Top 0.95 restricted offer", new BigDecimal("0.95")),
                new RecommendedProductDto("sku-eligible-b", "Verified secondary offer", new BigDecimal("0.70")),
                new RecommendedProductDto("sku-eligible-a", "Verified primary offer", new BigDecimal("0.82")));

        ScopedRecommendationResult result = service.recommendCandidates(DEAL_ID, scope, candidatePool);

        assertThat(result.eligibilityLookupStatus()).isEqualTo(ScopedEligibilityDecision.LookupStatus.VERIFIED);
        assertThat(result.eligibilityRevision()).isEqualTo("elig-rev-1");
        assertThat(result.totalEligibleCount()).isEqualTo(2);
        assertThat(result.recommendations())
                .extracting(product -> product.productId())
                .containsExactly("sku-eligible-a", "sku-eligible-b")
                .doesNotContain("sku-restricted-top");
        assertThat(result.alternatives())
                .extracting(product -> product.productId())
                .containsExactly("sku-eligible-b")
                .doesNotContain("sku-restricted-top");
        assertThat(result.recommendations())
                .allSatisfy(item -> assertThat(item.rationale()).doesNotContain("sku-restricted-top"));

        // Direct entry of the omitted/restricted SKU MUST be rejected fail-closed (422 OFFER_NOT_ELIGIBLE)
        assertThatThrownBy(() -> service.validateDirectEntry(DEAL_ID, scope, "sku-restricted-top"))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(FailClosedEligibilityGate.OFFER_NOT_ELIGIBLE);
                    assertThat(ex.getMessage()).doesNotContain("sku-restricted-top");
                });

        // Verified eligible alternative passes direct entry
        ScopedEligibilityDecision.CandidateDecision ok = service.validateDirectEntry(DEAL_ID, scope, "sku-eligible-a");
        assertThat(ok.isVerifiedEligible()).isTrue();
    }

    @Test
    @DisplayName("A1.1: absent catalog client fails closed with retryable status, empty recommendations, and zero hidden disclosure")
    void absentCatalogClientFailsClosedWithoutDisclosingHiddenCandidates() {
        when(dealRepository.findById(DEAL_ID)).thenReturn(Optional.of(deal));
        when(organizationRepository.findById(77L)).thenReturn(Optional.of(organization));

        @SuppressWarnings("unchecked")
        ObjectProvider<CatalogEligibilityClient> emptyProvider = mock(ObjectProvider.class);
        when(emptyProvider.getIfAvailable()).thenReturn(null);

        FailClosedEligibilityGate gate = new FailClosedEligibilityGate(emptyProvider);
        RecommendedProductsService service = new RecommendedProductsService(
                dealRepository, organizationRepository, evidenceRepository, gate, ranker);

        // recommend(dealId) excludes all candidates including general companions
        assertThat(service.recommend(DEAL_ID)).isEmpty();

        // recommendCandidates with 0.95 restricted offer returns RETRYABLE_UNAVAILABLE with zero disclosure
        ScopedRecommendationResult scoped = service.recommendCandidates(
                DEAL_ID,
                ScopedEligibilityDecision.EligibilityScope.of("77", "DIRECT", "CROSS_SELL", "rel-1"),
                List.of(new RecommendedProductDto("sku-secret-95", "Secret Offer", new BigDecimal("0.95"))));
        assertThat(scoped.eligibilityLookupStatus())
                .isEqualTo(ScopedEligibilityDecision.LookupStatus.RETRYABLE_UNAVAILABLE);
        assertThat(scoped.totalEligibleCount()).isZero();
        assertThat(scoped.recommendations()).isEmpty();
        assertThat(scoped.alternatives()).isEmpty();
        assertThat(scoped.retryMessage())
                .doesNotContain("sku-secret-95")
                .doesNotContain("Secret Offer")
                .doesNotContain("0.95");

        // Direct entry fails closed with 503 ELIGIBILITY_LOOKUP_UNAVAILABLE
        assertThatThrownBy(() -> service.validateDirectEntry(DEAL_ID, null, "sku-secret-95"))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getErrorCode()).isEqualTo(FailClosedEligibilityGate.ELIGIBILITY_LOOKUP_UNAVAILABLE);
                    assertThat(ex.getMessage()).doesNotContain("sku-secret-95");
                });
    }

    @Test
    @DisplayName("A1.1: lookup exception returns retryable status without disclosing any hidden SKU, name, count, or rank")
    void lookupFailureReturnsRetryableStatusWithoutDisclosure() {
        when(dealRepository.findById(DEAL_ID)).thenReturn(Optional.of(deal));
        when(organizationRepository.findById(77L)).thenReturn(Optional.of(organization));

        CatalogEligibilityClient failingClient = new CatalogEligibilityClient() {
            @Override
            public Set<String> ineligibleProductIds(RecommendationSubject subject, Collection<String> ids) {
                throw new IllegalStateException("Catalog timeout for sku-hidden-095");
            }

            @Override
            public ScopedEligibilityDecision.ScopedEligibilityResult evaluateScoped(
                    RecommendationSubject subject,
                    ScopedEligibilityDecision.EligibilityScope scope,
                    Collection<String> candidateProductIds) {
                throw new IllegalStateException("Catalog timeout for sku-hidden-095");
            }
        };

        RecommendedProductsService service = new RecommendedProductsService(
                dealRepository, organizationRepository, evidenceRepository,
                new FailClosedEligibilityGate(failingClient), ranker);

        ScopedRecommendationResult result = service.recommendCandidates(
                DEAL_ID,
                ScopedEligibilityDecision.EligibilityScope.of("77", "PARTNER", "UPSELL", "rel-2"),
                List.of(new RecommendedProductDto("sku-hidden-095", "Hidden Tier", new BigDecimal("0.95"))));

        assertThat(result.eligibilityLookupStatus())
                .isEqualTo(ScopedEligibilityDecision.LookupStatus.RETRYABLE_UNAVAILABLE);
        assertThat(result.totalEligibleCount()).isZero();
        assertThat(result.recommendations()).isEmpty();
        assertThat(result.alternatives()).isEmpty();
        assertThat(result.retryMessage())
                .doesNotContain("sku-hidden-095")
                .doesNotContain("Hidden Tier")
                .doesNotContain("0.95");
    }

    @Test
    @DisplayName("FailClosedEligibilityGate is the @Primary @Component default and PermissiveEligibilityGate is non-default")
    @SuppressWarnings("deprecation") // Verify that the legacy gate stays deprecated and outside Spring.
    void failClosedIsDefaultSpringBean() {
        assertThat(FailClosedEligibilityGate.class.isAnnotationPresent(Component.class)).isTrue();
        assertThat(FailClosedEligibilityGate.class.isAnnotationPresent(Primary.class)).isTrue();
        assertThat(PermissiveEligibilityGate.class.isAnnotationPresent(Component.class)).isFalse();
        assertThat(PermissiveEligibilityGate.class.isAnnotationPresent(Deprecated.class)).isTrue();
    }
}
