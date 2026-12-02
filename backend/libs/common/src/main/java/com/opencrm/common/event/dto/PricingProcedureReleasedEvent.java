package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

/**
 * Event published when a pricing procedure version is released (DRG-432 / BC-03-02).
 * Topic: cpq.pricing.procedure.released
 * Publisher: pricing-service
 *
 * <p>{@code versionNumber} is a local integer per {@code procedureKey}, not a BC-18 revision.
 * {@code stages} is in execution order.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class PricingProcedureReleasedEvent {
    private Long procedureId;
    private String procedureUuid;
    private String procedureKey;
    private Integer versionNumber;
    private List<String> stages;
    private Instant releasedAt;
}
