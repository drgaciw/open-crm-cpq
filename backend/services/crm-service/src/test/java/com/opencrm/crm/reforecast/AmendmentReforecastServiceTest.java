package com.opencrm.crm.reforecast;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.reforecast.AmendmentReforecastDtos.AuditSafeReforecastSummary;
import com.opencrm.crm.reforecast.AmendmentReforecastDtos.ReforecastRequest;
import com.opencrm.crm.reforecast.AmendmentReforecastDtos.ReforecastResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
@DisplayName("DRG-600 AmendmentReforecastService unit tests")
class AmendmentReforecastServiceTest {

    private static final String TENANT_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final UUID DOC_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final String DIGEST = "a".repeat(64);

    @Test
    @DisplayName("preview computes deterministic camArr*termMonths/12 TCV delta, SHA-256 idempotency key, and audit-safe summary while default-off")
    void previewComputesDeterministicTcvDeltaAndIdempotencyKey() {
        AmendmentReforecastService service = new AmendmentReforecastService(false);
        assertThat(service.isEnabled()).isFalse();

        ReforecastRequest req = new ReforecastRequest(
                "DEAL-600", DOC_ID, 2, 1, DIGEST,
                new BigDecimal("10000.00"), 7, "USD", "USD",
                new BigDecimal("999999.00"), false, 3);

        ReforecastResponse resp = service.preview(TENANT_A, "rep-oid-1", req);
        assertThat(resp.dryRun()).isTrue();
        assertThat(resp.liveReforecastEnabled()).isFalse();
        assertThat(resp.dealMutated()).isFalse();
        assertThat(resp.amendmentEventsReserved()).isTrue();
        assertThat(resp.recordedPrincipal()).isEqualTo("rep-oid-1");

        AuditSafeReforecastSummary summary = resp.summary();
        assertThat(summary.dealId()).isEqualTo("DEAL-600");
        assertThat(summary.documentId()).isEqualTo(DOC_ID);
        assertThat(summary.revisionNo()).isEqualTo(2);
        assertThat(summary.priorRevisionNo()).isEqualTo(1);
        assertThat(summary.currencyCode()).isEqualTo("USD");
        assertThat(summary.camArr()).isEqualByComparingTo("10000.00");
        assertThat(summary.termMonths()).isEqualTo(7);
        // 10000.00 * 7 / 12 = 5833.3333... -> 5833.33 HALF_UP
        assertThat(summary.tcvDelta()).isEqualByComparingTo("5833.33");
        assertThat(summary.impactedLineCount()).isEqualTo(3);
        assertThat(summary.supersedesPriorRevision()).isTrue();
        assertThat(summary.staleRevisionIgnored()).isFalse();

        String expectedKey = AmendmentReforecastService.sha256Hex(TENANT_A + ":" + DOC_ID + ":2:" + DIGEST);
        assertThat(summary.idempotencyKey()).hasSize(64).isEqualTo(expectedKey);

        // Audit-safe summary must carry zero raw unit price, discount, or line-item pricing fields (OQ-600-8)
        List<String> fieldNames = Arrays.stream(AuditSafeReforecastSummary.class.getRecordComponents())
                .map(RecordComponent::getName)
                .toList();
        assertThat(fieldNames).noneMatch(name -> {
            String lower = name.toLowerCase();
            return lower.contains("unitprice") || lower.contains("discount") || lower.contains("lineitem");
        });
    }

    @Test
    @DisplayName("revision supersession flags stale equal/older revisions and fresh revisions accurately")
    void revisionSupersessionProjection() {
        AmendmentReforecastService service = new AmendmentReforecastService(false);

        // First revision (priorRevisionNo == null)
        AuditSafeReforecastSummary first = service.preview(TENANT_A, "rep-1",
                new ReforecastRequest("D1", DOC_ID, 1, null, DIGEST,
                        new BigDecimal("12000.00"), 12, "EUR", "EUR", null, false, 1)).summary();
        assertThat(first.supersedesPriorRevision()).isFalse();
        assertThat(first.staleRevisionIgnored()).isFalse();

        // Duplicate/equal revision -> stale ignored
        AuditSafeReforecastSummary equal = service.preview(TENANT_A, "rep-1",
                new ReforecastRequest("D1", DOC_ID, 2, 2, DIGEST,
                        new BigDecimal("12000.00"), 12, "EUR", "EUR", null, false, 1)).summary();
        assertThat(equal.supersedesPriorRevision()).isFalse();
        assertThat(equal.staleRevisionIgnored()).isTrue();

        // Older revision -> stale ignored
        AuditSafeReforecastSummary older = service.preview(TENANT_A, "rep-1",
                new ReforecastRequest("D1", DOC_ID, 1, 3, DIGEST,
                        new BigDecimal("12000.00"), 12, "EUR", "EUR", null, false, 1)).summary();
        assertThat(older.supersedesPriorRevision()).isFalse();
        assertThat(older.staleRevisionIgnored()).isTrue();
    }

