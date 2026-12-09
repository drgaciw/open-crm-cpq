package com.opencrm.quote.quote;

import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.quote.client.SubscriptionScheduleView;
import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Continuation rates come exclusively from the validated accepted subscription schedule. */
public final class QuoteContinuationPolicy {
    private QuoteContinuationPolicy() {}
    public record Period(int sequence, int startMonth, int months, int quantity, BigDecimal unitPrice) {}
    public record Plan(LocalDate startDate, LocalDate endDate, int termMonths, List<Period> periods,
                       QuoteAcceptedEvent.ProrationSnapshot initialProration, BigDecimal tcv,
                       boolean ordinaryLinePricing) {
        public Plan(LocalDate startDate, LocalDate endDate, int termMonths, List<Period> periods,
                    QuoteAcceptedEvent.ProrationSnapshot initialProration, BigDecimal tcv) {
            this(startDate, endDate, termMonths, periods, initialProration, tcv, false);
        }
    }
    public record PlannedLine(int lineNumber, ContinuationLineItemRequest.Action action,
                              String sourceSubscriptionLineUuid, String productExternalId, String productName,
                              String lineItemType, String productType, String billingFrequency,
                              int quantity, BigDecimal initialUnitPrice, Plan plan) {}
    public record MultiLinePlan(LocalDate startDate, LocalDate endDate, int termMonths,
                                List<PlannedLine> lines, BigDecimal tcv) {
        public Plan toSummaryPlan() {
            List<Period> summaryPeriods = new ArrayList<>();
            QuoteAcceptedEvent.ProrationSnapshot firstProration = null;
            for (PlannedLine line : lines) {
                if (firstProration == null && line.plan().initialProration() != null) {
                    firstProration = line.plan().initialProration();
                }
                if (!line.plan().periods().isEmpty()) {
                    summaryPeriods.add(line.plan().periods().getFirst());
                }
            }
            return new Plan(startDate, endDate, termMonths, List.copyOf(summaryPeriods), firstProration, tcv);
        }
    }

    /**
     * DRG-536 multi-line continuation planner: validates unique source line identities across the
     * request, allows multiple {@code ADD} lines with the same {@code productExternalId}, co-terms
     * all lines to the target subscription term, and aggregates TCV.
     */
    public static MultiLinePlan planMultiLine(QuoteContinuationRequest request, SubscriptionScheduleView schedule) {
        if (request == null || request.getOperation() == null || !request.isMultiLine()
                || request.getObservedRevision() == null || request.getObservedRevision() < 0
                || request.getTargetSubscriptionNumber() == null || request.getTargetSubscriptionNumber().isBlank()
                || request.getCustomerExternalId() == null || request.getCustomerExternalId().isBlank()
                || request.getCurrency() == null || request.getCurrency().isBlank()) {
            throw invalid("Complete typed multi-line subscription change identities are required");
        }
        validateScheduleHeader(request, schedule);

        boolean renewal = request.getOperation() == QuoteContinuationRequest.Operation.RENEWAL
                || request.getOperation() == QuoteContinuationRequest.Operation.EXTENSION;
        if (!renewal && (request.getTermMonths() != null
                || (request.getUpliftPercent() != null && request.getUpliftPercent().signum() != 0))) {
            throw invalid("Amendments and expansions retain the target term and accepted unit rates");
        }

        // Resolve default billing anchor from the first sourced line if present, else schedule start date.
        LocalDate defaultAnchor = resolveDefaultAnchor(request, schedule);

        Set<String> seenSources = new HashSet<>();
        List<PlannedLine> planned = new ArrayList<>();
        BigDecimal totalTcv = BigDecimal.ZERO;
        LocalDate startDate = null;
        LocalDate endDate = null;
        Integer termMonths = null;

        int lineNumber = 1;
        for (ContinuationLineItemRequest item : request.getLines()) {
            if (item == null) {
                throw invalid("Continuation line items must not contain null entries");
            }
            ContinuationLineItemRequest.Action action = item.resolvedAction();
            PlannedLine plannedLine = switch (action) {
                case UPDATE -> planMultiLineUpdate(lineNumber, request, item, schedule, seenSources);
                case REMOVE -> planMultiLineRemove(lineNumber, request, item, schedule, seenSources);
                case ADD -> planMultiLineAdd(lineNumber, request, item, schedule, defaultAnchor);
            };
            if (startDate == null) {
                startDate = plannedLine.plan().startDate();
                endDate = plannedLine.plan().endDate();
                termMonths = plannedLine.plan().termMonths();
            } else if (!startDate.equals(plannedLine.plan().startDate())
                    || !endDate.equals(plannedLine.plan().endDate())
                    || termMonths != plannedLine.plan().termMonths()) {
                throw invalid("Continuation lines have incompatible billing windows on the target subscription");
            }
            totalTcv = totalTcv.add(plannedLine.plan().tcv());
            planned.add(plannedLine);
            lineNumber++;
        }
        return new MultiLinePlan(startDate, endDate, termMonths, List.copyOf(planned), money(totalTcv));
    }

