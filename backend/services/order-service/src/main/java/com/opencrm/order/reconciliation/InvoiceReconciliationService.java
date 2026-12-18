package com.opencrm.order.reconciliation;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.EvidenceLinks;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ReconciliationEventInput;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ReconciliationReport;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ReconciliationStatus;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ServiceWindow;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.StoredReconciliationEvent;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.VarianceCategory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Commutative, order-invariant event-projection ledger for DRG-1062 (Pricing N6 / BC-17-06):
 * reconciles accepted commercial terms, authorized amendments, orders, invoice lines, credits,
 * metered usage re-rates, and off-invoice rebates without ever mutating accepted prices or
 * auto-issuing credits.
 */
@Service
public class InvoiceReconciliationService {

    public static final String QUEUE_NONE = "NONE";
    public static final String QUEUE_BILLING_OPS_INVESTIGATION = "BILLING_OPS_INVESTIGATION";

    private static final String ERR_VALIDATION = "VALIDATION_ERROR";
    private static final String ERR_CURRENCY_CONFLICT = "CURRENCY_CONFLICT";
    private static final String ERR_INVALID_SERVICE_WINDOW = "INVALID_SERVICE_WINDOW";
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private final ReconciliationRepository repository;
    private final Clock clock;

    @Autowired
    public InvoiceReconciliationService(ReconciliationRepository repository, ObjectProvider<Clock> clockProvider) {
        this(repository, clockProvider.getIfAvailable(Clock::systemUTC));
    }

