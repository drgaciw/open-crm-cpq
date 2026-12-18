package com.opencrm.pricing.rule;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reviewed summaries for the exact V2/V3 seed bodies, including the V7 import header
 * and the exact guarded replacements from V8. Any other DRL is unreviewed.
 */
public final class SeededRuleCatalog {

    /**
     * Header from {@code V7__add_managed_seed_rule_imports.sql}. Line-ending normalized.
     */
    static final String MANAGED_IMPORT_HEADER = """
            package com.opencrm.pricing.rules;
            import com.opencrm.rules.model.QuoteFact;
            import com.opencrm.rules.model.QuoteLineItemFact;
            import com.opencrm.rules.model.CustomerFact;
            """;

    public static final String CUSTOM_DRL_NOTE =
            "This rule text is not a reviewed seed template. Conditions are shown only from the stored condition group. Custom DRL is not interpreted.";

    private static final Pattern SEEDED_BODY = Pattern.compile("'(rule \"[\\s\\S]*?\\nend)'");
    private static final Pattern RULE_NAME = Pattern.compile("rule \"([^\"]+)\"");

    private static final Map<String, SeededRuleReview> BY_EXACT_CONTENT = index();

    private SeededRuleCatalog() {
    }

    public static Optional<SeededRuleReview> review(String content) {
        if (content == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_EXACT_CONTENT.get(normalize(content)));
    }

    static List<String> seedBodies() {
        List<String> bodies = new ArrayList<>();
        bodies.addAll(extract("/db/migration/V2__seed_default_rules.sql"));
        bodies.addAll(extract("/db/migration/V3__seed_metric_gated_policy_rules.sql"));
        return List.copyOf(bodies);
    }

    static String normalize(String content) {
        return content.replace("\r\n", "\n");
    }

    private static Map<String, SeededRuleReview> index() {
        Map<String, DraftReview> byName = reviewsByName();
        Map<String, SeededRuleReview> byContent = new LinkedHashMap<>();
        for (String body : seedBodies()) {
            Matcher name = RULE_NAME.matcher(body);
            if (!name.find()) {
                continue;
            }
            DraftReview review = byName.get(name.group(1));
            if (review == null || !review.requiredInBody(body)) {
                continue;
            }
            byContent.put(body, review.publish());
            byContent.put(normalize(MANAGED_IMPORT_HEADER) + body, review.publish());
        }
        // Reproduce only V8's literal replacements on known V7 seeds. Never rewrite submitted DRL.
        String migration = normalize(read("/db/migration/V8__guard_managed_seed_optional_inputs.sql"));
        Matcher guards = Pattern.compile("SET content = replace\\(rule\\.content, '([^']+)', '([^']+)'\\)").matcher(migration);
        while (guards.find()) {
            String before = guards.group(1);
            String after = guards.group(2);
            for (String body : seedBodies()) {
                String seeded = MANAGED_IMPORT_HEADER + body;
                if (body.contains(before) && byContent.containsKey(seeded)) {
                    byContent.put(seeded.replace(before, after), byContent.get(seeded));
                }
            }
        }
        return Map.copyOf(byContent);
    }

    static List<String> bodiesMatching(Predicate<SeededRuleReview> matches) {
        return BY_EXACT_CONTENT.entrySet().stream().filter(e -> matches.test(e.getValue()))
                .map(Map.Entry::getKey).toList();
    }

    private static List<String> extract(String classpathResource) {
        String sql = normalize(read(classpathResource));
        Matcher matcher = SEEDED_BODY.matcher(sql);
        List<String> bodies = new ArrayList<>();
        while (matcher.find()) {
            bodies.add(matcher.group(1));
        }
        return bodies;
    }

