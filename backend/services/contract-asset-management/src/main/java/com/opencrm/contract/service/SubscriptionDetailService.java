package com.opencrm.contract.service;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.documents.ContractLine;
import com.opencrm.contract.dto.RampScheduleDto;
import com.opencrm.contract.dto.SubscriptionDto;
import com.opencrm.contract.dto.SubscriptionLineDto;
import com.opencrm.contract.mapper.SubscriptionMapper;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.security.CallerTenant;
import com.opencrm.contract.repository.documents.ContractLineRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * DRG-469 AC-2 read model for {@code GET /api/v1/subscriptions/{id}} only.
 *
 * <p>Lines come from the stored rate periods through the existing ramp-schedule read
 * ({@link RampScheduleService#byId}), so the single GET shows the same schedule as
 * {@code GET /api/v1/subscriptions/{id}/ramp-schedule}. The canonical {@code contract_lines} id
 * (DRG-665) is looked up per tenant and accepted line; it is null when the subscription has no
 * tenant or no row exists, and is never synthesized. List endpoints do not use this class.
 * Read-only: no writes, no events.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SubscriptionDetailService {

    private final SubscriptionRepository subscriptions;
    private final SubscriptionMapper mapper;
    private final RampScheduleService rampSchedules;
    private final ContractLineRepository contractLines;

    public SubscriptionDto getById(Long id) {
        UUID tenant = CallerTenant.currentOrNull();
        Subscription subscription = (tenant == null ? subscriptions.findById(id)
                : subscriptions.findByIdAndTenantId(id, tenant))
                .orElseThrow(() -> new ResourceNotFoundException("Subscription", id));
        SubscriptionDto dto = mapper.toDto(subscription);
        SubscriptionDto.SubscriptionDtoBuilder detail = dto.toBuilder()
                .termMonths(termMonths(subscription.getStartDate(), subscription.getEndDate()));
        if (subscription.isDeleted()) {
            // The ramp-schedule read hides soft-deleted rows; keep today's GET result unchanged.
            return detail.build();
        }
        RampScheduleDto schedule = rampSchedules.byId(id, null);
        List<RampScheduleDto.Line> scheduleLines = schedule == null || schedule.lines() == null
                ? List.of() : schedule.lines();
        List<SubscriptionLineDto> lines = scheduleLines.stream()
                .map(line -> toLine(subscription.getTenantId(), line)).toList();
        boolean ramp = scheduleLines.stream().anyMatch(line -> line.periods() != null && line.periods().size() > 1);
        return detail.lines(lines).rampSchedule(ramp ? schedule : null).build();
    }

    private SubscriptionLineDto toLine(UUID tenantId, RampScheduleDto.Line line) {
        Optional<ContractLine> canonical = tenantId == null || line.acceptedLineUuid() == null
                ? Optional.empty()
                : contractLines.findByTenantIdAndAcceptedLineUuid(tenantId, line.acceptedLineUuid());
        BigDecimal quantity = canonical.map(contractLine -> contractLine.getQuantity()).orElseGet(() -> uniformQuantity(line));
        return new SubscriptionLineDto(line.acceptedLineUuid(), canonical.map(contractLine -> contractLine.getId()).orElse(null),
                line.productExternalId(), line.productName(), quantity, line.billingFrequency());
    }

    /** The rate-period quantity when every non-retired period agrees; null when they differ or are absent. */
    private static BigDecimal uniformQuantity(RampScheduleDto.Line line) {
        if (line.periods() == null) {
            return null;
        }
        List<BigDecimal> quantities = line.periods().stream().filter(period -> !period.retired())
                .map(item -> item.quantity()).toList();
        if (quantities.isEmpty() || quantities.contains(null)) {
            return null;
        }
        BigDecimal first = quantities.getFirst();
        return quantities.stream().allMatch(value -> value.compareTo(first) == 0) ? first : null;
    }

    /**
     * Whole months N such that {@code end == start + N months - 1 day} (the convention used when
     * accepted terms are applied). Null when either date is missing or the term is not whole months.
     */
    static Integer termMonths(LocalDate start, LocalDate end) {
        if (start == null || end == null || end.isBefore(start)) {
            return null;
        }
        // MONTHS.between under-counts month-end starts (Jan 31 + 1 month = Feb 28), so try N and N + 1.
        long floor = ChronoUnit.MONTHS.between(start, end.plusDays(1));
        for (long months = floor; months <= floor + 1; months++) {
            if (months >= 1 && months <= Integer.MAX_VALUE && start.plusMonths(months).minusDays(1).equals(end)) {
                return (int) months;
            }
        }
        return null;
    }
}
