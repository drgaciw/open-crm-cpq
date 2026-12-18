package com.opencrm.pricing.managed;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

final class PolicySchemas {

    static final int MAX_RULES = 32;
    static final int MAX_TIERS = 16;
    static final int MAX_NODES = 32;
    static final int MAX_DEPTH = 8;

    private static final Pattern KEY = Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{0,63}$");
    private static final Pattern CODE = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_./:@+\\-]{1,64}$");
    private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9 .,()'&+_/\\-]{1,120}$");
    private static final Set<String> ACTIONS = Set.of(
            "PERCENT_OFF", "FIXED_OFF", "OVERRIDE", "SURCHARGE", "GRADUATED");
    private static final Set<String> CONFLICTS = Set.of("EXCLUSIVE", "STACK");
    private static final Set<String> FIELDS = Set.of("PRODUCT", "REGION", "SEGMENT", "DEAL_TYPE");
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000000000");
    private static final int MAX_SCALE = 6;

    private PolicySchemas() {
    }

    static void validate(PolicyDefinition definition) {
        if (definition == null) {
            throw new PolicyValidationException("POLICY", "Policy definition is required");
        }
        requireKey(definition.key(), "POLICY_KEY", "Policy key");
        requireName(definition.name(), "POLICY_NAME", "Policy name");
        if (definition.effectiveDate() == null) {
            throw new PolicyValidationException("EFFECTIVE_DATE", "Effective date is required");
        }
        if (definition.expirationDate() != null && !definition.expirationDate().isAfter(definition.effectiveDate())) {
            throw new PolicyValidationException("EXPIRATION", "Expiration must be after the inclusive effective date");
        }
        requireScope(definition.region(), "region");
        requireScope(definition.segment(), "segment");
        requireScope(definition.dealType(), "deal type");
        if (definition.rules() == null || definition.rules().isEmpty() || definition.rules().size() > MAX_RULES) {
            throw new PolicyValidationException("RULES", "A policy needs between 1 and " + MAX_RULES + " decisions");
        }
        Set<String> keys = new HashSet<>();
        for (Decision decision : definition.rules()) {
            if (decision == null) {
                throw new PolicyValidationException("DECISION", "Decision is required");
            }
            validateDecision(decision, keys);
        }
    }

    static List<Decision> byPriority(PolicyDefinition definition) {
        List<Decision> sorted = new ArrayList<>(definition.rules());
        sorted.sort(Comparator.comparingInt(Decision::priority).reversed().thenComparing(Decision::key));
        return List.copyOf(sorted);
    }

    static String canonical(PolicyDefinition definition) {
        StringBuilder json = new StringBuilder(512);
        json.append("{\"compilerVersion\":").append(quote(PolicyCompiler.VERSION));
        json.append(",\"key\":").append(quote(definition.key()));
        json.append(",\"name\":").append(quote(definition.name()));
        json.append(",\"effectiveDate\":").append(quote(definition.effectiveDate().toString()));
        json.append(",\"expirationDate\":").append(date(definition.expirationDate()));
        json.append(",\"region\":").append(nullable(definition.region()));
        json.append(",\"segment\":").append(nullable(definition.segment()));
        json.append(",\"dealType\":").append(nullable(definition.dealType()));
        json.append(",\"rules\":[");
        for (int i = 0; i < definition.rules().size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            decision(definition.rules().get(i), json);
        }
        json.append("]}");
        return json.toString();
    }

    static String plain(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        if (stripped.scale() < 0) {
            stripped = stripped.setScale(0);
        }
        return stripped.toPlainString();
    }

    private static void validateDecision(Decision decision, Set<String> keys) {
        requireKey(decision.key(), "DECISION_KEY", "Decision key");
        if (!keys.add(decision.key())) {
            throw new PolicyValidationException("DECISION_KEY", "Decision key is duplicated: " + decision.key());
        }
        requireName(decision.name(), "DECISION_NAME", "Decision name");
        requireCode(decision.explanationCode(), "EXPLANATION", "Explanation code");
        requireCode(decision.lineItemType(), "LINE_TYPE", "Line item type");
        if (decision.minimumMonths() < 0) {
            throw new PolicyValidationException("TERM", "Minimum months cannot be negative");
        }
        if (decision.conflictPolicy() == null || !CONFLICTS.contains(decision.conflictPolicy())) {
            throw new PolicyValidationException("CONFLICT", "Conflict policy must be EXCLUSIVE or STACK");
        }
        validateTiers(decision.tiers());
        validateBound(decision.floor(), "floor");
        validateBound(decision.ceiling(), "ceiling");
        if (decision.floor() != null && decision.ceiling() != null
                && decision.floor().compareTo(decision.ceiling()) > 0) {
            throw new PolicyValidationException("FLOOR", "Floor cannot exceed ceiling");
        }
        validateCondition(decision.condition(), 1, new int[1]);
    }

    private static void validateTiers(List<Tier> tiers) {
        if (tiers == null || tiers.isEmpty() || tiers.size() > MAX_TIERS) {
            throw new PolicyValidationException("TIERS", "A decision needs between 1 and " + MAX_TIERS + " tiers");
        }
        int previous = Integer.MIN_VALUE;
        boolean graduated = false;
        boolean other = false;
        for (Tier tier : tiers) {
            if (tier == null) {
                throw new PolicyValidationException("TIERS", "Tier is required");
            }
            if (tier.minimumQuantity() < 0 || tier.minimumQuantity() <= previous) {
                throw new PolicyValidationException("TIERS", "Tier quantities must increase from zero");
            }
            previous = tier.minimumQuantity();
            if (tier.action() == null || !ACTIONS.contains(tier.action())) {
                throw new PolicyValidationException("ACTION", "Action must be PERCENT_OFF, FIXED_OFF, OVERRIDE, SURCHARGE, or GRADUATED");
            }
            validateValue(tier);
            if ("GRADUATED".equals(tier.action())) {
                graduated = true;
            } else {
                other = true;
            }
        }
        if (graduated && other) {
            throw new PolicyValidationException("TIERS", "Graduated tiers cannot mix with other actions");
        }
    }

    private static void validateValue(Tier tier) {
        BigDecimal value = tier.value();
        if (value == null) {
            throw new PolicyValidationException("VALUE", "Tier value is required");
        }
        if (value.signum() < 0 || value.compareTo(MAX_AMOUNT) > 0 || value.scale() > MAX_SCALE) {
            throw new PolicyValidationException("VALUE", "Tier value is out of range");
        }
        if ("PERCENT_OFF".equals(tier.action()) && value.compareTo(HUNDRED) > 0) {
            throw new PolicyValidationException("VALUE", "Percent off cannot exceed 100");
        }
    }

    private static void validateBound(BigDecimal bound, String name) {
        if (bound == null) {
            return;
        }
        if (bound.signum() < 0 || bound.compareTo(MAX_AMOUNT) > 0 || bound.scale() > MAX_SCALE) {
            throw new PolicyValidationException("FLOOR", name + " is out of range");
        }
    }

    private static void validateCondition(Condition condition, int depth, int[] nodes) {
        if (condition == null) {
            return;
        }
        if (depth > MAX_DEPTH) {
            throw new PolicyValidationException("CONDITION", "Condition groups are nested too deeply");
        }
        nodes[0]++;
        if (nodes[0] > MAX_NODES) {
            throw new PolicyValidationException("CONDITION", "Condition tree is too large");
        }
        String operator = condition.operator();
        if ("EQ".equals(operator)) {
            if (condition.field() == null || !FIELDS.contains(condition.field())
                    || condition.value() == null || !TOKEN.matcher(condition.value()).matches()
                    || (condition.children() != null && !condition.children().isEmpty())) {
                throw new PolicyValidationException("CONDITION", "EQ requires PRODUCT, REGION, SEGMENT, or DEAL_TYPE");
            }
            return;
        }
        if (!"ALL".equals(operator) && !"ANY".equals(operator)) {
            throw new PolicyValidationException("CONDITION", "Operator must be ALL, ANY, or EQ");
        }
        if (condition.field() != null || condition.value() != null
                || condition.children() == null || condition.children().isEmpty()) {
            throw new PolicyValidationException("CONDITION", "A group needs children and no leaf field");
        }
        for (Condition child : condition.children()) {
            if (child == null) {
                throw new PolicyValidationException("CONDITION", "Condition child is required");
            }
            validateCondition(child, depth + 1, nodes);
        }
    }

    private static void decision(Decision decision, StringBuilder json) {
        json.append("{\"key\":").append(quote(decision.key()));
        json.append(",\"name\":").append(quote(decision.name()));
        json.append(",\"priority\":").append(decision.priority());
        json.append(",\"explanationCode\":").append(quote(decision.explanationCode()));
        json.append(",\"lineItemType\":").append(quote(decision.lineItemType()));
        json.append(",\"minimumMonths\":").append(decision.minimumMonths());
        json.append(",\"tiers\":[");
        for (int i = 0; i < decision.tiers().size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            Tier tier = decision.tiers().get(i);
            json.append("{\"minimumQuantity\":").append(tier.minimumQuantity());
            json.append(",\"action\":").append(quote(tier.action()));
            json.append(",\"value\":").append(plain(tier.value())).append('}');
        }
        json.append("],\"floor\":").append(number(decision.floor()));
        json.append(",\"ceiling\":").append(number(decision.ceiling()));
        json.append(",\"conflictPolicy\":").append(quote(decision.conflictPolicy()));
        json.append(",\"condition\":");
        condition(decision.condition(), json);
        json.append('}');
    }

    private static void condition(Condition condition, StringBuilder json) {
        if (condition == null) {
            json.append("null");
            return;
        }
        json.append("{\"operator\":").append(quote(condition.operator()));
        json.append(",\"field\":").append(nullable(condition.field()));
        json.append(",\"value\":").append(nullable(condition.value()));
        json.append(",\"children\":");
        if (condition.children() == null) {
            json.append("null");
        } else {
            json.append('[');
            for (int i = 0; i < condition.children().size(); i++) {
                if (i > 0) {
                    json.append(',');
                }
                condition(condition.children().get(i), json);
            }
            json.append(']');
        }
        json.append('}');
    }

    private static void requireKey(String value, String code, String label) {
        if (value == null || !KEY.matcher(value).matches()) {
            throw new PolicyValidationException(code, label + " must be a short identifier");
        }
    }

    private static void requireCode(String value, String code, String label) {
        if (value == null || !CODE.matcher(value).matches()) {
            throw new PolicyValidationException(code, label + " must be a short code");
        }
    }

    private static void requireName(String value, String code, String label) {
        if (value == null || !NAME.matcher(value).matches()) {
            throw new PolicyValidationException(code, label + " must be plain text");
        }
    }

    private static void requireScope(String value, String label) {
        if (value != null && !TOKEN.matcher(value).matches()) {
            throw new PolicyValidationException("SCOPE", label + " must be a short token or null");
        }
    }

    private static String date(LocalDate value) {
        return value == null ? "null" : quote(value.toString());
    }

    private static String nullable(String value) {
        return value == null ? "null" : quote(value);
    }

    private static String number(BigDecimal value) {
        return value == null ? "null" : plain(value);
    }

    private static String quote(String value) {
        StringBuilder quoted = new StringBuilder(value.length() + 2);
        quoted.append('"');
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            if (current == '\\' || current == '"') {
                quoted.append('\\').append(current);
            } else if (current < 0x20) {
                throw new PolicyValidationException("POLICY", "Canonical text contains a control character");
            } else {
                quoted.append(current);
            }
        }
        quoted.append('"');
        return quoted.toString();
    }
}