    private static void validateScheduleHeader(QuoteContinuationRequest request, SubscriptionScheduleView schedule) {
        if (schedule == null || !Objects.equals(request.getTargetSubscriptionNumber(), schedule.getSubscriptionNumber())
                || !Objects.equals(request.getCustomerExternalId(), schedule.getCustomerId())
                || !Objects.equals(request.getCurrency(), schedule.getCurrencyCode())
                || !Objects.equals(request.getObservedRevision(), schedule.getCommercialRevision())
                || !"ACTIVE".equals(schedule.getStatus()) || schedule.getStartDate() == null || schedule.getEndDate() == null
                || schedule.getEndDate().isBefore(schedule.getStartDate())) {
            throw invalid("Target subscription customer, currency, status or observed revision has changed");
        }
    }

    private static LocalDate resolveDefaultAnchor(QuoteContinuationRequest request, SubscriptionScheduleView schedule) {
        for (ContinuationLineItemRequest item : request.getLines()) {
            if (item != null && item.getSourceSubscriptionLineUuid() != null && !item.getSourceSubscriptionLineUuid().isBlank()) {
                SubscriptionScheduleView.Line match = sourceByUuid(item.getSourceSubscriptionLineUuid().trim(), schedule);
                if (match.getBillingAnchorDate() != null) {
                    return match.getBillingAnchorDate();
                }
            }
        }
        return schedule.getStartDate();
    }

    private static PlannedLine planMultiLineUpdate(int lineNumber, QuoteContinuationRequest request,
                                                   ContinuationLineItemRequest item, SubscriptionScheduleView schedule,
                                                   Set<String> seenSources) {
        String sourceUuid = requireUniqueSourceUuid(item, seenSources);
        if (item.getQuantity() == null || item.getQuantity() < 1) {
            throw invalid("UPDATE continuation line requires a positive quantity");
        }
        SubscriptionScheduleView.Line sourceLine = sourceByUuid(sourceUuid, schedule);
        QuoteContinuationRequest single = singleLineProjection(request, sourceUuid, item.getQuantity());
        Plan linePlan = plan(single, schedule);
        BigDecimal initialPrice = linePlan.initialProration() == null
                ? linePlan.periods().getFirst().unitPrice()
                : linePlan.initialProration().getNetUnitPrice();
        return new PlannedLine(
                lineNumber,
                ContinuationLineItemRequest.Action.UPDATE,
                sourceLine.getAcceptedLineUuid(),
                sourceLine.getProductExternalId(),
                sourceLine.getProductName(),
                sourceLine.getLineItemType(),
                sourceLine.getProductType(),
                sourceLine.getBillingFrequency(),
                item.getQuantity(),
                initialPrice,
                linePlan);
    }

