package com.opencrm.order.reconciliation;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.EvidenceLinks;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ReconciliationEventInput;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ReconciliationEventType;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ReconciliationReport;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ReconciliationStatus;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.ServiceWindow;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.StoredReconciliationEvent;
import com.opencrm.order.reconciliation.InvoiceReconciliationDtos.VarianceCategory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
@DisplayName("DRG-1062 (Pricing N6-AC1..AC3): accepted-terms-to-invoice and credit reconciliation ledger")
class InvoiceReconciliationServiceTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final Instant FIXED_NOW = Instant.parse("2026-02-20T12:00:00Z");
    private static final LocalDate AS_OF = LocalDate.of(2026, 2, 20);
    private static final LocalDate WINDOW_START = LocalDate.of(2026, 1, 1);
    private static final LocalDate WINDOW_END = LocalDate.of(2026, 1, 31);
    private static final LocalDate DUE_DATE = LocalDate.of(2026, 2, 15);

    private InMemoryReconciliationRepository repository;
    private InvoiceReconciliationService service;

    @BeforeEach
    void setUp() {
        repository = new InMemoryReconciliationRepository();
        service = new InvoiceReconciliationService(repository, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("N6-AC1: $1,000 accepted + $1,030 invoice + $20 quantity amendment -> $20 QUANTITY + $10 UNEXPLAINED; $10 credit reconciles to $0.00; duplicate replays are idempotent")
    void n6Ac1VarianceClassificationCreditClearingAndIdempotentReplay() {
        String key = "REC-N6-AC1";

        ReconciliationEventInput acceptedTerm = new ReconciliationEventInput(
                "evt-term-1", key, ReconciliationEventType.ACCEPTED_TERM, null,
                new BigDecimal("1000.00"), "usd", WINDOW_START, WINDOW_END, DUE_DATE,
                "TERM-1001", null, FIXED_NOW
        );
        ReconciliationEventInput invoiceLine = new ReconciliationEventInput(
                "evt-inv-1", key, ReconciliationEventType.INVOICE_LINE, null,
                new BigDecimal("1030.00"), "USD", WINDOW_START, WINDOW_END, DUE_DATE,
                "INV-LINE-1", null, FIXED_NOW.plusSeconds(60)
        );
        ReconciliationEventInput quantityAmendment = new ReconciliationEventInput(
                "evt-amd-1", key, ReconciliationEventType.AMENDMENT, VarianceCategory.QUANTITY,
                new BigDecimal("20.00"), "USD", WINDOW_START, WINDOW_END, DUE_DATE,
                "AMD-2001", null, FIXED_NOW.plusSeconds(120)
        );
        ReconciliationEventInput correctiveCredit = new ReconciliationEventInput(
                "evt-crd-1", key, ReconciliationEventType.CREDIT_MEMO, VarianceCategory.CREDITS,
                new BigDecimal("10.00"), "USD", WINDOW_START, WINDOW_END, DUE_DATE,
                "CRD-3001", null, FIXED_NOW.plusSeconds(180)
        );

        service.ingestAndReconcile(TENANT_A, acceptedTerm, AS_OF);
        service.ingestAndReconcile(TENANT_A, invoiceLine, AS_OF);
        ReconciliationReport openReport = service.ingestAndReconcile(TENANT_A, quantityAmendment, AS_OF);

        assertThat(openReport.status()).isEqualTo(ReconciliationStatus.VARIANCE_OPEN);
        assertThat(openReport.currency()).isEqualTo("USD");
        assertThat(openReport.acceptedAmount()).isEqualTo(new BigDecimal("1000.00"));
        assertThat(openReport.authorizedVarianceTotal()).isEqualTo(new BigDecimal("20.00"));
        assertThat(openReport.billedInvoiceTotal()).isEqualTo(new BigDecimal("1030.00"));
        assertThat(openReport.appliedCreditsTotal()).isEqualTo(new BigDecimal("0.00"));
        assertThat(openReport.residualAmount()).isEqualTo(new BigDecimal("10.00"));
        assertThat(openReport.varianceBreakdown().get(VarianceCategory.QUANTITY)).isEqualTo(new BigDecimal("20.00"));
        assertThat(openReport.varianceBreakdown().get(VarianceCategory.UNEXPLAINED)).isEqualTo(new BigDecimal("10.00"));
        assertThat(openReport.responsibleQueue()).isEqualTo(InvoiceReconciliationService.QUEUE_BILLING_OPS_INVESTIGATION);
        assertThat(openReport.autoCreditIssued()).isFalse();
        assertThat(openReport.acceptedPriceMutated()).isFalse();
        assertThat(openReport.lastEventDeduplicated()).isFalse();

        // Applying $10.00 corrective credit clears unexplained residual to $0.00 RECONCILED
        ReconciliationReport cleared = service.ingestAndReconcile(TENANT_A, correctiveCredit, AS_OF);

        assertThat(cleared.status()).isEqualTo(ReconciliationStatus.RECONCILED);
        assertThat(cleared.acceptedAmount()).isEqualTo(new BigDecimal("1000.00"));
        assertThat(cleared.authorizedVarianceTotal()).isEqualTo(new BigDecimal("20.00"));
        assertThat(cleared.billedInvoiceTotal()).isEqualTo(new BigDecimal("1030.00"));
        assertThat(cleared.appliedCreditsTotal()).isEqualTo(new BigDecimal("10.00"));
        assertThat(cleared.residualAmount()).isEqualTo(new BigDecimal("0.00"));
        assertThat(cleared.varianceBreakdown().get(VarianceCategory.QUANTITY)).isEqualTo(new BigDecimal("20.00"));
        assertThat(cleared.varianceBreakdown().get(VarianceCategory.CREDITS)).isEqualTo(new BigDecimal("10.00"));
        assertThat(cleared.varianceBreakdown().get(VarianceCategory.UNEXPLAINED)).isEqualTo(new BigDecimal("0.00"));
        assertThat(cleared.responsibleQueue()).isEqualTo(InvoiceReconciliationService.QUEUE_NONE);
        assertThat(cleared.autoCreditIssued()).isFalse();
        assertThat(cleared.acceptedPriceMutated()).isFalse();
        assertThat(cleared.lastEventDeduplicated()).isFalse();

        // Duplicate invoice, amendment, and credit replays produce zero balance change
        for (ReconciliationEventInput duplicate : List.of(invoiceLine, quantityAmendment, correctiveCredit)) {
            ReconciliationReport replay = service.ingestAndReconcile(TENANT_A, duplicate, AS_OF);
            assertThat(replay.lastEventDeduplicated()).isTrue();
            assertThat(replay.status()).isEqualTo(ReconciliationStatus.RECONCILED);
            assertThat(replay.acceptedAmount()).isEqualTo(new BigDecimal("1000.00"));
            assertThat(replay.authorizedVarianceTotal()).isEqualTo(new BigDecimal("20.00"));
            assertThat(replay.billedInvoiceTotal()).isEqualTo(new BigDecimal("1030.00"));
            assertThat(replay.appliedCreditsTotal()).isEqualTo(new BigDecimal("10.00"));
            assertThat(replay.residualAmount()).isEqualTo(new BigDecimal("0.00"));
            assertThat(replay.autoCreditIssued()).isFalse();
            assertThat(replay.acceptedPriceMutated()).isFalse();
        }
    }

    @Test
    @DisplayName("N6-AC2a: metered usage re-rating reports forecast variance separately from billing residual")
    void n6Ac2MeteredUsageRerateReportsForecastVarianceSeparatelyFromBillingResidual() {
        String key = "REC-N6-METERED";

        service.ingestAndReconcile(TENANT_A, new ReconciliationEventInput(
                "evt-m-term", key, ReconciliationEventType.ACCEPTED_TERM, null,
                new BigDecimal("500.00"), "USD", WINDOW_START, WINDOW_END, DUE_DATE,
                "TERM-M-1", null, FIXED_NOW
        ), AS_OF);
        service.ingestAndReconcile(TENANT_A, new ReconciliationEventInput(
                "evt-m-usage", key, ReconciliationEventType.USAGE_RERATE, VarianceCategory.USAGE,
                new BigDecimal("1450.00"), "USD", WINDOW_START, WINDOW_END, DUE_DATE,
                "USAGE-M-1", new BigDecimal("1200.00"), FIXED_NOW.plusSeconds(30)
        ), AS_OF);
        ReconciliationReport exactInvoiceReport = service.ingestAndReconcile(TENANT_A, new ReconciliationEventInput(
                "evt-m-inv", key, ReconciliationEventType.INVOICE_LINE, null,
                new BigDecimal("1950.00"), "USD", WINDOW_START, WINDOW_END, DUE_DATE,
                "INV-M-1", null, FIXED_NOW.plusSeconds(60)
        ), AS_OF);

        assertThat(exactInvoiceReport.status()).isEqualTo(ReconciliationStatus.RECONCILED);
        assertThat(exactInvoiceReport.acceptedAmount()).isEqualTo(new BigDecimal("500.00"));
        assertThat(exactInvoiceReport.meteredContractedActualUsage()).isEqualTo(new BigDecimal("1450.00"));
        assertThat(exactInvoiceReport.meteredForecastBaseline()).isEqualTo(new BigDecimal("1200.00"));
        assertThat(exactInvoiceReport.meteredForecastVariance()).isEqualTo(new BigDecimal("250.00"));
        assertThat(exactInvoiceReport.varianceBreakdown().get(VarianceCategory.USAGE)).isEqualTo(new BigDecimal("250.00"));
        assertThat(exactInvoiceReport.residualAmount()).isEqualTo(new BigDecimal("0.00"));
        assertThat(exactInvoiceReport.varianceBreakdown().get(VarianceCategory.UNEXPLAINED)).isEqualTo(new BigDecimal("0.00"));
        assertThat(exactInvoiceReport.responsibleQueue()).isEqualTo(InvoiceReconciliationService.QUEUE_NONE);
        assertThat(exactInvoiceReport.autoCreditIssued()).isFalse();
        assertThat(exactInvoiceReport.acceptedPriceMutated()).isFalse();

        // An extra $15.00 billing overcharge surfaces as $15.00 residual without distorting $250.00 forecast variance
        ReconciliationReport overbilledReport = service.ingestAndReconcile(TENANT_A, new ReconciliationEventInput(
                "evt-m-inv-extra", key, ReconciliationEventType.INVOICE_LINE, null,
                new BigDecimal("15.00"), "USD", WINDOW_START, WINDOW_END, DUE_DATE,
                "INV-M-2", null, FIXED_NOW.plusSeconds(90)
        ), AS_OF);

        assertThat(overbilledReport.status()).isEqualTo(ReconciliationStatus.VARIANCE_OPEN);
        assertThat(overbilledReport.meteredForecastVariance()).isEqualTo(new BigDecimal("250.00"));
        assertThat(overbilledReport.residualAmount()).isEqualTo(new BigDecimal("15.00"));
        assertThat(overbilledReport.varianceBreakdown().get(VarianceCategory.UNEXPLAINED)).isEqualTo(new BigDecimal("15.00"));
        assertThat(overbilledReport.responsibleQueue()).isEqualTo(InvoiceReconciliationService.QUEUE_BILLING_OPS_INVESTIGATION);
    }

    @Test
    @DisplayName("N6-AC2b: missing invoice prior to or on dueDate stays PENDING_UNTIL_DUE and opens VARIANCE_OPEN after dueDate")
    void n6Ac2MissingInvoiceRemainsPendingUntilDueThenOpensVariance() {
        String key = "REC-N6-PENDING";

        ReconciliationEventInput acceptedTerm = new ReconciliationEventInput(
                "evt-p-term", key, ReconciliationEventType.ACCEPTED_TERM, null,
                new BigDecimal("1000.00"), "USD", WINDOW_START, WINDOW_END, DUE_DATE,
                "TERM-P-1", null, FIXED_NOW
        );

        ReconciliationReport beforeDue = service.ingestAndReconcile(TENANT_A, acceptedTerm, DUE_DATE.minusDays(5));
        assertThat(beforeDue.status()).isEqualTo(ReconciliationStatus.PENDING_UNTIL_DUE);
        assertThat(beforeDue.residualAmount()).isEqualTo(new BigDecimal("0.00"));
        assertThat(beforeDue.varianceBreakdown().get(VarianceCategory.UNEXPLAINED)).isEqualTo(new BigDecimal("0.00"));
        assertThat(beforeDue.responsibleQueue()).isEqualTo(InvoiceReconciliationService.QUEUE_NONE);
        assertThat(beforeDue.autoCreditIssued()).isFalse();
        assertThat(beforeDue.acceptedPriceMutated()).isFalse();

        ReconciliationReport onDueDate = service.reconcile(TENANT_A, key, DUE_DATE);
        assertThat(onDueDate.status()).isEqualTo(ReconciliationStatus.PENDING_UNTIL_DUE);
        assertThat(onDueDate.residualAmount()).isEqualTo(new BigDecimal("0.00"));
        assertThat(onDueDate.responsibleQueue()).isEqualTo(InvoiceReconciliationService.QUEUE_NONE);

        ReconciliationReport afterDueDate = service.reconcile(TENANT_A, key, DUE_DATE.plusDays(1));
        assertThat(afterDueDate.status()).isEqualTo(ReconciliationStatus.VARIANCE_OPEN);
        assertThat(afterDueDate.residualAmount()).isEqualTo(new BigDecimal("-1000.00"));
        assertThat(afterDueDate.varianceBreakdown().get(VarianceCategory.UNEXPLAINED)).isEqualTo(new BigDecimal("-1000.00"));
        assertThat(afterDueDate.responsibleQueue()).isEqualTo(InvoiceReconciliationService.QUEUE_BILLING_OPS_INVESTIGATION);
        assertThat(afterDueDate.autoCreditIssued()).isFalse();
        assertThat(afterDueDate.acceptedPriceMutated()).isFalse();
    }

    @Test
    @DisplayName("N6-AC2c: off-invoice rebate is counted exactly once in realized margin even when replayed twice")
    void n6Ac2OffInvoiceRebateCountedExactlyOnceEvenWhenReplayed() {
        String key = "REC-N6-REBATE";

        service.ingestAndReconcile(TENANT_A, new ReconciliationEventInput(
                "evt-r-term", key, ReconciliationEventType.ACCEPTED_TERM, null,
                new BigDecimal("1000.00"), "USD", WINDOW_START, WINDOW_END, DUE_DATE,
                "TERM-R-1", null, FIXED_NOW
        ), AS_OF);
        service.ingestAndReconcile(TENANT_A, new ReconciliationEventInput(
                "evt-r-inv", key, ReconciliationEventType.INVOICE_LINE, null,
                new BigDecimal("1000.00"), "USD", WINDOW_START, WINDOW_END, DUE_DATE,
                "INV-R-1", null, FIXED_NOW.plusSeconds(10)
        ), AS_OF);

        ReconciliationEventInput rebate = new ReconciliationEventInput(
                "evt-r-rebate-1", key, ReconciliationEventType.OFF_INVOICE_REBATE, null,
                new BigDecimal("75.00"), "USD", WINDOW_START, WINDOW_END, DUE_DATE,
                "REB-1001", null, FIXED_NOW.plusSeconds(20)
        );

        ReconciliationReport first = service.ingestAndReconcile(TENANT_A, rebate, AS_OF);
        assertThat(first.lastEventDeduplicated()).isFalse();
        assertThat(first.status()).isEqualTo(ReconciliationStatus.RECONCILED);
        assertThat(first.residualAmount()).isEqualTo(new BigDecimal("0.00"));
        assertThat(first.offInvoiceRebateTotal()).isEqualTo(new BigDecimal("75.00"));
        assertThat(first.realizedMarginNetOfRebates()).isEqualTo(new BigDecimal("925.00"));
        assertThat(first.evidenceLinks().rebateIds()).containsExactly("REB-1001");

        // Replay the same rebate event twice -> zero double-subtraction
        ReconciliationReport replay1 = service.ingestAndReconcile(TENANT_A, rebate, AS_OF);
        ReconciliationReport replay2 = service.ingestAndReconcile(TENANT_A, rebate, AS_OF);

        for (ReconciliationReport replay : List.of(replay1, replay2)) {
            assertThat(replay.lastEventDeduplicated()).isTrue();
            assertThat(replay.offInvoiceRebateTotal()).isEqualTo(new BigDecimal("75.00"));
            assertThat(replay.realizedMarginNetOfRebates()).isEqualTo(new BigDecimal("925.00"));
            assertThat(replay.residualAmount()).isEqualTo(new BigDecimal("0.00"));
            assertThat(replay.evidenceLinks().rebateIds()).containsExactly("REB-1001");
            assertThat(replay.autoCreditIssued()).isFalse();
            assertThat(replay.acceptedPriceMutated()).isFalse();
        }
    }

    @Test
    @DisplayName("N6-AC3: forward, reverse, and credit-before-invoice / amendment-before-accepted-term permutations rebuild identical reports with sorted evidence links and zero auto-credit")
    void n6Ac3OutOfOrderReplayPermutationsRebuildByteForByteIdenticalReport() {
        String key = "REC-N6-AC3";

        ReconciliationEventInput acceptedTerm = new ReconciliationEventInput(
                "evt-01-term", key, ReconciliationEventType.ACCEPTED_TERM, null,
                new BigDecimal("1000.00"), "USD", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), DUE_DATE,
                "TERM-A", null, FIXED_NOW
        );
        ReconciliationEventInput order = new ReconciliationEventInput(
                "evt-02-order", key, ReconciliationEventType.ORDER, null,
                BigDecimal.ZERO, "USD", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), DUE_DATE,
                "ORD-A", null, FIXED_NOW.plusSeconds(10)
        );
        ReconciliationEventInput amendment = new ReconciliationEventInput(
                "evt-03-amd", key, ReconciliationEventType.AMENDMENT, null,
                new BigDecimal("20.00"), "USD", LocalDate.of(2026, 1, 5), LocalDate.of(2026, 2, 5), DUE_DATE,
                "AMD-A", null, FIXED_NOW.plusSeconds(20)
        );
        ReconciliationEventInput tax = new ReconciliationEventInput(
                "evt-04-tax", key, ReconciliationEventType.TAX, VarianceCategory.TAX,
                new BigDecimal("50.00"), "USD", null, null, null,
                "TAX-A", null, FIXED_NOW.plusSeconds(30)
        );
        ReconciliationEventInput fx = new ReconciliationEventInput(
                "evt-05-fx", key, ReconciliationEventType.FX_ADJUSTMENT, VarianceCategory.FX,
                new BigDecimal("-5.00"), "USD", null, null, null,
                "FX-A", null, FIXED_NOW.plusSeconds(40)
        );
        ReconciliationEventInput timing = new ReconciliationEventInput(
                "evt-06-timing", key, ReconciliationEventType.TIMING_ADJUSTMENT, VarianceCategory.TIMING,
                new BigDecimal("15.00"), "USD", null, null, null,
                "TIM-A", null, FIXED_NOW.plusSeconds(50)
        );
        ReconciliationEventInput rate = new ReconciliationEventInput(
                "evt-07-rate", key, ReconciliationEventType.RATE_ADJUSTMENT, VarianceCategory.RATE,
                new BigDecimal("-10.00"), "USD", null, null, null,
                "RATE-A", null, FIXED_NOW.plusSeconds(60)
        );
        ReconciliationEventInput invoiceLine = new ReconciliationEventInput(
                "evt-08-inv", key, ReconciliationEventType.INVOICE_LINE, null,
                new BigDecimal("1080.00"), "USD", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), DUE_DATE,
                "INV-A", null, FIXED_NOW.plusSeconds(70)
        );
        ReconciliationEventInput creditMemo = new ReconciliationEventInput(
                "evt-09-crd", key, ReconciliationEventType.CREDIT_MEMO, VarianceCategory.CREDITS,
                new BigDecimal("10.00"), "USD", null, null, null,
                "CRD-A", null, FIXED_NOW.plusSeconds(80)
        );
        ReconciliationEventInput rebate = new ReconciliationEventInput(
                "evt-10-reb", key, ReconciliationEventType.OFF_INVOICE_REBATE, null,
                new BigDecimal("40.00"), "USD", null, null, null,
                "REB-A", null, FIXED_NOW.plusSeconds(90)
        );

        List<ReconciliationEventInput> forwardOrder = List.of(
                acceptedTerm, order, amendment, tax, fx, timing, rate, invoiceLine, creditMemo, rebate
        );
        List<ReconciliationEventInput> reverseOrder = forwardOrder.reversed();
        List<ReconciliationEventInput> scrambledOrder = List.of(
                creditMemo, rebate, amendment, fx, invoiceLine, rate, order, tax, timing, acceptedTerm
        );

        ReconciliationReport forwardReport = runPermutation(forwardOrder);
        ReconciliationReport reverseReport = runPermutation(reverseOrder);
        ReconciliationReport scrambledReport = runPermutation(scrambledOrder);

        // Byte-for-byte identical report across all permutations
        assertThat(reverseReport).isEqualTo(forwardReport);
        assertThat(scrambledReport).isEqualTo(forwardReport);

        // Verify exact balances, service window, sorted evidence links, and zero auto-credit/price mutation
        assertThat(forwardReport.status()).isEqualTo(ReconciliationStatus.RECONCILED);
        assertThat(forwardReport.currency()).isEqualTo("USD");
        assertThat(forwardReport.serviceWindow()).isEqualTo(
                new ServiceWindow(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 5))
        );
        assertThat(forwardReport.acceptedAmount()).isEqualTo(new BigDecimal("1000.00"));
        assertThat(forwardReport.authorizedVarianceTotal()).isEqualTo(new BigDecimal("70.00"));
        assertThat(forwardReport.billedInvoiceTotal()).isEqualTo(new BigDecimal("1080.00"));
        assertThat(forwardReport.appliedCreditsTotal()).isEqualTo(new BigDecimal("10.00"));
        assertThat(forwardReport.residualAmount()).isEqualTo(new BigDecimal("0.00"));
        assertThat(forwardReport.offInvoiceRebateTotal()).isEqualTo(new BigDecimal("40.00"));
        assertThat(forwardReport.realizedMarginNetOfRebates()).isEqualTo(new BigDecimal("1030.00"));
        assertThat(forwardReport.varianceBreakdown().get(VarianceCategory.QUANTITY)).isEqualTo(new BigDecimal("20.00"));
        assertThat(forwardReport.varianceBreakdown().get(VarianceCategory.TAX)).isEqualTo(new BigDecimal("50.00"));
        assertThat(forwardReport.varianceBreakdown().get(VarianceCategory.FX)).isEqualTo(new BigDecimal("-5.00"));
        assertThat(forwardReport.varianceBreakdown().get(VarianceCategory.TIMING)).isEqualTo(new BigDecimal("15.00"));
        assertThat(forwardReport.varianceBreakdown().get(VarianceCategory.RATE)).isEqualTo(new BigDecimal("-10.00"));
        assertThat(forwardReport.varianceBreakdown().get(VarianceCategory.CREDITS)).isEqualTo(new BigDecimal("10.00"));
        assertThat(forwardReport.varianceBreakdown().get(VarianceCategory.UNEXPLAINED)).isEqualTo(new BigDecimal("0.00"));
        assertThat(forwardReport.evidenceLinks()).isEqualTo(new EvidenceLinks(
                List.of("TERM-A"),
                List.of("AMD-A"),
                List.of("ORD-A"),
                List.of("INV-A"),
                List.of("CRD-A"),
                List.of("REB-A")
        ));
        assertThat(forwardReport.responsibleQueue()).isEqualTo(InvoiceReconciliationService.QUEUE_NONE);
        assertThat(forwardReport.autoCreditIssued()).isFalse();
        assertThat(forwardReport.acceptedPriceMutated()).isFalse();
    }

    @Test
    @DisplayName("Rejects conflicting currencies with 422 CURRENCY_CONFLICT and enforces strict tenant isolation")
    void enforcesCurrencyConsistencyValidationAndTenantIsolation() {
        String sharedKey = "REC-SHARED-KEY";

        service.ingestAndReconcile(TENANT_A, new ReconciliationEventInput(
                "evt-iso-1", sharedKey, ReconciliationEventType.ACCEPTED_TERM, null,
                new BigDecimal("1000.00"), "USD", WINDOW_START, WINDOW_END, DUE_DATE,
                "TERM-ISO-1", null, FIXED_NOW
        ), AS_OF);

        // Same reconciliation key in TENANT_A rejects conflicting EUR currency with 422
        ReconciliationEventInput conflictingCurrency = new ReconciliationEventInput(
                "evt-iso-2", sharedKey, ReconciliationEventType.INVOICE_LINE, null,
                new BigDecimal("1000.00"), "EUR", WINDOW_START, WINDOW_END, DUE_DATE,
                "INV-ISO-1", null, FIXED_NOW.plusSeconds(30)
        );
        assertThatThrownBy(() -> service.ingestAndReconcile(TENANT_A, conflictingCurrency, AS_OF))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo("CURRENCY_CONFLICT");
                });

        // TENANT_B is completely isolated: sees zero events from TENANT_A and may use EUR on the same key
        ReconciliationReport tenantBEmpty = service.reconcile(TENANT_B, sharedKey, AS_OF);
        assertThat(tenantBEmpty.acceptedAmount()).isEqualTo(new BigDecimal("0.00"));
        assertThat(tenantBEmpty.evidenceLinks().acceptedTermIds()).isEmpty();
        assertThat(tenantBEmpty.currency()).isNull();

        ReconciliationReport tenantBEur = service.ingestAndReconcile(TENANT_B, conflictingCurrency, AS_OF);
        assertThat(tenantBEur.currency()).isEqualTo("EUR");
        assertThat(tenantBEur.billedInvoiceTotal()).isEqualTo(new BigDecimal("1000.00"));
        assertThat(tenantBEur.acceptedAmount()).isEqualTo(new BigDecimal("0.00"));

        // Invalid service window (end before start) rejected with 422
        ReconciliationEventInput invalidWindow = new ReconciliationEventInput(
                "evt-bad-win", "REC-BAD-WIN", ReconciliationEventType.ACCEPTED_TERM, null,
                new BigDecimal("100.00"), "USD", WINDOW_END, WINDOW_START, DUE_DATE,
                "TERM-BAD", null, FIXED_NOW
        );
        assertThatThrownBy(() -> service.ingestAndReconcile(TENANT_A, invalidWindow, AS_OF))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo("INVALID_SERVICE_WINDOW");
                });
    }

    private ReconciliationReport runPermutation(List<ReconciliationEventInput> events) {
        InMemoryReconciliationRepository permRepo = new InMemoryReconciliationRepository();
        InvoiceReconciliationService permService = new InvoiceReconciliationService(
                permRepo,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
        ReconciliationReport last = null;
        for (ReconciliationEventInput event : events) {
            last = permService.ingestAndReconcile(TENANT_A, event, AS_OF);
            assertThat(last.autoCreditIssued()).isFalse();
            assertThat(last.acceptedPriceMutated()).isFalse();
        }
        assertThat(last).isNotNull();
        return permService.reconcile(TENANT_A, events.getFirst().reconciliationKey(), AS_OF);
    }

    private static final class InMemoryReconciliationRepository implements ReconciliationRepository {
        private final Map<String, StoredReconciliationEvent> store = new LinkedHashMap<>();

        @Override
        public boolean insertEventIfAbsent(StoredReconciliationEvent event) {
            String pk = event.tenantId() + "|" + event.reconciliationKey() + "|" + event.eventId();
            if (store.containsKey(pk)) {
                return false;
            }
            store.put(pk, event);
            return true;
        }

        @Override
        public List<StoredReconciliationEvent> findEventsByKey(String tenantId, String reconciliationKey) {
            List<StoredReconciliationEvent> result = new ArrayList<>();
            for (StoredReconciliationEvent event : store.values()) {
                if (event.tenantId().equals(tenantId) && event.reconciliationKey().equals(reconciliationKey)) {
                    result.add(event);
                }
            }
            result.sort(Comparator.comparing(StoredReconciliationEvent::eventId));
            return result;
        }
    }
}
