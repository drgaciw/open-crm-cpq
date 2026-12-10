package com.opencrm.quote.lifecycle;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LifecycleChangeResponse {

    private UUID id;
    private String intent;
    private String initiationTrigger;
    private String status;
    private int revision;
    private Long version;
    private LocalDate actionDate;
    private LocalDate contractEffectiveDate;
    private LocalDate serviceActivationDate;
    private LocalDate customerAcceptanceDate;
    /** Derived read-only entitlement effective clock ({@code serviceActivationDate ?? contractEffectiveDate}). */
    private LocalDate entitlementEffectiveDate;
    private String backdatingReasonCode;
    private UUID contractId;
    private String currencyCode;
    private String outputMode;
    private String createdBy;
    /** G5-A: approval request id when a routing row exists; present and null when none fired. */
    private String approvalRef;
    /** Server-derived tier from approval-routing; never supplied by the client. */
    private String approvalTier;
    private List<ChangeLineResponse> lines;
}
