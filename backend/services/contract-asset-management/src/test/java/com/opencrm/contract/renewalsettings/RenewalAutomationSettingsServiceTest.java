package com.opencrm.contract.renewalsettings;

import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.TermModel;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.KickoffEligibilityResponse;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.KickoffEligibilityStatus;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.RenewalSettingsDto;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.UpsertRenewalSettingsRequest;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for DRG-596 {@link RenewalAutomationSettingsService}.
 */
@Tag("unit")
class RenewalAutomationSettingsServiceTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID CONTRACT_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final Instant FIXED_NOW = Instant.parse("2026-06-01T10:00:00Z");

    private ContractHeaderRepository contractRepo;
    private ContractRenewalSettingsRepository settingsRepo;
    private ContractRenewalSettingsAuditRepository auditRepo;
    private RenewalAutomationSettingsService service;

    @BeforeEach
    void setUp() {
        contractRepo = mock(ContractHeaderRepository.class);
        settingsRepo = mock(ContractRenewalSettingsRepository.class);
        auditRepo = mock(ContractRenewalSettingsAuditRepository.class);
        service = new RenewalAutomationSettingsService(
                contractRepo, settingsRepo, auditRepo, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        ContractHeader contract = ContractHeader.builder()
                .id(CONTRACT_ID)
                .tenantId(TENANT)
                .contractNumber("C-596")
                .customerAccountId(UUID.randomUUID())
                .termModel(TermModel.TERMED)
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2026, 12, 31))
                .status(ContractStatus.ACTIVE)
                .lastExecutedSeq(0)
                .createdBy("seed")
                .build();
        when(contractRepo.findByIdAndTenantId(CONTRACT_ID, TENANT)).thenReturn(Optional.of(contract));
        when(settingsRepo.saveAndFlush(any(ContractRenewalSettings.class))).thenAnswer(inv -> inv.getArgument(0));
        when(auditRepo.saveAndFlush(any(ContractRenewalSettingsAudit.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void getOrDefaultReturnsSafeOffDefaultsWithoutWritingToDb() {
        when(settingsRepo.findByTenantIdAndContractId(TENANT, CONTRACT_ID)).thenReturn(Optional.empty());

        RenewalSettingsDto defaults = service.getOrDefault(TENANT, CONTRACT_ID);

        assertThat(defaults.autoRenewEnabled()).isFalse();
        assertThat(defaults.autoKickoffEnabled()).isFalse();
        assertThat(defaults.autoKickoffLeadDays()).isEqualTo(90);
        assertThat(defaults.noticePeriodDays()).isNull();
        assertThat(defaults.effectiveNoticePeriodDays()).isEqualTo(30);
        assertThat(defaults.persisted()).isFalse();
        verify(settingsRepo, never()).saveAndFlush(any());
        verify(auditRepo, never()).saveAndFlush(any());
    }

    @Test
    void upsertPersistsSettingsAndAppendsImmutableAuditEntry() {
        when(settingsRepo.findByTenantIdAndContractId(TENANT, CONTRACT_ID)).thenReturn(Optional.empty());

        RenewalSettingsDto created = service.upsertSettings(
                TENANT, "admin-oid", CONTRACT_ID,
                new UpsertRenewalSettingsRequest(true, true, 60, 45, "Customer signed opt-in addendum"));

        assertThat(created.autoRenewEnabled()).isTrue();
        assertThat(created.autoKickoffEnabled()).isTrue();
        assertThat(created.autoKickoffLeadDays()).isEqualTo(60);
        assertThat(created.noticePeriodDays()).isEqualTo(45);
        assertThat(created.effectiveNoticePeriodDays()).isEqualTo(45);
        assertThat(created.persisted()).isTrue();

        ArgumentCaptor<ContractRenewalSettingsAudit> auditCaptor =
                ArgumentCaptor.forClass(ContractRenewalSettingsAudit.class);
        verify(auditRepo).saveAndFlush(auditCaptor.capture());
        ContractRenewalSettingsAudit audit = auditCaptor.getValue();
        assertThat(audit.getEventType()).isEqualTo("SETTINGS_CREATED");
        assertThat(audit.getActorId()).isEqualTo("admin-oid");
        assertThat(audit.getPreviousStateJson()).isNull();
        assertThat(audit.getNewStateJson()).contains("\"autoKickoffEnabled\":true").contains("\"autoKickoffLeadDays\":60");
        assertThat(audit.getReason()).isEqualTo("Customer signed opt-in addendum");
    }

    @Test
    void evaluateKickoffEligibilityCoversExactFourStateMatrix() {
        LocalDate renewalDate = LocalDate.of(2026, 12, 31);

        // 1. OPT_IN_DISABLED
        RenewalSettingsDto disabled = new RenewalSettingsDto(CONTRACT_ID, false, false, 90, null, 30, false, null);
        KickoffEligibilityResponse r1 = service.evaluateKickoffEligibility(
                disabled, renewalDate, LocalDate.of(2026, 11, 1), false);
        assertThat(r1.eligible()).isFalse();
        assertThat(r1.status()).isEqualTo(KickoffEligibilityStatus.OPT_IN_DISABLED);

        // 2a. OUTSIDE_LEAD_WINDOW (before window open)
        RenewalSettingsDto enabled = new RenewalSettingsDto(CONTRACT_ID, false, true, 90, 45, 45, true, FIXED_NOW);
        KickoffEligibilityResponse r2Before = service.evaluateKickoffEligibility(
                enabled, renewalDate, renewalDate.minusDays(91), false);
        assertThat(r2Before.eligible()).isFalse();
        assertThat(r2Before.status()).isEqualTo(KickoffEligibilityStatus.OUTSIDE_LEAD_WINDOW);

        // 2b. OUTSIDE_LEAD_WINDOW (on or after renewal date)
        KickoffEligibilityResponse r2OnDate = service.evaluateKickoffEligibility(
                enabled, renewalDate, renewalDate, false);
        assertThat(r2OnDate.eligible()).isFalse();
        assertThat(r2OnDate.status()).isEqualTo(KickoffEligibilityStatus.OUTSIDE_LEAD_WINDOW);

        // 3. DUPLICATE_OPEN_RENEWAL_NOOP
        KickoffEligibilityResponse r3Dup = service.evaluateKickoffEligibility(
                enabled, renewalDate, renewalDate.minusDays(30), true);
        assertThat(r3Dup.eligible()).isFalse();
        assertThat(r3Dup.status()).isEqualTo(KickoffEligibilityStatus.DUPLICATE_OPEN_RENEWAL_NOOP);

        // 4. ELIGIBLE_FOR_DRAFT (inclusive of exact window open date)
        KickoffEligibilityResponse r4Ok = service.evaluateKickoffEligibility(
                enabled, renewalDate, renewalDate.minusDays(90), false);
        assertThat(r4Ok.eligible()).isTrue();
        assertThat(r4Ok.status()).isEqualTo(KickoffEligibilityStatus.ELIGIBLE_FOR_DRAFT);
        assertThat(r4Ok.windowOpenDate()).isEqualTo(renewalDate.minusDays(90));
    }

    @Test
    void strictlyZeroBackgroundScheduledJobsOrKafkaListenersInRenewalSettingsService() {
        for (Method method : RenewalAutomationSettingsService.class.getDeclaredMethods()) {
            assertThat(method.isAnnotationPresent(Scheduled.class)).isFalse();
            assertThat(method.isAnnotationPresent(KafkaListener.class)).isFalse();
        }
    }
}