    @Test
    @DisplayName("fails closed on currency mismatch, deal-amount ARR derivation, missing camArr, and missing tenant")
    void enforcesFailClosedValidationGuards() {
        AmendmentReforecastService service = new AmendmentReforecastService(false);

        // Cross-currency silent FX refused -> 422 CURRENCY_MISMATCH
        assertError(() -> service.preview(TENANT_A, "rep-1",
                        new ReforecastRequest("D1", DOC_ID, 1, null, DIGEST,
                                new BigDecimal("12000.00"), 12, "EUR", "USD", null, false, 1)),
                HttpStatus.UNPROCESSABLE_CONTENT, AmendmentReforecastService.CURRENCY_MISMATCH);

        // deriveArrFromDealAmount = true -> 422 DEAL_AMOUNT_ARR_DERIVATION_BLOCKED
        assertError(() -> service.preview(TENANT_A, "rep-1",
                        new ReforecastRequest("D1", DOC_ID, 1, null, DIGEST,
                                new BigDecimal("12000.00"), 12, "USD", "USD", new BigDecimal("24000.00"), true, 1)),
                HttpStatus.UNPROCESSABLE_CONTENT, AmendmentReforecastService.DEAL_AMOUNT_ARR_DERIVATION_BLOCKED);

        // Missing camArr -> 422 DEAL_AMOUNT_ARR_DERIVATION_BLOCKED
        assertError(() -> service.preview(TENANT_A, "rep-1",
                        new ReforecastRequest("D1", DOC_ID, 1, null, DIGEST,
                                null, 12, "USD", "USD", new BigDecimal("24000.00"), false, 1)),
                HttpStatus.UNPROCESSABLE_CONTENT, AmendmentReforecastService.DEAL_AMOUNT_ARR_DERIVATION_BLOCKED);

        // Missing tenant -> 403 TENANT_REQUIRED
        assertError(() -> service.preview(" ", "rep-1",
                        new ReforecastRequest("D1", DOC_ID, 1, null, DIGEST,
                                new BigDecimal("12000.00"), 12, "USD", "USD", null, false, 1)),
                HttpStatus.FORBIDDEN, AmendmentReforecastService.TENANT_REQUIRED);
    }

    @Test
    @DisplayName("trigger returns 503 REFORECAST_DISABLED when default-off, and projects without mutating deals when explicitly enabled")
    void triggerRespectsFeatureFlag() {
        ReforecastRequest req = new ReforecastRequest(
                "DEAL-600", DOC_ID, 3, 2, DIGEST,
                new BigDecimal("12000.00"), 18, "USD", "USD", null, false, 2);

        AmendmentReforecastService disabled = new AmendmentReforecastService(false);
        assertError(() -> disabled.trigger(TENANT_A, "rep-1", req),
                HttpStatus.SERVICE_UNAVAILABLE, AmendmentReforecastService.REFORECAST_DISABLED);

        AmendmentReforecastService enabled = new AmendmentReforecastService(true);
        ReforecastResponse resp = enabled.trigger(TENANT_A, "rep-1", req);
        assertThat(resp.dryRun()).isFalse();
        assertThat(resp.liveReforecastEnabled()).isTrue();
        assertThat(resp.dealMutated()).isFalse();
        assertThat(resp.amendmentEventsReserved()).isTrue();
        assertThat(resp.summary().tcvDelta()).isEqualByComparingTo("18000.00");
        assertThat(resp.summary().supersedesPriorRevision()).isTrue();
    }

    private static void assertError(Runnable call, HttpStatus status, String code) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(status);
                    assertThat(be.getErrorCode()).isEqualTo(code);
                });
    }
}
