package com.opencrm.pricing.commitment;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.ratetier.RateTierEvaluator;
import com.opencrm.pricing.ratetier.RateTierEvaluator.ScheduleSnapshot;
import com.opencrm.pricing.ratetier.RateTierEvaluator.TierSpec;
import com.opencrm.pricing.ratetier.RateTierService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static com.opencrm.pricing.commitment.MinimumSpend.*;

@Service
@RequiredArgsConstructor
public class CommitmentPreview {
    private final RateTierService rates;
    private final CommitmentProperties properties;

    public record Estimate(String scheduleId, int scheduleVersion, String fee,
                           BigDecimal low, BigDecimal expected, BigDecimal high) {}
    public record Request(Agreement agreement, List<Estimate> estimates, List<Credit> credits) {}
    public record Preview(Request input, Result low, Result expected, Result high) {}

    @Transactional(readOnly = true)
    public Preview preview(String tenant, Request request) {
        if (!properties.enabled()) {
            throw new BusinessException("Minimum spend disabled", HttpStatus.NOT_FOUND, "MINIMUM_SPEND_DISABLED");
        }
        if (tenant == null || tenant.isBlank()) {
            throw new BusinessException("Verified tenant required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        if (request == null || request.estimates() == null || request.estimates().isEmpty()) {
            throw MinimumSpend.invalid("Usage estimates required");
        }
        Agreement terms = request.agreement();
        validate(terms);
        var low = new ArrayList<Charge>();
        var expected = new ArrayList<Charge>();
        var high = new ArrayList<Charge>();
        for (Estimate e : request.estimates()) {
            if (e == null || !key(e.scheduleId()) || e.scheduleVersion() <= 0 || !key(e.fee())
                    || !nonNegative(e.low()) || !nonNegative(e.expected()) || !nonNegative(e.high())
                    || e.low().compareTo(e.expected()) > 0 || e.expected().compareTo(e.high()) > 0) {
                throw MinimumSpend.invalid("Ordered low, expected and high quantities and a schedule pin are required");
            }
            var rate = rates.getByUuid(tenant, e.scheduleId());
            require(tenant.equals(rate.tenantId()) && terms.currency().equals(rate.currencyCode())
                    && e.scheduleVersion() == rate.scheduleVersion() && !terms.start().isBefore(rate.validFrom())
                    && (rate.validTo() == null || !terms.end().isAfter(rate.validTo())),
                    "Pinned local schedule must cover the service window");
            var schedule = new ScheduleSnapshot(rate.uuid(), rate.scheduleVersion(), tenant,
                    rate.productExternalId(), rate.metricCode(), rate.currencyCode(), rate.tierModel(),
                    rate.unitOfMeasure(), rate.validFrom(), rate.validTo(), rate.tiers().stream()
                    .map(t -> new TierSpec(t.tierOrder(), t.lowerBound(), t.upperBound(), t.unitRate(), t.flatFee()))
                    .toList());
            low.add(rate(schedule, e.fee(), e.low(), terms));
            expected.add(rate(schedule, e.fee(), e.expected(), terms));
            high.add(rate(schedule, e.fee(), e.high(), terms));
        }
        return new Preview(request, calculate(terms, low, request.credits()),
                calculate(terms, expected, request.credits()), calculate(terms, high, request.credits()));
    }

    private static Charge rate(ScheduleSnapshot schedule, String fee, BigDecimal quantity, Agreement terms) {
        var rated = RateTierEvaluator.evaluate(schedule, quantity, terms.start());
        var tiers = rated.tierBreakdowns().stream().map(rateTierBreakdown -> rateTierBreakdown.tierAmount()).toList();
        return new Charge(schedule.scheduleUuid(), schedule.productExternalId(), fee, terms.start(),
                schedule.currencyCode(), schedule.scheduleUuid(), schedule.scheduleVersion(),
                tiers.isEmpty() ? List.of(rated.totalAmount()) : tiers);
    }
}
