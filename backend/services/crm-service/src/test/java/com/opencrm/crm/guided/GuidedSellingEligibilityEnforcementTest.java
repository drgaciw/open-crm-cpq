package com.opencrm.crm.guided;

import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.recommendation.CatalogEligibilityClient;
import com.opencrm.crm.recommendation.FailClosedEligibilityGate;
import com.opencrm.crm.recommendation.RecommendationSubject;
import com.opencrm.crm.recommendation.ScopedEligibilityDecision;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-487 (A1.1, A1.2): TDD proof of pre-presentation scoped eligibility filtering, stale
 * assignment re-evaluation rejection on line entry/submission (422 ELIGIBILITY_STALE_OR_RESTRICTED),
 * and immutable configuration constraints.
 */
@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("DRG-487 A1.1/A1.2: guided selling eligibility filter, stale re-check, and immutable constraints")
class GuidedSellingEligibilityEnforcementTest {

    @Mock
    private GuidedSellingSessionRepository sessions;
    @Mock
    private ConfigurationSessionStarter starter;
    @Mock
    private OutboxEventPublisher outbox;
    @Mock
    private CurrentActor currentActor;

    private final Map<Long, GuidedSellingSession> store = new HashMap<>();

    @BeforeEach
    void setUp() {
        lenient().when(sessions.save(any())).thenAnswer(invocation -> {
            GuidedSellingSession session = invocation.getArgument(0);
            if (session.getId() == null) {
                session.setId(21L);
            }
            store.put(session.getId(), session);
            return session;
        });
        lenient().when(sessions.findByIdAndDeletedFalse(anyLong()))
                .thenAnswer(invocation -> Optional.ofNullable(store.get(invocation.getArgument(0))));
        lenient().when(currentActor.id()).thenReturn("user:seller-guided");
    }

    @Test
    @DisplayName("A1.1: candidate offers are filtered by explicit scoped eligibility BEFORE presentation; lookup outage hides all candidates")
    void a11FiltersGuidedOffersBeforePresentationAndFailsClosedOnOutage() {
        AtomicReference<ScopedEligibilityDecision.EligibilityScope> observedScope = new AtomicReference<>();
        CatalogEligibilityClient client = new CatalogEligibilityClient() {
            @Override
            public Set<String> ineligibleProductIds(RecommendationSubject subject, Collection<String> ids) {
                return Set.of();
            }

            @Override
            public ScopedEligibilityDecision.ScopedEligibilityResult evaluateScoped(
                    RecommendationSubject subject,
                    ScopedEligibilityDecision.EligibilityScope scope,
                    Collection<String> candidateProductIds) {
                observedScope.set(scope);
                return ScopedEligibilityDecision.ScopedEligibilityResult.verified(
                        "elig-rev-10",
                        Map.of(
                                "prod-eligible", new ScopedEligibilityDecision.CandidateDecision(
                                        "prod-eligible", ScopedEligibilityDecision.Status.ELIGIBLE, null, "elig-rev-10"),
                                "prod-restricted", new ScopedEligibilityDecision.CandidateDecision(
                                        "prod-restricted", ScopedEligibilityDecision.Status.INELIGIBLE, "CHANNEL_RESTRICTED", "elig-rev-10")));
                // "prod-omitted" deliberately omitted -> fails closed!
            }
        };

        GuidedSellingService service = new GuidedSellingService(
                sessions, starter, outbox, currentActor, new FailClosedEligibilityGate(client));
        GuidedSessionDto started = service.start(StartGuidedSessionRequest.builder().dealId(100L).build());

        ScopedEligibilityDecision.EligibilityScope scope =
                new ScopedEligibilityDecision.EligibilityScope("acct-9", "DIRECT", "NEW_SALE", "2026.12", "EU");
        List<GuidedOfferOption> candidates = List.of(
                new GuidedOfferOption("prod-restricted", "Restricted Suite", Map.of(), "Restricted"),
                new GuidedOfferOption("prod-omitted", "Omitted Suite", Map.of(), "Omitted"),
                new GuidedOfferOption("prod-eligible", "Governed Suite",
                        Map.of("data-residency", "required"), "Eligible governed suite"));

        GuidedPresentationResult presented = service.presentEligibleOffers(started.getId(), scope, candidates);

        assertThat(observedScope.get()).isEqualTo(scope);
        assertThat(presented.eligibilityLookupStatus()).isEqualTo(ScopedEligibilityDecision.LookupStatus.VERIFIED);
        assertThat(presented.eligibilityRevision()).isEqualTo("elig-rev-10");
        assertThat(presented.eligibleOffers())
                .extracting(guidedOfferOption -> guidedOfferOption.productId())
                .containsExactly("prod-eligible");
        assertThat(store.get(started.getId()).getOpenedEligibilityRevision()).isEqualTo("elig-rev-10");

        // Absent gate / lookup unavailable returns RETRYABLE_UNAVAILABLE with zero hidden offers
        GuidedSellingService unconfigured = new GuidedSellingService(sessions, starter, outbox, currentActor);
        GuidedPresentationResult unavailable = unconfigured.presentEligibleOffers(started.getId(), scope, candidates);
        assertThat(unavailable.eligibilityLookupStatus())
                .isEqualTo(ScopedEligibilityDecision.LookupStatus.RETRYABLE_UNAVAILABLE);
        assertThat(unavailable.eligibleOffers()).isEmpty();
    }

