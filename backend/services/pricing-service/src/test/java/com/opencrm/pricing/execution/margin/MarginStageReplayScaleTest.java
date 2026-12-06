package com.opencrm.pricing.execution.margin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.pricing.execution.PricingAuditLog;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.waterfall.PricingContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DRG-979: a margin replay hands back the recorded decimals exactly, scale included. 99.10 must not come back as
 * 99.1, nor a 20-digit amount with a trailing zero lose that zero.
 */
@Tag("unit")
@DisplayName("DRG-979: margin replay keeps the scale of recorded decimals")
class MarginStageReplayScaleTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @Test
    @DisplayName("findReplay returns 99.10, 0.500 and a 20-digit amount with a trailing zero at their recorded scale")
    void replayKeepsScale() throws Exception {
        MarginAssessment replay = replay("{\"margin\":{\"source\":\"cost-basis\",\"quoteMarginFraction\":99.10,"
                + "\"lines\":[{\"lineIndex\":0,\"net\":123456789012345678.90,\"cost\":0.500,\"marginFraction\":10.00}]}}");

        assertThat(replay.getReplayedFromAuditId()).isEqualTo("audit-1");
        assertExact(replay.getQuoteMarginFraction(), "99.10", 2);
        LineMargin line = replay.getLines().get(0);
        assertExact(line.getNet(), "123456789012345678.90", 2);
        assertExact(line.getCost(), "0.500", 3);
        assertExact(line.getMarginFraction(), "10.00", 2);
    }

    @Test
    @DisplayName("a ramp period's nested unit cost evidence (unitCost and component amounts) keeps its scale")
    void nestedRampPeriodKeepsScale() throws Exception {
        MarginAssessment replay = replay("{\"margin\":{\"source\":\"cost-basis\",\"lines\":[{\"lineIndex\":0,"
                + "\"periods\":[{\"sequence\":1,\"net\":1200.00,\"migrationCredit\":0.10,\"cost\":300.500,\"marginFraction\":74.96,"
                + "\"unitCost\":{\"productExternalId\":\"P1\",\"unitCost\":12.340,\"version\":3,"
                + "\"components\":{\"hosting\":8.100,\"support\":4.240}}}]}]}}");

        PeriodMargin period = replay.getLines().get(0).getPeriods().get(0);
        assertExact(period.getNet(), "1200.00", 2);
        assertExact(period.getMigrationCredit(), "0.10", 2);
        assertExact(period.getCost(), "300.500", 3);
        assertExact(period.getUnitCost().getUnitCost(), "12.340", 3);
        assertExact(period.getUnitCost().getComponents().get("hosting"), "8.100", 3);
        assertExact(period.getUnitCost().getComponents().get("support"), "4.240", 3);
        assertThat(period.getUnitCost().getVersion()).isEqualTo(3L);
    }

    @Test
    @DisplayName("exponent form 1E+2 is read by the exact reader as BigDecimal 1E+2 (scale -2), equal in value to 100")
    void exponentFormIsKeptAsRecorded() throws Exception {
        MarginAssessment replay = replay(
                "{\"margin\":{\"source\":\"cost-basis\",\"quoteMarginFraction\":1E+2,\"lines\":[]}}");

        BigDecimal fraction = replay.getQuoteMarginFraction();
        // What the exact reader yields, not a normalisation: unscaled value 1 with scale -2.
        assertThat(fraction).isEqualByComparingTo("100");
        assertThat(fraction.scale()).isEqualTo(-2);
        assertThat(fraction.toString()).isEqualTo("1E+2");
    }

    @Test
    @DisplayName("negative values keep their sign and scale")
    void negativeKeepsScale() throws Exception {
        MarginAssessment replay = replay("{\"margin\":{\"source\":\"cost-basis\",\"quoteMarginFraction\":-12.50,"
                + "\"lines\":[{\"lineIndex\":0,\"net\":-0.100,\"cost\":-1000.00}]}}");

        assertExact(replay.getQuoteMarginFraction(), "-12.50", 2);
        assertExact(replay.getLines().get(0).getNet(), "-0.100", 3);
        assertExact(replay.getLines().get(0).getCost(), "-1000.00", 2);
    }

    @Test
    @DisplayName("null and absent decimals stay null, and an explicit zero keeps its scale")
    void nullsStayNull() throws Exception {
        MarginAssessment replay = replay("{\"margin\":{\"source\":\"cost-basis\",\"quoteMarginFraction\":null,"
                + "\"lines\":[{\"lineIndex\":0,\"net\":0.00,\"cost\":null,\"unitCost\":null,"
                + "\"missingCostReason\":\"NO_COST\"}]}}");

        assertThat(replay.getQuoteMarginFraction()).isNull();
        LineMargin line = replay.getLines().get(0);
        assertThat(line.getCost()).isNull();
        assertThat(line.getMarginFraction()).isNull();
        assertThat(line.getUnitCost()).isNull();
        assertExact(line.getNet(), "0.00", 2);
    }

    /** Replays the recorded trace for a context whose own JSON is the recorded input snapshot. */
    private MarginAssessment replay(String trace) throws Exception {
        PricingContext context = PricingContext.builder().quoteExternalId("Q-979").currency("USD").build();
        PricingAuditLog audit = PricingAuditLog.builder().uuid("audit-1").quoteExternalId("Q-979")
                .inputSnapshot(mapper.writeValueAsString(context)).waterfallTrace(trace).build();
        PricingAuditLogRepository repository = mock(PricingAuditLogRepository.class);
        when(repository.findTop20ByQuoteExternalIdAndWaterfallTraceStartingWithOrderByExecutedAtDescIdDesc(
                anyString(), anyString())).thenReturn(List.of(audit));
        MarginStage stage = new MarginStage(mock(CostBasisMarginEvaluator.class), repository, mapper);
        MarginAssessment replay = stage.findReplay(context);
        assertThat(replay).isNotNull();
        return replay;
    }

    private static void assertExact(BigDecimal actual, String expected, int scale) {
        assertThat(actual).isEqualByComparingTo(new BigDecimal(expected));
        assertThat(actual.scale()).isEqualTo(scale);
        assertThat(actual.toPlainString()).isEqualTo(expected);
    }
}
