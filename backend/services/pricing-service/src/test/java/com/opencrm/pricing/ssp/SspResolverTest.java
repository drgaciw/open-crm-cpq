package com.opencrm.pricing.ssp;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.ssp.SspProperties.Entry;
import com.opencrm.pricing.ssp.SspProperties.Release;
import com.opencrm.pricing.ssp.SspRequest.Inputs;
import com.opencrm.pricing.ssp.SspRequest.Obligation;
import com.opencrm.pricing.ssp.SspRequest.Original;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Tag("unit")
class SspResolverTest {
    private static final LocalDate START = LocalDate.of(2026, 1, 1);
    private static final LocalDate END = LocalDate.of(2026, 12, 31);
    private static final Obligation LICENSE = new Obligation("o1", "license", "seat", "enterprise");
    private static final Obligation SUPPORT = new Obligation("o2", "support", "year", null);
    private static final Entry SEAT = new Entry("license", "seat", "USD", "enterprise",
            START, END, new BigDecimal("600"), "study-A");
    private static final Entry YEAR = new Entry("support", "year", "USD", null,
            START, null, new BigDecimal("400.00"), "study-B");
    private static final Release V1 = new Release("A", "v1", true, "FIN-1", List.of(SEAT, YEAR));
    private static final Inputs INITIAL = new Inputs("v1", START, List.of(LICENSE, SUPPORT));
    private static final SspRequest REQUEST = new SspRequest("C1", 0, "USD", INITIAL, null, null);

    private static SspResolver catalogue(Release... releases) {
        return new SspResolver(new SspProperties(true, List.of(releases)));
    }

    @Test
    void n5Ac1_supplies600And400ForBc11Transaction900_expectedShares540And360() {
        SspBasis basis = catalogue(V1).resolve("A", REQUEST);
        assertThat(basis.lines()).containsExactly(
                new SspBasis.Line("o1", "license", "seat", "enterprise", new BigDecimal("600.00"),
                        "study-A", "v1", START, END),
                new SspBasis.Line("o2", "support", "year", null, new BigDecimal("400.00"),
                        "study-B", "v1", START, null));
        assertThat(basis.currencyCode()).isEqualTo("USD");
        assertThat(basis.approvalRef()).isEqualTo("FIN-1");
        // T29 fixture: check the expected BC-11 shares against the supplied ratio, without allocating.
        BigDecimal total = basis.lines().getFirst().ssp().add(basis.lines().getLast().ssp());
        assertThat(basis.lines().getFirst().ssp().multiply(new BigDecimal("900.00")))
                .isEqualByComparingTo(total.multiply(new BigDecimal("540.00")));
        assertThat(basis.lines().getLast().ssp().multiply(new BigDecimal("900.00")))
                .isEqualByComparingTo(total.multiply(new BigDecimal("360.00")));
    }

    @Test
    void n5Ac2_missingOrUnapprovedHoldsTheEntireBatchWithoutPriceFallback() {
        Release draft = new Release("A", "v1", false, null, List.of(SEAT, YEAR));
        Release incomplete = new Release("A", "v1", true, "FIN-1", List.of(SEAT));
        hold(catalogue(draft), REQUEST, "FINANCE_SSP_MISSING");
        hold(catalogue(incomplete), REQUEST, "FINANCE_SSP_MISSING");
        hold(catalogue(new Release("B", "v1", true, "FIN-1", List.of(SEAT, YEAR))),
                REQUEST, "FINANCE_SSP_MISSING");
    }

    @Test
    void n5Ac2_ambiguousEffectiveRowsOrReleaseHoldEvenWhenAmountsAgree() {
        Entry overlap = new Entry("support", "year", "USD", null, START, START,
                new BigDecimal("400"), "study-C");
        hold(catalogue(new Release("A", "v1", true, "FIN-1", List.of(SEAT, YEAR, overlap))),
                REQUEST, "FINANCE_SSP_AMBIGUOUS");
        hold(catalogue(V1, V1), REQUEST, "FINANCE_SSP_AMBIGUOUS");
    }

    @Test
    void n5Ac3_replaysAcceptedBasisAfterNewReleaseAndLinksRevisionToOriginal() {
        SspBasis accepted = catalogue(V1).resolve("A", REQUEST);
        Entry changed = new Entry("license", "seat", "USD", "enterprise", START, null,
                new BigDecimal("750"), "study-D");
        SspResolver later = catalogue(new Release("A", "v2", true, "FIN-2", List.of(changed, YEAR)), V1);
        SspRequest replay = new SspRequest("C1", 0, "USD", INITIAL, null, accepted.basisId());
        assertThat(later.resolve("A", replay)).isEqualTo(accepted);
        Inputs current = new Inputs("v2", END, INITIAL.obligations());
        Original original = new Original(accepted.basisId(), INITIAL);
        SspRequest amendment = new SspRequest("C1", 1, "USD", current, original, null);
        SspBasis revised = later.resolve("A", amendment);
        assertThat(revised.originalBasisId()).isEqualTo(accepted.basisId());
        assertThat(revised.basisId()).isNotEqualTo(accepted.basisId());
        assertThat(revised.lines().getFirst().ssp()).isEqualByComparingTo("750.00");
        assertThat(revised.lines()).extracting(line -> line.version()).containsOnly("v2");
        assertThat(later.resolve("A", amendment)).isEqualTo(revised);
        SspRequest explicitSameCurrency = new SspRequest("C1", 1, "USD", current,
                new Original(accepted.basisId(), INITIAL, "USD"), null);
        assertThat(later.resolve("A", explicitSameCurrency)).isEqualTo(revised);
        hold(later, new SspRequest("C2", 1, "USD", current, original, null), "FINANCE_SSP_BASIS_MISMATCH");
        hold(later, new SspRequest("C1", 0, "USD", current, null, accepted.basisId()), "FINANCE_SSP_BASIS_MISMATCH");
    }