    @Test
    @DisplayName("A1.2: eligible offer opened at rev-1 is rejected with 422 ELIGIBILITY_STALE_OR_RESTRICTED on line entry and submission after assignment changes at rev-2")
    void a12RejectsStaleSelectionOnLineEntryAndSubmissionWhenAssignmentChanges() {
        AtomicReference<ScopedEligibilityDecision.ScopedEligibilityResult> currentRule = new AtomicReference<>(
                ScopedEligibilityDecision.ScopedEligibilityResult.verified(
                        "rev-1",
                        Map.of("prod-governed-suite", new ScopedEligibilityDecision.CandidateDecision(
                                "prod-governed-suite", ScopedEligibilityDecision.Status.ELIGIBLE, null, "rev-1"))));

        CatalogEligibilityClient dynamicClient = new CatalogEligibilityClient() {
            @Override
            public Set<String> ineligibleProductIds(RecommendationSubject subject, Collection<String> ids) {
                return Set.of();
            }

            @Override
            public ScopedEligibilityDecision.ScopedEligibilityResult evaluateScoped(
                    RecommendationSubject subject,
                    ScopedEligibilityDecision.EligibilityScope scope,
                    Collection<String> candidateProductIds) {
                return currentRule.get();
            }
        };

        GuidedSellingService service = new GuidedSellingService(
                sessions, starter, outbox, currentActor, new FailClosedEligibilityGate(dynamicClient));
        GuidedSessionDto started = service.start(StartGuidedSessionRequest.builder().dealId(101L).build());
        ScopedEligibilityDecision.EligibilityScope scope =
                new ScopedEligibilityDecision.EligibilityScope("acct-9", "DIRECT", "NEW_SALE", "2026.12", "EMEA");
        GuidedOfferOption governed = new GuidedOfferOption(
                "prod-governed-suite",
                "Governed Suite",
                Map.of("data-residency", "required", "edition", "enterprise"),
                "Compliant option");

        // 1. Opened at rev-1 -> eligible!
        GuidedPresentationResult opened = service.presentEligibleOffers(started.getId(), scope, List.of(governed));
        assertThat(opened.eligibilityRevision()).isEqualTo("rev-1");
        assertThat(opened.eligibleOffers()).hasSize(1);

        // 2. Assignment changes to rev-2 -> now restricted for region/account!
        currentRule.set(ScopedEligibilityDecision.ScopedEligibilityResult.verified(
                "rev-2",
                Map.of("prod-governed-suite", new ScopedEligibilityDecision.CandidateDecision(
                        "prod-governed-suite", ScopedEligibilityDecision.Status.INELIGIBLE, "REGION_RESTRICTED", "rev-2"))));

        // Line entry rejected with HTTP 422 ELIGIBILITY_STALE_OR_RESTRICTED + authorized reason
        assertThatThrownBy(() -> service.addSelection(started.getId(), scope, governed, Map.of("support", "premium")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(GuidedSellingService.ELIGIBILITY_STALE_OR_RESTRICTED);
                    assertThat(ex.getMessage()).contains("rev-1").contains("rev-2").contains("REGION_RESTRICTED");
                });

        // Submission also rejected with HTTP 422 ELIGIBILITY_STALE_OR_RESTRICTED and never calls starter
        assertThatThrownBy(() -> service.submitSession(started.getId(), scope, governed, "rev-1", Map.of()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(GuidedSellingService.ELIGIBILITY_STALE_OR_RESTRICTED);
                    assertThat(ex.getMessage()).contains("REGION_RESTRICTED");
                });
        verify(starter, never()).start(any(), any());
    }

