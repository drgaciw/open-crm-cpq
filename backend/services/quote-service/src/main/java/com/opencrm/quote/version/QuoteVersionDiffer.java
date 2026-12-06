package com.opencrm.quote.version;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * DRG-450 / BC-05-04. Line-level diff of two snapshots of the same quote. Lines are matched on the stable line number
 * (DRG-448), or on the line's own uuid for a row written before line numbers existed. Amounts are compared by value,
 * so {@code 10.00} and {@code 10.0000} are equal.
 */
final class QuoteVersionDiffer {

    private static final Map<String, Function<QuoteSnapshot, Object>> HEADER = new LinkedHashMap<>();
    private static final Map<String, Function<QuoteSnapshot.Line, Object>> LINE = new LinkedHashMap<>();

    static {
        HEADER.put("name", QuoteSnapshot::name);
        HEADER.put("description", QuoteSnapshot::description);
        HEADER.put("customerExternalId", QuoteSnapshot::customerExternalId);
        HEADER.put("dealExternalId", QuoteSnapshot::dealExternalId);
        HEADER.put("status", QuoteSnapshot::status);
        HEADER.put("dealType", QuoteSnapshot::dealType);
        HEADER.put("subscriptionType", QuoteSnapshot::subscriptionType);
        HEADER.put("currency", QuoteSnapshot::currency);
        HEADER.put("region", QuoteSnapshot::region);
        HEADER.put("durationInMonths", QuoteSnapshot::durationInMonths);
        HEADER.put("startDate", QuoteSnapshot::startDate);
        HEADER.put("endDate", QuoteSnapshot::endDate);
        HEADER.put("validUntil", QuoteSnapshot::validUntil);
        HEADER.put("targetSubscriptionNumber", QuoteSnapshot::targetSubscriptionNumber);
        HEADER.put("subscriptionEffectiveDate", QuoteSnapshot::subscriptionEffectiveDate);
        HEADER.put("subtotal", QuoteSnapshot::subtotal);
        HEADER.put("totalDiscount", QuoteSnapshot::totalDiscount);
        HEADER.put("totalTax", QuoteSnapshot::totalTax);
        HEADER.put("totalAmount", QuoteSnapshot::totalAmount);
        HEADER.put("arr", QuoteSnapshot::arr);
        HEADER.put("tcv", QuoteSnapshot::tcv);
        HEADER.put("acv", QuoteSnapshot::acv);
        HEADER.put("exitArr", QuoteSnapshot::exitArr);
        HEADER.put("approvalState", QuoteSnapshot::approvalState);
        HEADER.put("approvalTier", QuoteSnapshot::approvalTier);
        HEADER.put("notes", QuoteSnapshot::notes);

        LINE.put("productExternalId", QuoteSnapshot.Line::productExternalId);
        LINE.put("productName", QuoteSnapshot.Line::productName);
        LINE.put("productType", QuoteSnapshot.Line::productType);
        LINE.put("lineItemType", QuoteSnapshot.Line::lineItemType);
        LINE.put("quantity", QuoteSnapshot.Line::quantity);
        LINE.put("unitOfMeasure", QuoteSnapshot.Line::unitOfMeasure);
        LINE.put("listPrice", QuoteSnapshot.Line::listPrice);
        LINE.put("unitPrice", QuoteSnapshot.Line::unitPrice);
        LINE.put("discountRate", QuoteSnapshot.Line::discountRate);
        LINE.put("discountAmount", QuoteSnapshot.Line::discountAmount);
        LINE.put("netPrice", QuoteSnapshot.Line::netPrice);
        LINE.put("extendedAmount", QuoteSnapshot.Line::extendedAmount);
        LINE.put("marginFraction", QuoteSnapshot.Line::marginFraction);
        LINE.put("billingFrequency", QuoteSnapshot.Line::billingFrequency);
        LINE.put("sortOrder", QuoteSnapshot.Line::sortOrder);
        LINE.put("configurationHash", QuoteSnapshot.Line::configurationHash);
        LINE.put("groupName", QuoteSnapshot.Line::groupName);
        LINE.put("notes", QuoteSnapshot.Line::notes);
        LINE.put("rampSteps", QuoteSnapshot.Line::rampSteps);
    }

    private QuoteVersionDiffer() {
    }

    static QuoteVersionDiff diff(Long quoteId, int from, int to, QuoteSnapshot before, QuoteSnapshot after) {
        Map<String, QuoteSnapshot.Line> old = byKey(before);
        Map<String, QuoteSnapshot.Line> now = byKey(after);
        List<QuoteVersionDiff.LineDiff> lines = new ArrayList<>();
        int unchanged = 0;
        for (Map.Entry<String, QuoteSnapshot.Line> entry : old.entrySet()) {
            QuoteSnapshot.Line left = entry.getValue();
            QuoteSnapshot.Line right = now.get(entry.getKey());
            if (right == null) {
                lines.add(new QuoteVersionDiff.LineDiff(QuoteVersionDiff.Change.REMOVED, left.lineNumber(), left,
                        null, List.of()));
                continue;
            }
            List<QuoteVersionDiff.FieldChange> changes = changes(LINE, left, right);
            if (changes.isEmpty()) {
                unchanged++;
            } else {
                lines.add(new QuoteVersionDiff.LineDiff(QuoteVersionDiff.Change.CHANGED, right.lineNumber(), left,
                        right, changes));
            }
        }
        now.forEach((key, right) -> {
            if (!old.containsKey(key)) {
                lines.add(new QuoteVersionDiff.LineDiff(QuoteVersionDiff.Change.ADDED, right.lineNumber(), null,
                        right, List.of()));
            }
        });
        lines.sort(Comparator.comparing(QuoteVersionDiff.LineDiff::lineNumber,
                Comparator.nullsLast(Comparator.naturalOrder())));
        return new QuoteVersionDiff(quoteId, from, to, changes(HEADER, before, after), lines, unchanged);
    }

    private static Map<String, QuoteSnapshot.Line> byKey(QuoteSnapshot snapshot) {
        Map<String, QuoteSnapshot.Line> lines = new LinkedHashMap<>();
        for (QuoteSnapshot.Line line : snapshot.lines()) {
            lines.put(line.lineNumber() != null ? "n:" + line.lineNumber() : "u:" + line.lineItemUuid(), line);
        }
        return lines;
    }

    private static <T> List<QuoteVersionDiff.FieldChange> changes(Map<String, Function<T, Object>> fields,
                                                                  T before, T after) {
        List<QuoteVersionDiff.FieldChange> changes = new ArrayList<>();
        fields.forEach((name, read) -> {
            Object left = read.apply(before);
            Object right = read.apply(after);
            if (!Objects.equals(comparable(left), comparable(right))) {
                changes.add(new QuoteVersionDiff.FieldChange(name, left, right));
            }
        });
        return changes;
    }

    /** A form of a value in which equal amounts are {@code equals}, including those inside ramp steps. */
    private static Object comparable(Object value) {
        if (value instanceof BigDecimal amount) {
            return amount.stripTrailingZeros();
        }
        if (value instanceof List<?> list) {
            return list.stream().map(QuoteVersionDiffer::comparable).toList();
        }
        if (value instanceof QuoteSnapshot.RampStep step) {
            return new QuoteSnapshot.RampStep(step.sequence(), step.startMonth(), step.months(), step.quantity(),
                    step.priceBasis(), strip(step.unitPrice()), strip(step.discountFraction()));
        }
        return value;
    }

    private static BigDecimal strip(BigDecimal amount) {
        return amount == null ? null : amount.stripTrailingZeros();
    }
}
