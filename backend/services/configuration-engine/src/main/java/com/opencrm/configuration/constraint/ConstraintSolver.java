package com.opencrm.configuration.constraint;

import com.opencrm.common.dto.ConfigurationValidationResult;
import com.opencrm.common.dto.ConfigurationViolation;
import com.opencrm.configuration.evaluate.ProductRuleEvaluationCore;
import com.opencrm.configuration.product.ProductConfigurationRuleClient;
import com.opencrm.configuration.product.ProductConfigurationRuleDto;
import com.opencrm.configuration.session.ConfigurationSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Session constraint solver: maps {@link ConfigurationSession} selections to product IDs
 * and evaluates product-service rules via {@link ProductRuleEvaluationCore} (S2B-8 / Wave G2).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ConstraintSolver {

    private final ProductConfigurationRuleClient ruleClient;

    /**
     * Full evaluation including soft RECOMMENDS violations ({@code valid} still true when only soft).
     * Passes {@link ConfigurationSession#getSelections()} as attribute bag for VALIDATES
     * {@code conditionExpression} (Wave H1).
     */
    public ConfigurationValidationResult evaluate(ConfigurationSession session) {
        List<Long> selectedIds = selectedProductIds(session);
        Map<String, String> attributes = sessionAttributes(session);
        ConfigurationValidationResult result = ProductRuleEvaluationCore.evaluate(
                selectedIds,
                ruleClient::getRulesForProduct,
                attributes);
        log.debug("Evaluated configuration session {} selectedIds={} attrs={} valid={} violations={}",
                session.getId(),
                selectedIds,
                attributes.size(),
                result.isValid(),
                result.getViolations() == null ? 0 : result.getViolations().size());
        return result;
    }

    /**
     * Session selection map used as VALIDATES attribute bag (option key → value).
     */
    static Map<String, String> sessionAttributes(ConfigurationSession session) {
        if (session == null || session.getSelections() == null || session.getSelections().isEmpty()) {
            return Map.of();
        }
        return Map.copyOf(session.getSelections());
    }

    /**
     * Hard-failure messages only (empty ⇒ hard-valid). Soft RECOMMENDS are omitted so callers
     * that treat any message as blocking stay compatible; use {@link #evaluate} for soft warnings.
     */
    public List<String> validate(ConfigurationSession session) {
        return hardFailureMessages(evaluate(session));
    }

    /**
     * Candidate option (product) ids not yet selected and not excluded by the current selections
     * (GetSessionState, DRG-424; ListAvailableOptions, DRG-425). Drawn from REQUIRES/RECOMMENDS targets of the
     * session's selected products, minus:
     * <ul>
     *   <li>anything an active EXCLUDES rule of a selected product rules out;</li>
     *   <li>any candidate whose own active EXCLUDES rule targets a selected product (DRG-425 compatibility: offering
     *       it would let the seller add a hard EXCLUDES violation);</li>
     *   <li>what is already selected, under any option key (DRG-425 cardinality: a product is selected at most once
     *       per session; an option key holds at most one value).</li>
     * </ul>
     * Option-group min/max cardinality lives in product-service ({@code ProductOptionGroup}) and is not reachable
     * from this service today (DRG-425 decision record). Computed live from {@link ProductConfigurationRuleClient};
     * not persisted on the session.
     */
    public List<Long> availableOptionIds(ConfigurationSession session) {
        List<Long> selectedIds = selectedProductIds(session);
        if (selectedIds.isEmpty()) {
            return List.of();
        }
        Set<Long> candidates = new LinkedHashSet<>();
        Set<Long> excluded = new LinkedHashSet<>();
        for (Long id : selectedIds) {
            for (ProductConfigurationRuleDto rule : ruleClient.getRulesForProduct(id)) {
                if (!ProductRuleEvaluationCore.isActiveRule(rule) || rule.getTargetProductId() == null) {
                    continue;
                }
                String type = ruleType(rule);
                if ("EXCLUDES".equals(type)) {
                    excluded.add(rule.getTargetProductId());
                } else if ("REQUIRES".equals(type) || "RECOMMENDS".equals(type)) {
                    candidates.add(rule.getTargetProductId());
                }
            }
        }
        candidates.removeAll(excluded);
        candidates.removeAll(selectedIds);
        candidates.removeIf(candidate -> excludesAnyOf(candidate, selectedIds));
        return List.copyOf(candidates);
    }

    /** Option key under which ApplyDefaults records a defaulted product (DRG-427). */
    public static final String DEFAULT_KEY_PREFIX = "default-";

    /** Option key under which ApplyDefaults records a product added because a selected product REQUIRES it (DRG-971). */
    public static final String REQUIRED_KEY_PREFIX = "required-";

    /** Upper bound on default-of-default passes, so a rule cycle cannot loop. */
    static final int MAX_DEFAULT_PASSES = 10;

    /** Why ApplyDefaults considered a target: a DEFAULT rule, or a REQUIRES rule of a selected product (DRG-971). */
    public enum DefaultSource { DEFAULT, REQUIRED }

    /** A DEFAULT or REQUIRES target ApplyDefaults did not apply, and why. */
    public record SkippedDefault(Long ruleId, Long sourceProductId, Long targetProductId,
                                 ProductRuleEvaluationCore.DefaultSkip reason, DefaultSource source,
                                 Long blockedByProductId) {
        public SkippedDefault(Long ruleId, Long sourceProductId, Long targetProductId,
                              ProductRuleEvaluationCore.DefaultSkip reason) {
            this(ruleId, sourceProductId, targetProductId, reason, DefaultSource.DEFAULT, targetProductId);
        }
    }

    /**
     * Outcome of {@link #defaultSelections}: {@code applied} is {@code optionKey -> productId} in application order;
     * {@code skipped} lists defaults left out (deterministic order); {@code truncated} is true when the pass limit
     * was reached while defaults were still being found, so more may remain.
     */
    public record DefaultsResult(Map<String, String> applied, List<SkippedDefault> skipped, boolean truncated) {
    }

    /**
     * ApplyDefaults (DRG-427 / BC-02-04): the selections to add so each active DEFAULT rule of a selected product has
     * its target selected. Defaults of defaults are followed for up to {@link #MAX_DEFAULT_PASSES} passes; reaching
     * the limit is reported, never silent. Candidates are taken in a fixed order (rule id, then target id), so the
     * outcome does not depend on map iteration order.
     *
     * <p>A default never violates a constraint: it is skipped when {@link ProductRuleEvaluationCore#defaultSkipReason}
     * says it would add a hard failure. The evaluation core's DEFAULT expansion uses the same check, so evaluating the
     * result does not re-add a skipped default. Pre-existing violations do not block an unrelated default. The session
     * is not modified. Uses the existing DEFAULT rule type only: no rule-set versioning (DRG-426 / BC-18), no new
     * rule syntax.
     */
    public DefaultsResult defaultSelections(ConfigurationSession session) {
        Map<String, String> added = new LinkedHashMap<>();
        Map<String, SkippedDefault> skipped = new LinkedHashMap<>();
        if (session == null) {
            return new DefaultsResult(added, List.of(), false);
        }
        Set<Long> selected = new LinkedHashSet<>(selectedProductIds(session));
        Set<String> usedKeys = new LinkedHashSet<>();
        if (session.getSelections() != null) {
            usedKeys.addAll(session.getSelections().keySet());
        }
        // A hard REQUIRES outranks a soft DEFAULT within a pass (hub's choice, DRG-971 review F1); then rule id, target id.
        Comparator<ProductConfigurationRuleDto> order = Comparator
                .comparing((ProductConfigurationRuleDto r) -> "REQUIRES".equals(ruleType(r)) ? 0 : 1)
                .thenComparing(productConfigurationRule -> productConfigurationRule.getId(), Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(productConfigurationRule -> productConfigurationRule.getTargetProductId(),
                        Comparator.nullsLast(Comparator.naturalOrder()));
        boolean changed = false;
        for (int pass = 0; pass < MAX_DEFAULT_PASSES; pass++) {
            List<ProductConfigurationRuleDto> candidates = new ArrayList<>();
            for (Long source : selected) {
                for (ProductConfigurationRuleDto rule : activeRules(source)) {
                    String type = ruleType(rule);
                    if (rule.getTargetProductId() != null && ("DEFAULT".equals(type) || "REQUIRES".equals(type))
                            && (rule.getSourceProductId() == null || source.equals(rule.getSourceProductId()))) {
                        candidates.add(rule);
                    }
                }
            }
            candidates.sort(order);
            changed = false;
            for (ProductConfigurationRuleDto rule : candidates) {
                Long target = rule.getTargetProductId();
                boolean required = "REQUIRES".equals(ruleType(rule));
                DefaultSource kind = required ? DefaultSource.REQUIRED : DefaultSource.DEFAULT;
                String key = (required ? REQUIRED_KEY_PREFIX : DEFAULT_KEY_PREFIX) + target;
                if (selected.contains(target) || usedKeys.contains(key)) {
                    continue;
                }
                // A required target brings the REQUIRES targets it needs itself (A requires B requires C), so the set
                // is checked as a whole. A default is checked alone, as in DRG-427.
                List<Long> group = new ArrayList<>(List.of(target));
                if (required) {
                    group = requiresClosure(target, selected);
                    if (group == null) {
                        skipped.put(key, new SkippedDefault(rule.getId(), rule.getSourceProductId(), target,
                                ProductRuleEvaluationCore.DefaultSkip.DEPTH_EXCEEDED, kind, target));
                        continue;
                    }
                }
                Set<Long> withGroup = new LinkedHashSet<>(selected);
                withGroup.addAll(group);
                ProductRuleEvaluationCore.DefaultSkip why = null;
                Long blockedBy = target;
                for (Long member : group) {
                    why = ProductRuleEvaluationCore.defaultSkipReason(member, withGroup, ruleClient::getRulesForProduct);
                    if (why != null) {
                        blockedBy = member;
                        break;
                    }
                }
                if (why != null) {
                    skipped.put(key, new SkippedDefault(rule.getId(), rule.getSourceProductId(), target, why, kind,
                            blockedBy));
                    continue;
                }
                skipped.remove(key);
                for (Long member : group) {
                    String memberKey = (member.equals(target) ? key : REQUIRED_KEY_PREFIX + member);
                    selected.add(member);
                    // The member is in now, so a skip recorded for it under either kind no longer applies (F4).
                    skipped.remove(DEFAULT_KEY_PREFIX + member);
                    skipped.remove(REQUIRED_KEY_PREFIX + member);
                    usedKeys.add(memberKey);
                    added.put(memberKey, String.valueOf(member));
                }
                changed = true;
            }
            if (!changed) {
                break;
            }
        }
        // A skipped default that a later pass applied was removed above; anything still skipped stays reported.
        skipped.keySet().removeAll(added.keySet());
        boolean depthExceeded = skipped.values().stream()
                .anyMatch(k -> k.reason() == ProductRuleEvaluationCore.DefaultSkip.DEPTH_EXCEEDED);
        return new DefaultsResult(added, List.copyOf(skipped.values()), changed || depthExceeded);
    }

    /**
     * {@code target} plus the targets its active REQUIRES rules need that are not selected yet, depth first and in
     * rule order; {@code null} when that chain is deeper than {@link #MAX_DEFAULT_PASSES} (reported as truncated).
     */
    private List<Long> requiresClosure(Long target, Set<Long> selected) {
        List<Long> out = new ArrayList<>();
        return collectRequires(target, selected, out, 0) ? out : null;
    }

    private boolean collectRequires(Long product, Set<Long> selected, List<Long> out, int depth) {
        if (depth >= MAX_DEFAULT_PASSES) {
            return false;
        }
        out.add(product);
        List<ProductConfigurationRuleDto> needs = new ArrayList<>();
        for (ProductConfigurationRuleDto rule : activeRules(product)) {
            if ("REQUIRES".equals(ruleType(rule)) && rule.getTargetProductId() != null
                    && (rule.getSourceProductId() == null || product.equals(rule.getSourceProductId()))) {
                needs.add(rule);
            }
        }
        needs.sort(Comparator
                .comparing((ProductConfigurationRuleDto productConfigurationRule) -> productConfigurationRule.getId(), Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(productConfigurationRule -> productConfigurationRule.getTargetProductId()));
        for (ProductConfigurationRuleDto rule : needs) {
            Long next = rule.getTargetProductId();
            if (!selected.contains(next) && !out.contains(next) && !collectRequires(next, selected, out, depth + 1)) {
                return false;
            }
        }
        return true;
    }

    private List<ProductConfigurationRuleDto> activeRules(Long productId) {
        List<ProductConfigurationRuleDto> rules = ruleClient.getRulesForProduct(productId);
        if (rules == null) {
            return List.of();
        }
        return rules.stream().filter(ProductRuleEvaluationCore::isActiveRule).toList();
    }

    /** True when the candidate's own active EXCLUDES rules target any selected product. */
    private boolean excludesAnyOf(Long candidate, List<Long> selectedIds) {
        List<ProductConfigurationRuleDto> rules = ruleClient.getRulesForProduct(candidate);
        if (rules == null) {
            return false;
        }
        for (ProductConfigurationRuleDto rule : rules) {
            if (ProductRuleEvaluationCore.isActiveRule(rule)
                    && "EXCLUDES".equals(ruleType(rule))
                    && rule.getTargetProductId() != null
                    && selectedIds.contains(rule.getTargetProductId())) {
                return true;
            }
        }
        return false;
    }

    private static String ruleType(ProductConfigurationRuleDto rule) {
        return rule.getRuleType() == null ? "" : rule.getRuleType().trim().toUpperCase();
    }

    /**
     * What a SelectOption/DeselectOption changed in the available options (DRG-425 AC1).
     *
     * @param newlyAvailableOptionIds   offered now, not offered before the change (in {@code after} order)
     * @param newlyUnavailableOptionIds offered before, not offered now, and not because they are now selected
     *                                  (in {@code before} order)
     */
    public record AvailabilityDiff(List<Long> newlyAvailableOptionIds, List<Long> newlyUnavailableOptionIds) {
    }

    /**
     * Diff of {@link #availableOptionIds} before and after a selection change. An option that left the available
     * list only because it is now selected is not "newly unavailable".
     */
    public static AvailabilityDiff availabilityDiff(List<Long> before, List<Long> after, ConfigurationSession sessionAfter) {
        List<Long> previous = before == null ? List.of() : before;
        List<Long> current = after == null ? List.of() : after;
        Set<Long> selectedNow = new LinkedHashSet<>(selectedProductIds(sessionAfter));
        List<Long> newlyAvailable = current.stream().filter(id -> !previous.contains(id)).distinct().toList();
        List<Long> newlyUnavailable = previous.stream()
                .filter(id -> !current.contains(id) && !selectedNow.contains(id))
                .distinct()
                .toList();
        return new AvailabilityDiff(newlyAvailable, newlyUnavailable);
    }

    /**
     * Check if a specific selection is compatible with current configuration (hard rules only).
     */
    public boolean isCompatible(ConfigurationSession session, String optionKey, String optionValue) {
        Map<String, String> tempSelections = new HashMap<>(
                session.getSelections() == null ? Map.of() : session.getSelections());
        tempSelections.put(optionKey, optionValue);

        ConfigurationSession temp = ConfigurationSession.builder()
                .productId(session.getProductId())
                .userId(session.getUserId())
                .status(session.getStatus())
                .selections(tempSelections)
                .valid(false)
                .build();
        return evaluate(temp).isValid();
    }

    /**
     * Project session productId (if numeric) plus selection values that parse as {@link Long}
     * into the selected product ID list for rule evaluation.
     */
    static List<Long> selectedProductIds(ConfigurationSession session) {
        Set<Long> ids = new LinkedHashSet<>();
        if (session == null) {
            return List.of();
        }
        parseLong(session.getProductId()).ifPresent(ids::add);
        Map<String, String> selections = session.getSelections();
        if (selections != null) {
            for (String value : selections.values()) {
                parseLong(value).ifPresent(ids::add);
            }
        }
        return List.copyOf(ids);
    }

    static List<String> hardFailureMessages(ConfigurationValidationResult result) {
        if (result == null || result.getViolations() == null || result.getViolations().isEmpty()) {
            return List.of();
        }
        List<String> messages = new ArrayList<>();
        for (ConfigurationViolation v : result.getViolations()) {
            if (v == null || !ProductRuleEvaluationCore.isHardFailure(v.getRuleType())) {
                continue;
            }
            messages.add(formatViolation(v));
        }
        return messages;
    }

    public static List<String> allViolationMessages(ConfigurationValidationResult result) {
        if (result == null || result.getViolations() == null || result.getViolations().isEmpty()) {
            return List.of();
        }
        List<String> messages = new ArrayList<>();
        for (ConfigurationViolation v : result.getViolations()) {
            if (v == null) {
                continue;
            }
            messages.add(formatViolation(v));
        }
        return messages;
    }

    private static String formatViolation(ConfigurationViolation v) {
        if (v.getDescription() != null && !v.getDescription().isBlank()) {
            return v.getDescription();
        }
        return v.getRuleType() == null ? "Configuration rule violation" : v.getRuleType() + " violation";
    }

    private static java.util.Optional<Long> parseLong(String raw) {
        if (raw == null) {
            return java.util.Optional.empty();
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(Long.parseLong(trimmed));
        } catch (NumberFormatException ex) {
            return java.util.Optional.empty();
        }
    }
}