    @Test
    @DisplayName("A1.2: valid re-checked selection never relaxes required configuration constraints and rejects attempted relaxation with 422")
    void a12NeverRelaxesConfigurationConstraints() {
        CatalogEligibilityClient eligibleClient = new CatalogEligibilityClient() {
            @Override
            public Set<String> ineligibleProductIds(RecommendationSubject subject, Collection<String> ids) {
                return Set.of();
            }

            @Override
            public ScopedEligibilityDecision.ScopedEligibilityResult evaluateScoped(
                    RecommendationSubject subject,
                    ScopedEligibilityDecision.EligibilityScope scope,
                    Collection<String> candidateProductIds) {
                return ScopedEligibilityDecision.ScopedEligibilityResult.verified(
                        "rev-5",
                        Map.of("prod-governed-suite", new ScopedEligibilityDecision.CandidateDecision(
                                "prod-governed-suite", ScopedEligibilityDecision.Status.ELIGIBLE, null, "rev-5")));
            }
        };

        when(starter.start(any(), any())).thenAnswer(inv -> new StartedConfiguration(
                inv.getArgument(0), inv.getArgument(1), 88L, false));

        GuidedSellingService service = new GuidedSellingService(
                sessions, starter, outbox, currentActor, new FailClosedEligibilityGate(eligibleClient));
        GuidedSessionDto started = service.start(StartGuidedSessionRequest.builder().dealId(102L).build());
        ScopedEligibilityDecision.EligibilityScope scope =
                ScopedEligibilityDecision.EligibilityScope.of("acct-9", "DIRECT", "NEW_SALE", "2026.12");
        GuidedOfferOption governed = new GuidedOfferOption(
                "prod-governed-suite",
                "Governed Suite",
                Map.of("data-residency", "required", "edition", "enterprise"),
                "Compliant option");

        // Attempting to relax data-residency=required -> optional fails closed with 422 CONFIGURATION_CONSTRAINT_IMMUTABLE
        assertThatThrownBy(() -> service.submitSession(
                started.getId(), scope, governed, "rev-5", Map.of("data-residency", "optional")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(GuidedSellingService.CONFIGURATION_CONSTRAINT_IMMUTABLE);
                });
        verify(starter, never()).start(any(), any());

        // Preserving required constraints succeeds and passes every constraint intact to starter
        GuidedSelectionVerification verified = service.submitSession(
                started.getId(), scope, governed, "rev-5", Map.of("support", "premium"));
        assertThat(verified.configurationConstraintsPreserved()).isTrue();
        assertThat(verified.verifiedEligibilityRevision()).isEqualTo("rev-5");
        assertThat(verified.enforcedSelections())
                .containsEntry("data-residency", "required")
                .containsEntry("edition", "enterprise")
                .containsEntry("support", "premium");
        verify(starter).start("prod-governed-suite", verified.enforcedSelections());
    }
}
