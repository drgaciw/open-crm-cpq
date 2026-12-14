package com.opencrm.pricing.managed;

import com.opencrm.rules.model.QuoteFact;
import com.opencrm.rules.model.QuoteLineItemFact;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Encodes a condition tree without parentheses so a Drools {@code eval} literal cannot break
 * out of the generated call. Values are already restricted to a token alphabet.
 */
final class PolicyExpressions {

    private PolicyExpressions() {
    }

    static String encode(Condition condition) {
        if (condition == null) {
            return "";
        }
        StringBuilder encoded = new StringBuilder();
        write(condition, encoded);
        return encoded.toString();
    }

    static Condition parse(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return null;
        }
        Parser parser = new Parser(encoded);
        Condition condition = parser.parseNode();
        if (parser.index != encoded.length()) {
            throw new PolicyValidationException("CONDITION", "Condition encoding was not consumed");
        }
        return condition;
    }

    static boolean matches(QuoteLineItemFact line, QuoteFact quote, String encoded) {
        return matches(line, quote, parse(encoded));
    }

    static boolean matches(QuoteLineItemFact line, QuoteFact quote, Condition condition) {
        if (condition == null) {
            return true;
        }
        return switch (condition.operator()) {
            case "EQ" -> equalsField(line, quote, condition.field(), condition.value());
            case "ALL" -> children(condition).stream().allMatch(child -> matches(line, quote, child));
            case "ANY" -> children(condition).stream().anyMatch(child -> matches(line, quote, child));
            default -> false;
        };
    }

    static boolean same(Condition left, Condition right) {
        if (left == null || right == null) {
            return left == right;
        }
        if (!left.operator().equals(right.operator())) {
            return false;
        }
        if ("EQ".equals(left.operator())) {
            return left.field().equals(right.field()) && left.value().equals(right.value());
        }
        List<Condition> leftChildren = children(left);
        List<Condition> rightChildren = children(right);
        if (leftChildren.size() != rightChildren.size()) {
            return false;
        }
        for (int i = 0; i < leftChildren.size(); i++) {
            if (!same(leftChildren.get(i), rightChildren.get(i))) {
                return false;
            }
        }
        return true;
    }

    static List<Tier> tiers(String spec) {
        if (spec == null || spec.isBlank()) {
            throw new IllegalArgumentException("Tier spec is required");
        }
        String[] parts = spec.split(";", -1);
        List<Tier> tiers = new ArrayList<>(parts.length);
        for (String part : parts) {
            String[] fields = part.split("\\|", -1);
            if (fields.length != 3) {
                throw new IllegalArgumentException("Tier spec is malformed");
            }
            tiers.add(new Tier(Integer.parseInt(fields[0]), fields[1], new BigDecimal(fields[2])));
        }
        return List.copyOf(tiers);
    }

    static String tierSpec(List<Tier> tiers) {
        StringBuilder spec = new StringBuilder();
        for (int i = 0; i < tiers.size(); i++) {
            Tier tier = tiers.get(i);
            if (i > 0) {
                spec.append(';');
            }
            spec.append(tier.minimumQuantity()).append('|').append(tier.action()).append('|')
                    .append(PolicySchemas.plain(tier.value()));
        }
        return spec.toString();
    }

    private static void write(Condition condition, StringBuilder encoded) {
        encoded.append(condition.operator());
        if ("EQ".equals(condition.operator())) {
            encoded.append(',').append(condition.field()).append(',').append(condition.value());
            return;
        }
        encoded.append('<');
        List<Condition> nodes = children(condition);
        for (int i = 0; i < nodes.size(); i++) {
            if (i > 0) {
                encoded.append('|');
            }
            write(nodes.get(i), encoded);
        }
        encoded.append('>');
    }

    private static List<Condition> children(Condition condition) {
        return condition.children() == null ? List.of() : condition.children();
    }

    private static boolean equalsField(QuoteLineItemFact line, QuoteFact quote, String field, String value) {
        String actual = switch (field) {
            case "PRODUCT" -> line.getProductExternalId();
            case "REGION" -> quote.getString("region");
            case "SEGMENT" -> quote.getString("segment");
            case "DEAL_TYPE" -> quote.getSubscriptionType();
            default -> null;
        };
        return value.equals(actual);
    }

    private static final class Parser {
        private final String text;
        private int index;

        private Parser(String text) {
            this.text = text;
        }

        private Condition parseNode() {
            String operator = readLetters();
            if ("EQ".equals(operator)) {
                expect(',');
                String field = readToken();
                expect(',');
                String value = readToken();
                return new Condition(operator, field, value, null);
            }
            if (!"ALL".equals(operator) && !"ANY".equals(operator)) {
                throw new PolicyValidationException("CONDITION", "Unknown condition operator");
            }
            expect('<');
            List<Condition> nodes = new ArrayList<>();
            nodes.add(parseNode());
            while (index < text.length() && text.charAt(index) == '|') {
                index++;
                nodes.add(parseNode());
            }
            expect('>');
            return new Condition(operator, null, null, nodes);
        }

        private String readLetters() {
            int start = index;
            while (index < text.length() && Character.isLetter(text.charAt(index))) {
                index++;
            }
            if (start == index) {
                throw new PolicyValidationException("CONDITION", "Condition encoding is missing an operator");
            }
            return text.substring(start, index);
        }

        private String readToken() {
            int start = index;
            while (index < text.length()) {
                char current = text.charAt(index);
                if (current == ',' || current == '|' || current == '<' || current == '>') {
                    break;
                }
                index++;
            }
            if (start == index) {
                throw new PolicyValidationException("CONDITION", "Condition encoding is missing a token");
            }
            return text.substring(start, index);
        }

        private void expect(char expected) {
            if (index >= text.length() || text.charAt(index) != expected) {
                throw new PolicyValidationException("CONDITION", "Condition encoding is malformed");
            }
            index++;
        }
    }
}
