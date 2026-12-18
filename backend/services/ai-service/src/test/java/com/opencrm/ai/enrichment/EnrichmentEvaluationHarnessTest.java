package com.opencrm.ai.enrichment;

import com.opencrm.ai.enrichment.EnrichmentEvalDataset.EnrichmentEvalCase;
import com.opencrm.ai.enrichment.EnrichmentEvaluationHarness.BandMetrics;
import com.opencrm.ai.enrichment.EnrichmentEvaluationHarness.EnrichmentEvaluationReport;
import com.opencrm.ai.enrichment.EnrichmentEvaluationHarness.EvaluationThresholds;
import com.opencrm.ai.enrichment.EnrichmentModels.ConfidenceBand;
import com.opencrm.ai.enrichment.EnrichmentModels.SubjectType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

@Tag("unit")
@DisplayName("DRG-513 AC-6: EnrichmentEvaluationHarness per-band precision & enablement gate")
class EnrichmentEvaluationHarnessTest {

    @Test
    void evaluatesImmutableLabelledDatasetReportingExactPrecisionPerBand() {
        List<EnrichmentEvalCase> dataset = EnrichmentEvalDataset.defaultDataset();
        assertThat(dataset).hasSizeGreaterThanOrEqualTo(12);
        assertThat(dataset).extracting(enrichmentEvalCase -> enrichmentEvalCase.subjectType())
                .contains(SubjectType.CONTACT, SubjectType.ORGANIZATION);
        assertThat(dataset).extracting(enrichmentEvalCase -> enrichmentEvalCase.band())
                .contains(ConfidenceBand.HIGH, ConfidenceBand.MEDIUM, ConfidenceBand.LOW);

        EnrichmentProperties properties = new EnrichmentProperties();
        EnrichmentEvaluationHarness harness = new EnrichmentEvaluationHarness(properties);
        EnrichmentEvaluationReport report = harness.evaluateDefault();

        BandMetrics high = report.perBand().get(ConfidenceBand.HIGH);
        assertThat(high.truePositives()).isEqualTo(5);
        assertThat(high.falsePositives()).isEqualTo(0);
        assertThat(high.precision()).isCloseTo(1.00, within(0.0001));

        BandMetrics medium = report.perBand().get(ConfidenceBand.MEDIUM);
        assertThat(medium.truePositives()).isEqualTo(4);
        assertThat(medium.falsePositives()).isEqualTo(1);
        assertThat(medium.precision()).isCloseTo(0.80, within(0.0001));

        BandMetrics low = report.perBand().get(ConfidenceBand.LOW);
        assertThat(low.truePositives()).isEqualTo(2);
        assertThat(low.falsePositives()).isEqualTo(3);
        assertThat(low.precision()).isCloseTo(0.40, within(0.0001));

        assertThat(report.totalCases()).isEqualTo(15);
        assertThat(report.totalTruePositives()).isEqualTo(11);
        assertThat(report.totalFalsePositives()).isEqualTo(4);
        assertThat(report.overallPrecision()).isCloseTo(11.0 / 15.0, within(0.0001));
        assertThat(report.meetsEnablementGate()).isTrue();
        assertThat(report.failedChecks()).isEmpty();
    }

    @Test
    void blocksEnablementGateWhenBandOrOverallPrecisionFallsBelowThreshold() {
        List<EnrichmentEvalCase> weakSet = List.of(
                new EnrichmentEvalCase("w-1", SubjectType.CONTACT, "title", ConfidenceBand.HIGH, "CTO", "CTO", true, "https://a.example"),
                new EnrichmentEvalCase("w-2", SubjectType.CONTACT, "title", ConfidenceBand.HIGH, "CEO", "VP", false, "https://a.example"),
                new EnrichmentEvalCase("w-3", SubjectType.ORGANIZATION, "industry", ConfidenceBand.MEDIUM, "FinTech", "Retail", false, "https://b.example"),
                new EnrichmentEvalCase("w-4", SubjectType.ORGANIZATION, "industry", ConfidenceBand.LOW, "SaaS", "SaaS", true, "https://c.example")
        );

        EnrichmentEvaluationHarness harness = new EnrichmentEvaluationHarness(new EnrichmentProperties());
        EnrichmentEvaluationReport report = harness.evaluate(weakSet, new EvaluationThresholds(0.85, 0.65, 0.70));

        assertThat(report.perBand().get(ConfidenceBand.HIGH).precision()).isCloseTo(0.50, within(0.0001));
        assertThat(report.perBand().get(ConfidenceBand.MEDIUM).precision()).isCloseTo(0.00, within(0.0001));
        assertThat(report.overallPrecision()).isCloseTo(0.50, within(0.0001));
        assertThat(report.meetsEnablementGate()).isFalse();
        assertThat(report.failedChecks()).hasSize(3);
    }
}