    @Test
    void multiObligationCurrencyChangeWithPartialNewCurrencyReturnsCurrencyChangeAndDriftedReleaseStaysMismatch() {
        SspBasis accepted = catalogue(V1).resolve("A", REQUEST);
        Entry partialEur = new Entry("license", "seat", "EUR", "enterprise", START, END,
                new BigDecimal("550.00"), "study-E");
        SspResolver withPartialEur = catalogue(new Release("A", "v1", true, "FIN-1", List.of(SEAT, YEAR, partialEur)));
        for (Original original : List.of(
                new Original(accepted.basisId(), INITIAL),
                new Original(accepted.basisId(), INITIAL, "USD"))) {
            hold(withPartialEur, new SspRequest("C1", 1, "EUR", INITIAL, original, null),
                    "FINANCE_SSP_CURRENCY_CHANGE");
        }
        // Historical release drift must fail fingerprint verification before classifying a currency change.
        SspResolver drifted = catalogue(new Release("A", "v1", true, "FIN-9", List.of(SEAT, YEAR)));
        hold(drifted, new SspRequest("C1", 1, "EUR", INITIAL,
                new Original(accepted.basisId(), INITIAL, "USD"), null), "FINANCE_SSP_BASIS_MISMATCH");
    }

    @Test
    void revisionWithoutOriginalIsInvalidBeforeAnyCatalogueLookup() {
        var request = new SspRequest("C1", 1, "USD", INITIAL, null, null);
        var error = assertThrows(BusinessException.class, () -> catalogue().resolve("A", request));
        assertThat(error.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(error.getErrorCode()).isEqualTo("SSP_INVALID_REVISION");
    }

    @Test
    void t29_tenantScopedPinsAndChangedHistoricalEvidenceFailClosed() {
        String pin = catalogue(V1).resolve("A", REQUEST).basisId();
        SspRequest replay = new SspRequest("C1", 0, "USD", INITIAL, null, pin);
        Release copy = new Release("B", "v1", true, "FIN-1", V1.entries());
        var error = assertThrows(BusinessException.class, () -> catalogue(copy).resolve("B", replay));
        assertThat(error.getErrorCode()).isEqualTo("FINANCE_SSP_BASIS_MISMATCH");
        hold(catalogue(new Release("A", "v1", true, "FIN-9", V1.entries())), replay,
                "FINANCE_SSP_BASIS_MISMATCH");
    }

    @Test
    void exactKeyAndInclusiveWindow_noGenericSegmentOrFxFallback() {
        SspResolver resolver = catalogue(V1);
        for (Obligation other : List.of(new Obligation("o1", "other", "seat", "enterprise"),
                new Obligation("o1", "license", "year", "enterprise"),
                new Obligation("o1", "license", "seat", null),
                new Obligation("o1", "support", "year", "enterprise"))) {
            hold(resolver, new SspRequest("C1", 0, "USD", new Inputs("v1", START, List.of(other)), null, null),
                    "FINANCE_SSP_MISSING");
        }
        hold(resolver, new SspRequest("C1", 0, "EUR", INITIAL, null, null), "FINANCE_SSP_MISSING");
        for (LocalDate date : List.of(START.minusDays(1), END.plusDays(1))) {
            hold(resolver, new SspRequest("C1", 0, "USD", new Inputs("v1", date, INITIAL.obligations()), null, null),
                    "FINANCE_SSP_MISSING");
        }
        assertThat(resolver.resolve("A", new SspRequest("C1", 0, "USD",
                new Inputs("v1", END, INITIAL.obligations()), null, null)).lines()).hasSize(2);
    }

    @Test
    void rejectsDuplicateObligationIdsAndInvalidFinanceAmounts() {
        Inputs duplicate = new Inputs("v1", START, List.of(LICENSE, LICENSE));
        var error = assertThrows(BusinessException.class, () -> catalogue(V1).resolve("A",
                new SspRequest("C1", 0, "USD", duplicate, null, null)));
        assertThat(error.getErrorCode()).isEqualTo("SSP_DUPLICATE_OBLIGATION");
        for (String amount : List.of("0", "-1", "12.001")) {
            assertThatThrownBy(() -> new Entry("license", "seat", "USD", null, START, END,
                    new BigDecimal(amount), "study-A")).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new Release("A", "v1", true, " ", List.of(SEAT)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static void hold(SspResolver resolver, SspRequest request, String code) {
        BusinessException error = assertThrows(BusinessException.class, () -> resolver.resolve("A", request));
        assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(error.getErrorCode()).isEqualTo(code);
    }
}
