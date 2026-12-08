package com.opencrm.contract.renewalsettings;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * DRG-596 DTOs for per-contract renewal automation settings, append-only audit trail,
 * and pure 4-state kickoff eligibility evaluation. Zero caller-identity fields on requests (ADR-016 D6).
 */
public final class RenewalAutomationSettingsDtos {

    private RenewalAutomationSettingsDtos() {
    }

    public enum KickoffEligibilityStatus {
        OPT_IN_DISABLED,
        OUTSIDE_LEAD_WINDOW,
        DUPLICATE_OPEN_RENEWAL_NOOP,
        ELIGIBLE_FOR_DRAFT
    }

    public record UpsertRenewalSettingsRequest(
            @NotNull Boolean autoRenewEnabled,
            @NotNull Boolean autoKickoffEnabled,
            @Min(1) @Max(365) Integer autoKickoffLeadDays,
            @Min(0) Integer noticePeriodDays,
            String reason
    ) {
    }

    public record RenewalSettingsDto(
            UUID contractId,
            boolean autoRenewEnabled,
            boolean autoKickoffEnabled,
            int autoKickoffLeadDays,
            Integer noticePeriodDays,
            int effectiveNoticePeriodDays,
            boolean persisted,
            Instant updatedAt
    ) {
    }

    public record RenewalSettingsAuditDto(
            UUID id,
            UUID contractId,
            String eventType,
            String actorId,
            String previousStateJson,
            String newStateJson,
            String reason,
            Instant createdAt
    ) {
    }

    public record KickoffEligibilityRequest(
            @NotNull LocalDate renewalDate,
            @NotNull LocalDate asOfDate,
            boolean hasOpenRenewalDraft
    ) {
    }

    public record KickoffEligibilityResponse(
            UUID contractId,
            boolean eligible,
            KickoffEligibilityStatus status,
            LocalDate renewalDate,
            LocalDate asOfDate,
            LocalDate windowOpenDate,
            int autoKickoffLeadDays,
            int effectiveNoticePeriodDays
    ) {
    }
}
