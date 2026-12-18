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

/** DRG-1061 unit gaps: non-USD minor units, invalid ISO catalogue currency, and the currency-change 409 pin. */
@Tag("unit")
class SspCurrencyGapTest {
    private static final LocalDate START = LocalDate.of(2026, 1, 1);
    private static final Obligation LICENSE = new Obligation("o1", "license", "seat", null);
    private static final Inputs INITIAL = new Inputs("v1", START, List.of(LICENSE));

    private static Entry entry(String currency, String ssp) {
        return new Entry("license", "seat", currency, null, START, null, new BigDecimal(ssp), "study-A");
    }

    private static SspResolver catalogue(Entry... entries) {
        return new SspResolver(new SspProperties(true,
                List.of(new Release("A", "v1", true, "FIN-1", List.of(entries)))));
    }

    private static SspRequest request(String currency) {
        return new SspRequest("C1", 0, currency, INITIAL, null, null);
    }

    @Test
    void jpyEntriesAreExactToZeroDecimalsAndResolveOnlyForJpy() {
        for (String amount : List.of("3023.5", "3023.01", "0", "-1")) {
            assertThatThrownBy(() -> entry("JPY", amount)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(entry("JPY", "3023").ssp().scale()).isZero();
        assertThat(entry("JPY", "3023.00").ssp().scale()).isZero();
        SspResolver resolver = catalogue(entry("JPY", "3023"));
        SspBasis basis = resolver.resolve("A", request("JPY"));
        assertThat(basis.currencyCode()).isEqualTo("JPY");
        assertThat(basis.lines().getFirst().ssp()).isEqualTo(new BigDecimal("3023"));
        assertThat(resolver.resolve("A", request("JPY"))).isEqualTo(basis);
        var error = assertThrows(BusinessException.class, () -> resolver.resolve("A", request("USD")));
        assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(error.getErrorCode()).isEqualTo("FINANCE_SSP_MISSING");
    }

    @Test
    void kwdEntriesAreExactToThreeDecimalsAndKeepTheirScale() {
        for (String amount : List.of("12.3456", "12.3451", "0.000")) {
            assertThatThrownBy(() -> entry("KWD", amount)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(entry("KWD", "12.346").ssp()).isEqualTo(new BigDecimal("12.346"));
        assertThat(entry("KWD", "12.3").ssp()).isEqualTo(new BigDecimal("12.300"));
        SspBasis basis = catalogue(entry("KWD", "12.3")).resolve("A", request("KWD"));
        assertThat(basis.lines().getFirst().ssp()).isEqualTo(new BigDecimal("12.300"));
    }

    @Test
    void invalidIsoOrPseudoCurrencyInTheCatalogueIsRejectedAtBinding() {
        for (String code : List.of("ZZZ", "usd", "US", "USDD", "XXX", "")) {
            assertThatThrownBy(() -> entry(code, "10")).as("currency %s", code)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> entry(null, "10")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void currencyChangingRevisionReturnsFinanceSspCurrencyChange409WhenBothCurrenciesExist() {
        // Both currencies exist for v1; a verified original pin in USD must classify the EUR revision as a currency change.
        SspResolver resolver = catalogue(entry("USD", "600"), entry("EUR", "550"));
        SspBasis usd = resolver.resolve("A", request("USD"));
        for (Original original : List.of(
                new Original(usd.basisId(), INITIAL),
                new Original(usd.basisId(), INITIAL, "USD"))) {
            SspRequest changed = new SspRequest("C1", 1, "EUR", INITIAL, original, null);
            var error = assertThrows(BusinessException.class, () -> resolver.resolve("A", changed));
            assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(error.getErrorCode()).isEqualTo("FINANCE_SSP_CURRENCY_CHANGE");
            assertThat(error.getMessage()).doesNotContain("600").doesNotContain("550");
            // Control: the same revision link in the original currency resolves.
            SspRequest same = new SspRequest("C1", 1, "USD", INITIAL, original, null);
            assertThat(resolver.resolve("A", same).originalBasisId()).isEqualTo(usd.basisId());
        }
    }

    @Test
    void currencyChangingRevisionReturnsFinanceSspCurrencyChange409WhenNewCurrencyIsAbsentFromOriginalRelease() {
        SspResolver withV2Eur = new SspResolver(new SspProperties(true, List.of(
                new Release("A", "v1", true, "FIN-1", List.of(entry("USD", "600"))),
                new Release("A", "v2", true, "FIN-2", List.of(entry("EUR", "550"))))));
        SspResolver onlyUsd = catalogue(entry("USD", "600"));
        SspBasis usd = withV2Eur.resolve("A", request("USD"));
        Inputs v2Inputs = new Inputs("v2", START, List.of(LICENSE));
        for (Original original : List.of(
                new Original(usd.basisId(), INITIAL),
                new Original(usd.basisId(), INITIAL, "USD"))) {
            for (SspRequest changed : List.of(
                    new SspRequest("C1", 1, "EUR", v2Inputs, original, null),
                    new SspRequest("C1", 1, "EUR", INITIAL, original, null))) {
                SspResolver resolver = changed.inputs().version().equals("v2") ? withV2Eur : onlyUsd;
                var error = assertThrows(BusinessException.class, () -> resolver.resolve("A", changed));
                assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(error.getErrorCode()).isEqualTo("FINANCE_SSP_CURRENCY_CHANGE");
                assertThat(error.getMessage()).doesNotContain("600").doesNotContain("550");
            }
        }
    }

    @Test
    void tamperedPinWrongContractOrWrongExplicitOriginalCurrencyNeverClassifiesAsCurrencyChange() {
        SspResolver both = catalogue(entry("USD", "600"), entry("EUR", "550"));
        SspBasis usd = both.resolve("A", request("USD"));
        String tampered = (usd.basisId().startsWith("0") ? "1" : "0") + usd.basisId().substring(1);

        // Tampered pin with both currencies present -> BASIS_MISMATCH for both legacy and explicit original currency.
        for (Original original : List.of(
                new Original(tampered, INITIAL),
                new Original(tampered, INITIAL, "USD"),
                new Original(usd.basisId(), INITIAL, "EUR"))) {
            var error = assertThrows(BusinessException.class, () -> both.resolve("A",
                    new SspRequest("C1", 1, "EUR", INITIAL, original, null)));
            assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(error.getErrorCode()).isEqualTo("FINANCE_SSP_BASIS_MISMATCH");
        }

        // Wrong contractId -> BASIS_MISMATCH, never CURRENCY_CHANGE.
        for (Original original : List.of(
                new Original(usd.basisId(), INITIAL),
                new Original(usd.basisId(), INITIAL, "USD"))) {
            var error = assertThrows(BusinessException.class, () -> both.resolve("A",
                    new SspRequest("C2", 1, "EUR", INITIAL, original, null)));
            assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(error.getErrorCode()).isEqualTo("FINANCE_SSP_BASIS_MISMATCH");
        }

        // New currency absent from original release with tampered pin: explicit USD fails mismatch, legacy fails missing.
        SspResolver onlyUsd = catalogue(entry("USD", "600"));
        var explicitTampered = assertThrows(BusinessException.class, () -> onlyUsd.resolve("A",
                new SspRequest("C1", 1, "EUR", INITIAL, new Original(tampered, INITIAL, "USD"), null)));
        assertThat(explicitTampered.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(explicitTampered.getErrorCode()).isEqualTo("FINANCE_SSP_BASIS_MISMATCH");

        var legacyTampered = assertThrows(BusinessException.class, () -> onlyUsd.resolve("A",
                new SspRequest("C1", 1, "EUR", INITIAL, new Original(tampered, INITIAL), null)));
        assertThat(legacyTampered.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(legacyTampered.getErrorCode()).isEqualTo("FINANCE_SSP_MISSING");
    }

    @Test
    void currencyProbeIsStrictlyTenantAndApprovedReleaseScoped() {
        Release tenantAV1 = new Release("A", "v1", true, "FIN-1", List.of(entry("USD", "600"), entry("EUR", "550")));
        Release tenantBV1 = new Release("B", "v1", true, "FIN-1", List.of(entry("USD", "600"), entry("EUR", "550")));
        SspResolver multiTenant = new SspResolver(new SspProperties(true, List.of(tenantAV1, tenantBV1)));
        SspBasis tenantAUsd = multiTenant.resolve("A", request("USD"));

        // Tenant B cannot classify Tenant A's basisId as a currency change even with identical catalogue rows.
        for (Original original : List.of(
                new Original(tenantAUsd.basisId(), INITIAL),
                new Original(tenantAUsd.basisId(), INITIAL, "USD"))) {
            var error = assertThrows(BusinessException.class, () -> multiTenant.resolve("B",
                    new SspRequest("C1", 1, "EUR", INITIAL, original, null)));
            assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(error.getErrorCode()).isEqualTo("FINANCE_SSP_BASIS_MISMATCH");
        }

        // Tenant B without v1 gets FINANCE_SSP_MISSING and never probes Tenant A's release.
        SspResolver tenantAOnly = new SspResolver(new SspProperties(true, List.of(tenantAV1)));
        for (Original original : List.of(
                new Original(tenantAUsd.basisId(), INITIAL),
                new Original(tenantAUsd.basisId(), INITIAL, "USD"))) {
            var error = assertThrows(BusinessException.class, () -> tenantAOnly.resolve("B",
                    new SspRequest("C1", 1, "EUR", INITIAL, original, null)));
            assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(error.getErrorCode()).isEqualTo("FINANCE_SSP_MISSING");
        }

        // Unapproved release is never probed; other approved release versions (v2) are never probed for v1 inputs.
        SspResolver unapprovedAndV2Only = new SspResolver(new SspProperties(true, List.of(
                new Release("A", "v1", false, null, List.of(entry("USD", "600"))),
                new Release("A", "v2", true, "FIN-1", List.of(entry("USD", "600"))))));
        for (Original original : List.of(
                new Original(tenantAUsd.basisId(), INITIAL),
                new Original(tenantAUsd.basisId(), INITIAL, "USD"))) {
            var error = assertThrows(BusinessException.class, () -> unapprovedAndV2Only.resolve("A",
                    new SspRequest("C1", 1, "EUR", INITIAL, original, null)));
            assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(error.getErrorCode()).isEqualTo("FINANCE_SSP_MISSING");
        }
    }

    @Test
    void ambiguousOriginalEvidenceAndDuplicateOriginalObligationsPreserveExactErrorCodes() {
        SspBasis usd = catalogue(entry("USD", "600")).resolve("A", request("USD"));
        Entry duplicateUsd = new Entry("license", "seat", "USD", null, START, START, new BigDecimal("600"), "study-B");
        Entry duplicateEur = new Entry("license", "seat", "EUR", null, START, START, new BigDecimal("550"), "study-C");

        // Ambiguous original USD release/entries fail FINANCE_SSP_AMBIGUOUS, never CURRENCY_CHANGE.
        SspResolver ambiguousUsd = catalogue(entry("USD", "600"), duplicateUsd, entry("EUR", "550"));
        var ambigExplicit = assertThrows(BusinessException.class, () -> ambiguousUsd.resolve("A",
                new SspRequest("C1", 1, "EUR", INITIAL, new Original(usd.basisId(), INITIAL, "USD"), null)));
        assertThat(ambigExplicit.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ambigExplicit.getErrorCode()).isEqualTo("FINANCE_SSP_AMBIGUOUS");

        // Ambiguous current currency with an unverified pin preserves FINANCE_SSP_AMBIGUOUS.
        SspResolver ambiguousEur = catalogue(entry("USD", "600"), entry("EUR", "550"), duplicateEur);
        String tampered = "0".repeat(64);
        var ambigLegacy = assertThrows(BusinessException.class, () -> ambiguousEur.resolve("A",
                new SspRequest("C1", 1, "EUR", INITIAL, new Original(tampered, INITIAL), null)));
        assertThat(ambigLegacy.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ambigLegacy.getErrorCode()).isEqualTo("FINANCE_SSP_AMBIGUOUS");

        // Duplicate obligation IDs in original inputs still fail 422 SSP_DUPLICATE_OBLIGATION.
        Inputs duplicateInputs = new Inputs("v1", START, List.of(LICENSE, LICENSE));
        var dupError = assertThrows(BusinessException.class, () -> catalogue(entry("USD", "600")).resolve("A",
                new SspRequest("C1", 1, "EUR", INITIAL, new Original(usd.basisId(), duplicateInputs), null)));
        assertThat(dupError.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(dupError.getErrorCode()).isEqualTo("SSP_DUPLICATE_OBLIGATION");
    }
}
