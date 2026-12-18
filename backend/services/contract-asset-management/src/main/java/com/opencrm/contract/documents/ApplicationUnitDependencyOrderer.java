package com.opencrm.contract.documents;

import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.AmendmentApplicationUnit;
import com.opencrm.contract.domain.documents.AmendmentDocumentLine;
import com.opencrm.contract.domain.documents.ApplyTargetType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * DRG-565 deterministic topological dependency orderer for amendment application units.
 *
 * <p>Enforces create-before-terminate ({@code ADD} &lt; {@code UPDATE} &lt; {@code REMOVE}/{@code TERMINATE}),
 * omits {@link ApplyTargetType#NONE} units (OQ-565-12), and fails closed on dependency cycles or unsafe
 * reversed ordering (e.g., {@code ADD} depending on {@code REMOVE}/{@code TERMINATE} or mixing {@code ADD}
 * and {@code REMOVE}/{@code TERMINATE} in one unit).
 */
public final class ApplicationUnitDependencyOrderer {

    private static final Set<ActionCode> CREATE_ACTIONS = EnumSet.of(ActionCode.ADD);
    private static final Set<ActionCode> TERMINATE_ACTIONS = EnumSet.of(ActionCode.REMOVE, ActionCode.TERMINATE);

    private ApplicationUnitDependencyOrderer() {
    }

    /**
     * Explicit unit specification supporting optional caller-provided {@code dependsOnUnitNos}.
     */
    public record UnitSpec(
            int unitNo,
            ApplyTargetType targetType,
            Set<ActionCode> actions,
            Set<Integer> dependsOnUnitNos
    ) {
        public UnitSpec(int unitNo, ApplyTargetType targetType, Set<ActionCode> actions) {
            this(unitNo, targetType, actions, Set.of());
        }
    }

    /**
     * Fail-closed exception thrown when unit dependencies contain a cycle or violate create-before-terminate.
     */
    public static final class UnsafeUnitOrderException extends RuntimeException {
        @java.io.Serial
        private static final long serialVersionUID = -4699696559835416072L;

        private final String ruleId;

        public UnsafeUnitOrderException(String ruleId, String message) {
            super(message);
            this.ruleId = ruleId;
        }

        public String ruleId() {
            return ruleId;
        }
    }

    /**
     * Computes deterministic {@code unitNo -> dependencyOrder (1..K)} for all non-{@code NONE} units
     * derived from {@code lines}.
     */
    public static Map<Integer, Integer> dependencyOrderFor(List<LineCommand> lines) {
        if (lines == null || lines.isEmpty()) {
            return Map.of();
        }
        Map<Integer, ApplyTargetType> targets = new LinkedHashMap<>();
        Map<Integer, Set<ActionCode>> actionsByUnit = new LinkedHashMap<>();
        for (LineCommand line : lines) {
            if (line.targetType() == ApplyTargetType.NONE) {
                continue;
            }
            targets.putIfAbsent(line.applicationUnitNo(), line.targetType());
            actionsByUnit.computeIfAbsent(line.applicationUnitNo(), _ -> EnumSet.noneOf(ActionCode.class))
                    .add(line.action());
        }
        List<UnitSpec> specs = new ArrayList<>();
        for (Map.Entry<Integer, ApplyTargetType> entry : targets.entrySet()) {
            specs.add(new UnitSpec(entry.getKey(), entry.getValue(), actionsByUnit.get(entry.getKey()), Set.of()));
        }
        return order(specs);
    }

    /**
     * Topologically orders applicable units ({@code targetType != NONE}) with deterministic phase-rank
     * then {@code unitNo} tie-breaking. Throws {@link UnsafeUnitOrderException} on cycles or unsafe reversed edges.
     */
    public static Map<Integer, Integer> order(List<UnitSpec> rawUnits) {
        if (rawUnits == null || rawUnits.isEmpty()) {
            return Map.of();
        }
        Map<Integer, UnitSpec> active = new LinkedHashMap<>();
        for (UnitSpec spec : rawUnits) {
            if (spec == null || spec.targetType() == ApplyTargetType.NONE) {
                continue;
            }
            if (active.containsKey(spec.unitNo())) {
                throw new UnsafeUnitOrderException("V13", "duplicate application unit number: " + spec.unitNo());
            }
            Set<ActionCode> actions = spec.actions() == null ? Set.of() : spec.actions();
            if (hasCreate(actions) && hasTerminate(actions)) {
                throw new UnsafeUnitOrderException("V12",
                        "unit " + spec.unitNo() + " mixes create (ADD) and terminate (REMOVE/TERMINATE) actions");
            }
            active.put(spec.unitNo(), spec);
        }
        if (active.isEmpty()) {
            return Map.of();
        }

        // Build adjacency list (prereq -> dependents) and in-degrees
        Map<Integer, Set<Integer>> dependents = new HashMap<>();
        Map<Integer, Integer> inDegree = new HashMap<>();
        for (Integer unitNo : active.keySet()) {
            dependents.put(unitNo, new HashSet<>());
            inDegree.put(unitNo, 0);
        }

        // 1. Validate & add explicit edges
        for (UnitSpec spec : active.values()) {
            Set<Integer> deps = spec.dependsOnUnitNos() == null ? Set.of() : spec.dependsOnUnitNos();
            for (Integer dep : deps) {
                if (dep == null) {
                    continue;
                }
                if (dep.equals(spec.unitNo())) {
                    throw new UnsafeUnitOrderException("V12", "self-dependency cycle on unit " + spec.unitNo());
                }
                UnitSpec prereq = active.get(dep);
                if (prereq == null) {
                    throw new UnsafeUnitOrderException("V12",
                            "unit " + spec.unitNo() + " depends on missing or NONE unit " + dep);
                }
                // Refuse explicit unsafe reversed edge (e.g., ADD depending on REMOVE/TERMINATE)
                if (phaseRank(spec.actions()) < phaseRank(prereq.actions())) {
                    throw new UnsafeUnitOrderException("V12",
                            "unsafe reversed dependency: unit " + spec.unitNo()
                                    + " cannot depend on later-phase unit " + dep);
                }
                if (dependents.get(dep).add(spec.unitNo())) {
                    inDegree.merge(spec.unitNo(), 1, (left, right) -> Integer.sum(left, right));
                }
            }
        }

        // 2. Add implicit phase ordering edges: ADD (1) < UPDATE/other (2) < REMOVE/TERMINATE (3)
        List<UnitSpec> creates = new ArrayList<>();
        List<UnitSpec> middles = new ArrayList<>();
        List<UnitSpec> terminates = new ArrayList<>();
        for (UnitSpec spec : active.values()) {
            int rank = phaseRank(spec.actions());
            if (rank == 1) {
                creates.add(spec);
            } else if (rank == 3) {
                terminates.add(spec);
            } else {
                middles.add(spec);
            }
        }
        addPhaseEdges(creates, middles, dependents, inDegree);
        addPhaseEdges(creates, terminates, dependents, inDegree);
        addPhaseEdges(middles, terminates, dependents, inDegree);

        // 3. Deterministic Kahn topological sort ordered by (phaseRank, unitNo)
        PriorityQueue<Integer> ready = new PriorityQueue<>(
                Comparator.comparingInt((Integer u) -> phaseRank(active.get(u).actions()))
                        .thenComparingInt(number -> number.intValue()));
        for (Map.Entry<Integer, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                ready.add(entry.getKey());
            }
        }

        Map<Integer, Integer> ordered = new LinkedHashMap<>();
        int nextOrder = 1;
        while (!ready.isEmpty()) {
            Integer current = ready.poll();
            ordered.put(current, nextOrder++);
            for (Integer next : dependents.get(current)) {
                int remaining = inDegree.merge(next, -1, (left, right) -> Integer.sum(left, right));
                if (remaining == 0) {
                    ready.add(next);
                }
            }
        }

        if (ordered.size() != active.size()) {
            throw new UnsafeUnitOrderException("V12",
                    "cycle detected in application unit dependencies");
        }
        return ordered;
    }

    /**
     * Verifies persisted {@code units} satisfy create-before-terminate for all {@code lines} on the document.
     * Returns {@code false} (failing submit rule {@code V12}) whenever a {@code REMOVE}/{@code TERMINATE} unit
     * is not strictly ordered after every {@code ADD} unit or mixes {@code ADD} and {@code REMOVE}/{@code TERMINATE}.
     */
    public static boolean isRemoveAfterAdd(List<AmendmentDocumentLine> lines, List<AmendmentApplicationUnit> units) {
        if (lines == null || lines.isEmpty()) {
            return true;
        }
        Map<Integer, AmendmentApplicationUnit> unitByNo = new HashMap<>();
        if (units != null) {
            for (AmendmentApplicationUnit u : units) {
                unitByNo.put(u.getUnitNo(), u);
            }
        }

        Set<Integer> addUnits = new HashSet<>();
        Set<Integer> removeUnits = new HashSet<>();
        for (AmendmentDocumentLine line : lines) {
            if (line.getApplyTargetType() == ApplyTargetType.NONE) {
                continue;
            }
            if (CREATE_ACTIONS.contains(line.getActionCode())) {
                addUnits.add(line.getApplicationUnitNo());
            } else if (TERMINATE_ACTIONS.contains(line.getActionCode())) {
                removeUnits.add(line.getApplicationUnitNo());
            }
        }

        if (addUnits.isEmpty() || removeUnits.isEmpty()) {
            return true;
        }

        // Same unit cannot hold both ADD and REMOVE/TERMINATE
        for (Integer u : removeUnits) {
            if (addUnits.contains(u)) {
                return false;
            }
        }

        int maxAddOrder = Integer.MIN_VALUE;
        for (Integer u : addUnits) {
            AmendmentApplicationUnit unit = unitByNo.get(u);
            if (unit == null || unit.getDependencyOrder() == null) {
                return false;
            }
            maxAddOrder = Math.max(maxAddOrder, unit.getDependencyOrder());
        }

        for (Integer u : removeUnits) {
            AmendmentApplicationUnit unit = unitByNo.get(u);
            if (unit == null || unit.getDependencyOrder() == null) {
                return false;
            }
            if (unit.getDependencyOrder() <= maxAddOrder) {
                return false;
            }
        }
        return true;
    }

    public static boolean areUnitKeysUnique(List<AmendmentApplicationUnit> units) {
        if (units == null) {
            return true;
        }
        Set<Integer> seen = new HashSet<>();
        for (AmendmentApplicationUnit unit : units) {
            if (!seen.add(unit.getUnitNo())) {
                return false;
            }
        }
        return true;
    }

    static int phaseRank(Set<ActionCode> actions) {
        if (actions == null || actions.isEmpty()) {
            return 2;
        }
        if (hasTerminate(actions)) {
            return 3;
        }
        if (hasCreate(actions)) {
            return 1;
        }
        return 2;
    }

    private static boolean hasCreate(Set<ActionCode> actions) {
        for (ActionCode a : actions) {
            if (CREATE_ACTIONS.contains(a)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasTerminate(Set<ActionCode> actions) {
        for (ActionCode a : actions) {
            if (TERMINATE_ACTIONS.contains(a)) {
                return true;
            }
        }
        return false;
    }

    private static void addPhaseEdges(List<UnitSpec> earlier, List<UnitSpec> later,
                                      Map<Integer, Set<Integer>> dependents, Map<Integer, Integer> inDegree) {
        for (UnitSpec e : earlier) {
            for (UnitSpec l : later) {
                if (dependents.get(e.unitNo()).add(l.unitNo())) {
                    inDegree.merge(l.unitNo(), 1, (left, right) -> Integer.sum(left, right));
                }
            }
        }
    }
}