    private static String read(String classpathResource) {
        try (InputStream in = SeededRuleCatalog.class.getResourceAsStream(classpathResource)) {
            if (in == null) {
                throw new IllegalStateException("Missing seed migration " + classpathResource);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, DraftReview> reviewsByName() {
        Map<String, DraftReview> reviews = new LinkedHashMap<>();
        reviews.put("Named Seat Volume Discount", new DraftReview(
                "rule-001",
                "Named-seat SaaS lines with a term of at least 12 months get a quantity tier discount on list price.",
                List.of(
                        "Quantity 1000 or more: 18% discount",
                        "Quantity 500–999: 12% discount",
                        "Quantity 100–499: 7% discount",
                        "Quantity under 100: no volume discount"),
                List.of("0.18", "0.12", "0.07", "SAAS_SEAT_NAMED", "durationInMonths >= 12")));
        reviews.put("Usage Overage Charge", new DraftReview(
                "rule-002",
                "When actual usage exceeds included units, overage amount is the overage rate multiplied by actual units minus included units.",
                List.of(),
                List.of("overageUnits", "overageRate", "includedUnits")));
        reviews.put("Perpetual Maintenance Price", new DraftReview(
                "rule-003",
                "On-prem perpetual licenses set annual maintenance to 22% of list price and record the standard maintenance tier.",
                List.of("Maintenance rate: 22% of list price", "Maintenance tier: STANDARD"),
                List.of("0.22", "STANDARD", "ONPREM_PERPETUAL")));
        reviews.put("Core License Pack Floor", new DraftReview(
                "rule-004",
                "On-prem core licenses with a core count above zero bill in whole packs of 16 cores, rounded up.",
                List.of("Minimum pack size: 16 cores", "Billable cores round up to the next multiple of 16"),
                List.of("minPack = 16", "ONPREM_CORE")));
        reviews.put("Perpetual to SaaS Migration Credit", new DraftReview(
                "rule-005",
                "When a perpetual entitlement and the migration program are both active, a credit of 30% of perpetual book value is applied.",
                List.of("Migration credit: 30% of perpetual book value"),
                List.of("0.30", "hasPerpetualEntitlement", "migrationProgramActive")));
        reviews.put("Route Approval for Margin Exception", new DraftReview(
                "rule-006",
                "When estimated margin is below 35%, the quote is routed to Deal Desk with approval state pending.",
                List.of("Margin below 35%: approval tier DEAL_DESK, approval state PENDING"),
                List.of("0.35", "DEAL_DESK", "PENDING")));
        reviews.put("Amendment Proration", new DraftReview(
                "rule-007",
                "Amendment deals prorate the amendment delta by remaining term days divided by full term days, and copy the master contract co-term date.",
                List.of(),
                List.of("remainingTermDays", "fullTermDays", "prorationAdjustment", "AMENDMENT")));
        reviews.put("Renewal Uplift and Retention Offer", new DraftReview(
                "rule-008",
                "Renewal deals use an 8% uplift, reduced to 3% with 12-month price protection when churn score is above 70.",
                List.of(
                        "Churn score above 70: 3% uplift and retention offer ENABLE_12M_PRICE_PROTECTION",
                        "Otherwise on a renewal: 8% uplift"),
                List.of("0.08", "0.03", "ENABLE_12M_PRICE_PROTECTION", "RENEWAL")));
        reviews.put("TCV-based Pricing Tiers", new DraftReview(
                "rule-009",
                "When TCV is present and final price is unset, quote final price is base price times a TCV tier multiplier.",
                List.of(
                        "TCV 5,000,000 or more: multiplier 1.20",
                        "TCV 2,000,000 or more and below 5,000,000: multiplier 1.15",
                        "TCV 500,000 or more and below 2,000,000: multiplier 1.10",
                        "TCV below 500,000: multiplier 1.00"),
                List.of("5000000", "1.20", "2000000", "1.15", "500000", "1.10")));
        reviews.put("ACV-based Minimum Commitment", new DraftReview(
                "rule-010",
                "When ACV is present, final price is raised to the ACV band minimum commitment if it is below that floor.",
                List.of(
                        "ACV below 50,000: minimum commitment 50,000",
                        "ACV from 50,000 and below 100,000: minimum commitment 100,000",
                        "ACV 100,000 or more: no minimum commitment from this rule"),
                List.of("50000", "100000", "minCommitment")));
        reviews.put("Churn Risk Adjustment", new DraftReview(
                "rule-011",
                "Non-renewal deals with a churn score apply a quote-level adjustment. Renewals stay on Renewal Uplift and Retention Offer.",
                List.of(
                        "Churn score above 70: −5% adjustment",
                        "Churn score above 50 and up to 70: −3% adjustment",
                        "Churn score 50 or below: no adjustment",
                        "Renewal deals: this rule does not apply"),
                List.of("-0.05", "-0.03", "RENEWAL")));
        return reviews;
    }

    private static final class DraftReview {
        private final String templateId;
        private final String summary;
        private final List<String> tierEffects;
        private final List<String> requiredSnippets;

        private DraftReview(String templateId, String summary, List<String> tierEffects, List<String> requiredSnippets) {
            this.templateId = templateId;
            this.summary = summary;
            this.tierEffects = tierEffects;
            this.requiredSnippets = requiredSnippets;
        }

        private boolean requiredInBody(String body) {
            return requiredSnippets.stream().allMatch(body::contains);
        }

        private SeededRuleReview publish() {
            return new SeededRuleReview(templateId, summary, tierEffects);
        }
    }
}