    private static PlannedLine planMultiLineRemove(int lineNumber, QuoteContinuationRequest request,
                                                   ContinuationLineItemRequest item, SubscriptionScheduleView schedule,
                                                   Set<String> seenSources) {
        String sourceUuid = requireUniqueSourceUuid(item, seenSources);
        if (item.getQuantity() != null && item.getQuantity() != 0) {
            throw invalid("REMOVE continuation line must omit quantity or specify zero");
        }
        SubscriptionScheduleView.Line sourceLine = sourceByUuid(sourceUuid, schedule);
        // Reuse single-line planner to validate source rates and compute the exact co-termed billing window.
        Plan referencePlan = plan(singleLineProjection(request, sourceUuid, 1), schedule);
        List<Period> zeroPeriods = referencePlan.periods().stream()
                .map(p -> new Period(p.sequence(), p.startMonth(), p.months(), 0, p.unitPrice()))
                .toList();
        BigDecimal initialPrice = referencePlan.initialProration() == null
                ? (referencePlan.periods().isEmpty() ? money(BigDecimal.ZERO) : referencePlan.periods().getFirst().unitPrice())
                : referencePlan.initialProration().getNetUnitPrice();
        int activeQty = activeSourceQuantity(sourceLine);
        Plan removePlan = new Plan(
                referencePlan.startDate(),
                referencePlan.endDate(),
                referencePlan.termMonths(),
                List.copyOf(zeroPeriods),
                null,
                money(BigDecimal.ZERO));
        return new PlannedLine(
                lineNumber,
                ContinuationLineItemRequest.Action.REMOVE,
                sourceLine.getAcceptedLineUuid(),
                sourceLine.getProductExternalId(),
                sourceLine.getProductName(),
                sourceLine.getLineItemType(),
                sourceLine.getProductType(),
                sourceLine.getBillingFrequency(),
                activeQty,
                initialPrice,
                removePlan);
    }

