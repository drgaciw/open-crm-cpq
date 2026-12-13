package com.opencrm.quote.release;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.release.CommercialReleaseModels.CommercialReleaseRecord;
import com.opencrm.quote.release.CommercialReleaseModels.HandoffRetentionView;
import com.opencrm.quote.release.CommercialReleaseModels.PricingDependencySnapshot;
import com.opencrm.quote.release.CommercialReleaseModels.QuoteRevisionReleaseBinding;
import com.opencrm.quote.release.CommercialReleaseModels.ReleaseRevisionDiff;
import com.opencrm.quote.release.CommercialReleaseModels.ReleaseStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DRG-421 (Catalog A4: A4.1, A4.2, A4.3) immutable commercial release promotion/rollback,
 * Q-2026-610 ($84,984.00) Q3 pinning through Q4 +12%, and fail-closed pricing dependency tests.
 */
@Tag("unit")
@DisplayName("DRG-421 (A4.1..A4.3) commercial release binding, Q3->Q4 pinning, and fail-closed pricing dependencies")
class CommercialReleaseServiceTest {

    private static final String TENANT = "11111111-1111-4111-8111-111111111111";
    private static final Instant FIXED_NOW = Instant.parse("2026-12-10T10:00:00Z");

    private CommercialReleaseService newService() {
        @SuppressWarnings("unchecked")
        ObjectProvider<CommercialReleaseRepository> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return new CommercialReleaseService(provider, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("A4.1: v7 -> v8 (reject self-approval, independent promote) -> rollback v7; idempotent replays; in-flight v8 quote stays pinned")
    void a4_1_publishPromoteRollbackIdempotencyAndInFlightPinning() {
        CommercialReleaseService service = newService();

        // Publish and independently promote v7
        service.publishCandidate(TENANT, "prod", "v7",
                "cat-7", "bun-7", "sch-7", "rul-7", "pb-7", BigDecimal.ONE, "author-1", "pub-v7");
        service.promoteRelease(TENANT, "prod", "v7", "reviewer-1", "prom-v7");
        assertThat(service.resolveActiveRelease(TENANT, "prod").releaseKey()).isEqualTo("v7");

        // Publish v8 while v7 is active -> remains private DRAFT
        CommercialReleaseRecord v8Draft = service.publishCandidate(TENANT, "prod", "v8",
                "cat-8", "bun-8", "sch-8", "rul-8", "pb-8", new BigDecimal("1.05"), "author-2", "pub-v8");
        assertThat(v8Draft.status()).isEqualTo(ReleaseStatus.DRAFT);
        assertThat(service.resolveActiveRelease(TENANT, "prod").releaseKey()).isEqualTo("v7");
        assertThat(service.listPublicReleases(TENANT, "prod"))
                .extracting(CommercialReleaseRecord::releaseKey)
                .containsExactly("v7");

        // Replay publication -> idempotent, zero duplicate transition
        int transitionsBeforePubReplay = service.listTransitions(TENANT, "prod").size();
        CommercialReleaseRecord v8DraftReplay = service.publishCandidate(TENANT, "prod", "v8",
                "cat-8", "bun-8", "sch-8", "rul-8", "pb-8", new BigDecimal("1.05"), "author-2", "pub-v8");
        assertThat(v8DraftReplay.id()).isEqualTo(v8Draft.id());
        assertThat(service.listTransitions(TENANT, "prod")).hasSize(transitionsBeforePubReplay);

        // Self-approval MUST fail, leaving v8 private DRAFT
        assertThatThrownBy(() -> service.promoteRelease(TENANT, "prod", "v8", "author-2", "prom-v8-self"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(CommercialReleaseService.SELF_APPROVAL_FORBIDDEN);
                });
        assertThat(service.resolveActiveRelease(TENANT, "prod").releaseKey()).isEqualTo("v7");

        // Independent reviewer promotes v8 -> active is now v8
        CommercialReleaseRecord v8Active = service.promoteRelease(TENANT, "prod", "v8", "reviewer-2", "prom-v8");
        assertThat(v8Active.status()).isEqualTo(ReleaseStatus.ACTIVE);
        assertThat(service.resolveActiveRelease(TENANT, "prod").releaseKey()).isEqualTo("v8");

        // Replay promotion -> idempotent, no duplicate activation
        int transitionsAfterPromote = service.listTransitions(TENANT, "prod").size();
        service.promoteRelease(TENANT, "prod", "v8", "reviewer-2", "prom-v8");
        assertThat(service.listTransitions(TENANT, "prod")).hasSize(transitionsAfterPromote);

        // Bind in-flight quote on v8
        PricingDependencySnapshot v8Pricing = new PricingDependencySnapshot(
                "pb-8", "SKU-ENT", true, "SEAT_YEAR", "SEAT_YEAR",
                new BigDecimal("1000.00"), new BigDecimal("1200.00"));
        QuoteRevisionReleaseBinding inflightV8 = service.bindQuoteRevision(
                TENANT, "prod", "Q-INFLIGHT-V8", 1, null, v8Pricing,
                new BigDecimal("10"), "USD", LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 20));
        assertThat(inflightV8.releaseKey()).isEqualTo("v8");

        // Roll back to v7 -> new sessions resolve v7, replay rollback is idempotent
        CommercialReleaseRecord v7Back = service.rollbackRelease(TENANT, "prod", "v7", "ops-lead", "rb-v7");
        assertThat(v7Back.status()).isEqualTo(ReleaseStatus.ACTIVE);
        assertThat(service.resolveActiveRelease(TENANT, "prod").releaseKey()).isEqualTo("v7");

        int transitionsAfterRollback = service.listTransitions(TENANT, "prod").size();
        service.rollbackRelease(TENANT, "prod", "v7", "ops-lead", "rb-v7");
        assertThat(service.listTransitions(TENANT, "prod")).hasSize(transitionsAfterRollback);

        // In-flight v8 quote STAYS pinned on v8 after rollback to v7!
        QuoteRevisionReleaseBinding pinned = service.getBinding(TENANT, "Q-INFLIGHT-V8", 1);
        assertThat(pinned.releaseKey()).isEqualTo("v8");
        assertThat(pinned.priceBookVersion()).isEqualTo("pb-8");
        HandoffRetentionView handoff = service.acceptWithinValidityWindows(
                TENANT, "Q-INFLIGHT-V8", 1, LocalDate.of(2026, 12, 12));
        assertThat(handoff.pinnedReleaseKey()).isEqualTo("v8");
        assertThat(handoff.orderHandoffReleaseKey()).isEqualTo("v8");
    }

    @Test
    @DisplayName("A4.2: Q-2026-610 ($84,984.00) retains Q3 through Q4 (+12%) within validity/guarantee; post-guarantee requires explicit revision with exact diff")
    void a4_2_quoteQ2026610RetainsQ3ThroughQ4IncreaseAndPostGuaranteeRequiresExplicitRevision() {
        CommercialReleaseService service = newService();

        // Activate Q3
        service.publishCandidate(TENANT, "prod", "Q3",
                "cat-q3", "bun-q3", "sch-q3", "rul-q3", "pb-q3", BigDecimal.ONE, "pm-1", "pub-q3");
        service.promoteRelease(TENANT, "prod", "Q3", "vp-1", "prom-q3");

        // Present Q-2026-610 for $84,984.00 (12 x $7,082.00) under Q3
        PricingDependencySnapshot q3Pricing = new PricingDependencySnapshot(
                "pb-q3", "SKU-SUITE-ENT", true, "SEAT_YEAR", "SEAT_YEAR",
                new BigDecimal("7082.00"), new BigDecimal("7500.00"));
        QuoteRevisionReleaseBinding q610Rev1 = service.bindQuoteRevision(
                TENANT, "prod", "Q-2026-610", 1, null, q3Pricing,
                new BigDecimal("12"), "USD",
                LocalDate.of(2026, 12, 31),
                LocalDate.of(2026, 12, 15));

        assertThat(q610Rev1.releaseKey()).isEqualTo("Q3");
        assertThat(q610Rev1.pinnedNetAmount()).isEqualByComparingTo("84984.00");
        assertThat(q610Rev1.calculationDigest()).hasSize(64);

        // Activate Q4 with 12% list-price increase
        service.publishCandidate(TENANT, "prod", "Q4",
                "cat-q4", "bun-q4", "sch-q4", "rul-q4", "pb-q4", new BigDecimal("1.12"), "pm-1", "pub-q4");
        service.promoteRelease(TENANT, "prod", "Q4", "vp-1", "prom-q4");
        assertThat(service.resolveActiveRelease(TENANT, "prod").releaseKey()).isEqualTo("Q4");

        // Accept Q-2026-610 within both quote-expiry and price-guarantee windows -> retains Q3 & $84,984.00 end-to-end
        HandoffRetentionView handoff = service.acceptWithinValidityWindows(
                TENANT, "Q-2026-610", 1, LocalDate.of(2026, 12, 10));
        assertThat(handoff.pinnedReleaseKey()).isEqualTo("Q3");
        assertThat(handoff.retainedNetAmount()).isEqualByComparingTo("84984.00");
        assertThat(handoff.configurationReleaseKey()).isEqualTo("Q3");
        assertThat(handoff.pricingReplayReleaseKey()).isEqualTo("Q3");
        assertThat(handoff.orderHandoffReleaseKey()).isEqualTo("Q3");
        assertThat(handoff.fulfillmentReleaseKey()).isEqualTo("Q3");

        // New quotes use Q4 (+12% -> $7,931.84 x 12 = $95,182.08)
        PricingDependencySnapshot q4Pricing = new PricingDependencySnapshot(
                "pb-q4", "SKU-SUITE-ENT", true, "SEAT_YEAR", "SEAT_YEAR",
                new BigDecimal("7931.84"), new BigDecimal("8400.00"));
        QuoteRevisionReleaseBinding newQuote = service.bindQuoteRevision(
                TENANT, "prod", "Q-2026-611", 1, null, q4Pricing,
                new BigDecimal("12"), "USD",
                LocalDate.of(2027, 1, 31),
                LocalDate.of(2027, 1, 15));
        assertThat(newQuote.releaseKey()).isEqualTo("Q4");
        assertThat(newQuote.pinnedNetAmount()).isEqualByComparingTo("95182.08");

        // After priceGuaranteeEndsAt (2026-12-15) expires, acceptance fails closed requiring explicit revision
        assertThatThrownBy(() -> service.acceptWithinValidityWindows(
                TENANT, "Q-2026-610", 1, LocalDate.of(2026, 12, 20)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(CommercialReleaseService.PRICE_GUARANTEE_EXPIRED_REVISION_REQUIRED));

        // Explicit revision to Q4 records rev 2 with exact price/release diff and approvalRefreshRequired=true
        ReleaseRevisionDiff diff = service.reviseQuoteToActiveRelease(
                TENANT, "Q-2026-610", 1, q4Pricing, new BigDecimal("12"),
                LocalDate.of(2027, 1, 31), LocalDate.of(2027, 1, 15),
                "Price guarantee window expired; repriced on Q4");
        assertThat(diff.previousRevision()).isEqualTo(1);
        assertThat(diff.newRevision()).isEqualTo(2);
        assertThat(diff.previousReleaseKey()).isEqualTo("Q3");
        assertThat(diff.newReleaseKey()).isEqualTo("Q4");
        assertThat(diff.previousNetAmount()).isEqualByComparingTo("84984.00");
        assertThat(diff.newNetAmount()).isEqualByComparingTo("95182.08");
        assertThat(diff.netDeltaAmount()).isEqualByComparingTo("10198.08");
        assertThat(diff.approvalRefreshRequired()).isTrue();
    }

    @Test
    @DisplayName("A4.3: fail-closed when pinned price book missing, unit mismatch, or product absent in Pricing (never falls back to catalog list price), with clean recovery")
    void a4_3_failClosedMissingDependencyEvenWithDescriptiveListPriceAndCleanRecovery() {
        CommercialReleaseService service = newService();
        service.publishCandidate(TENANT, "prod", "Q3",
                "cat-q3", "bun-q3", "sch-q3", "rul-q3", "pb-q3", BigDecimal.ONE, "pm-1", "pub-q3");
        service.promoteRelease(TENANT, "prod", "Q3", "vp-1", "prom-q3");

        // 1. Missing/mismatched pinned price book despite descriptive catalog list price present
        PricingDependencySnapshot wrongBook = new PricingDependencySnapshot(
                "pb-latest-q9", "SKU-A", true, "SEAT_YEAR", "SEAT_YEAR",
                new BigDecimal("500.00"), new BigDecimal("500.00"));
        assertThatThrownBy(() -> service.bindQuoteRevision(
                TENANT, "prod", "Q-FAIL-1", 1, null, wrongBook,
                BigDecimal.ONE, "USD", LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 20)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(CommercialReleaseService.PINNED_PRICE_BOOK_MISSING));

        // 2. Billing unit differs from pricing catalog unit despite descriptive catalog list price present
        PricingDependencySnapshot unitMismatch = new PricingDependencySnapshot(
                "pb-q3", "SKU-A", true, "SEAT_YEAR", "USER_MONTH",
                new BigDecimal("500.00"), new BigDecimal("500.00"));
        assertThatThrownBy(() -> service.bindQuoteRevision(
                TENANT, "prod", "Q-FAIL-2", 1, null, unitMismatch,
                BigDecimal.ONE, "USD", LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 20)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(CommercialReleaseService.BILLING_PRICING_UNIT_MISMATCH));

        // 3. Product missing in Pricing despite descriptive catalog list price present
        PricingDependencySnapshot missingProduct = new PricingDependencySnapshot(
                "pb-q3", "SKU-MISSING", false, "SEAT_YEAR", "SEAT_YEAR",
                null, new BigDecimal("999.00"));
        assertThatThrownBy(() -> service.bindQuoteRevision(
                TENANT, "prod", "Q-FAIL-3", 1, null, missingProduct,
                BigDecimal.ONE, "USD", LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 20)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(CommercialReleaseService.PRICING_PRODUCT_MISSING));

        // Clean recovery once matching dependency is restored
        PricingDependencySnapshot restored = new PricingDependencySnapshot(
                "pb-q3", "SKU-MISSING", true, "SEAT_YEAR", "SEAT_YEAR",
                new BigDecimal("850.00"), new BigDecimal("999.00"));
        QuoteRevisionReleaseBinding recovered = service.bindQuoteRevision(
                TENANT, "prod", "Q-FAIL-3", 1, null, restored,
                new BigDecimal("2"), "USD", LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 20));
        // Uses Pricing effective price ($850 x 2 = $1,700), NOT descriptive catalog list price ($999)
        assertThat(recovered.pinnedNetAmount()).isEqualByComparingTo("1700.00");
        assertThat(recovered.priceBookVersion()).isEqualTo("pb-q3");
    }
}