    public InvoiceReconciliationService(ReconciliationRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public InvoiceReconciliationService(ReconciliationRepository repository) {
        this(repository, Clock.systemUTC());
    }

    /**
     * Persists a reconciliation event idempotently by {@code (tenantId, reconciliationKey, eventId)}
     * and returns the deterministic reconciliation projection as of {@code asOfDate}.
     */
    public ReconciliationReport ingestAndReconcile(
            String tenantId,
            ReconciliationEventInput input,
            LocalDate asOfDate) {
        String normalizedTenantId = requireNonBlank(tenantId, "tenantId");
        if (input == null) {
            throw new BusinessException("input is required", HttpStatus.UNPROCESSABLE_CONTENT, ERR_VALIDATION);
        }
        String normalizedKey = requireNonBlank(input.reconciliationKey(), "reconciliationKey");
        String normalizedEventId = requireNonBlank(input.eventId(), "eventId");
        String normalizedSourceRef = requireNonBlank(input.sourceReferenceId(), "sourceReferenceId");
        String normalizedCurrency = requireNonBlank(input.currency(), "currency").toUpperCase(Locale.ROOT);

        if (input.eventType() == null) {
            throw new BusinessException("eventType is required", HttpStatus.UNPROCESSABLE_CONTENT, ERR_VALIDATION);
        }
        if (input.amount() == null) {
            throw new BusinessException("amount is required", HttpStatus.UNPROCESSABLE_CONTENT, ERR_VALIDATION);
        }
        if (input.serviceWindowStart() != null
                && input.serviceWindowEnd() != null
                && input.serviceWindowEnd().isBefore(input.serviceWindowStart())) {
            throw new BusinessException(
                    "serviceWindowEnd cannot precede serviceWindowStart",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    ERR_INVALID_SERVICE_WINDOW
            );
        }

        List<StoredReconciliationEvent> existingEvents = repository.findEventsByKey(normalizedTenantId, normalizedKey);
        validateCurrencyCompatibility(normalizedKey, existingEvents, normalizedCurrency);

        Instant now = clock.instant();
        Instant occurredAt = input.occurredAt() != null ? input.occurredAt() : now;
        StoredReconciliationEvent event = new StoredReconciliationEvent(
                UUID.randomUUID(),
                normalizedTenantId,
                normalizedKey,
                normalizedEventId,
                input.eventType(),
                input.varianceCategory(),
                input.amount(),
                normalizedCurrency,
                input.serviceWindowStart(),
                input.serviceWindowEnd(),
                input.dueDate(),
                normalizedSourceRef,
                input.expectedUsageAmount(),
                occurredAt,
                now
        );

        boolean inserted = repository.insertEventIfAbsent(event);
        List<StoredReconciliationEvent> allEvents = repository.findEventsByKey(normalizedTenantId, normalizedKey);
        return project(normalizedTenantId, normalizedKey, allEvents, asOfDate, !inserted);
    }

    /**
     * Rebuilds the deterministic reconciliation projection for {@code (tenantId, reconciliationKey)}
     * as of {@code asOfDate} without mutating persisted state.
     */
    public ReconciliationReport reconcile(String tenantId, String reconciliationKey, LocalDate asOfDate) {
        String normalizedTenantId = requireNonBlank(tenantId, "tenantId");
        String normalizedKey = requireNonBlank(reconciliationKey, "reconciliationKey");
        List<StoredReconciliationEvent> allEvents = repository.findEventsByKey(normalizedTenantId, normalizedKey);
        return project(normalizedTenantId, normalizedKey, allEvents, asOfDate, false);
    }

    private ReconciliationReport project(
            String tenantId,
            String reconciliationKey,
            List<StoredReconciliationEvent> rawEvents,
            LocalDate asOfDate,
            boolean lastEventDeduplicated) {
        LocalDate effectiveAsOf = asOfDate != null ? asOfDate : LocalDate.now(clock);

        // Sort deterministically by eventId and deduplicate defensively so projection is 100% arrival-order invariant.
        Map<String, StoredReconciliationEvent> deduplicatedByEventId = new LinkedHashMap<>();
        rawEvents.stream()
                .sorted(Comparator.comparing(StoredReconciliationEvent::eventId))
                .forEach(event -> deduplicatedByEventId.putIfAbsent(event.eventId(), event));
        List<StoredReconciliationEvent> events = List.copyOf(deduplicatedByEventId.values());

        String resolvedCurrency = resolveAndValidateCurrency(reconciliationKey, events);

        EnumMap<VarianceCategory, BigDecimal> varianceTotals = new EnumMap<>(VarianceCategory.class);
        for (VarianceCategory category : VarianceCategory.values()) {
            varianceTotals.put(category, BigDecimal.ZERO);
        }

        BigDecimal acceptedAmount = BigDecimal.ZERO;
        BigDecimal authorizedVarianceTotal = BigDecimal.ZERO;
        BigDecimal billedInvoiceTotal = BigDecimal.ZERO;
        BigDecimal appliedCreditsTotal = BigDecimal.ZERO;
        BigDecimal meteredContractedActualUsage = BigDecimal.ZERO;
        BigDecimal meteredForecastBaseline = BigDecimal.ZERO;
        BigDecimal offInvoiceRebateTotal = BigDecimal.ZERO;
        boolean hasInvoiceLines = false;

        LocalDate minWindowStart = null;
        LocalDate maxWindowEnd = null;
        LocalDate earliestDueDate = null;

        Set<String> acceptedTermIds = new TreeSet<>();
        Set<String> amendmentIds = new TreeSet<>();
        Set<String> orderIds = new TreeSet<>();
        Set<String> invoiceLineIds = new TreeSet<>();
        Set<String> creditIds = new TreeSet<>();
        Set<String> rebateIds = new TreeSet<>();

        for (StoredReconciliationEvent event : events) {
            if (event.serviceWindowStart() != null
                    && (minWindowStart == null || event.serviceWindowStart().isBefore(minWindowStart))) {
                minWindowStart = event.serviceWindowStart();
            }
            if (event.serviceWindowEnd() != null
                    && (maxWindowEnd == null || event.serviceWindowEnd().isAfter(maxWindowEnd))) {
                maxWindowEnd = event.serviceWindowEnd();
            }
            if (event.dueDate() != null
                    && (earliestDueDate == null || event.dueDate().isBefore(earliestDueDate))) {
                earliestDueDate = event.dueDate();
            }

            BigDecimal amount = event.amount();
            switch (event.eventType()) {
                case ACCEPTED_TERM -> {
                    acceptedAmount = acceptedAmount.add(amount);
                    addReference(acceptedTermIds, event.sourceReferenceId());
                }
                case AMENDMENT -> {
                    VarianceCategory category = event.varianceCategory() != null
                            ? event.varianceCategory()
                            : VarianceCategory.QUANTITY;
                    addVariance(varianceTotals, category, amount);
                    authorizedVarianceTotal = authorizedVarianceTotal.add(amount);
                    addReference(amendmentIds, event.sourceReferenceId());
                }
                case ORDER -> addReference(orderIds, event.sourceReferenceId());
                case INVOICE_LINE -> {
                    hasInvoiceLines = true;
                    billedInvoiceTotal = billedInvoiceTotal.add(amount);
                    addReference(invoiceLineIds, event.sourceReferenceId());
                }
                case CREDIT_MEMO -> {
                    BigDecimal creditAmount = amount.abs();
                    appliedCreditsTotal = appliedCreditsTotal.add(creditAmount);
                    addVariance(varianceTotals, VarianceCategory.CREDITS, creditAmount);
                    addReference(creditIds, event.sourceReferenceId());
                }
                case USAGE_RERATE -> {
                    meteredContractedActualUsage = meteredContractedActualUsage.add(amount);
                    BigDecimal forecastBaseline = event.expectedUsageAmount() != null
                            ? event.expectedUsageAmount()
                            : BigDecimal.ZERO;
                    meteredForecastBaseline = meteredForecastBaseline.add(forecastBaseline);
                    addVariance(varianceTotals, VarianceCategory.USAGE, amount.subtract(forecastBaseline));
                }
                case OFF_INVOICE_REBATE -> {
                    offInvoiceRebateTotal = offInvoiceRebateTotal.add(amount.abs());
                    addReference(rebateIds, event.sourceReferenceId());
                }
                case TAX -> {
                    addVariance(varianceTotals, VarianceCategory.TAX, amount);
                    authorizedVarianceTotal = authorizedVarianceTotal.add(amount);
                }
                case FX_ADJUSTMENT -> {
                    addVariance(varianceTotals, VarianceCategory.FX, amount);
                    authorizedVarianceTotal = authorizedVarianceTotal.add(amount);
                }
                case TIMING_ADJUSTMENT -> {
                    addVariance(varianceTotals, VarianceCategory.TIMING, amount);
                    authorizedVarianceTotal = authorizedVarianceTotal.add(amount);
                }
                case RATE_ADJUSTMENT -> {
                    addVariance(varianceTotals, VarianceCategory.RATE, amount);
                    authorizedVarianceTotal = authorizedVarianceTotal.add(amount);
                }
            }
        }

        BigDecimal expectedCommercialTotal = acceptedAmount
                .add(authorizedVarianceTotal)
                .add(meteredContractedActualUsage);
        BigDecimal netBilled = billedInvoiceTotal.subtract(appliedCreditsTotal);
        BigDecimal meteredForecastVariance = meteredContractedActualUsage.subtract(meteredForecastBaseline);
        BigDecimal realizedMarginNetOfRebates = expectedCommercialTotal.subtract(offInvoiceRebateTotal);

        boolean pendingUntilDue = !hasInvoiceLines
                && earliestDueDate != null
                && !effectiveAsOf.isAfter(earliestDueDate);

        BigDecimal residualAmount;
        ReconciliationStatus status;
        String responsibleQueue;

        if (pendingUntilDue) {
            residualAmount = ZERO;
            status = ReconciliationStatus.PENDING_UNTIL_DUE;
            responsibleQueue = QUEUE_NONE;
        } else {
            residualAmount = scaleMoney(netBilled.subtract(expectedCommercialTotal));
            status = residualAmount.compareTo(BigDecimal.ZERO) == 0
                    ? ReconciliationStatus.RECONCILED
                    : ReconciliationStatus.VARIANCE_OPEN;
            responsibleQueue = status == ReconciliationStatus.RECONCILED
                    ? QUEUE_NONE
                    : QUEUE_BILLING_OPS_INVESTIGATION;
        }

        EnumMap<VarianceCategory, BigDecimal> scaledBreakdown = new EnumMap<>(VarianceCategory.class);
        for (Map.Entry<VarianceCategory, BigDecimal> entry : varianceTotals.entrySet()) {
            scaledBreakdown.put(entry.getKey(), scaleMoney(entry.getValue()));
        }
        scaledBreakdown.put(VarianceCategory.UNEXPLAINED, residualAmount);

        ServiceWindow serviceWindow = (minWindowStart == null && maxWindowEnd == null)
                ? null
                : new ServiceWindow(minWindowStart, maxWindowEnd);

        EvidenceLinks evidenceLinks = new EvidenceLinks(
                List.copyOf(acceptedTermIds),
                List.copyOf(amendmentIds),
                List.copyOf(orderIds),
                List.copyOf(invoiceLineIds),
                List.copyOf(creditIds),
                List.copyOf(rebateIds)
        );

        return new ReconciliationReport(
                tenantId,
                reconciliationKey,
                status,
                resolvedCurrency,
                serviceWindow,
                scaleMoney(acceptedAmount),
                scaleMoney(authorizedVarianceTotal),
                scaleMoney(billedInvoiceTotal),
                scaleMoney(appliedCreditsTotal),
                residualAmount,
                scaledBreakdown,
                scaleMoney(meteredContractedActualUsage),
                scaleMoney(meteredForecastBaseline),
                scaleMoney(meteredForecastVariance),
                scaleMoney(offInvoiceRebateTotal),
                scaleMoney(realizedMarginNetOfRebates),
                evidenceLinks,
                responsibleQueue,
                false,
                false,
                lastEventDeduplicated
        );
    }

    private static void validateCurrencyCompatibility(
            String reconciliationKey,
            List<StoredReconciliationEvent> existingEvents,
            String candidateCurrency) {
        String existingCurrency = resolveAndValidateCurrency(reconciliationKey, existingEvents);
        if (existingCurrency != null && !existingCurrency.equals(candidateCurrency)) {
            throw new BusinessException(
                    "Conflicting currency " + candidateCurrency
                            + " for reconciliationKey " + reconciliationKey
                            + "; expected " + existingCurrency,
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    ERR_CURRENCY_CONFLICT
            );
        }
    }

    private static String resolveAndValidateCurrency(
            String reconciliationKey,
            List<StoredReconciliationEvent> events) {
        String resolved = null;
        for (StoredReconciliationEvent event : events) {
            if (event.currency() == null || event.currency().isBlank()) {
                continue;
            }
            String normalized = event.currency().trim().toUpperCase(Locale.ROOT);
            if (resolved == null) {
                resolved = normalized;
            } else if (!resolved.equals(normalized)) {
                throw new BusinessException(
                        "Conflicting currencies (" + resolved + " vs " + normalized
                                + ") on reconciliationKey " + reconciliationKey,
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        ERR_CURRENCY_CONFLICT
                );
            }
        }
        return resolved;
    }

    private static void addVariance(
            EnumMap<VarianceCategory, BigDecimal> varianceTotals,
            VarianceCategory category,
            BigDecimal delta) {
        varianceTotals.merge(category, delta, BigDecimal::add);
    }

    private static void addReference(Set<String> target, String referenceId) {
        if (referenceId != null && !referenceId.isBlank()) {
            target.add(referenceId.trim());
        }
    }

    private static BigDecimal scaleMoney(BigDecimal value) {
        if (value == null) {
            return ZERO;
        }
        BigDecimal scaled = value.setScale(2, RoundingMode.HALF_UP);
        return scaled.compareTo(BigDecimal.ZERO) == 0 ? ZERO : scaled;
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(fieldName + " is required", HttpStatus.UNPROCESSABLE_CONTENT, ERR_VALIDATION);
        }
        return value.trim();
    }
}
