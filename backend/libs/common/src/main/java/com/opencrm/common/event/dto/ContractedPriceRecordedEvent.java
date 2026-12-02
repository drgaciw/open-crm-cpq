package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Event published when a contracted price is recorded (DRG-436 / BC-03-06).
 * Topic: cpq.pricing.contracted-price.recorded
 * Publisher: pricing-service
 *
 * <p>A {@code null} {@code validTo} means the price is open ended. {@code agreementReference} may be {@code null}.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ContractedPriceRecordedEvent {
    private String contractedPriceId;
    private String customerExternalId;
    private String productExternalId;
    private String currencyCode;
    private BigDecimal unitPrice;
    private LocalDate validFrom;
    private LocalDate validTo;
    private String agreementReference;
    private Instant recordedAt;
}
