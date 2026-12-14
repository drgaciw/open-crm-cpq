package com.opencrm.pricing.waterfall;

/**
 * Reads server waterfall attribution from a priced line.
 *
 * <p>The compiler writes {@code policyVersion}, {@code policyRule}, and {@code policySkipReason}
 * after request {@code policy*} metadata is stripped. Client aliases ({@code revision},
 * {@code reason}) are not read.
 */
public final class WaterfallAttribution {

    private WaterfallAttribution() {
    }

    public static String revision(PricingLineResult line) {
        return scalar(line, "policyVersion");
    }

    public static String reason(PricingLineResult line) {
        if (line == null) {
            return null;
        }
        if (line.getExplanationCodes() != null) {
            for (String code : line.getExplanationCodes()) {
                String text = blankToNull(code);
                if (text != null) {
                    return text;
                }
            }
        }
        String rule = scalar(line, "policyRule");
        if (rule != null) {
            return rule;
        }
        return scalar(line, "policySkipReason");
    }

    private static String scalar(PricingLineResult line, String key) {
        if (line == null || line.getMetadata() == null) {
            return null;
        }
        Object value = line.getMetadata().get(key);
        if (!(value instanceof String || value instanceof Number)) {
            return null;
        }
        return blankToNull(value.toString());
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
