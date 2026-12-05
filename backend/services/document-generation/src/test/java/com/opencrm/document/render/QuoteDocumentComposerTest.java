package com.opencrm.document.render;

import static com.opencrm.document.render.RenderFixtures.clauses;
import static com.opencrm.document.render.RenderFixtures.snapshot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.document.dto.QuoteVersionSnapshot;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class QuoteDocumentComposerTest {
    private final QuoteDocumentComposer composer = new QuoteDocumentComposer();

    /** CLDR uses no-break (U+00A0) and narrow no-break (U+202F) spaces; compare them as plain spaces. */
    private static String plain(String value) {
        return value.replace((char) 0xA0, ' ').replace((char) 0x202F, ' ');
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "en-US|EUR|€1,234.50|March 5, 2026|Quote",
            "en-GB|GBP|£1,234.50|5 March 2026|Quote",
            "de-DE|EUR|1.234,50 €|5. März 2026|Angebot",
            "fr-FR|EUR|1 234,50 €|5 mars 2026|Devis",
            "es-ES|EUR|1.234,50 €|5 de marzo de 2026|Presupuesto"})
    void currencyAndDatesFollowLocale(String locale, String currency, String total, String date, String title) {
        QuoteDocumentModel model = composer.compose(3, locale, snapshot(currency, "Licence"), clauses("Body"));

        assertThat(plain(model.total().value())).isEqualTo(total);
        assertThat(plain(model.header().get(3).value())).isEqualTo(date);
        assertThat(model.title()).isEqualTo(title);
    }

    @Test
    void amountsAreNeverRoundedAndFollowTheCurrencyMinorUnit() {
        QuoteVersionSnapshot yen = new QuoteVersionSnapshot("Q", "C", "JPY", LocalDate.of(2026, 1, 1), null,
                List.of(new QuoteVersionSnapshot.Line("Seat", BigDecimal.ONE, new BigDecimal("0.0125"),
                        new BigDecimal("1500"))), new BigDecimal("1500.00"));

        QuoteDocumentModel model = composer.compose(1, "en-US", yen, List.of());

        assertThat(model.rows().get(0).get(2)).isEqualTo("¥0.0125");
        assertThat(model.total().value()).isEqualTo("¥1,500");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ja-JP", "de", "xx-XX", "en_US", "", "en-US-u-nu-thai", "../en-US"})
    void unsupportedLocaleIsRejected(String locale) {
        assertThatThrownBy(() -> composer.compose(1, locale, snapshot("EUR", "x"), List.of()))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("UNSUPPORTED_LOCALE"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ZZZ", "XXX"})
    void unknownCurrencyIsRejected(String currency) {
        assertThatThrownBy(() -> composer.compose(1, "en-US", snapshot(currency, "x"), List.of()))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("UNSUPPORTED_CURRENCY"));
    }

    @Test
    void charactersThatXmlCannotCarryAreRejected() {
        assertThatThrownBy(() -> composer.compose(1, "en-US", snapshot("EUR", "bad\u0000value"), List.of()))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("UNRENDERABLE_TEXT"));
    }
}
