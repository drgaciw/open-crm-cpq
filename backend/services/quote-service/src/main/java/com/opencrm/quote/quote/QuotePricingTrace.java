package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.opencrm.quote.client.PricingExecuteView;
import com.opencrm.quote.client.PricingLineResultView;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.ramp.RampPricingSnapshot;
import com.opencrm.quote.ramp.RampScheduleViews;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Maps a quote line onto the pricing request and reads server waterfall attribution back.
 *
 * <p>Revision and reason come from the compiler contract ({@code policyVersion}, explanation
 * codes, {@code policyRule}, {@code policySkipReason}). Client aliases such as {@code revision}
 * or {@code reason} in metadata are ignored. Outbound metadata never carries {@code policy*} keys.
 */
public final class QuotePricingTrace {

    private QuotePricingTrace() {
    }

    /**
     * Type the pricing engine matches. An ordinary flat line with a blank line type uses the
     * catalog product type so named seats reach the engine. Explicit types, schedules, and
     * subscription continuations keep the stored line type.
     */
    public static String lineType(QuoteLineItem item) {
        if (item == null) {
            return null;
        }
        String lineType = blankToNull(item.getLineItemType());
        if (lineType != null || keepsStoredLineType(item)) {
            return lineType;
        }
        return blankToNull(item.getProductType());
    }

    public static void putListPrice(Map<String, Object> line, QuoteLineItem item) {
        if (item.getListPrice() != null) {
            line.put("listPriceOverride", item.getListPrice());
        }
    }

    /** Drops spoofable policy keys. Other metadata (hybrid migration) is unchanged. */
    public static Map<String, Object> outboundMetadata(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return metadata;
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        metadata.forEach((key, value) -> {
            if (key != null && !key.startsWith("policy")) {
                copy.put(key, value);
            }
        });
        return copy.isEmpty() ? null : copy;
    }

    public static String revision(PricingLineResultView line) {
        return scalar(line, "policyVersion");
    }

    public static String reason(PricingLineResultView line) {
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

    /** Adds server attribution to a line snapshot. No-op when the result carries none. */
    public static void stampLine(Map<String, Object> snapshot, PricingLineResultView line) {
        String revision = revision(line);
        String reason = reason(line);
        if (revision == null && reason == null) {
            return;
        }
        if (revision != null) {
            snapshot.put("revision", revision);
        }
        if (reason != null) {
            snapshot.put("reason", reason);
        }
        if (line.getUnitPrice() != null) {
            snapshot.put("unitPrice", line.getUnitPrice());
        }
        if (line.getFinalPrice() != null) {
            snapshot.put("extendedAmount", line.getFinalPrice());
        }
    }

    /**
     * Copies the compiler revision and reason onto the quote waterfall when that object does
     * not already carry them. Returns the node to persist. A single agreeing value is used;
     * disagreeing lines stay on the line snapshots only.
     */
    public static JsonNode quoteWaterfall(ObjectMapper mapper, PricingExecuteView pricing) {
        if (pricing == null) {
            return null;
        }
        JsonNode waterfall = pricing.getWaterfall();
        String revision = shared(pricing.getLineResults(), true);
        String reason = shared(pricing.getLineResults(), false);
        if (waterfall instanceof ObjectNode object) {
            if (revision != null && !present(object.get("policyVersion"))) {
                object.put("policyVersion", revision);
            }
            if (reason != null && !present(object.get("reason"))) {
                object.put("reason", reason);
            }
            return object;
        }
        if ((waterfall == null || waterfall.isNull() || waterfall.isMissingNode())
                && (revision != null || reason != null)) {
            ObjectNode created = mapper.createObjectNode();
            if (revision != null) {
                created.put("policyVersion", revision);
            }
            if (reason != null) {
                created.put("reason", reason);
            }
            return created;
        }
        return waterfall;
    }

    public static String storedRevision(QuoteLineItem line) {
        return stored(line, "revision");
    }

    public static String storedReason(QuoteLineItem line) {
        return stored(line, "reason");
    }

    private static boolean keepsStoredLineType(QuoteLineItem item) {
        return (item.getQuote() != null && item.getQuote().getTargetSubscriptionNumber() != null)
                || RampScheduleViews.hasSteps(item)
                || item.getInitialProrationJson() != null;
    }

    private static String shared(List<PricingLineResultView> lines, boolean revision) {
        if (lines == null) {
            return null;
        }
        String found = null;
        for (PricingLineResultView line : lines) {
            String value = revision ? revision(line) : reason(line);
            if (value == null) {
                continue;
            }
            if (found == null) {
                found = value;
            } else if (!found.equals(value)) {
                return null;
            }
        }
        return found;
    }

    private static String scalar(PricingLineResultView line, String key) {
        if (line == null || line.getMetadata() == null) {
            return null;
        }
        Object value = line.getMetadata().get(key);
        if (!(value instanceof String || value instanceof Number)) {
            return null;
        }
        return blankToNull(value.toString());
    }

    private static String stored(QuoteLineItem line, String field) {
        if (line == null || line.getPricingWaterfallJson() == null || line.getPricingWaterfallJson().isBlank()) {
            return null;
        }
        JsonNode node = RampPricingSnapshot.read(line.getPricingWaterfallJson()).get(field);
        if (node == null || node.isNull() || node.isContainerNode()) {
            return null;
        }
        return blankToNull(node.asText());
    }

    private static boolean present(JsonNode node) {
        return node != null && !node.isNull() && !node.asText().isBlank();
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
