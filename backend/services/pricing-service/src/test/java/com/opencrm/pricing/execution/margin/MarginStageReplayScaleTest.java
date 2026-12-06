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
        PricingContext context = PricingContext.builder().quoteExternalId("Q-979").currency("USD").build();
        String trace = "{\"margin\":{\"source\":\"cost-basis\",\"quoteMarginFraction\":99.10,\"lines\":[{\"lineIndex\":0,"
                + "\"net\":123456789012345678.90,\"cost\":0.500,\"marginFraction\":10.00}]}}";
        PricingAuditLog audit = PricingAuditLog.builder().uuid("audit-1").quoteExternalId("Q-979")
                .inputSnapshot(mapper.writeValueAsString(context)).waterfallTrace(trace).build();
        PricingAuditLogRepository repository = mock(PricingAuditLogRepository.class);
        when(repository.findTop20ByQuoteExternalIdAndWaterfallTraceStartingWithOrderByExecutedAtDescIdDesc(
                anyString(), anyString())).thenReturn(List.of(audit));
        MarginStage stage = new MarginStage(mock(CostBasisMarginEvaluator.class), repository, mapper);

        MarginAssessment replay = stage.findReplay(context);

        assertThat(replay).isNotNull();
        assertThat(replay.getReplayedFromAuditId()).isEqualTo("audit-1");
        assertExact(replay.getQuoteMarginFraction(), "99.10", 2);
        LineMargin line = replay.getLines().get(0);
        assertExact(line.getNet(), "123456789012345678.90", 2);
        assertExact(line.getCost(), "0.500", 3);
        assertExact(line.getMarginFraction(), "10.00", 2);
    }

    private static void assertExact(BigDecimal actual, String expected, int scale) {
        assertThat(actual).isEqualByComparingTo(new BigDecimal(expected));
        assertThat(actual.scale()).isEqualTo(scale);
        assertThat(actual.toPlainString()).isEqualTo(expected);
    }
}
