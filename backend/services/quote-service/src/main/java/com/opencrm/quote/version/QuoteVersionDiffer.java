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
        HEADER.put("name", snapshot -> snapshot.name());
        HEADER.put("description", snapshot -> snapshot.description());
        HEADER.put("customerExternalId", snapshot -> snapshot.customerExternalId());
        HEADER.put("dealExternalId", snapshot -> snapshot.dealExternalId());
        HEADER.put("status", snapshot -> snapshot.status());
        HEADER.put("dealType", snapshot -> snapshot.dealType());
        HEADER.put("subscriptionType", snapshot -> snapshot.subscriptionType());
        HEADER.put("currency", snapshot -> snapshot.currency());
        HEADER.put("region", snapshot -> snapshot.region());
        HEADER.put("durationInMonths", snapshot -> snapshot.durationInMonths());
        HEADER.put("startDate", snapshot -> snapshot.startDate());
        HEADER.put("endDate", snapshot -> snapshot.endDate());
        HEADER.put("validUntil", snapshot -> snapshot.validUntil());
        HEADER.put("targetSubscriptionNumber", snapshot -> snapshot.targetSubscriptionNumber());
        HEADER.put("subscriptionEffectiveDate", snapshot -> snapshot.subscriptionEffectiveDate());
        HEADER.put("subtotal", snapshot -> snapshot.subtotal());
        HEADER.put("totalDiscount", snapshot -> snapshot.totalDiscount());
        HEADER.put("totalTax", snapshot -> snapshot.totalTax());
        HEADER.put("totalAmount", snapshot -> snapshot.totalAmount());
        HEADER.put("arr", snapshot -> snapshot.arr());
        HEADER.put("tcv", snapshot -> snapshot.tcv());
        HEADER.put("acv", snapshot -> snapshot.acv());
        HEADER.put("exitArr", snapshot -> snapshot.exitArr());
        HEADER.put("approvalState", snapshot -> snapshot.approvalState());
        HEADER.put("approvalTier", snapshot -> snapshot.approvalTier());
        HEADER.put("notes", snapshot -> snapshot.notes());

        LINE.put("productExternalId", item -> item.productExternalId());
        LINE.put("productName", item -> item.productName());
        LINE.put("productType", line -> line.productType());
        LINE.put("lineItemType", line -> line.lineItemType());
        LINE.put("quantity", line -> line.quantity());
        LINE.put("unitOfMeasure", line -> line.unitOfMeasure());
        LINE.put("listPrice", line -> line.listPrice());
        LINE.put("unitPrice", line -> line.unitPrice());
        LINE.put("discountRate", line -> line.discountRate());
        LINE.put("discountAmount", line -> line.discountAmount());
        LINE.put("netPrice", line -> line.netPrice());
        LINE.put("extendedAmount", line -> line.extendedAmount());
        LINE.put("marginFraction", line -> line.marginFraction());
        LINE.put("billingFrequency", line -> line.billingFrequency());
        LINE.put("sortOrder", line -> line.sortOrder());
        LINE.put("configurationHash", line -> line.configurationHash());
        LINE.put("groupName", line -> line.groupName());
        LINE.put("notes", line -> line.notes());
        LINE.put("rampSteps", line -> line.rampSteps());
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
        lines.sort(Comparator.comparing((QuoteVersionDiff.LineDiff lineDiff) -> lineDiff.lineNumber(),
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
