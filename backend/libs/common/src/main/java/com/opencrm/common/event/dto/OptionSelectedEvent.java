package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.opencrm.common.event.EventContractRegistry;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Versioned published-language event emitted when SelectOption or DeselectOption actually changes a configuration
 * session's selections (DRG-425 / BC-02-02). One contract for both commands: {@code action} is
 * {@link #ACTION_SELECTED} or {@link #ACTION_DESELECTED}. {@code optionValue} is the new value (null on deselect) and
 * {@code previousOptionValue} the value the option held before the change (null on a first select).
 * Topic: cpq.configuration.option.selected
 * Publisher: configuration-engine
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class OptionSelectedEvent {

    public static final String EVENT_TYPE = EventContractRegistry.CONFIGURATION_OPTION_SELECTED_V1.eventType();
    public static final int EVENT_VERSION = EventContractRegistry.CONFIGURATION_OPTION_SELECTED_V1.eventVersion();

    public static final String ACTION_SELECTED = "SELECTED";
    public static final String ACTION_DESELECTED = "DESELECTED";

    private String eventType = EVENT_TYPE;
    private int eventVersion = EVENT_VERSION;
    private String sessionId;
    private String productId;
    /** Set instead of {@code productId} when the session was started against a bundle (DRG-424). */
    private String bundleId;
    private String catalogVersion;
    private String ruleSetVersion;
    private String tenantId;
    private String userId;
    /** {@link #ACTION_SELECTED} or {@link #ACTION_DESELECTED}. */
    private String action;
    private String optionKey;
    /** The value selected; {@code null} when the option was deselected. */
    private String optionValue;
    /** The value the option held before this change; {@code null} when it had none. */
    private String previousOptionValue;
    /** Hard validity of the session right after the change (soft RECOMMENDS do not make it false). */
    private boolean valid;
    private Instant occurredAt;
    private CorrelationSnapshot correlation;

    @SuppressWarnings("java:S107") // a flat v1 factory mirrors the sibling configuration events
    public static OptionSelectedEvent v1(
            String sessionId,
            String productId,
            String bundleId,
            String catalogVersion,
            String ruleSetVersion,
            String tenantId,
            String userId,
            String action,
            String optionKey,
            String optionValue,
            String previousOptionValue,
            boolean valid,
            Instant occurredAt,
            CorrelationSnapshot correlation
    ) {
        OptionSelectedEvent event = new OptionSelectedEvent();
        event.setSessionId(sessionId);
        event.setProductId(productId);
        event.setBundleId(bundleId);
        event.setCatalogVersion(catalogVersion);
        event.setRuleSetVersion(ruleSetVersion);
        event.setTenantId(tenantId);
        event.setUserId(userId);
        event.setAction(action);
        event.setOptionKey(optionKey);
        event.setOptionValue(optionValue);
        event.setPreviousOptionValue(previousOptionValue);
        event.setValid(valid);
        event.setOccurredAt(occurredAt);
        event.setCorrelation(correlation);
        return event;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CorrelationSnapshot {
        private String correlationId;
        private String causationId;
        private String sourceService;
    }
}
