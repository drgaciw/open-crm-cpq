package com.opencrm.quote.quote;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * Per-line item payload for multi-line subscription continuations (DRG-536).
 *
 * <p>Sourced lines ({@link Action#UPDATE}, {@link Action#REMOVE}) reference an existing
 * {@code sourceSubscriptionLineUuid} on the target subscription (unique across the request).
 * {@link Action#ADD} lines omit {@code sourceSubscriptionLineUuid}, carry recurring product
 * classification and {@code unitPrice}, and multiple {@code ADD} lines may share the same
 * {@code productExternalId}.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ContinuationLineItemRequest {

    public enum Action {
        UPDATE,
        REMOVE,
        ADD
    }

    private String sourceSubscriptionLineUuid;
    private Action action;
    private String productExternalId;
    private String productName;
    private String lineItemType;
    private String productType;
    private String billingFrequency;
    @PositiveOrZero
    private Integer quantity;
    @DecimalMin("0")
    private BigDecimal unitPrice;

    @JsonIgnore
    public Action resolvedAction() {
        if (action != null) {
            return action;
        }
        return sourceSubscriptionLineUuid != null && !sourceSubscriptionLineUuid.isBlank()
                ? Action.UPDATE
                : Action.ADD;
    }
}
