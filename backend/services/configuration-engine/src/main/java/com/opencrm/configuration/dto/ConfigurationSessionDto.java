package com.opencrm.configuration.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.opencrm.common.dto.ConfigurationViolation;
import com.opencrm.configuration.session.ConfigurationStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * API response DTO for configuration sessions.
 * Omits BaseEntity {@code deleted} — never leak soft-delete at the HTTP boundary.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ConfigurationSessionDto {

    private Long id;
    private String uuid;
    private String productId;
    /** Set instead of {@code productId} when the session was started against a bundle (DRG-424). */
    private String bundleId;
    private String userId;
    /** Catalog version the session was pinned against at StartSession, if the caller supplied one (DRG-424). */
    private String catalogVersion;
    /** Compiled configuration schema version in effect when the session started (DRG-424). */
    private String ruleSetVersion;
    /** Entra {@code tid} of the caller who started the session, if any (DRG-424). */
    private String tenantId;
    private ConfigurationStatus status;
    private Map<String, String> selections;
    /**
     * ApplyDefaults (DRG-427): the option keys in {@code selections} that were filled by a default rather than chosen
     * by the seller. Empty when none.
     */
    private Set<String> defaultedOptionKeys;
    /** ApplyDefaults response only (DRG-427): DEFAULT targets not applied, and why. Absent from other responses. */
    private List<SkippedDefaultDto> skippedDefaults;
    /**
     * ApplyDefaults response only (DRG-427): true when the pass limit was reached while defaults were still being
     * found, so more may remain; call again to continue. Absent from other responses.
     */
    private Boolean defaultsTruncated;
    private boolean valid;
    private String validationErrors;
    /**
     * Structured open violations as of the moment the session state was read (GetSessionState, DRG-424).
     * Computed live from the current selections; not persisted. {@code validationErrors} remains the
     * flattened legacy summary.
     */
    private List<ConfigurationViolation> openViolations;
    /**
     * Candidate option (product) ids not yet selected and not excluded by current selections
     * (GetSessionState, DRG-424; also on every SelectOption/DeselectOption response, DRG-425). Computed live;
     * not persisted.
     */
    private List<Long> availableOptionIds;
    /**
     * SelectOption/DeselectOption only (DRG-425): options offered after the change that were not offered before it.
     * Absent from other responses.
     */
    private List<Long> newlyAvailableOptionIds;
    /**
     * SelectOption/DeselectOption only (DRG-425): options offered before the change that no longer are, excluding
     * an option that left the list only because it is now selected. Absent from other responses.
     */
    private List<Long> newlyUnavailableOptionIds;
    private Instant completedAt;
    private Instant expiresAt;
    /** Deterministic ConfigurationHash, set once FreezeConfiguration freezes the session (DRG-428). */
    private String configurationHash;
    /** Set once FreezeConfiguration freezes the session (DRG-428); {@code null} until then. */
    private Instant frozenAt;
    /** ReconfigureFrom (DRG-429): ConfigurationHash of the frozen configuration this session was pre-loaded from. */
    private String reconfiguredFromHash;
    /** ReconfigureFrom (DRG-429): id of the frozen session this session was pre-loaded from. */
    private Long reconfiguredFromSessionId;
    /** ReconfigureFrom response only (DRG-429 AC1): drift against the current rule set. Not persisted. */
    private ConfigurationDriftDto drift;
    private Instant createdAt;
    private Instant updatedAt;
    private String createdBy;
    private String updatedBy;
    private Long version;
}
