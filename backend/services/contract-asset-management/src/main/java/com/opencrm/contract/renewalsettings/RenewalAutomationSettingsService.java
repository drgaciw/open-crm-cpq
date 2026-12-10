package com.opencrm.contract.renewalsettings;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.KickoffEligibilityRequest;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.KickoffEligibilityResponse;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.KickoffEligibilityStatus;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.RenewalSettingsAuditDto;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.RenewalSettingsDto;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.UpsertRenewalSettingsRequest;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * DRG-596 per-contract renewal automation settings service.
 *
 * <p>Safe defaults are strictly OFF ({@code autoRenewEnabled=false}, {@code autoKickoffEnabled=false},
 * {@code autoKickoffLeadDays=90}, {@code noticePeriodDays=null} falling back to global policy notice days).
 * Contains strictly ZERO {@code @Scheduled} jobs and ZERO {@code @KafkaListener} consumers; the nightly
 * {@code RenewalScheduler} reads the settings and reuses {@link #kickoffStatus}.
 */
@Service
public class RenewalAutomationSettingsService {

    public static final boolean DEFAULT_AUTO_RENEW_ENABLED = false;
    public static final boolean DEFAULT_AUTO_KICKOFF_ENABLED = false;
    public static final int DEFAULT_AUTO_KICKOFF_LEAD_DAYS = 90;
    public static final int DEFAULT_GLOBAL_POLICY_NOTICE_DAYS = 30;

    public static final String CONTRACT_NOT_FOUND = "CONTRACT_NOT_FOUND";
    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    public static final String INVALID_LEAD_DAYS = "INVALID_LEAD_DAYS";
    public static final String INVALID_NOTICE_PERIOD_DAYS = "INVALID_NOTICE_PERIOD_DAYS";

    public static final String EVENT_SETTINGS_CREATED = "SETTINGS_CREATED";
    public static final String EVENT_SETTINGS_UPDATED = "SETTINGS_UPDATED";

    private final ContractHeaderRepository contractHeaderRepository;
    private final ContractRenewalSettingsRepository settingsRepository;
    private final ContractRenewalSettingsAuditRepository auditRepository;
    private final Clock clock;

    @Autowired
    public RenewalAutomationSettingsService(
            ContractHeaderRepository contractHeaderRepository,
            ContractRenewalSettingsRepository settingsRepository,
            ContractRenewalSettingsAuditRepository auditRepository) {
        this(contractHeaderRepository, settingsRepository, auditRepository, Clock.systemUTC());
    }

    RenewalAutomationSettingsService(
            ContractHeaderRepository contractHeaderRepository,
            ContractRenewalSettingsRepository settingsRepository,
            ContractRenewalSettingsAuditRepository auditRepository,
            Clock clock) {
        this.contractHeaderRepository = contractHeaderRepository;
        this.settingsRepository = settingsRepository;
        this.auditRepository = auditRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public RenewalSettingsDto getOrDefault(UUID tenantId, UUID contractId) {
        UUID verifiedTenant = requireTenant(tenantId);
        requireContract(verifiedTenant, contractId);
        return settingsRepository.findByTenantIdAndContractId(verifiedTenant, contractId)
                .map(RenewalAutomationSettingsService::toDto)
                .orElseGet(() -> defaultDto(contractId));
    }

    @Transactional
    public RenewalSettingsDto upsertSettings(
            UUID tenantId,
            String actorId,
            UUID contractId,
            UpsertRenewalSettingsRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        String verifiedActor = requireActor(actorId);
        if (request == null || request.autoRenewEnabled() == null || request.autoKickoffEnabled() == null) {
            throw new BusinessException("autoRenewEnabled and autoKickoffEnabled are required",
                    HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        int leadDays = request.autoKickoffLeadDays() != null
                ? request.autoKickoffLeadDays()
                : DEFAULT_AUTO_KICKOFF_LEAD_DAYS;
        if (leadDays < 1 || leadDays > 365) {
            throw new BusinessException("autoKickoffLeadDays must be between 1 and 365",
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_LEAD_DAYS);
        }
        if (request.noticePeriodDays() != null && request.noticePeriodDays() < 0) {
            throw new BusinessException("noticePeriodDays must be non-negative when supplied",
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_NOTICE_PERIOD_DAYS);
        }

        requireContract(verifiedTenant, contractId);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Optional<ContractRenewalSettings> existingOpt =
                settingsRepository.findByTenantIdAndContractId(verifiedTenant, contractId);

        String previousJson;
        String eventType;
        ContractRenewalSettings entity;
        if (existingOpt.isPresent()) {
            entity = existingOpt.get();
            previousJson = serializeState(entity);
            eventType = EVENT_SETTINGS_UPDATED;
            entity.setAutoRenewEnabled(request.autoRenewEnabled());
            entity.setAutoKickoffEnabled(request.autoKickoffEnabled());
            entity.setAutoKickoffLeadDays(leadDays);
            entity.setNoticePeriodDays(request.noticePeriodDays());
            entity.setUpdatedAt(now);
            entity.setUpdatedBy(verifiedActor);
        } else {
            previousJson = null;
            eventType = EVENT_SETTINGS_CREATED;
            entity = ContractRenewalSettings.builder()
                    .id(UUID.randomUUID())
                    .tenantId(verifiedTenant)
                    .contractId(contractId)
                    .autoRenewEnabled(request.autoRenewEnabled())
                    .autoKickoffEnabled(request.autoKickoffEnabled())
                    .autoKickoffLeadDays(leadDays)
                    .noticePeriodDays(request.noticePeriodDays())
                    .createdAt(now)
                    .createdBy(verifiedActor)
                    .updatedAt(now)
                    .updatedBy(verifiedActor)
                    .build();
        }

        ContractRenewalSettings saved = settingsRepository.saveAndFlush(entity);
        String newJson = serializeState(saved);

        ContractRenewalSettingsAudit auditRow = ContractRenewalSettingsAudit.builder()
                .id(UUID.randomUUID())
                .tenantId(verifiedTenant)
                .contractId(contractId)
                .eventType(eventType)
                .actorId(verifiedActor)
                .previousStateJson(previousJson)
                .newStateJson(newJson)
                .reason(normalizeNullable(request.reason()))
                .createdAt(now)
                .build();
        auditRepository.saveAndFlush(auditRow);

        return toDto(saved);
    }

    @Transactional(readOnly = true)
    public List<RenewalSettingsAuditDto> listAuditTrail(UUID tenantId, UUID contractId) {
        UUID verifiedTenant = requireTenant(tenantId);
        requireContract(verifiedTenant, contractId);
        return auditRepository.findByTenantIdAndContractIdOrderByCreatedAtAscIdAsc(verifiedTenant, contractId)
                .stream()
                .map(a -> new RenewalSettingsAuditDto(
                        a.getId(),
                        a.getContractId(),
                        a.getEventType(),
                        a.getActorId(),
                        a.getPreviousStateJson(),
                        a.getNewStateJson(),
                        a.getReason(),
                        a.getCreatedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public KickoffEligibilityResponse evaluateKickoffEligibility(
            UUID tenantId,
            UUID contractId,
            KickoffEligibilityRequest request) {
        if (request == null || request.renewalDate() == null || request.asOfDate() == null) {
            throw new BusinessException("renewalDate and asOfDate are required",
                    HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        RenewalSettingsDto settings = getOrDefault(tenantId, contractId);
        return evaluateKickoffEligibility(settings, request.renewalDate(), request.asOfDate(),
                request.hasOpenRenewalDraft());
    }

    /**
     * Pure deterministic 4-state kickoff eligibility evaluator (no DB writes, no scheduler, no messaging):
     * <ol>
     *   <li>{@code !autoKickoffEnabled} -> {@code OPT_IN_DISABLED} ({@code eligible=false})</li>
     *   <li>{@code asOfDate < renewalDate - leadDays} or {@code asOfDate >= renewalDate} -> {@code OUTSIDE_LEAD_WINDOW}</li>
     *   <li>{@code hasOpenRenewalDraft} -> {@code DUPLICATE_OPEN_RENEWAL_NOOP}</li>
     *   <li>Otherwise -> {@code ELIGIBLE_FOR_DRAFT} ({@code eligible=true})</li>
     * </ol>
     */
    public KickoffEligibilityResponse evaluateKickoffEligibility(
            ContractRenewalSettings settings,
            LocalDate renewalDate,
            LocalDate asOfDate,
            boolean hasOpenRenewalDraft) {
        if (settings == null) {
            throw new BusinessException("settings are required", HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        return evaluateKickoffEligibility(toDto(settings), renewalDate, asOfDate, hasOpenRenewalDraft);
    }

    public KickoffEligibilityResponse evaluateKickoffEligibility(
            RenewalSettingsDto settings,
            LocalDate renewalDate,
            LocalDate asOfDate,
            boolean hasOpenRenewalDraft) {
        if (settings == null || renewalDate == null || asOfDate == null) {
            throw new BusinessException("settings, renewalDate, and asOfDate are required",
                    HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        LocalDate windowOpenDate = renewalDate.minusDays(settings.autoKickoffLeadDays());
        KickoffEligibilityStatus status = kickoffStatus(settings.autoKickoffEnabled(),
                settings.autoKickoffLeadDays(), renewalDate, asOfDate, hasOpenRenewalDraft);
        boolean eligible = status == KickoffEligibilityStatus.ELIGIBLE_FOR_DRAFT;

        return new KickoffEligibilityResponse(
                settings.contractId(),
                eligible,
                status,
                renewalDate,
                asOfDate,
                windowOpenDate,
                settings.autoKickoffLeadDays(),
                settings.effectiveNoticePeriodDays()
        );
    }

    /**
     * The single kickoff decision matrix, shared by the evaluation API and the nightly
     * {@code RenewalScheduler} (DRG-596). The lead window is {@code [anchor - leadDays, anchor)}; the
     * scheduler anchors on the subscription term end date.
     */
    public static KickoffEligibilityStatus kickoffStatus(
            boolean autoKickoffEnabled,
            int autoKickoffLeadDays,
            LocalDate anchor,
            LocalDate asOfDate,
            boolean hasOpenRenewalDraft) {
        if (!autoKickoffEnabled) {
            return KickoffEligibilityStatus.OPT_IN_DISABLED;
        }
        LocalDate windowOpenDate = anchor.minusDays(autoKickoffLeadDays);
        if (asOfDate.isBefore(windowOpenDate) || !asOfDate.isBefore(anchor)) {
            return KickoffEligibilityStatus.OUTSIDE_LEAD_WINDOW;
        }
        if (hasOpenRenewalDraft) {
            return KickoffEligibilityStatus.DUPLICATE_OPEN_RENEWAL_NOOP;
        }
        return KickoffEligibilityStatus.ELIGIBLE_FOR_DRAFT;
    }

    private ContractHeader requireContract(UUID tenantId, UUID contractId) {
        if (contractId == null) {
            throw new BusinessException("contractId is required", HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        return contractHeaderRepository.findByIdAndTenantId(contractId, tenantId)
                .orElseThrow(() -> new BusinessException(
                        "Contract not found: " + contractId, HttpStatus.NOT_FOUND, CONTRACT_NOT_FOUND));
    }

    private static RenewalSettingsDto defaultDto(UUID contractId) {
        return new RenewalSettingsDto(
                contractId,
                DEFAULT_AUTO_RENEW_ENABLED,
                DEFAULT_AUTO_KICKOFF_ENABLED,
                DEFAULT_AUTO_KICKOFF_LEAD_DAYS,
                null,
                DEFAULT_GLOBAL_POLICY_NOTICE_DAYS,
                false,
                null
        );
    }

    private static RenewalSettingsDto toDto(ContractRenewalSettings entity) {
        int effectiveNotice = entity.getNoticePeriodDays() != null
                ? entity.getNoticePeriodDays()
                : DEFAULT_GLOBAL_POLICY_NOTICE_DAYS;
        return new RenewalSettingsDto(
                entity.getContractId(),
                entity.isAutoRenewEnabled(),
                entity.isAutoKickoffEnabled(),
                entity.getAutoKickoffLeadDays(),
                entity.getNoticePeriodDays(),
                effectiveNotice,
                true,
                entity.getUpdatedAt() != null ? entity.getUpdatedAt() : entity.getCreatedAt()
        );
    }

    private static String serializeState(ContractRenewalSettings entity) {
        String noticeVal = entity.getNoticePeriodDays() == null ? "null" : entity.getNoticePeriodDays().toString();
        return "{\"autoRenewEnabled\":" + entity.isAutoRenewEnabled()
                + ",\"autoKickoffEnabled\":" + entity.isAutoKickoffEnabled()
                + ",\"autoKickoffLeadDays\":" + entity.getAutoKickoffLeadDays()
                + ",\"noticePeriodDays\":" + noticeVal + "}";
    }

    private static UUID requireTenant(UUID tenantId) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return tenantId;
    }

    private static String requireActor(String actorId) {
        if (actorId == null || actorId.isBlank()) {
            throw new BusinessException("Authenticated actor is required",
                    HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
        }
        return actorId.trim();
    }

    private static String normalizeNullable(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
