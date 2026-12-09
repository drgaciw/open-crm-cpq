package com.opencrm.quote.quote;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * DRG-593 optional prior-term usage context carried on a renewal continuation request.
 *
 * <p>Defaults to opt-out ({@code optIn = false}) and excluded from pricing snapshots
 * ({@code declaredInPricingPolicy = false}). Informational opt-in context is recorded in
 * continuation audit metadata without altering unit price or extended amount unless explicitly
 * declared in the pricing policy.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class PriorTermUsageContext {

    @Builder.Default
    private boolean optIn = false;

    private String metricCode;

    @PositiveOrZero
    private BigDecimal measuredQuantity;

    private LocalDate periodStart;

    private LocalDate periodEnd;

    @Builder.Default
    private boolean declaredInPricingPolicy = false;

    @JsonIgnore
    public boolean isIncludedInPricingSnapshot() {
        return optIn && declaredInPricingPolicy;
    }
}
