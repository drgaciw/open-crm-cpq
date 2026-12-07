package com.opencrm.order.saga.port;

import com.opencrm.common.event.dto.QuoteAcceptedEvent;

import java.util.Map;

/**
 * Default policy for DRG-505 skeleton (ADR-024 D-03 / O-3): standard-terms quotes skip {@code CREATE_CONTRACT};
 * quotes carrying {@code configuration.attributes["requiresContract"] = "true"} or an {@code amendmentDocumentId}
 * run {@code CREATE_CONTRACT} first.
 */
public class DefaultContractRequirementPolicy implements ContractRequirementPolicy {

    public static final String REQUIRES_CONTRACT_ATTRIBUTE = "requiresContract";

    @Override
    public boolean requiresContract(QuoteAcceptedEvent event) {
        if (event == null) {
            return false;
        }
        if (event.getAmendmentDocumentId() != null && !event.getAmendmentDocumentId().isBlank()) {
            return true;
        }
        QuoteAcceptedEvent.ConfigurationSnapshot config = event.getConfiguration();
        if (config == null || config.getAttributes() == null) {
            return false;
        }
        Map<String, String> attrs = config.getAttributes();
        return Boolean.parseBoolean(attrs.get(REQUIRES_CONTRACT_ATTRIBUTE));
    }
}
