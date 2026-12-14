package com.opencrm.document.render;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.document.dto.QuoteVersionSnapshot;
import com.opencrm.document.dto.SelectedClauseDto;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Builds the localised text of a quote document. The layout is fixed and built in; template-driven layouts belong to
 * DRG-454. Every value is data: nothing is parsed or evaluated.
 */
@Component
public class QuoteDocumentComposer {

    /** Locales with translated labels. Adding one needs its language below and glyphs in the PDF font. */
    private static final Set<String> LOCALES = Set.of(
            "en-US", "en-GB", "de-DE", "de-AT", "de-CH", "fr-FR", "fr-CH", "es-ES");

    private record Labels(String quote, String number, String version, String customer, String issued,
            String validUntil, String description, String quantity, String unitPrice, String amount, String total) {
    }

    private static final Map<String, Labels> LABELS = Map.of(
            "en", new Labels("Quote", "Quote number", "Version", "Customer", "Issue date", "Valid until",
                    "Description", "Quantity", "Unit price", "Amount", "Total"),
            "de", new Labels("Angebot", "Angebotsnummer", "Version", "Kunde", "Ausstellungsdatum", "Gültig bis",
                    "Beschreibung", "Menge", "Einzelpreis", "Betrag", "Gesamt"),
            "fr", new Labels("Devis", "Numéro de devis", "Version", "Client", "Date d’émission",
                    "Valable jusqu’au", "Description", "Quantité", "Prix unitaire", "Montant", "Total"),
            "es", new Labels("Presupuesto", "Número de presupuesto", "Versión", "Cliente",
                    "Fecha de emisión", "Válido hasta", "Descripción", "Cantidad", "Precio unitario",
                    "Importe", "Total"));

    public QuoteDocumentModel compose(int quoteVersion, String localeTag, QuoteVersionSnapshot quote,
            List<SelectedClauseDto> clauses) {
        if (localeTag == null || !LOCALES.contains(localeTag)) {
            throw rejected("Unsupported locale; supported: " + new TreeSet<>(LOCALES), "UNSUPPORTED_LOCALE");
        }
        Locale locale = Locale.forLanguageTag(localeTag);
        Labels labels = LABELS.get(locale.getLanguage());
        Currency currency = currency(quote.currency());
        DateTimeFormatter dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale);

        List<QuoteDocumentModel.Field> header = new ArrayList<>();
        header.add(field(labels.number(), quote.quoteNumber()));
        header.add(field(labels.version(), Integer.toString(quoteVersion)));
        header.add(field(labels.customer(), quote.customerName()));
        header.add(field(labels.issued(), dates.format(quote.issueDate())));
        if (quote.validUntil() != null) {
            header.add(field(labels.validUntil(), dates.format(quote.validUntil())));
        }
        List<List<String>> rows = quote.lines().stream().map(line -> List.of(
                text(line.description()),
                number(locale, line.quantity()),
                money(locale, currency, line.unitPrice()),
                money(locale, currency, line.amount()))).toList();
        return new QuoteDocumentModel(localeTag, labels.quote(), List.copyOf(header),
                List.of(labels.description(), labels.quantity(), labels.unitPrice(), labels.amount()), rows,
                field(labels.total(), money(locale, currency, quote.total())),
                clauses.stream().map(c -> new QuoteDocumentModel.Section(text(c.title()), text(c.bodyContent())))
                        .toList());
    }

    private static Currency currency(String code) {
        try {
            Currency currency = Currency.getInstance(code);
            if (currency.getDefaultFractionDigits() >= 0) {
                return currency;
            }
        } catch (IllegalArgumentException e) {
            // An unknown code is reported below, like a code without a minor unit.
        }
        throw rejected("Unsupported currency", "UNSUPPORTED_CURRENCY");
    }

    /** Shows at least the currency's minor unit and every significant decimal supplied: money is never rounded. */
    private static String money(Locale locale, Currency currency, BigDecimal amount) {
        NumberFormat format = NumberFormat.getCurrencyInstance(locale);
        format.setCurrency(currency);
        int minor = currency.getDefaultFractionDigits();
        format.setMaximumFractionDigits(Math.max(minor, amount.stripTrailingZeros().scale()));
        format.setMinimumFractionDigits(minor);
        return format.format(amount);
    }

    private static String number(Locale locale, BigDecimal value) {
        NumberFormat format = NumberFormat.getNumberInstance(locale);
        format.setMaximumFractionDigits(Math.max(0, value.stripTrailingZeros().scale()));
        return format.format(value);
    }

    private static QuoteDocumentModel.Field field(String label, String value) {
        return new QuoteDocumentModel.Field(label, text(value));
    }

    /** Normalises line breaks and rejects characters that XML 1.0 (and so both formats) cannot carry. */
    private static String text(String value) {
        String normalised = value.replace("\r\n", "\n").replace('\r', '\n').replace('\t', ' ');
        boolean illegal = normalised.codePoints().anyMatch(c -> c != '\n'
                && (Character.isISOControl(c) || (c >= 0xD800 && c <= 0xDFFF) || c == 0xFFFE || c == 0xFFFF));
        if (illegal) {
            throw rejected("Text contains control or invalid characters", "UNRENDERABLE_TEXT");
        }
        return normalised;
    }

    private static BusinessException rejected(String message, String code) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, code);
    }
}
