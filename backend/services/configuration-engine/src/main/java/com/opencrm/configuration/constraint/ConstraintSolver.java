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

    /** Upper bound on default-of-default passes, so a rule cycle cannot loop. */
    private static final int MAX_DEFAULT_PASSES = 10;

    /**
     * ApplyDefaults (DRG-427 / BC-02-04): the selections to add so each active DEFAULT rule of a selected product has
     * its target selected, as {@code optionKey -> productId} in rule order. Defaults of defaults are followed.
     *
     * <p>A default never violates a constraint. A candidate is skipped when adding it would create a hard failure:
     * a selected product's EXCLUDES targets it, its own EXCLUDES targets a selected product, or its own
     * REQUIRES/VALIDATES target is not selected. (Checked directly rather than through {@link #evaluate}, because the
     * shared evaluation core already treats DEFAULT targets as selected.) Pre-existing violations do not block an
     * unrelated default. The session is not modified. Uses the existing DEFAULT rule type only, so it needs no
     * rule-set versioning (DRG-426 / BC-18) and no new rule syntax.
     */
    public Map<String, String> defaultSelections(ConfigurationSession session) {
        Map<String, String> added = new LinkedHashMap<>();
        if (session == null) {
            return added;
        }
        Set<Long> selected = new LinkedHashSet<>(selectedProductIds(session));
        Set<String> usedKeys = new LinkedHashSet<>();
        if (session.getSelections() != null) {
            usedKeys.addAll(session.getSelections().keySet());
        }
        for (int pass = 0; pass < MAX_DEFAULT_PASSES; pass++) {
            boolean changed = false;
            for (Long source : List.copyOf(selected)) {
                for (ProductConfigurationRuleDto rule : activeRules(source)) {
                    Long target = rule.getTargetProductId();
                    String key = target == null ? null : DEFAULT_KEY_PREFIX + target;
                    if (target == null || !"DEFAULT".equals(ruleType(rule))
                            || (rule.getSourceProductId() != null && !source.equals(rule.getSourceProductId()))
                            || selected.contains(target) || usedKeys.contains(key)
                            || conflictsWith(target, selected)) {
                        continue;
                    }
                    selected.add(target);
                    usedKeys.add(key);
                    added.put(key, String.valueOf(target));
                    changed = true;
                }
            }
            if (!changed) {
                break;
            }
        }
        return added;
    }

    private List<ProductConfigurationRuleDto> activeRules(Long productId) {
        List<ProductConfigurationRuleDto> rules = ruleClient.getRulesForProduct(productId);
        if (rules == null) {
            return List.of();
        }
        return rules.stream().filter(ProductRuleEvaluationCore::isActiveRule).toList();
    }

    /** True when adding {@code candidate} to {@code selected} would introduce a hard rule failure. */
    private boolean conflictsWith(Long candidate, Set<Long> selected) {
        for (Long other : selected) {
            for (ProductConfigurationRuleDto rule : activeRules(other)) {
                if ("EXCLUDES".equals(ruleType(rule)) && candidate.equals(rule.getTargetProductId())) {
                    return true;
                }
            }
        }
        for (ProductConfigurationRuleDto rule : activeRules(candidate)) {
            Long target = rule.getTargetProductId();
            if (target == null) {
                continue;
            }
            String type = ruleType(rule);
            if ("EXCLUDES".equals(type) && selected.contains(target)) {
                return true;
            }
            if (("REQUIRES".equals(type) || "VALIDATES".equals(type))
                    && !selected.contains(target) && !target.equals(candidate)) {
                return true;
            }
        }
        return false;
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
