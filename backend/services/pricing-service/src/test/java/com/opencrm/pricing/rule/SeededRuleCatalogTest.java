package com.opencrm.pricing.rule;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SeededRuleCatalogTest {

    private static final Map<String, String> V7_BODY_MD5 = Map.ofEntries(
            Map.entry("rule-001", "bfae16feb1d9b4fa3b02be7fc05a7d32"),
            Map.entry("rule-002", "6c0be02c57034d5ee338176728a9e010"),
            Map.entry("rule-003", "bb4cb5d8048705488fde498e7ff608aa"),
            Map.entry("rule-004", "12591b6addbc0ced517cde645181f1be"),
            Map.entry("rule-005", "b3f8d59c992a9bb1dfb8b38d8c6e81ba"),
            Map.entry("rule-006", "d0b5275a07b28f18a3b678c44a4254db"),
            Map.entry("rule-007", "09d476c40a621e7ea6c565a14488f4d4"),
            Map.entry("rule-008", "e40d373b37f5619701e6574cb5543336"),
            Map.entry("rule-009", "9fde44df9dadba79e937aead52711ba1"),
            Map.entry("rule-010", "39b229f2b5cc7fec2d061c2eb59d9091"),
            Map.entry("rule-011", "da3e75f0b3e294f5ce2cd5078a56451c"));

    @Test
    void v7HeaderMatchesTheMigrationPrefix() {
        assertThat(SeededRuleCatalog.MANAGED_IMPORT_HEADER).isEqualTo("""
                package com.opencrm.pricing.rules;
                import com.opencrm.rules.model.QuoteFact;
                import com.opencrm.rules.model.QuoteLineItemFact;
                import com.opencrm.rules.model.CustomerFact;
                """);
    }

    @Test
    void exactSeedBodiesMatchV7HashesAndKeepReviewedSummariesAfterTheImportHeader() {
        assertThat(SeededRuleCatalog.seedBodies()).hasSize(V7_BODY_MD5.size());
        for (String body : SeededRuleCatalog.seedBodies()) {
            SeededRuleReview review = SeededRuleCatalog.review(body).orElseThrow();
            assertThat(md5(body)).isEqualTo(V7_BODY_MD5.get(review.templateId()));
            assertThat(SeededRuleCatalog.review(SeededRuleCatalog.MANAGED_IMPORT_HEADER + body))
                    .contains(review);
            assertThat(review.summary()).isNotBlank();
        }
    }

    @Test
    void namedSeatTiersStayOnTheReviewedRates() {
        String body = bodyFor("rule-001");
        SeededRuleReview review = SeededRuleCatalog.review(body).orElseThrow();
        assertThat(review.tierEffects()).contains(
                "Quantity 1000 or more: 18% discount",
                "Quantity 500–999: 12% discount",
                "Quantity 100–499: 7% discount");
        assertThat(SeededRuleCatalog.review(body.replace("0.18", "0.19"))).isEmpty();
    }

    @Test
    void tcvChurnRenewalAndAcvTiersAreReviewedOnlyForTheExactBody() {
        assertThat(SeededRuleCatalog.review(bodyFor("rule-009")).orElseThrow().tierEffects())
                .anyMatch(line -> line.contains("1.20"));
        assertThat(SeededRuleCatalog.review(bodyFor("rule-008")).orElseThrow().tierEffects())
                .anyMatch(line -> line.contains("8%"));
        assertThat(SeededRuleCatalog.review(bodyFor("rule-011")).orElseThrow().tierEffects())
                .anyMatch(line -> line.contains("−5%"));
        assertThat(SeededRuleCatalog.review(bodyFor("rule-010")).orElseThrow().tierEffects())
                .anyMatch(line -> line.contains("50,000"));
        assertThat(SeededRuleCatalog.review(bodyFor("rule-009").replace("1.20", "1.25"))).isEmpty();
    }

    @Test
    void classpathDrlAndPartialSnippetsAreNotReviewed() throws Exception {
        String classpath = Files.readString(Path.of("src/main/resources/rules/volume-discount-named-seat.drl"));
        assertThat(SeededRuleCatalog.review(classpath)).isEmpty();
        assertThat(SeededRuleCatalog.review("rule \"Named Seat Volume Discount\"\nwhen\nthen\nend")).isEmpty();
        assertThat(SeededRuleCatalog.review("discount 0.18")).isEmpty();
        assertThat(SeededRuleCatalog.review(null)).isEmpty();
    }

    private static String bodyFor(String templateId) {
        return SeededRuleCatalog.seedBodies().stream()
                .filter(body -> SeededRuleCatalog.review(body).orElseThrow().templateId().equals(templateId))
                .findFirst()
                .orElseThrow();
    }

    private static String md5(String body) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(body.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