    private static PlannedLine planMultiLineAdd(int lineNumber, QuoteContinuationRequest request,
                                                ContinuationLineItemRequest item, SubscriptionScheduleView schedule,
                                                LocalDate anchor) {
        if (item.getSourceSubscriptionLineUuid() != null && !item.getSourceSubscriptionLineUuid().isBlank()) {
            throw invalid("ADD continuation line must not reference a sourceSubscriptionLineUuid");
        }
        if (item.getProductExternalId() == null || item.getProductExternalId().isBlank()) {
            throw invalid("ADD continuation line requires a productExternalId");
        }
        if (item.getQuantity() == null || item.getQuantity() < 1) {
            throw invalid("ADD continuation line requires a positive quantity");
        }
        if (item.getUnitPrice() == null || item.getUnitPrice().signum() < 0) {
            throw invalid("ADD continuation line requires a non-negative unitPrice");
        }
        if (item.getLineItemType() == null || item.getProductType() == null || item.getBillingFrequency() == null
                || !AcceptedRampSnapshots.recurring(com.opencrm.quote.lineitem.QuoteLineItem.builder()
                        .lineItemType(item.getLineItemType())
                        .productType(item.getProductType())
                        .billingFrequency(item.getBillingFrequency())
                        .build())) {
            throw invalid("ADD continuation line requires fixed recurring classification");
        }
        BigDecimal unit = money(item.getUnitPrice());
        int qty = item.getQuantity();
        String productName = (item.getProductName() == null || item.getProductName().isBlank())
                ? item.getProductExternalId() : item.getProductName();

        boolean renewal = request.getOperation() == QuoteContinuationRequest.Operation.RENEWAL
                || request.getOperation() == QuoteContinuationRequest.Operation.EXTENSION;
        Plan addPlan;
        if (renewal) {
            LocalDate start = schedule.getEndDate().plusDays(1);
            if (request.getEffectiveDate() != null && !request.getEffectiveDate().equals(start)) {
                throw invalid("Renewal must start after the target's inclusive end date");
            }
            int months = request.getTermMonths() == null ? 12 : request.getTermMonths();
            if (months < 1 || months > 1200) {
                throw invalid("Renewal term must be between 1 and 1200 whole months");
            }
            BigDecimal uplift = request.getUpliftPercent() == null ? BigDecimal.ZERO : request.getUpliftPercent();
            if (uplift.signum() < 0 || uplift.compareTo(new BigDecimal("100")) > 0
                    || (request.getOperation() == QuoteContinuationRequest.Operation.EXTENSION && uplift.signum() != 0)) {
                throw invalid("Extension preserves the exit rate; renewal uplift must be between zero and 100 percent");
            }
            addPlan = new Plan(
                    start,
                    start.plusMonths(months).minusDays(1),
                    months,
                    List.of(new Period(1, 1, months, qty, unit)),
                    null,
                    money(unit.multiply(BigDecimal.valueOf(qty)).multiply(BigDecimal.valueOf(months))));
        } else {
            LocalDate effective = request.getEffectiveDate();
            if (effective == null || effective.isBefore(schedule.getStartDate()) || effective.isAfter(schedule.getEndDate())) {
                throw invalid("Effective date must lie within the target subscription term");
            }
            if (effective.isBefore(anchor)) {
                throw invalid("Effective date precedes the target subscription billing term");
            }
            long total = ChronoUnit.MONTHS.between(
                    java.time.YearMonth.from(anchor),
                    java.time.YearMonth.from(schedule.getEndDate().plusDays(1)));
            if (total < 1 || total > 1200 || !anchor.plusMonths(total).minusDays(1).equals(schedule.getEndDate())) {
                throw invalid("Target billing anchor and co-term boundary are incompatible");
            }
            int offset = 0;
            while (offset + 1 < total && !anchor.plusMonths(offset + 1).isAfter(effective)) {
                offset++;
            }
            LocalDate billingStart = anchor.plusMonths(offset);
            LocalDate nextBoundary = anchor.plusMonths(offset + 1);
            QuoteAcceptedEvent.ProrationSnapshot partial = null;
            int firstFull = offset;
            if (!effective.equals(billingStart)) {
                LocalDate end = nextBoundary.minusDays(1);
                BigDecimal monthly = money(unit.multiply(BigDecimal.valueOf(qty)));
                BigDecimal amount = monthly.multiply(BigDecimal.valueOf(ChronoUnit.DAYS.between(effective, end) + 1))
                        .divide(BigDecimal.valueOf(ChronoUnit.DAYS.between(billingStart, end) + 1), 2, RoundingMode.HALF_UP);
                partial = QuoteAcceptedEvent.ProrationSnapshot.builder()
                        .startDate(effective.toString())
                        .endDate(end.toString())
                        .billingPeriodStart(billingStart.toString())
                        .billingPeriodEnd(end.toString())
                        .quantity(qty)
                        .netUnitPrice(unit)
                        .netMonthly(monthly)
                        .periodAmount(amount)
                        .build();
                firstFull++;
            }
            int remainingMonths = (int) total - firstFull;
            List<Period> periods = remainingMonths > 0
                    ? List.of(new Period(1, 1, remainingMonths, qty, unit))
                    : List.of();
            BigDecimal fullAmount = remainingMonths > 0
                    ? money(unit.multiply(BigDecimal.valueOf(qty))).multiply(BigDecimal.valueOf(remainingMonths))
                    : BigDecimal.ZERO;
            BigDecimal tcv = money((partial == null ? BigDecimal.ZERO : partial.getPeriodAmount()).add(fullAmount));
            int termMonths = periods.isEmpty() ? 1 : remainingMonths;
            LocalDate start = periods.isEmpty() ? effective : anchor.plusMonths(firstFull);
            addPlan = new Plan(start, schedule.getEndDate(), termMonths, periods, partial, tcv);
        }
        return new PlannedLine(
                lineNumber,
                ContinuationLineItemRequest.Action.ADD,
                null,
                item.getProductExternalId().trim(),
                productName,
                item.getLineItemType(),
                item.getProductType(),
                item.getBillingFrequency(),
                qty,
                unit,
                addPlan);
    }

    private static String requireUniqueSourceUuid(ContinuationLineItemRequest item, Set<String> seenSources) {
        String raw = item.getSourceSubscriptionLineUuid();
        if (raw == null || raw.isBlank()) {
            throw invalid("Sourced continuation line requires a sourceSubscriptionLineUuid");
        }
        String trimmed = raw.trim();
        if (!seenSources.add(trimmed)) {
            throw invalid("Duplicate sourceSubscriptionLineUuid in continuation request: " + trimmed);
        }
        return trimmed;
    }

