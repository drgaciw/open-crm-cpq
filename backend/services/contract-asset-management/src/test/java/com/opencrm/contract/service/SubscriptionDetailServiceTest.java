package com.opencrm.contract.service;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.domain.documents.ContractLine;
import com.opencrm.contract.dto.RampScheduleDto;
import com.opencrm.contract.dto.SubscriptionDto;
import com.opencrm.contract.dto.SubscriptionLineDto;
import com.opencrm.contract.mapper.SubscriptionMapper;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.repository.documents.ContractLineRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mapstruct.factory.Mappers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-469 AC-2: GET /api/v1/subscriptions/{id} shows lines, period (term) and ramp schedule.
 * Read-only. Lines come from stored rate periods (via the existing ramp-schedule read);
 * the canonical contract line id is looked up per tenant and never synthesized.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("SubscriptionDetailService - DRG-469 AC-2 single-subscription read")
class SubscriptionDetailServiceTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CANONICAL_LINE = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @Mock SubscriptionRepository subscriptions;
    @Mock RampScheduleService rampSchedules;
    @Mock ContractLineRepository contractLines;

    private final SubscriptionMapper mapper = Mappers.getMapper(SubscriptionMapper.class);
    private SubscriptionDetailService service;

    @BeforeEach
    void setUp() {
        service = new SubscriptionDetailService(subscriptions, mapper, rampSchedules, contractLines);
    }

    @Test
    @DisplayName("lines carry acceptedLineUuid; contractLineId only when a contract_lines row exists")
    void linesCarryCanonicalContractLineIdOnlyWhenRowExists() {
        Subscription subscription = subscription(TENANT, false);
        when(subscriptions.findById(7L)).thenReturn(Optional.of(subscription));
        when(rampSchedules.byId(7L, null)).thenReturn(schedule(
                line("line-a", "SKU-A", "Plan A", "MONTHLY", period(1, "10"), period(2, "10")),
                line("line-b", "SKU-B", "Plan B", "ANNUAL", period(1, "3"))));
        when(contractLines.findByTenantIdAndAcceptedLineUuid(TENANT, "line-a"))
                .thenReturn(Optional.of(contractLine("line-a", "12.0000")));
        when(contractLines.findByTenantIdAndAcceptedLineUuid(TENANT, "line-b")).thenReturn(Optional.empty());

        SubscriptionDto dto = service.getById(7L);

        assertThat(dto.getId()).isEqualTo(7L);
        assertThat(dto.getSubscriptionNumber()).isEqualTo("SUB-7");
        assertThat(dto.getLines()).extracting(subscriptionLine -> subscriptionLine.acceptedLineUuid())
                .containsExactly("line-a", "line-b");
        SubscriptionLineDto a = dto.getLines().get(0);
        assertThat(a.contractLineId()).isEqualTo(CANONICAL_LINE);
        assertThat(a.productExternalId()).isEqualTo("SKU-A");
        assertThat(a.productName()).isEqualTo("Plan A");
        assertThat(a.billingFrequency()).isEqualTo("MONTHLY");
        // canonical contract line quantity is the stored line fact when the row exists
        assertThat(a.quantity()).isEqualByComparingTo("12");
        SubscriptionLineDto b = dto.getLines().get(1);
        assertThat(b.contractLineId()).isNull();
        assertThat(b.billingFrequency()).isEqualTo("ANNUAL");
        assertThat(b.quantity()).isEqualByComparingTo("3");
    }

    @Test
    @DisplayName("ramp subscription returns the same RampScheduleDto the ramp-schedule read builds")
    void rampSubscriptionReturnsExistingRampSchedule() {
        Subscription subscription = subscription(TENANT, false);
        RampScheduleDto ramp = schedule(line("line-a", "SKU-A", "Plan A", "MONTHLY",
                period(1, "10"), period(2, "20")));
        when(subscriptions.findById(7L)).thenReturn(Optional.of(subscription));
        when(rampSchedules.byId(7L, null)).thenReturn(ramp);
        when(contractLines.findByTenantIdAndAcceptedLineUuid(TENANT, "line-a")).thenReturn(Optional.empty());

        SubscriptionDto dto = service.getById(7L);

        assertThat(dto.getRampSchedule()).isSameAs(ramp);
        // quantities differ by period, so no single line quantity is claimed
        assertThat(dto.getLines()).singleElement().satisfies(line -> assertThat(line.quantity()).isNull());
    }

    @Test
    @DisplayName("flat (one period per line) subscription has lines but no ramp schedule")
    void flatSubscriptionHasNoRampSchedule() {
        Subscription subscription = subscription(TENANT, false);
        when(subscriptions.findById(7L)).thenReturn(Optional.of(subscription));
        when(rampSchedules.byId(7L, null)).thenReturn(schedule(
                line("line-a", "SKU-A", "Plan A", "MONTHLY", period(1, "5")),
                line("line-b", "SKU-B", "Plan B", "MONTHLY", period(1, "6"))));
        when(contractLines.findByTenantIdAndAcceptedLineUuid(any(), anyString())).thenReturn(Optional.empty());

        SubscriptionDto dto = service.getById(7L);

        assertThat(dto.getRampSchedule()).isNull();
        assertThat(dto.getLines()).hasSize(2);
        assertThat(dto.getLines().get(0).quantity()).isEqualByComparingTo("5");
    }

    @Test
    @DisplayName("subscription without rate periods: empty lines, no ramp schedule")
    void noRatePeriodsGivesEmptyLines() {
        Subscription subscription = subscription(TENANT, false);
        when(subscriptions.findById(7L)).thenReturn(Optional.of(subscription));
        when(rampSchedules.byId(7L, null)).thenReturn(schedule());

        SubscriptionDto dto = service.getById(7L);

        assertThat(dto.getLines()).isNotNull().isEmpty();
        assertThat(dto.getRampSchedule()).isNull();
        verifyNoInteractions(contractLines);
    }

    @Test
    @DisplayName("null tenant: contract_lines is never searched and no contract line id is invented")
    void nullTenantNeverLooksUpContractLines() {
        Subscription subscription = subscription(null, false);
        when(subscriptions.findById(7L)).thenReturn(Optional.of(subscription));
        when(rampSchedules.byId(7L, null)).thenReturn(schedule(
                line("line-a", "SKU-A", "Plan A", "MONTHLY", period(1, "4"))));

        SubscriptionDto dto = service.getById(7L);

        assertThat(dto.getLines()).singleElement().satisfies(line -> {
            assertThat(line.acceptedLineUuid()).isEqualTo("line-a");
            assertThat(line.contractLineId()).isNull();
        });
        verifyNoInteractions(contractLines);
    }

    @Test
    @DisplayName("soft-deleted subscription keeps today's GET result and loads no lines or ramp")
    void deletedSubscriptionLoadsNoLinesOrRamp() {
        when(subscriptions.findById(7L)).thenReturn(Optional.of(subscription(TENANT, true)));

        SubscriptionDto dto = service.getById(7L);

        assertThat(dto.getId()).isEqualTo(7L);
        assertThat(dto.getLines()).isNull();
        assertThat(dto.getRampSchedule()).isNull();
        verify(rampSchedules, never()).byId(any(), isNull());
        verifyNoInteractions(contractLines);
    }

    @Test
    @DisplayName("unknown id stays a 404 ResourceNotFoundException")
    void unknownIdIsNotFound() {
        when(subscriptions.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getById(99L)).isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(rampSchedules, contractLines);
    }

    @Test
    @DisplayName("period: start/end kept, termMonths derived from start + N months - 1 day")
    void periodFieldsExposeTerm() {
        Subscription subscription = subscription(TENANT, false);
        when(subscriptions.findById(7L)).thenReturn(Optional.of(subscription));
        when(rampSchedules.byId(7L, null)).thenReturn(schedule());

        SubscriptionDto dto = service.getById(7L);

        assertThat(dto.getStartDate()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(dto.getEndDate()).isEqualTo(LocalDate.of(2029, 12, 31));
        assertThat(dto.getTermMonths()).isEqualTo(36);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "2027-01-01,2027-12-31,12",
            "2027-01-31,2027-02-27,1",
            "2027-03-15,2028-03-14,12",
            "2027-01-01,2027-01-15,null",
            "2027-01-01,2028-01-01,null",
            "2027-01-01,2026-12-31,null"})
    @DisplayName("termMonths is null when the term is not a whole number of months")
    void termMonthsOnlyWhenWholeMonths(String start, String end, Integer expected) {
        assertThat(SubscriptionDetailService.termMonths(LocalDate.parse(start), LocalDate.parse(end)))
                .isEqualTo(expected);
    }

    private static Subscription subscription(UUID tenant, boolean deleted) {
        return Subscription.builder().id(7L).uuid("uuid-7").subscriptionNumber("SUB-7").customerId("C-7")
                .quoteId("Q-7").tenantId(tenant).status(SubscriptionStatus.ACTIVE).planName("Plan")
                .startDate(LocalDate.of(2027, 1, 1)).endDate(LocalDate.of(2029, 12, 31))
                .currencyCode("USD").mrr(new BigDecimal("100")).arr(new BigDecimal("1200"))
                .deleted(deleted).build();
    }

    private static ContractLine contractLine(String acceptedLineUuid, String quantity) {
        ContractLine line = ContractLine.builder().id(CANONICAL_LINE).contractId(UUID.randomUUID())
                .lineNo(1).acceptedLineUuid(acceptedLineUuid).productExternalId("SKU-A")
                .quantity(new BigDecimal(quantity)).build();
        line.setTenantId(TENANT);
        return line;
    }

    private static RampScheduleDto schedule(RampScheduleDto.Line... lines) {
        return new RampScheduleDto("SUB-7", "C-7", "USD", SubscriptionStatus.ACTIVE,
                LocalDate.of(2027, 1, 1), LocalDate.of(2029, 12, 31), 0L, List.of(lines),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null, null, null);
    }

    private static RampScheduleDto.Line line(String uuid, String sku, String name, String frequency,
                                             RampScheduleDto.Period... periods) {
        return new RampScheduleDto.Line(uuid, sku, name, "ACCEPTED_PRICED", "SAAS_SEAT_NAMED", "SAAS_SEAT_NAMED",
                frequency, LocalDate.of(2027, 1, 1), List.of(periods), null);
    }

    private static RampScheduleDto.Period period(int sequence, String quantity) {
        LocalDate start = LocalDate.of(2026 + sequence, 1, 1);
        return new RampScheduleDto.Period(sequence, (sequence - 1) * 12 + 1, 12, start, start.plusYears(1).minusDays(1),
                start.plusYears(1).minusDays(1), new BigDecimal(quantity), new BigDecimal("25"),
                new BigDecimal("250"), new BigDecimal("3000"), null, null, false, false);
    }
}
