package com.opencrm.pricing.commitment;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.ratetier.RateTierDto;
import com.opencrm.pricing.ratetier.RateTierModel;
import com.opencrm.pricing.ratetier.RateTierScheduleDto;
import com.opencrm.pricing.ratetier.RateTierService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static com.opencrm.pricing.commitment.MinimumSpendTest.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CommitmentPreviewTest {
    private final RateTierService rates = mock(RateTierService.class);
    private final CommitmentPreview preview = new CommitmentPreview(rates, new CommitmentProperties(true));

    private void schedule(String rate) {
        when(rates.getByUuid("tenant", "rates")).thenReturn(new RateTierScheduleDto(
                "rates", "tenant", "API", "calls", "USD", RateTierModel.GRADUATED, "call",
                START, END, 3, null, List.of(
                new RateTierDto(1, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal(rate), BigDecimal.ZERO),
                new RateTierDto(2, BigDecimal.ONE, null, new BigDecimal(rate), BigDecimal.ZERO)), null));
    }

    private CommitmentPreview.Request request(int version) {
        return new CommitmentPreview.Request(TERMS, List.of(new CommitmentPreview.Estimate(
                "rates", version, "USAGE", BigDecimal.valueOf(8700), BigDecimal.valueOf(10000),
                BigDecimal.valueOf(11200))), List.of());
    }

    @Test
    void n4Ac1_lowExpectedHighReplayTheSameTenantSchedule() {
        schedule("1");
        var result = preview.preview("tenant", request(3));
        assertThat(result.low().due()).isEqualByComparingTo("1300");
        assertThat(result.expected().due()).isZero();
        assertThat(result.high().eligibleBilled()).isEqualByComparingTo("11200");
        assertThat(result.high().due()).isZero();
        assertThat(preview.preview("tenant", request(3))).isEqualTo(result);
        assertThatThrownBy(() -> preview.preview("tenant", request(4))).isInstanceOf(BusinessException.class);
    }

    @Test
    void a6_quoteUsesSignedGraduatedSlices() {
        schedule("0.005");
        var estimate = new CommitmentPreview.Estimate("rates", 3, "USAGE",
                BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.TWO);
        var result = preview.preview("tenant", new CommitmentPreview.Request(TERMS, List.of(estimate), List.of()));
        assertThat(result.high().eligibleBilled()).isEqualByComparingTo("0.02");
        assertThat(result.high().lines().getFirst().charge().scheduleVersion()).isEqualTo(3);
    }

    @Test
    void disabledOrMissingTenantNeverReadsRates() {
        assertThatThrownBy(() -> new CommitmentPreview(rates, new CommitmentProperties(false))
                .preview("tenant", request(3))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> preview.preview(" ", request(3))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(rates);
    }
}
