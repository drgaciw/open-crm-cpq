package com.opencrm.pricing.amendment;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPriceMode;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPricePolicyRequest;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPricePolicyResponse;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.ChargeType;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.CreditPolicy;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.TerminationFeePolicy;
import com.opencrm.pricing.amendment.ApprovalRefVerifier.ApprovalRefVerificationResult;
import com.opencrm.pricing.renewal.PriceBookAsOfClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-550 AmendmentPricePolicyService unit tests")
class AmendmentPricePolicyServiceTest {

    private static final LocalDate EFFECTIVE = LocalDate.of(2026, 9, 15);

    @Test
    @DisplayName("closed 3-mode enum has exactly RETAIN_CONTRACTED, LIST, OVERRIDE and defaults to RETAIN_CONTRACTED + NO_CREDIT + NO_FEE")
    void closedThreeModesAndRetainContractedDefault() {
        assertThat(AmendmentPriceMode.values()).containsExactly(
                AmendmentPriceMode.RETAIN_CONTRACTED,
                AmendmentPriceMode.LIST,
                AmendmentPriceMode.OVERRIDE);

        AmendmentPricePolicyService service = AmendmentPricePolicyService.withoutPriceBookClient();
        AmendmentPricePolicyRequest req = new AmendmentPricePolicyRequest(
                "USD", null, null, new BigDecimal("10"), new BigDecimal("40.0000"),
                EFFECTIVE, "SKU-PRO", null, null, null,
                null, null, null, null, null,
                90, 360, null, null, null);

        AmendmentPricePolicyResponse resp = service.evaluate(req);
        assertThat(resp.priceMode()).isEqualTo(AmendmentPriceMode.RETAIN_CONTRACTED);
        assertThat(resp.chargeType()).isEqualTo(ChargeType.RECURRING);
        assertThat(resp.creditPolicy()).isEqualTo(CreditPolicy.NO_CREDIT);
        assertThat(resp.terminationFeePolicy()).isEqualTo(TerminationFeePolicy.NO_FEE);
        assertThat(resp.effectiveUnitPrice()).isEqualByComparingTo("40.0000");
        assertThat(resp.prorationFactor()).isEqualByComparingTo("0.250000");
        // 40 * 10 * 0.25 = 100.00
        assertThat(resp.grossAmount()).isEqualByComparingTo("100.00");
        assertThat(resp.creditAmount()).isEqualByComparingTo("0.00");
        assertThat(resp.terminationFeeAmount()).isEqualByComparingTo("0.00");
        assertThat(resp.netAmount()).isEqualByComparingTo("100.00");
        assertThat(resp.traceDigest()).startsWith("sha256:").hasSize(71);

        // Missing contracted rate fails closed
        AmendmentPricePolicyRequest missingRate = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING, new BigDecimal("10"), null,
                EFFECTIVE, "SKU-PRO", null, null, null,
                null, null, null, null, null,
                null, null, null, null, null);
        assertUnprocessable(() -> service.evaluate(missingRate),
                AmendmentPricePolicyService.CONTRACTED_RATE_REQUIRED);
    }

    @Test
    @DisplayName("LIST mode resolves via PriceBookAsOfClient and fails closed 422 UNRESOLVED_BASIS on miss/outage/absent client (ZERO fallback to contracted)")
    void listModeResolvesAndFailsClosedWithoutFallback() {
        PriceBookAsOfClient client = mock(PriceBookAsOfClient.class);
        when(client.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(new BigDecimal("52.0000"), "pb-10-v4", EFFECTIVE)));

        AmendmentPricePolicyService service = AmendmentPricePolicyService.withPriceBookAsOfClient(client);
        AmendmentPricePolicyRequest req = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.LIST, ChargeType.RECURRING, new BigDecimal("5"),
                new BigDecimal("40.0000"), // must NOT be used as fallback
                EFFECTIVE, "SKU-PRO", "NA", "EACH", 10L,
                null, null, null, null, null,
                null, null, null, null, null);

        AmendmentPricePolicyResponse resp = service.evaluate(req);
        assertThat(resp.effectiveUnitPrice()).isEqualByComparingTo("52.0000");
        assertThat(resp.resolvedPriceBookVersionId()).isEqualTo("pb-10-v4");
        assertThat(resp.resolvedListUnitPrice()).isEqualByComparingTo("52.0000");
        assertThat(resp.grossAmount()).isEqualByComparingTo("260.00");
        verify(client).resolveAsOf(new PriceBookAsOfClient.PriceBookAsOfQuery(
                EFFECTIVE, "SKU-PRO", "USD", "NA", "EACH", 10L));

        // Miss -> 422 UNRESOLVED_BASIS (never falls back to contracted 40.0000)
        when(client.resolveAsOf(any())).thenReturn(Optional.empty());
        assertUnprocessable(() -> service.evaluate(req), AmendmentPricePolicyService.UNRESOLVED_BASIS);

        // Exception -> 422 UNRESOLVED_BASIS
        when(client.resolveAsOf(any())).thenThrow(new RuntimeException("timeout"));
        assertUnprocessable(() -> service.evaluate(req), AmendmentPricePolicyService.UNRESOLVED_BASIS);

        // Absent client -> 422 UNRESOLVED_BASIS
        assertUnprocessable(() -> AmendmentPricePolicyService.withoutPriceBookClient().evaluate(req),
                AmendmentPricePolicyService.UNRESOLVED_BASIS);
    }

    @Test
    @DisplayName("DRG-1020 LIST mode rejects mismatched currency, cross-region, inactive price book, and wrong priceBookId with explicit domain codes")
    void listModeRejectsMismatchedCurrencyRegionInactiveOrWrongBookId() {
        PriceBookAsOfClient client = mock(PriceBookAsOfClient.class);
        AmendmentPricePolicyService service = AmendmentPricePolicyService.withPriceBookAsOfClient(client);
        AmendmentPricePolicyRequest req = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.LIST, ChargeType.RECURRING, new BigDecimal("5"),
                new BigDecimal("40.0000"),
                EFFECTIVE, "SKU-PRO", "NA", "EACH", 10L,
                null, null, null, null, null,
                null, null, null, null, null);

        // Mismatched currency -> 422 PRICEBOOK_CURRENCY_MISMATCH
        when(client.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(
                        new BigDecimal("52.0000"), "pb-10-v4", EFFECTIVE, "EUR", "NA", 10L, true)));
        assertUnprocessable(() -> service.evaluate(req),
                AmendmentPricePolicyService.PRICEBOOK_CURRENCY_MISMATCH);

        // Cross-region -> 422 PRICEBOOK_REGION_MISMATCH
        when(client.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(
                        new BigDecimal("52.0000"), "pb-10-v4", EFFECTIVE, "USD", "EMEA", 10L, true)));
        assertUnprocessable(() -> service.evaluate(req),
                AmendmentPricePolicyService.PRICEBOOK_REGION_MISMATCH);

        // Inactive price book -> 422 PRICEBOOK_INACTIVE
        when(client.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(
                        new BigDecimal("52.0000"), "pb-10-v4", EFFECTIVE, "USD", "NA", 10L, false)));
        assertUnprocessable(() -> service.evaluate(req),
                AmendmentPricePolicyService.PRICEBOOK_INACTIVE);

        // Mismatched priceBookId -> 422 UNRESOLVED_BASIS
        when(client.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(
                        new BigDecimal("52.0000"), "pb-99-v1", EFFECTIVE, "USD", "NA", 99L, true)));
        assertUnprocessable(() -> service.evaluate(req),
                AmendmentPricePolicyService.UNRESOLVED_BASIS);

        // Matching currency/region/active/bookId -> succeeds
        when(client.resolveAsOf(any())).thenReturn(Optional.of(
                new PriceBookAsOfClient.ResolvedAsOfPrice(
                        new BigDecimal("52.0000"), "pb-10-v4", EFFECTIVE, "USD", "NA", 10L, true)));
        AmendmentPricePolicyResponse ok = service.evaluate(req);
        assertThat(ok.effectiveUnitPrice()).isEqualByComparingTo("52.0000");
        assertThat(ok.resolvedPriceBookVersionId()).isEqualTo("pb-10-v4");
    }

    @Test
    @DisplayName("OVERRIDE mode enforces legalOverridePermitted=true, V14 fields, and DRG-1007 fail-closed approvalRef verification")
    void overrideModeEnforcesLegalPermissionAndV14Fields() {
        ApprovalRefVerifier verifier = mock(ApprovalRefVerifier.class);
        when(verifier.verify("APR-42", "tenant-1"))
                .thenReturn(ApprovalRefVerificationResult.validApproved(42L, "tenant-1"));
        AmendmentPricePolicyService service = AmendmentPricePolicyService.withApprovalRefVerifier(verifier);

        // Missing legal permission -> 422 OVERRIDE_LEGAL_PERMISSION_REQUIRED
        AmendmentPricePolicyRequest noLegal = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.OVERRIDE, ChargeType.RECURRING, new BigDecimal("10"), null,
                EFFECTIVE, "SKU-PRO", null, null, null,
                false, "vp-alice", "STRATEGIC_DEAL", new BigDecimal("35.0000"), "APR-42",
                null, null, null, null, null);
        assertUnprocessable(() -> service.evaluate(noLegal, "tenant-1"),
                AmendmentPricePolicyService.OVERRIDE_LEGAL_PERMISSION_REQUIRED);

        // Missing V14 field (approvalRef blank) -> 422 OVERRIDE_V14_FIELDS_REQUIRED
        AmendmentPricePolicyRequest missingV14 = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.OVERRIDE, ChargeType.RECURRING, new BigDecimal("10"), null,
                EFFECTIVE, "SKU-PRO", null, null, null,
                true, "vp-alice", "STRATEGIC_DEAL", new BigDecimal("35.0000"), " ",
                null, null, null, null, null);
        assertUnprocessable(() -> service.evaluate(missingV14, "tenant-1"),
                AmendmentPricePolicyService.OVERRIDE_V14_FIELDS_REQUIRED);

        // Valid OVERRIDE with complete V14 fields + VALID_APPROVED verification
        AmendmentPricePolicyRequest valid = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.OVERRIDE, ChargeType.RECURRING, new BigDecimal("10"), null,
                EFFECTIVE, "SKU-PRO", null, null, null,
                true, "vp-alice", "STRATEGIC_DEAL", new BigDecimal("35.0000"), "APR-42",
                null, null, null, null, null);
        AmendmentPricePolicyResponse resp = service.evaluate(valid, "tenant-1");
        assertThat(resp.effectiveUnitPrice()).isEqualByComparingTo("35.0000");
        assertThat(resp.grossAmount()).isEqualByComparingTo("350.00");
        assertThat(resp.overrideEvidence()).isNotNull();
        assertThat(resp.overrideEvidence().overrideActor()).isEqualTo("vp-alice");
        assertThat(resp.overrideEvidence().overrideReasonCode()).isEqualTo("STRATEGIC_DEAL");
        assertThat(resp.overrideEvidence().approvalRef()).isEqualTo("APR-42");
        verify(verifier).verify("APR-42", "tenant-1");
    }

    @Test
    @DisplayName("DRG-1007 OVERRIDE fails closed on NOT_FOUND, TENANT_MISMATCH, NOT_APPROVED, SUPERSEDED, verifier error, missing verifier, or missing tenant")
    void overrideFailsClosedAcrossAllVerifierRejectionStates() {
        ApprovalRefVerifier verifier = mock(ApprovalRefVerifier.class);
        AmendmentPricePolicyService service = AmendmentPricePolicyService.withApprovalRefVerifier(verifier);
        AmendmentPricePolicyRequest req = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.OVERRIDE, ChargeType.RECURRING, new BigDecimal("10"), null,
                EFFECTIVE, "SKU-PRO", null, null, null,
                true, "vp-alice", "STRATEGIC_DEAL", new BigDecimal("35.0000"), "APR-99",
                null, null, null, null, null);

        // NOT_FOUND
        when(verifier.verify("APR-99", "tenant-1")).thenReturn(ApprovalRefVerificationResult.notFound());
        assertUnprocessable(() -> service.evaluate(req, "tenant-1"),
                AmendmentPricePolicyService.APPROVAL_REF_NOT_FOUND);

        // TENANT_MISMATCH
        when(verifier.verify("APR-99", "tenant-1")).thenReturn(ApprovalRefVerificationResult.tenantMismatch());
        assertUnprocessable(() -> service.evaluate(req, "tenant-1"),
                AmendmentPricePolicyService.APPROVAL_REF_TENANT_MISMATCH);

        // NOT_APPROVED
        when(verifier.verify("APR-99", "tenant-1"))
                .thenReturn(ApprovalRefVerificationResult.notApproved(99L, "PENDING", "tenant-1"));
        assertUnprocessable(() -> service.evaluate(req, "tenant-1"),
                AmendmentPricePolicyService.APPROVAL_REF_NOT_APPROVED);

        // SUPERSEDED
        when(verifier.verify("APR-99", "tenant-1"))
                .thenReturn(ApprovalRefVerificationResult.superseded(99L, "tenant-1"));
        assertUnprocessable(() -> service.evaluate(req, "tenant-1"),
                AmendmentPricePolicyService.APPROVAL_REF_SUPERSEDED);

        // VERIFIER_UNAVAILABLE status
        when(verifier.verify("APR-99", "tenant-1")).thenReturn(ApprovalRefVerificationResult.unavailable());
        assertUnprocessable(() -> service.evaluate(req, "tenant-1"),
                AmendmentPricePolicyService.APPROVAL_VERIFIER_UNAVAILABLE);

        // Transport runtime exception -> fail closed APPROVAL_VERIFIER_UNAVAILABLE
        when(verifier.verify("APR-99", "tenant-1")).thenThrow(new RuntimeException("connection refused"));
        assertUnprocessable(() -> service.evaluate(req, "tenant-1"),
                AmendmentPricePolicyService.APPROVAL_VERIFIER_UNAVAILABLE);

        // Missing tenant -> fail closed OVERRIDE_APPROVAL_TENANT_REQUIRED
        assertUnprocessable(() -> service.evaluate(req, null),
                AmendmentPricePolicyService.OVERRIDE_APPROVAL_TENANT_REQUIRED);

        // Missing verifier bean -> fail closed APPROVAL_VERIFIER_UNAVAILABLE
        assertUnprocessable(() -> AmendmentPricePolicyService.withoutPriceBookClient().evaluate(req, "tenant-1"),
                AmendmentPricePolicyService.APPROVAL_VERIFIER_UNAVAILABLE);
    }

    @Test
    @DisplayName("DRG-1022 honors ISO 4217 minor units (JPY=0, USD=2, KWD=3) and 100-replay determinism")
    void iso4217CurrencyRoundingAndHundredReplayDeterminism() {
        AmendmentPricePolicyService service = AmendmentPricePolicyService.withoutPriceBookClient();

        // JPY (0 minor units): 3023.4875 * 1 -> 3023
        AmendmentPricePolicyRequest jpyReq = new AmendmentPricePolicyRequest(
                "JPY", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING, BigDecimal.ONE,
                new BigDecimal("3023.4875"), EFFECTIVE, "SKU-PRO", null, null, null,
                null, null, null, null, null,
                null, null, CreditPolicy.NO_CREDIT, TerminationFeePolicy.NO_FEE, null);
        AmendmentPricePolicyResponse jpyResp = service.evaluate(jpyReq);
        assertThat(jpyResp.grossAmount()).isEqualTo(new BigDecimal("3023"));
        assertThat(jpyResp.grossAmount().scale()).isZero();
        assertThat(jpyResp.creditAmount()).isEqualTo(BigDecimal.ZERO);
        assertThat(jpyResp.netAmount()).isEqualTo(new BigDecimal("3023"));

        // USD (2 minor units): 99.9999 * 1 -> 100.00
        AmendmentPricePolicyRequest usdReq = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING, BigDecimal.ONE,
                new BigDecimal("99.999999"), EFFECTIVE, "SKU-PRO", null, null, null,
                null, null, null, null, null,
                null, null, CreditPolicy.NO_CREDIT, TerminationFeePolicy.NO_FEE, null);
        AmendmentPricePolicyResponse usdResp = service.evaluate(usdReq);
        assertThat(usdResp.grossAmount()).isEqualTo(new BigDecimal("100.00"));
        assertThat(usdResp.grossAmount().scale()).isEqualTo(2);

        // KWD (3 minor units): 10.1235 * 1 -> 10.124
        AmendmentPricePolicyRequest kwdReq = new AmendmentPricePolicyRequest(
                "KWD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING, BigDecimal.ONE,
                new BigDecimal("10.1235"), EFFECTIVE, "SKU-PRO", null, null, null,
                null, null, null, null, null,
                null, null, CreditPolicy.NO_CREDIT, TerminationFeePolicy.NO_FEE, null);
        AmendmentPricePolicyResponse kwdResp = service.evaluate(kwdReq);
        assertThat(kwdResp.grossAmount()).isEqualTo(new BigDecimal("10.124"));
        assertThat(kwdResp.grossAmount().scale()).isEqualTo(3);

        // NFR-PRC-1: 100 replays yield byte-identical output and SHA-256 traceDigest
        for (int i = 0; i < 100; i++) {
            AmendmentPricePolicyResponse replay = service.evaluate(jpyReq);
            assertThat(replay).isEqualTo(jpyResp);
            assertThat(replay.traceDigest()).isEqualTo(jpyResp.traceDigest());
        }
    }

    @Test
    @DisplayName("NO_CREDIT suppresses credit on recurring downsell and negative ONE_TIME is refused 422 NEGATIVE_ONE_TIME_FORBIDDEN")
    void noCreditDownsellAndNegativeOneTimeRefusal() {
        AmendmentPricePolicyService service = AmendmentPricePolicyService.withoutPriceBookClient();

        // Recurring downsell under default NO_CREDIT yields 0.00 credit and 0.00 net
        AmendmentPricePolicyRequest downsell = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING, new BigDecimal("-5"),
                new BigDecimal("40.0000"), EFFECTIVE, "SKU-PRO", null, null, null,
                null, null, null, null, null,
                180, 360, CreditPolicy.NO_CREDIT, TerminationFeePolicy.NO_FEE, null);
        AmendmentPricePolicyResponse resp = service.evaluate(downsell);
        assertThat(resp.grossAmount()).isEqualByComparingTo("0.00");
        assertThat(resp.creditAmount()).isEqualByComparingTo("0.00");
        assertThat(resp.netAmount()).isEqualByComparingTo("0.00");

        // Negative ONE_TIME quantity -> 422 NEGATIVE_ONE_TIME_FORBIDDEN
        AmendmentPricePolicyRequest negativeOneTime = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.ONE_TIME, new BigDecimal("-1"),
                new BigDecimal("500.0000"), EFFECTIVE, "SKU-ONBOARD", null, null, null,
                null, null, null, null, null,
                null, null, null, null, null);
        assertUnprocessable(() -> service.evaluate(negativeOneTime),
                AmendmentPricePolicyService.NEGATIVE_ONE_TIME_FORBIDDEN);
    }

    @Test
    @DisplayName("emits byte-for-byte deterministic SHA-256 traceDigest")
    void traceDigestIsDeterministic() {
        AmendmentPricePolicyService service = AmendmentPricePolicyService.withoutPriceBookClient();
        AmendmentPricePolicyRequest req1 = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING, new BigDecimal("10"),
                new BigDecimal("40"), EFFECTIVE, "SKU-PRO", null, null, null,
                null, null, null, null, null,
                90, 360, CreditPolicy.NO_CREDIT, TerminationFeePolicy.NO_FEE, null);
        AmendmentPricePolicyRequest req2 = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING, new BigDecimal("10.0"),
                new BigDecimal("40.0000"), EFFECTIVE, "SKU-PRO", null, null, null,
                null, null, null, null, null,
                90, 360, CreditPolicy.NO_CREDIT, TerminationFeePolicy.NO_FEE, null);

        String d1 = service.evaluate(req1).traceDigest();
        String d2 = service.evaluate(req2).traceDigest();
        assertThat(d1).startsWith("sha256:").hasSize(71).isEqualTo(d2);
    }

    @Test
    @DisplayName("DRG-1031 T13 (A5): inclusive-day opening stub Feb 20-29, 2028 (10/29 of $29,000 = $10,000.00 single calculation) + March $29,000 = $39,000.00; boundary start has 0 stub")
    void drg1031T13InclusiveDayOpeningStubAndBoundaryZeroStub() {
        AmendmentPricePolicyService service = AmendmentPricePolicyService.withoutPriceBookClient();

        // Leap year Feb 2028: Feb 20..29 inclusive = 10 days out of 29 at $29,000/month -> $10,000.00 exact (NOT $10,000.01) + March $29,000 = $39,000.00
        AmendmentPricePolicyRequest midMonth = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING, BigDecimal.ONE,
                new BigDecimal("29000.0000"), LocalDate.of(2028, 2, 20), "SKU-ENT", null, null, null,
                null, null, null, null, null,
                null, null, CreditPolicy.NO_CREDIT, TerminationFeePolicy.NO_FEE, null,
                BigDecimal.ONE, LocalDate.of(2028, 2, 1), LocalDate.of(2028, 2, 29), 1,
                null, null, null);

        AmendmentPricePolicyResponse resp = service.evaluate(midMonth);
        assertThat(resp.openingStubDays()).isEqualTo(10);
        assertThat(resp.openingStubAmount()).isEqualByComparingTo("10000.00");
        assertThat(resp.followingPeriodsAmount()).isEqualByComparingTo("29000.00");
        assertThat(resp.grossAmount()).isEqualByComparingTo("39000.00");
        assertThat(resp.amountDueNow()).isEqualByComparingTo("39000.00");
        assertThat(resp.recurringRunRate()).isEqualByComparingTo("29000.00");

        // Boundary start (Mar 1..Mar 31 starting Mar 1) -> 0 opening stub
        AmendmentPricePolicyRequest boundary = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING, BigDecimal.ONE,
                new BigDecimal("29000.0000"), LocalDate.of(2028, 3, 1), "SKU-ENT", null, null, null,
                null, null, null, null, null,
                null, null, CreditPolicy.NO_CREDIT, TerminationFeePolicy.NO_FEE, null,
                BigDecimal.ONE, LocalDate.of(2028, 3, 1), LocalDate.of(2028, 3, 31), 0,
                null, null, null);
        AmendmentPricePolicyResponse boundaryResp = service.evaluate(boundary);
        assertThat(boundaryResp.openingStubDays()).isZero();
        assertThat(boundaryResp.openingStubAmount()).isEqualByComparingTo("0.00");
        assertThat(boundaryResp.grossAmount()).isEqualByComparingTo("29000.00");
    }

    @Test
    @DisplayName("DRG-1031 T14 (A5): separated recurringRunRate (100->80 @ $10 = $800.00) vs one-time settlement ($120 * -4 * 92/365 = $120.99 credit + $50 fee = -$70.99; NO_CREDIT = $50.00)")
    void drg1031T14SeparatedRecurringRunRateAndSettlement() {
        AmendmentPricePolicyService service = AmendmentPricePolicyService.withoutPriceBookClient();

        // Seat reduction 100 -> 80 seats at $10 -> recurringRunRate = $800.00 regardless of settlement
        AmendmentPricePolicyRequest seatReduction = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING, new BigDecimal("-20"),
                new BigDecimal("10.0000"), EFFECTIVE, "SKU-SEAT", null, null, null,
                null, null, null, null, null,
                15, 30, CreditPolicy.PRORATED_CREDIT, TerminationFeePolicy.EXPLICIT_FEE, new BigDecimal("25.00"),
                new BigDecimal("80"), null, null, null,
                null, null, null);
        AmendmentPricePolicyResponse seatResp = service.evaluate(seatReduction);
        assertThat(seatResp.recurringRunRate()).isEqualByComparingTo("800.00");
        assertThat(seatResp.unusedServiceCredit()).isEqualByComparingTo("100.00");
        assertThat(seatResp.terminationFeeAmount()).isEqualByComparingTo("25.00");
        assertThat(seatResp.amountDueNow()).isEqualByComparingTo("-75.00");

        // $120 rate, -4 units, 92/365 remaining -> $120.99 prorated credit + $50.00 fee = -$70.99
        AmendmentPricePolicyRequest withCredit = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING, new BigDecimal("-4"),
                new BigDecimal("120.0000"), EFFECTIVE, "SKU-PRO", null, null, null,
                null, null, null, null, null,
                92, 365, CreditPolicy.PRORATED_CREDIT, TerminationFeePolicy.EXPLICIT_FEE, new BigDecimal("50.00"),
                new BigDecimal("6"), null, null, null,
                null, null, null);
        AmendmentPricePolicyResponse withCreditResp = service.evaluate(withCredit);
        assertThat(withCreditResp.unusedServiceCredit()).isEqualByComparingTo("120.99");
        assertThat(withCreditResp.terminationFeeAmount()).isEqualByComparingTo("50.00");
        assertThat(withCreditResp.amountDueNow()).isEqualByComparingTo("-70.99");
        assertThat(withCreditResp.recurringRunRate()).isEqualByComparingTo("720.00");

        // Same reduction with NO_CREDIT -> $0.00 credit + $50.00 fee = $50.00 due now
        AmendmentPricePolicyRequest noCredit = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.RETAIN_CONTRACTED, ChargeType.RECURRING, new BigDecimal("-4"),
                new BigDecimal("120.0000"), EFFECTIVE, "SKU-PRO", null, null, null,
                null, null, null, null, null,
                92, 365, CreditPolicy.NO_CREDIT, TerminationFeePolicy.EXPLICIT_FEE, new BigDecimal("50.00"),
                new BigDecimal("6"), null, null, null,
                null, null, null);
        AmendmentPricePolicyResponse noCreditResp = service.evaluate(noCredit);
        assertThat(noCreditResp.unusedServiceCredit()).isEqualByComparingTo("0.00");
        assertThat(noCreditResp.terminationFeeAmount()).isEqualByComparingTo("50.00");
        assertThat(noCreditResp.amountDueNow()).isEqualByComparingTo("50.00");
        assertThat(noCreditResp.recurringRunRate()).isEqualByComparingTo("720.00");
    }

    @Test
    @DisplayName("DRG-1031 AC-AM-5: OVERRIDE binds optional quoteId, revision, and pricingDigest and refuses mismatch fail-closed")
    void drg1031AcAm5DigestBoundOverrideVerification() {
        ApprovalRefVerifier verifier = mock(ApprovalRefVerifier.class);
        AmendmentPricePolicyService service = AmendmentPricePolicyService.withApprovalRefVerifier(verifier);

        AmendmentPricePolicyRequest bound = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.OVERRIDE, ChargeType.RECURRING, new BigDecimal("10"), null,
                EFFECTIVE, "SKU-PRO", null, null, null,
                true, "vp-alice", "STRATEGIC_DEAL", new BigDecimal("35.0000"), "APR-77",
                null, null, null, null, null,
                null, null, null, null,
                "Q-77", 3, "sha256:abc123");

        when(verifier.verify("APR-77", "tenant-1", "Q-77", 3, "sha256:abc123"))
                .thenReturn(ApprovalRefVerificationResult.validApproved(77L, "tenant-1", "Q-77", 3, "sha256:abc123"));
        AmendmentPricePolicyResponse ok = service.evaluate(bound, "tenant-1");
        assertThat(ok.effectiveUnitPrice()).isEqualByComparingTo("35.0000");
        verify(verifier).verify("APR-77", "tenant-1", "Q-77", 3, "sha256:abc123");

        // Mismatched pricingDigest -> 422 APPROVAL_REF_BINDING_MISMATCH
        when(verifier.verify("APR-77", "tenant-1", "Q-77", 3, "sha256:abc123"))
                .thenReturn(ApprovalRefVerificationResult.bindingMismatch(77L, "tenant-1"));
        assertUnprocessable(() -> service.evaluate(bound, "tenant-1"),
                AmendmentPricePolicyService.APPROVAL_REF_BINDING_MISMATCH);
    }

    private static void assertUnprocessable(Runnable call, String expectedErrorCode) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(expectedErrorCode);
                });
    }
}
