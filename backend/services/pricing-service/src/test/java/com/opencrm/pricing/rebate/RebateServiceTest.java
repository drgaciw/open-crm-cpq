package com.opencrm.pricing.rebate;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.rebate.RebateDtos.AccrueRebateRequest;
import com.opencrm.pricing.rebate.RebateDtos.CurrencyRebateBalance;
import com.opencrm.pricing.rebate.RebateDtos.DefineRebateProgramRequest;
import com.opencrm.pricing.rebate.RebateDtos.PartnerRebateBalanceDto;
import com.opencrm.pricing.rebate.RebateDtos.ProgramBalanceSummary;
import com.opencrm.pricing.rebate.RebateDtos.RebateAccrualDto;
import com.opencrm.pricing.rebate.RebateDtos.RebateProgramDto;
import com.opencrm.pricing.rebate.RebateDtos.RebateTier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
@DisplayName("DRG-499 RebateService — programs, idempotent ISO 4217 accruals, and single-currency balances")
class RebateServiceTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final String ACTOR = "oid-deal-desk-1";
    private static final Instant NOW = Instant.parse("2026-10-15T12:00:00Z");

    @Mock
    private RebateProgramRepository programRepository;
    @Mock
    private RebateAccrualRepository accrualRepository;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    private RebateService service;

    @BeforeEach
    void setUp() {
        service = new RebateService(
                programRepository,
                accrualRepository,
                new CurrencyRounding(RoundingMode.HALF_UP),
                eventPublisher,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("DefineRebateProgram persists valid PERCENT_OF_NET, TIERED_VOLUME, and FLAT_PER_CONTRACT programs")
    void defineProgramSucceedsForAllThreeRebateTypes() {
        when(programRepository.findByTenantIdAndProgramCode(any(), any())).thenReturn(Optional.empty());
        when(programRepository.findByTenantIdAndPartnerIdAndCurrency(any(), any(), any())).thenReturn(List.of());
        when(programRepository.saveAndFlush(any(RebateProgram.class))).thenAnswer(inv -> inv.getArgument(0));

        RebateProgramDto pct = service.defineProgram(TENANT_A, ACTOR, new DefineRebateProgramRequest(
                "partner-1", "REB-PCT-1", "Q4 Net Rebate", "usd", RebateType.PERCENT_OF_NET,
                new BigDecimal("7.5"), null, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 31),
                RebateProgramStatus.ACTIVE));
        assertThat(pct.currency()).isEqualTo("USD");
        assertThat(pct.ratePct()).isEqualByComparingTo("7.5000");
        assertThat(pct.status()).isEqualTo(RebateProgramStatus.ACTIVE);

        RebateProgramDto tiered = service.defineProgram(TENANT_A, ACTOR, new DefineRebateProgramRequest(
                "partner-1", "REB-TIER-1", "Volume Tiers", "JPY", RebateType.TIERED_VOLUME,
                null,
                List.of(
                        new RebateTier(new BigDecimal("50000"), null, new BigDecimal("10")),
                        new RebateTier(BigDecimal.ZERO, new BigDecimal("50000"), new BigDecimal("5"))),
                LocalDate.of(2026, 10, 1), null, RebateProgramStatus.ACTIVE));
        assertThat(tiered.tiers()).extracting(RebateTier::minAmount)
                .containsExactly(BigDecimal.ZERO, new BigDecimal("50000"));

        RebateProgramDto flat = service.defineProgram(TENANT_A, ACTOR, new DefineRebateProgramRequest(
                "partner-1", "REB-FLAT-1", "Flat Bonus", "KWD", RebateType.FLAT_PER_CONTRACT,
                new BigDecimal("12.3456"), null, LocalDate.of(2026, 10, 1), null, RebateProgramStatus.DRAFT));
        assertThat(flat.ratePct()).isEqualByComparingTo("12.346");
        assertThat(flat.status()).isEqualTo(RebateProgramStatus.DRAFT);
    }

    @Test
    @DisplayName("DefineRebateProgram fails closed on invalid currency, dates, rates, tiers, duplicates, and overlaps")
    void defineProgramValidationAndConflictGuards() {
        assertThatThrownBy(() -> service.defineProgram(TENANT_A, ACTOR, new DefineRebateProgramRequest(
                "partner-1", "CODE-1", "Bad Currency", "ZZZ", RebateType.PERCENT_OF_NET,
                new BigDecimal("5"), null, LocalDate.of(2026, 10, 1), null, RebateProgramStatus.ACTIVE)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.UNPROCESSABLE_CONTENT, RebateService.INVALID_CURRENCY);

        assertThatThrownBy(() -> service.defineProgram(TENANT_A, ACTOR, new DefineRebateProgramRequest(
                "partner-1", "CODE-2", "Bad Dates", "USD", RebateType.PERCENT_OF_NET,
                new BigDecimal("5"), null, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 10, 1), RebateProgramStatus.ACTIVE)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.UNPROCESSABLE_CONTENT, RebateService.INVALID_EFFECTIVE_WINDOW);

        assertThatThrownBy(() -> service.defineProgram(TENANT_A, ACTOR, new DefineRebateProgramRequest(
                "partner-1", "CODE-3", "Bad Rate", "USD", RebateType.PERCENT_OF_NET,
                new BigDecimal("105"), null, LocalDate.of(2026, 10, 1), null, RebateProgramStatus.ACTIVE)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.UNPROCESSABLE_CONTENT, RebateService.INVALID_REBATE_RATE);

        assertThatThrownBy(() -> service.defineProgram(TENANT_A, ACTOR, new DefineRebateProgramRequest(
                "partner-1", "CODE-4", "Overlap Tiers", "USD", RebateType.TIERED_VOLUME,
                null,
                List.of(
                        new RebateTier(BigDecimal.ZERO, new BigDecimal("1000"), new BigDecimal("5")),
                        new RebateTier(new BigDecimal("900"), new BigDecimal("2000"), new BigDecimal("10"))),
                LocalDate.of(2026, 10, 1), null, RebateProgramStatus.ACTIVE)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.UNPROCESSABLE_CONTENT, RebateService.INVALID_REBATE_TIERS);

        RebateProgram existing = activeProgram(UUID.randomUUID(), TENANT_A, "partner-1", "DUP-1", "USD",
                RebateType.PERCENT_OF_NET, new BigDecimal("5.0000"), null);
        when(programRepository.findByTenantIdAndProgramCode(TENANT_A, "DUP-1")).thenReturn(Optional.of(existing));
        assertThatThrownBy(() -> service.defineProgram(TENANT_A, ACTOR, new DefineRebateProgramRequest(
                "partner-1", "DUP-1", "Dup", "USD", RebateType.PERCENT_OF_NET,
                new BigDecimal("5"), null, LocalDate.of(2026, 10, 1), null, RebateProgramStatus.ACTIVE)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.CONFLICT, RebateService.PROGRAM_CODE_EXISTS);

        when(programRepository.findByTenantIdAndProgramCode(TENANT_A, "NEW-OVERLAP")).thenReturn(Optional.empty());
        when(programRepository.findByTenantIdAndPartnerIdAndCurrency(TENANT_A, "partner-1", "USD"))
                .thenReturn(List.of(existing));
        assertThatThrownBy(() -> service.defineProgram(TENANT_A, ACTOR, new DefineRebateProgramRequest(
                "partner-1", "NEW-OVERLAP", "Overlapping", "USD", RebateType.PERCENT_OF_NET,
                new BigDecimal("6"), null, LocalDate.of(2026, 11, 1), LocalDate.of(2027, 1, 1), RebateProgramStatus.ACTIVE)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.CONFLICT, RebateService.PROGRAM_OVERLAP);
    }

    @Test
    @DisplayName("AccrueRebate rounds per ISO 4217 (JPY/USD/KWD), is idempotent per (tenant, program, key), and emits RebateAccruedEvent once")
    void accrueRebateIso4217RoundingAndIdempotentReplay() {
        UUID jpyProgId = UUID.randomUUID();
        RebateProgram jpyProg = activeProgram(jpyProgId, TENANT_A, "partner-1", "JPY-5", "JPY",
                RebateType.PERCENT_OF_NET, new BigDecimal("5.0000"), null);
        when(programRepository.findByIdAndTenantId(jpyProgId, TENANT_A)).thenReturn(Optional.of(jpyProg));
        when(accrualRepository.findByTenantIdAndProgramIdAndIdempotencyKey(TENANT_A, jpyProgId, "contract-1:activated"))
                .thenReturn(Optional.empty());
        when(accrualRepository.saveAndFlush(any(RebateAccrual.class))).thenAnswer(inv -> inv.getArgument(0));

        // JPY 0 minor units: 1010 * 5% = 50.5 -> HALF_UP = 51
        RebateAccrualDto first = service.accrueRebate(TENANT_A, ACTOR, new AccrueRebateRequest(
                jpyProgId, "partner-1", "contract-1", "contract-1:activated",
                new BigDecimal("1010"), "JPY", LocalDate.of(2026, 10, 15)));
        assertThat(first.accruedAmount()).isEqualByComparingTo("51");
        assertThat(first.accruedAmount().scale()).isZero();
        assertThat(first.idempotentReplay()).isFalse();

        ArgumentCaptor<RebateAccruedEvent> eventCaptor = ArgumentCaptor.forClass(RebateAccruedEvent.class);
        verify(eventPublisher, times(1)).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().accruedAmount()).isEqualByComparingTo("51");
        assertThat(eventCaptor.getValue().currency()).isEqualTo("JPY");

        // Idempotent replay returns existing row and emits ZERO second event
        RebateAccrual persisted = RebateAccrual.builder()
                .id(first.id()).tenantId(TENANT_A).programId(jpyProgId).partnerId("partner-1")
                .contractId("contract-1").idempotencyKey("contract-1:activated")
                .eligibleAmount(first.eligibleAmount()).accruedAmount(first.accruedAmount())
                .currency("JPY").appliedRatePct(first.appliedRatePct()).accruedAt(first.accruedAt())
                .recordedBy(ACTOR).build();
        when(accrualRepository.findByTenantIdAndProgramIdAndIdempotencyKey(TENANT_A, jpyProgId, "contract-1:activated"))
                .thenReturn(Optional.of(persisted));

        RebateAccrualDto replay = service.accrueRebate(TENANT_A, ACTOR, new AccrueRebateRequest(
                jpyProgId, "partner-1", "contract-1", "contract-1:activated",
                new BigDecimal("1010"), "JPY", LocalDate.of(2026, 10, 15)));
        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(replay.idempotentReplay()).isTrue();
        verify(accrualRepository, times(1)).saveAndFlush(any());
        verify(eventPublisher, times(1)).publishEvent(any(Object.class));

        // KWD 3 minor units: 100.000 * 3.3333% = 3.3333 -> 3.333
        UUID kwdProgId = UUID.randomUUID();
        RebateProgram kwdProg = activeProgram(kwdProgId, TENANT_A, "partner-1", "KWD-1", "KWD",
                RebateType.PERCENT_OF_NET, new BigDecimal("3.3333"), null);
        when(programRepository.findByIdAndTenantId(kwdProgId, TENANT_A)).thenReturn(Optional.of(kwdProg));
        when(accrualRepository.findByTenantIdAndProgramIdAndIdempotencyKey(TENANT_A, kwdProgId, "c-kwd"))
                .thenReturn(Optional.empty());
        RebateAccrualDto kwd = service.accrueRebate(TENANT_A, ACTOR, new AccrueRebateRequest(
                kwdProgId, "partner-1", "c-kwd", "c-kwd",
                new BigDecimal("100.000"), "KWD", LocalDate.of(2026, 10, 15)));
        assertThat(kwd.accruedAmount()).isEqualByComparingTo("3.333");
        assertThat(kwd.accruedAmount().scale()).isEqualTo(3);
    }

    @Test
    @DisplayName("AccrueRebate refuses mismatched currency (422), inactive/out-of-window program (422), and cross-tenant program (404)")
    void accrueRebateFailClosedChecks() {
        UUID progId = UUID.randomUUID();
        RebateProgram usdProg = activeProgram(progId, TENANT_A, "partner-1", "USD-1", "USD",
                RebateType.PERCENT_OF_NET, new BigDecimal("5.0000"), null);
        when(programRepository.findByIdAndTenantId(progId, TENANT_A)).thenReturn(Optional.of(usdProg));
        when(accrualRepository.findByTenantIdAndProgramIdAndIdempotencyKey(any(), any(), any()))
                .thenReturn(Optional.empty());

        // Currency mismatch
        assertThatThrownBy(() -> service.accrueRebate(TENANT_A, ACTOR, new AccrueRebateRequest(
                progId, "partner-1", "c-1", "idem-1", new BigDecimal("1000"), "EUR", LocalDate.of(2026, 10, 15))))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.UNPROCESSABLE_CONTENT, RebateService.CURRENCY_MISMATCH);

        // Out of effective window
        assertThatThrownBy(() -> service.accrueRebate(TENANT_A, ACTOR, new AccrueRebateRequest(
                progId, "partner-1", "c-1", "idem-2", new BigDecimal("1000"), "USD", LocalDate.of(2025, 1, 1))))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.UNPROCESSABLE_CONTENT, RebateService.PROGRAM_INACTIVE);

        // Inactive status (PAUSED)
        usdProg.setStatus(RebateProgramStatus.PAUSED);
        assertThatThrownBy(() -> service.accrueRebate(TENANT_A, ACTOR, new AccrueRebateRequest(
                progId, "partner-1", "c-1", "idem-3", new BigDecimal("1000"), "USD", LocalDate.of(2026, 10, 15))))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus(), ex -> ((BusinessException) ex).getErrorCode())
                .containsExactly(HttpStatus.UNPROCESSABLE_CONTENT, RebateService.PROGRAM_INACTIVE);

        // Cross-tenant program -> 404
        when(programRepository.findByIdAndTenantId(progId, TENANT_B)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.accrueRebate(TENANT_B, ACTOR, new AccrueRebateRequest(
                progId, "partner-1", "c-1", "idem-4", new BigDecimal("1000"), "USD", LocalDate.of(2026, 10, 15))))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(accrualRepository, never()).saveAndFlush(any());
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    @DisplayName("AccrueRebate supports TIERED_VOLUME tier selection and FLAT_PER_CONTRACT rounding")
    void accrueRebateTieredVolumeAndFlatPerContract() {
        UUID tieredId = UUID.randomUUID();
        String tiersJson = "[{\"minAmount\":0,\"maxAmount\":10000,\"ratePct\":5},"
                + "{\"minAmount\":10000,\"maxAmount\":null,\"ratePct\":10}]";
        RebateProgram tiered = activeProgram(tieredId, TENANT_A, "partner-1", "TIER-USD", "USD",
                RebateType.TIERED_VOLUME, null, tiersJson);
        when(programRepository.findByIdAndTenantId(tieredId, TENANT_A)).thenReturn(Optional.of(tiered));
        when(accrualRepository.findByTenantIdAndProgramIdAndIdempotencyKey(TENANT_A, tieredId, "tier-high"))
                .thenReturn(Optional.empty());
        when(accrualRepository.saveAndFlush(any(RebateAccrual.class))).thenAnswer(inv -> inv.getArgument(0));

        RebateAccrualDto high = service.accrueRebate(TENANT_A, ACTOR, new AccrueRebateRequest(
                tieredId, "partner-1", "c-high", "tier-high",
                new BigDecimal("25000.00"), "USD", LocalDate.of(2026, 10, 15)));
        assertThat(high.appliedRatePct()).isEqualByComparingTo("10.0000");
        assertThat(high.accruedAmount()).isEqualByComparingTo("2500.00");

        UUID flatId = UUID.randomUUID();
        RebateProgram flat = activeProgram(flatId, TENANT_A, "partner-1", "FLAT-USD", "USD",
                RebateType.FLAT_PER_CONTRACT, new BigDecimal("250.00"), null);
        when(programRepository.findByIdAndTenantId(flatId, TENANT_A)).thenReturn(Optional.of(flat));
        when(accrualRepository.findByTenantIdAndProgramIdAndIdempotencyKey(TENANT_A, flatId, "flat-1"))
                .thenReturn(Optional.empty());

        RebateAccrualDto flatAccrual = service.accrueRebate(TENANT_A, ACTOR, new AccrueRebateRequest(
                flatId, "partner-1", "c-flat", "flat-1",
                new BigDecimal("9999.00"), "USD", LocalDate.of(2026, 10, 15)));
        assertThat(flatAccrual.accruedAmount()).isEqualByComparingTo("250.00");
    }

    @Test
    @DisplayName("GetRebateBalance groups strictly by currency without mixing currencies and isolates tenants")
    void partnerBalanceGroupsStrictlyByCurrency() {
        UUID usdProgId = UUID.randomUUID();
        UUID jpyProgId = UUID.randomUUID();
        RebateProgram usdProg = activeProgram(usdProgId, TENANT_A, "partner-1", "USD-Q4", "USD",
                RebateType.PERCENT_OF_NET, new BigDecimal("10.0000"), null);
        RebateProgram jpyProg = activeProgram(jpyProgId, TENANT_A, "partner-1", "JPY-Q4", "JPY",
                RebateType.PERCENT_OF_NET, new BigDecimal("5.0000"), null);

        RebateAccrual a1 = RebateAccrual.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).programId(usdProgId).partnerId("partner-1")
                .contractId("c-1").idempotencyKey("k-1").eligibleAmount(new BigDecimal("1000.00"))
                .accruedAmount(new BigDecimal("100.00")).currency("USD").appliedRatePct(new BigDecimal("10.0000"))
                .accruedAt(NOW).recordedBy(ACTOR).build();
        RebateAccrual a2 = RebateAccrual.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).programId(usdProgId).partnerId("partner-1")
                .contractId("c-2").idempotencyKey("k-2").eligibleAmount(new BigDecimal("500.00"))
                .accruedAmount(new BigDecimal("50.00")).currency("USD").appliedRatePct(new BigDecimal("10.0000"))
                .accruedAt(NOW.plusSeconds(10)).recordedBy(ACTOR).build();
        RebateAccrual a3 = RebateAccrual.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).programId(jpyProgId).partnerId("partner-1")
                .contractId("c-3").idempotencyKey("k-3").eligibleAmount(new BigDecimal("10000"))
                .accruedAmount(new BigDecimal("500")).currency("JPY").appliedRatePct(new BigDecimal("5.0000"))
                .accruedAt(NOW.plusSeconds(20)).recordedBy(ACTOR).build();
        RebateAccrual foreign = RebateAccrual.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_B).programId(usdProgId).partnerId("partner-1")
                .contractId("c-9").idempotencyKey("k-9").eligibleAmount(new BigDecimal("9999.00"))
                .accruedAmount(new BigDecimal("999.90")).currency("USD").appliedRatePct(new BigDecimal("10.0000"))
                .accruedAt(NOW).recordedBy(ACTOR).build();

        when(accrualRepository.findByTenantIdAndPartnerIdOrderByAccruedAtAsc(TENANT_A, "partner-1"))
                .thenReturn(List.of(a1, a2, a3, foreign));
        when(programRepository.findByTenantIdAndPartnerIdOrderByCreatedAtDesc(TENANT_A, "partner-1"))
                .thenReturn(List.of(usdProg, jpyProg));

        PartnerRebateBalanceDto balance = service.getPartnerBalance(TENANT_A, "partner-1");

        assertThat(balance.balancesByCurrency())
                .extracting(CurrencyRebateBalance::currency, CurrencyRebateBalance::totalAccrued,
                        CurrencyRebateBalance::accrualCount)
                .containsExactly(
                        tuple("JPY", new BigDecimal("500"), 1L),
                        tuple("USD", new BigDecimal("150.00"), 2L));
        assertThat(balance.balancesByCurrency().get(1).byProgram())
                .extracting(ProgramBalanceSummary::programCode, ProgramBalanceSummary::accruedTotal,
                        ProgramBalanceSummary::accrualCount)
                .containsExactly(tuple("USD-Q4", new BigDecimal("150.00"), 2L));
    }

    private static RebateProgram activeProgram(UUID id, String tenantId, String partnerId, String code,
                                               String currency, RebateType type, BigDecimal rate, String tiersJson) {
        return RebateProgram.builder()
                .id(id)
                .tenantId(tenantId)
                .partnerId(partnerId)
                .programCode(code)
                .name(code)
                .currency(currency)
                .rebateType(type)
                .ratePct(rate)
                .tiersJson(tiersJson)
                .effectiveFrom(LocalDate.of(2026, 10, 1))
                .effectiveTo(LocalDate.of(2026, 12, 31))
                .status(RebateProgramStatus.ACTIVE)
                .createdBy(ACTOR)
                .createdAt(NOW)
                .updatedAt(NOW)
                .build();
    }
}
