package com.opencrm.ai.enrichment;

import com.opencrm.ai.enrichment.EnrichmentEvalDataset.EnrichmentEvalCase;
import com.opencrm.ai.enrichment.EnrichmentModels.ConfidenceBand;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Evaluation harness for DRG-513 contact and organization enrichment (ADR-028).
 *
 * <p>Measures precision per confidence band ({@code HIGH}, {@code MEDIUM}, {@code LOW}) and
 * overall precision against a labelled dataset before any tenant may enable enrichment.
 */
@Component
public class EnrichmentEvaluationHarness {

    public record EvaluationThresholds(
            double minHighBandPrecision,
            double minMediumBandPrecision,
            double minOverallPrecision) {

        public static EvaluationThresholds from(EnrichmentProperties properties) {
            return new EvaluationThresholds(
                    properties.getMinHighBandPrecision(),
                    properties.getMinMediumBandPrecision(),
                    properties.getMinOverallPrecision());
        }
    }

    public record BandMetrics(
            ConfidenceBand band,
            int total,
            int truePositives,
            int falsePositives,
            double precision) {
    }

    public record EnrichmentEvaluationReport(
            Map<ConfidenceBand, BandMetrics> perBand,
            int totalCases,
            int totalTruePositives,
            int totalFalsePositives,
            double overallPrecision,
            boolean meetsEnablementGate,
            List<String> failedChecks) {

        public EnrichmentEvaluationReport {
            perBand = Collections.unmodifiableMap(new EnumMap<>(perBand));
            failedChecks = List.copyOf(failedChecks);
        }
    }

    private final EnrichmentProperties properties;

    public EnrichmentEvaluationHarness(EnrichmentProperties properties) {
        this.properties = properties;
    }

    public EnrichmentEvaluationReport evaluateDefault() {
        return evaluate(EnrichmentEvalDataset.defaultDataset(), EvaluationThresholds.from(properties));
    }

    public EnrichmentEvaluationReport evaluate(List<EnrichmentEvalCase> cases, EvaluationThresholds thresholds) {
        if (cases == null || cases.isEmpty()) {
            throw new IllegalArgumentException("At least one labelled evaluation case is required");
        }
        if (thresholds == null) {
            throw new IllegalArgumentException("thresholds are required");
        }
        Map<ConfidenceBand, int[]> counts = new EnumMap<>(ConfidenceBand.class);
        for (ConfidenceBand band : ConfidenceBand.values()) {
            counts.put(band, new int[2]); // [0] = tp, [1] = fp
        }
        int totalTp = 0;
        int totalFp = 0;
        for (EnrichmentEvalCase c : cases) {
            int[] bucket = counts.get(c.band());
            if (c.groundTruthCorrect()) {
                bucket[0]++;
                totalTp++;
            } else {
                bucket[1]++;
                totalFp++;
            }
        }
        Map<ConfidenceBand, BandMetrics> perBand = new EnumMap<>(ConfidenceBand.class);
        for (ConfidenceBand band : ConfidenceBand.values()) {
            int tp = counts.get(band)[0];
            int fp = counts.get(band)[1];
            int total = tp + fp;
            double precision = total == 0 ? 0.0 : (double) tp / total;
            perBand.put(band, new BandMetrics(band, total, tp, fp, precision));
        }
        int totalCases = totalTp + totalFp;
        double overallPrecision = totalCases == 0 ? 0.0 : (double) totalTp / totalCases;

        List<String> failed = new ArrayList<>();
        BandMetrics high = perBand.get(ConfidenceBand.HIGH);
        if (high.total() == 0 || high.precision() < thresholds.minHighBandPrecision()) {
            failed.add(String.format("HIGH band precision %.4f below required %.4f",
                    high.precision(), thresholds.minHighBandPrecision()));
        }
        BandMetrics medium = perBand.get(ConfidenceBand.MEDIUM);
        if (medium.total() == 0 || medium.precision() < thresholds.minMediumBandPrecision()) {
            failed.add(String.format("MEDIUM band precision %.4f below required %.4f",
                    medium.precision(), thresholds.minMediumBandPrecision()));
        }
        if (overallPrecision < thresholds.minOverallPrecision()) {
            failed.add(String.format("Overall precision %.4f below required %.4f",
                    overallPrecision, thresholds.minOverallPrecision()));
        }
        return new EnrichmentEvaluationReport(
                perBand, totalCases, totalTp, totalFp, overallPrecision, failed.isEmpty(), failed);
    }
}