    private static QuoteContinuationRequest singleLineProjection(QuoteContinuationRequest request,
                                                                 String sourceUuid, int quantity) {
        return QuoteContinuationRequest.builder()
                .operation(request.getOperation())
                .targetSubscriptionNumber(request.getTargetSubscriptionNumber())
                .sourceSubscriptionLineUuid(sourceUuid)
                .observedRevision(request.getObservedRevision())
                .customerExternalId(request.getCustomerExternalId())
                .currency(request.getCurrency())
                .quantity(quantity)
                .effectiveDate(request.getEffectiveDate())
                .termMonths(request.getTermMonths())
                .upliftPercent(request.getUpliftPercent())
                .build();
    }

    private static int activeSourceQuantity(SubscriptionScheduleView.Line sourceLine) {
        if (sourceLine.getPeriods() == null) {
            return 1;
        }
        return sourceLine.getPeriods().stream()
                .filter(p -> p != null && !p.isRetired() && p.getQuantity() != null && p.getQuantity() > 0)
                .max(Comparator.comparing(SubscriptionScheduleView.Period::getEndDate,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .map(SubscriptionScheduleView.Period::getQuantity)
                .orElse(1);
    }

    static SubscriptionScheduleView.Line sourceByUuid(String sourceUuid, SubscriptionScheduleView schedule) {
        List<SubscriptionScheduleView.Line> matches = schedule.getLines() == null ? List.of() : schedule.getLines().stream()
                .filter(Objects::nonNull)
                .filter(l -> Objects.equals(sourceUuid, l.getAcceptedLineUuid()))
                .toList();
        if (matches.size() != 1) {
            throw invalid("Select exactly one accepted source line belonging to the target subscription");
        }
        return matches.getFirst();
    }
    public static Plan plan(QuoteContinuationRequest request, SubscriptionScheduleView schedule) {
        if (request == null || request.getOperation() == null || request.getQuantity() == null || request.getQuantity() < 1
                || request.getObservedRevision() == null || request.getObservedRevision() < 0
                || request.getTargetSubscriptionNumber() == null || request.getTargetSubscriptionNumber().isBlank()
                || request.getCustomerExternalId() == null || request.getCustomerExternalId().isBlank()
                || request.getCurrency() == null || request.getCurrency().isBlank()
                || request.getSourceSubscriptionLineUuid() == null || request.getSourceSubscriptionLineUuid().isBlank())
            throw invalid("Complete typed subscription change identities and a positive quantity are required");
        if (schedule == null || !Objects.equals(request.getTargetSubscriptionNumber(), schedule.getSubscriptionNumber())
                || !Objects.equals(request.getCustomerExternalId(), schedule.getCustomerId())
                || !Objects.equals(request.getCurrency(), schedule.getCurrencyCode())
                || !Objects.equals(request.getObservedRevision(), schedule.getCommercialRevision())
                || !"ACTIVE".equals(schedule.getStatus()) || schedule.getStartDate() == null || schedule.getEndDate() == null
                || schedule.getEndDate().isBefore(schedule.getStartDate()))
            throw invalid("Target subscription customer, currency, status or observed revision has changed");
        SubscriptionScheduleView.Line line = source(request, schedule);
        if (line.getProductType() == null || line.getLineItemType() == null || line.getBillingFrequency() == null
                || !AcceptedRampSnapshots.recurring(com.opencrm.quote.lineitem.QuoteLineItem.builder().lineItemType(line.getLineItemType())
                        .productType(line.getProductType()).billingFrequency(line.getBillingFrequency()).build()))
            throw invalid("The selected source has insufficient fixed recurring unit rate classification; recapture accepted pricing first");
        if (!"ACCEPTED_PRICED".equals(line.getProvenance()) || line.getProductExternalId() == null || line.getProductExternalId().isBlank()
                || line.getPeriods() == null || line.getPeriods().isEmpty())
            throw invalid("The selected subscription line has no trusted unit rate; recapture accepted pricing first");
        List<SubscriptionScheduleView.Period> rates = line.getPeriods().stream().filter(p -> p != null && !p.isRetired())
                .sorted(Comparator.comparing(SubscriptionScheduleView.Period::getStartDate, Comparator.nullsFirst(Comparator.naturalOrder()))).toList();
        for (var rate : rates) {
            if (rate.getStartDate() == null || rate.getEndDate() == null || rate.getEndDate().isBefore(rate.getStartDate())
                    || rate.getQuantity() == null || rate.getQuantity() < 0 || rate.getNetUnitPrice() == null || rate.getNetUnitPrice().signum() < 0
                    || rate.getNetMonthly() == null || money(rate.getNetUnitPrice().multiply(BigDecimal.valueOf(rate.getQuantity())))
                    .compareTo(rate.getNetMonthly()) != 0)
                throw invalid("The selected subscription line has incomplete unit rate facts; recapture accepted pricing first");
        }
        if (rates.isEmpty()) throw invalid("The selected subscription line has no current unit rate coverage");
        for (int i = 1; i < rates.size(); i++) {
            if (!rates.get(i).getStartDate().equals(rates.get(i-1).getEndDate().plusDays(1)))
                throw invalid("The selected source has overlapping or incomplete active rate coverage");
        }
        var last = rates.getLast();
        if (!last.getEndDate().equals(schedule.getEndDate()) || last.getQuantity() < 1)
            throw invalid("The selected source has no trusted co-termed exit unit rate");
        boolean renewal = request.getOperation() == QuoteContinuationRequest.Operation.RENEWAL
                || request.getOperation() == QuoteContinuationRequest.Operation.EXTENSION;
        if (renewal) {
            LocalDate start = schedule.getEndDate().plusDays(1);
            if (request.getEffectiveDate() != null && !request.getEffectiveDate().equals(start)) throw invalid("Renewal must start after the target's inclusive end date");
            int months = request.getTermMonths() == null ? 12 : request.getTermMonths();
            if (months < 1 || months > 1200) throw invalid("Renewal term must be between 1 and 1200 whole months");
            BigDecimal uplift = request.getUpliftPercent() == null ? BigDecimal.ZERO : request.getUpliftPercent();
            if (uplift.signum() < 0 || uplift.compareTo(new BigDecimal("100")) > 0
                    || (request.getOperation() == QuoteContinuationRequest.Operation.EXTENSION && uplift.signum() != 0))
                throw invalid("Extension preserves the exit rate; renewal uplift must be between zero and 100 percent");
            BigDecimal unit = money(last.getNetUnitPrice().multiply(BigDecimal.ONE.add(uplift.movePointLeft(2))));
            return new Plan(start,start.plusMonths(months).minusDays(1),months,
                    List.of(new Period(1,1,months,request.getQuantity(),unit)),null,
                    money(unit.multiply(BigDecimal.valueOf(request.getQuantity())).multiply(BigDecimal.valueOf(months))));
        }
        if (request.getTermMonths() != null || (request.getUpliftPercent() != null && request.getUpliftPercent().signum() != 0))
            throw invalid("Amendments and expansions retain the target term and accepted unit rates");
        LocalDate effective = request.getEffectiveDate();
        if (effective == null || effective.isBefore(schedule.getStartDate()) || effective.isAfter(schedule.getEndDate()))
            throw invalid("Effective date must lie within the target subscription term");
        LocalDate anchor = line.getBillingAnchorDate() == null ? schedule.getStartDate() : line.getBillingAnchorDate();
        if (effective.isBefore(anchor)) throw invalid("Effective date precedes the selected source billing term");
        long total = ChronoUnit.MONTHS.between(java.time.YearMonth.from(anchor),java.time.YearMonth.from(schedule.getEndDate().plusDays(1)));
        if (total < 1 || total > 1200 || !anchor.plusMonths(total).minusDays(1).equals(schedule.getEndDate()))
            throw invalid("Source billing anchor and co-term boundary are incompatible");
        int offset = 0;
        while (offset + 1 < total && !anchor.plusMonths(offset + 1).isAfter(effective)) offset++;
        LocalDate billingStart = anchor.plusMonths(offset), nextBoundary = anchor.plusMonths(offset + 1);
        var active = covering(rates,effective,effective);
        if (active.getQuantity() < 1) throw invalid("Effective interval has no active unit rate quantity");
        QuoteAcceptedEvent.ProrationSnapshot partial = null;
        int firstFull = offset;
        if (!effective.equals(billingStart)) {
            LocalDate end = nextBoundary.minusDays(1);
            var rate = covering(rates,effective,end);
            BigDecimal monthly = money(rate.getNetUnitPrice().multiply(BigDecimal.valueOf(request.getQuantity())));
            BigDecimal amount = monthly.multiply(BigDecimal.valueOf(ChronoUnit.DAYS.between(effective,end)+1))
                    .divide(BigDecimal.valueOf(ChronoUnit.DAYS.between(billingStart,end)+1),2,RoundingMode.HALF_UP);
            partial = QuoteAcceptedEvent.ProrationSnapshot.builder().startDate(effective.toString()).endDate(end.toString())
                    .billingPeriodStart(billingStart.toString()).billingPeriodEnd(end.toString()).quantity(request.getQuantity())
                    .netUnitPrice(rate.getNetUnitPrice()).netMonthly(monthly).periodAmount(amount).build();
            firstFull++;
        }
        List<Period> periods = new ArrayList<>();
        BigDecimal tcv = partial == null ? BigDecimal.ZERO : partial.getPeriodAmount();
        for (int month = firstFull; month < total; month++) {
            var rate = covering(rates,anchor.plusMonths(month),anchor.plusMonths(month+1).minusDays(1));
            if (rate.getQuantity() < 1) throw invalid("Future interval has no active unit rate quantity");
            tcv = tcv.add(money(rate.getNetUnitPrice().multiply(BigDecimal.valueOf(request.getQuantity()))));
            if (!periods.isEmpty() && periods.getLast().unitPrice().compareTo(rate.getNetUnitPrice()) == 0) {
                Period previous = periods.removeLast();
                periods.add(new Period(previous.sequence(),previous.startMonth(),previous.months()+1,previous.quantity(),previous.unitPrice()));
            } else periods.add(new Period(periods.size()+1,month-firstFull+1,1,request.getQuantity(),rate.getNetUnitPrice()));
        }
        // A final partial uses the existing positive nominal billing term, never a zero-month ramp.
        int termMonths = periods.isEmpty() ? 1 : (int)total-firstFull;
        LocalDate start = periods.isEmpty() ? effective : anchor.plusMonths(firstFull);
        return new Plan(start,schedule.getEndDate(),termMonths,List.copyOf(periods),partial,money(tcv));
    }
    static SubscriptionScheduleView.Line source(QuoteContinuationRequest request,SubscriptionScheduleView schedule) {
        List<SubscriptionScheduleView.Line> matches = schedule.getLines() == null ? List.of() : schedule.getLines().stream()
                .filter(Objects::nonNull).filter(l -> Objects.equals(request.getSourceSubscriptionLineUuid(),l.getAcceptedLineUuid())).toList();
        if (matches.size() != 1) throw invalid("Select exactly one accepted source line belonging to the target subscription");
        return matches.getFirst();
    }
    private static SubscriptionScheduleView.Period covering(List<SubscriptionScheduleView.Period> rates,LocalDate start,LocalDate end) {
        List<SubscriptionScheduleView.Period> matches = rates.stream().filter(p -> !start.isBefore(p.getStartDate()) && !end.isAfter(p.getEndDate())).toList();
        if (matches.size() != 1) throw invalid("Source rate coverage does not contain the requested billing interval");
        return matches.getFirst();
    }
    private static BigDecimal money(BigDecimal value) { return value.setScale(2,RoundingMode.HALF_UP); }
    private static BusinessException invalid(String message) { return new BusinessException(message,HttpStatus.CONFLICT,"SUBSCRIPTION_CONTINUATION_INVALID"); }
}
