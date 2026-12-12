package com.opencrm.pricing.pooling;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** One timeline per scope and agreement. Only positive, normalized contributions enter the timeline. */
final class ConcurrentQuantities {
    record Peak(List<String> members, BigDecimal quantity) {}
    private record Change(String id, BigDecimal delta) {}

    private final TreeMap<LocalDate, List<Change>> events = new TreeMap<>();

    void add(PoolLine line, BigDecimal quantity) {
        events.computeIfAbsent(line.start(), _ -> new ArrayList<>()).add(new Change(line.lineId(), quantity));
        events.computeIfAbsent(line.endExclusive(), _ -> new ArrayList<>()).add(new Change(line.lineId(), quantity.negate()));
    }

    /**
     * Earliest peak during the recipient's window. Events on the same date are atomic: a seat released
     * on that day cannot qualify alongside its replacement. A bridge never joins disjoint purchases.
     */
    Peak during(PoolLine recipient) {
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal peak = BigDecimal.ZERO;
        LocalDate selected = null;
        for (var event : events.headMap(recipient.endExclusive(), false).entrySet()) {
            for (Change change : event.getValue()) total = total.add(change.delta());
            if (!event.getKey().isAfter(recipient.start()) || total.compareTo(peak) > 0) {
                peak = total;
                selected = event.getKey();
            }
        }
        if (selected == null || peak.signum() == 0) return new Peak(List.of(), BigDecimal.ZERO);
        Map<String, BigDecimal> active = new TreeMap<>();
        for (var changes : events.headMap(selected, true).values()) {
            for (Change change : changes) {
                if (change.delta().signum() > 0) active.put(change.id(), change.delta());
                else active.remove(change.id());
            }
        }
        return new Peak(List.copyOf(active.keySet()), peak);
    }
}
