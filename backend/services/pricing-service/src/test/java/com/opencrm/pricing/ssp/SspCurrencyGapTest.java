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
    void currencyChangingRevisionIsAFinanceBasisMismatch409() {
        // Both currencies exist for v1, so the hold is the pin mismatch and not a missing price.
        SspResolver resolver = catalogue(entry("USD", "600"), entry("EUR", "550"));
        SspBasis usd = resolver.resolve("A", request("USD"));
        SspRequest changed = new SspRequest("C1", 1, "EUR", INITIAL, new Original(usd.basisId(), INITIAL), null);
        var error = assertThrows(BusinessException.class, () -> resolver.resolve("A", changed));
        assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(error.getErrorCode()).isEqualTo("FINANCE_SSP_BASIS_MISMATCH");
        // Control: the same revision link in the original currency resolves.
        SspRequest same = new SspRequest("C1", 1, "USD", INITIAL, new Original(usd.basisId(), INITIAL), null);
        assertThat(resolver.resolve("A", same).originalBasisId()).isEqualTo(usd.basisId());
    }
}
