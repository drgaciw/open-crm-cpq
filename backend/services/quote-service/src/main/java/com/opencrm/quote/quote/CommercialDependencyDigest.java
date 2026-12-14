package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.JsonNode;
import com.opencrm.quote.client.PricingExecuteView;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.ramp.QuoteRampStep;
import com.opencrm.quote.ramp.RampScheduleViews;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * DRG-996 (A3) / DRG-1025: deterministic server-computed SHA-256 digest over a quote's canonical
 * commercial dependencies (header commercial fields, active lines, quantities, unit/net prices,
 * currency, ramp steps, and agreement/price-book/policy versions).
 *
 * <p>Uses unambiguous length-prefixed framing so field boundaries cannot collide.
 * Presentation-only fields ({@code name}, {@code description}, {@code notes}, {@code groupName},
 * {@code validUntil}) are deliberately excluded so metadata-only edits do not invalidate pricing
 * or prior approvals.
 */
public final class CommercialDependencyDigest {

    private static final String SCHEMA_TAG = "quote-commercial-digest-v1";

    private CommercialDependencyDigest() {
    }

    public static String compute(Quote quote, List<QuoteLineItem> lineItems) {
        return compute(quote, lineItems, null, null, null);
    }

    public static String compute(Quote quote, List<QuoteLineItem> lineItems, PricingExecuteView pricingData) {
        JsonNode waterfall = pricingData == null ? null : pricingData.getWaterfall();
        String policyVersion = extractVersion(waterfall, "policyVersion");
        String priceBookVersion = extractVersion(waterfall, "priceBookVersion");
        String agreementVersion = extractVersion(waterfall, "agreementVersion");
        return compute(quote, lineItems, agreementVersion, priceBookVersion, policyVersion);
    }

    public static String compute(
            Quote quote,
            List<QuoteLineItem> lineItems,
            String agreementVersion,
            String priceBookVersion,
            String policyVersion) {
        Objects.requireNonNull(quote, "quote");
        StringBuilder canonical = new StringBuilder(256);
        appendField(canonical, "schema", SCHEMA_TAG);
        if (quote.getPoolVersion() != null) {
            appendField(canonical, "poolVersion", quote.getPoolVersion());
            appendField(canonical, "poolInputHash", quote.getPoolInputHash());
        }
        appendField(canonical, "currency", quote.getCurrency());
        appendField(canonical, "region", quote.getRegion());
        appendField(canonical, "durationInMonths", String.valueOf(quote.getDurationInMonths()));
        appendField(canonical, "startDate", quote.getStartDate() == null ? null : quote.getStartDate().toString());
        appendField(canonical, "endDate", quote.getEndDate() == null ? null : quote.getEndDate().toString());
        appendField(canonical, "subscriptionType", quote.getSubscriptionType());
        appendField(canonical, "dealType", quote.getDealType() == null ? null : quote.getDealType().name());
        appendField(canonical, "targetSubscriptionNumber", quote.getTargetSubscriptionNumber());
        appendField(canonical, "observedRevision", quote.getObservedRevision() == null ? null : quote.getObservedRevision().toString());
        appendField(canonical, "subscriptionEffectiveDate",
                quote.getSubscriptionEffectiveDate() == null ? null : quote.getSubscriptionEffectiveDate().toString());
        appendField(canonical, "priceGuaranteeEndDate",
                quote.getPriceGuaranteeEndDate() == null ? null : quote.getPriceGuaranteeEndDate().toString());
        appendField(canonical, "agreementVersion", agreementVersion);
        appendField(canonical, "priceBookVersion", priceBookVersion);
        appendField(canonical, "policyVersion", policyVersion);

        List<QuoteLineItem> sortedLines = (lineItems == null ? List.<QuoteLineItem>of() : lineItems).stream()
                .filter(Objects::nonNull)
                .filter(line -> !line.isDeleted())
                .sorted(Comparator
                        .comparingInt((QuoteLineItem quoteLineItem) -> quoteLineItem.getSortOrder())
                        .thenComparing(line -> line.getLineNumber() == null ? Integer.MAX_VALUE : line.getLineNumber())
                        .thenComparing(line -> Objects.toString(line.getProductExternalId(), ""))
                        .thenComparing(line -> line.getId() == null ? Long.MAX_VALUE : line.getId()))
                .toList();

        appendField(canonical, "lineCount", String.valueOf(sortedLines.size()));
        for (QuoteLineItem line : sortedLines) {
            appendField(canonical, "productExternalId", line.getProductExternalId());
            appendField(canonical, "lineItemType", line.getLineItemType());
            appendField(canonical, "quantity", String.valueOf(line.getQuantity()));
            appendField(canonical, "unitOfMeasure", line.getUnitOfMeasure());
            appendField(canonical, "listPrice", normalizedDecimal(line.getListPrice()));
            appendField(canonical, "unitPrice", normalizedDecimal(line.getUnitPrice()));
            appendField(canonical, "discountRate", normalizedDecimal(line.getDiscountRate()));
            appendField(canonical, "discountAmount", normalizedDecimal(line.getDiscountAmount()));
            appendField(canonical, "netPrice", normalizedDecimal(line.getNetPrice()));
            appendField(canonical, "extendedAmount", normalizedDecimal(line.getExtendedAmount()));
            appendField(canonical, "billingFrequency", line.getBillingFrequency());
            appendField(canonical, "configurationHash", line.getConfigurationHash());
            appendField(canonical, "sourceSubscriptionLineUuid", line.getSourceSubscriptionLineUuid());
            appendField(canonical, "hybridMigrationJson", line.getHybridMigrationJson());
            appendField(canonical, "initialProrationJson", line.getInitialProrationJson());

            List<QuoteRampStep> steps = RampScheduleViews.activeSteps(line);
            appendField(canonical, "stepCount", String.valueOf(steps.size()));
            for (QuoteRampStep step : steps) {
                appendField(canonical, "stepSequence", String.valueOf(step.getSequence()));
                appendField(canonical, "stepStartMonth", String.valueOf(step.getStartMonth()));
                appendField(canonical, "stepMonths", String.valueOf(step.getMonths()));
                appendField(canonical, "stepQuantity", String.valueOf(step.getQuantity()));
                appendField(canonical, "stepPriceBasis", step.getPriceBasis());
                appendField(canonical, "stepUnitPrice", normalizedDecimal(step.getUnitPrice()));
                appendField(canonical, "stepDiscountFraction", normalizedDecimal(step.getDiscountFraction()));
            }
        }
        return sha256Hex(canonical.toString());
    }

    private static String extractVersion(JsonNode waterfall, String fieldName) {
        if (waterfall != null && waterfall.isObject()) {
            JsonNode direct = waterfall.get(fieldName);
            if (direct != null && !direct.isNull() && !direct.asText().isBlank()) {
                return direct.asText().trim();
            }
        }
        return null;
    }

    private static String normalizedDecimal(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.signum() == 0 ? "0" : stripped.toPlainString();
    }

    private static void appendField(StringBuilder out, String key, String value) {
        out.append(key.length()).append(':').append(key).append('=');
        if (value == null) {
            out.append("null;");
        } else {
            out.append(value.length()).append(':').append(value).append(';');
        }
    }

    private static String sha256Hex(String payload) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 MessageDigest is unavailable", ex);
        }
    }
}
