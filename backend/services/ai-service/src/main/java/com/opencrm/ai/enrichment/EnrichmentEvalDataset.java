package com.opencrm.ai.enrichment;

import com.opencrm.ai.enrichment.EnrichmentModels.ConfidenceBand;
import com.opencrm.ai.enrichment.EnrichmentModels.SubjectType;

import java.util.List;

/**
 * Immutable labelled evaluation dataset for DRG-513 contact and organization enrichment (ADR-028).
 *
 * <p>Contains 15 labelled cases spanning {@code HIGH}, {@code MEDIUM}, and {@code LOW} confidence
 * bands across both contact and organization attributes so precision per band can be measured
 * before enabling enrichment for any tenant.
 */
public final class EnrichmentEvalDataset {

    public record EnrichmentEvalCase(
            String caseId,
            SubjectType subjectType,
            String fieldKey,
            ConfidenceBand band,
            String predictedValue,
            String expectedValue,
            boolean groundTruthCorrect,
            String sourceUrl) {
    }

    private static final List<EnrichmentEvalCase> DEFAULT_CASES = List.of(
            // HIGH band: 5/5 true positives -> precision 1.00
            new EnrichmentEvalCase("eval-high-01", SubjectType.CONTACT, "title", ConfidenceBand.HIGH,
                    "VP of Engineering", "VP of Engineering", true, "https://acme.example/leadership"),
            new EnrichmentEvalCase("eval-high-02", SubjectType.ORGANIZATION, "industry", ConfidenceBand.HIGH,
                    "Industrial Automation", "Industrial Automation", true, "https://acme.example/about"),
            new EnrichmentEvalCase("eval-high-03", SubjectType.ORGANIZATION, "website", ConfidenceBand.HIGH,
                    "https://acme.example", "https://acme.example", true, "https://acme.example"),
            new EnrichmentEvalCase("eval-high-04", SubjectType.CONTACT, "linkedin_url", ConfidenceBand.HIGH,
                    "https://linkedin.example/in/ada-lovelace", "https://linkedin.example/in/ada-lovelace", true,
                    "https://acme.example/team/ada"),
            new EnrichmentEvalCase("eval-high-05", SubjectType.ORGANIZATION, "company_size", ConfidenceBand.HIGH,
                    "500-1000", "500-1000", true, "https://acme.example/press-kit"),

            // MEDIUM band: 4/5 true positives, 1 false positive -> precision 0.80
            new EnrichmentEvalCase("eval-med-01", SubjectType.CONTACT, "title", ConfidenceBand.MEDIUM,
                    "Director of Revenue Operations", "Director of Revenue Operations", true,
                    "https://conf.example/speakers/2026"),
            new EnrichmentEvalCase("eval-med-02", SubjectType.ORGANIZATION, "industry", ConfidenceBand.MEDIUM,
                    "Cloud Security", "Cloud Security", true, "https://directory.example/northwind"),
            new EnrichmentEvalCase("eval-med-03", SubjectType.ORGANIZATION, "location", ConfidenceBand.MEDIUM,
                    "Austin, TX", "Austin, TX", true, "https://directory.example/northwind"),
            new EnrichmentEvalCase("eval-med-04", SubjectType.CONTACT, "location", ConfidenceBand.MEDIUM,
                    "Chicago, IL", "Chicago, IL", true, "https://blog.example/authors/sam"),
            new EnrichmentEvalCase("eval-med-05", SubjectType.ORGANIZATION, "company_size", ConfidenceBand.MEDIUM,
                    "50-100", "250-500", false, "https://stale-listing.example/northwind"),

            // LOW band: 2/5 true positives, 3 false positives -> precision 0.40
            new EnrichmentEvalCase("eval-low-01", SubjectType.CONTACT, "title", ConfidenceBand.LOW,
                    "Software Engineer", "Software Engineer", true, "https://forum.example/u/pat"),
            new EnrichmentEvalCase("eval-low-02", SubjectType.ORGANIZATION, "industry", ConfidenceBand.LOW,
                    "Logistics", "Logistics", true, "https://news.example/snippet-42"),
            new EnrichmentEvalCase("eval-low-03", SubjectType.CONTACT, "title", ConfidenceBand.LOW,
                    "Chief Financial Officer", "Controller", false, "https://rumor.example/post-9"),
            new EnrichmentEvalCase("eval-low-04", SubjectType.ORGANIZATION, "company_size", ConfidenceBand.LOW,
                    "10000+", "200-500", false, "https://aggregator.example/guess"),
            new EnrichmentEvalCase("eval-low-05", SubjectType.CONTACT, "linkedin_url", ConfidenceBand.LOW,
                    "https://linkedin.example/in/wrong-homonym", "https://linkedin.example/in/alex-chen-cpq", false,
                    "https://search.example/homonym")
    );

    private EnrichmentEvalDataset() {
    }

    public static List<EnrichmentEvalCase> defaultDataset() {
        return DEFAULT_CASES;
    }
}
