package com.opencrm.quote.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The amendment-approval fields the quote BFF reads from approval-routing.
 * The approver is recorded by approval-routing from the person the BFF names, never from this view.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class AmendmentRoutingView {

    private Long id;
    private String quoteId;
    private String approvalType;
    private String status;
    private String approvalTier;
    private String requesterId;
    private String approverId;
}
