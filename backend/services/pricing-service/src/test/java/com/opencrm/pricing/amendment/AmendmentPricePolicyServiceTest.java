package com.opencrm.pricing.amendment;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPriceMode;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPricePolicyRequest;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPricePolicyResponse;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.ChargeType;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.CreditPolicy;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.TerminationFeePolicy;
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
    @DisplayName("OVERRIDE mode enforces legalOverridePermitted=true and all V14 fields")
    void overrideModeEnforcesLegalPermissionAndV14Fields() {
        AmendmentPricePolicyService service = AmendmentPricePolicyService.withoutPriceBookClient();

        // Missing legal permission -> 422 OVERRIDE_LEGAL_PERMISSION_REQUIRED
        AmendmentPricePolicyRequest noLegal = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.OVERRIDE, ChargeType.RECURRING, new BigDecimal("10"), null,
                EFFECTIVE, "SKU-PRO", null, null, null,
                false, "vp-alice", "STRATEGIC_DEAL", new BigDecimal("35.0000"), "APR-42",
                null, null, null, null, null);
        assertUnprocessable(() -> service.evaluate(noLegal),
                AmendmentPricePolicyService.OVERRIDE_LEGAL_PERMISSION_REQUIRED);

        // Missing V14 field (approvalRef blank) -> 422 OVERRIDE_V14_FIELDS_REQUIRED
        AmendmentPricePolicyRequest missingV14 = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.OVERRIDE, ChargeType.RECURRING, new BigDecimal("10"), null,
                EFFECTIVE, "SKU-PRO", null, null, null,
                true, "vp-alice", "STRATEGIC_DEAL", new BigDecimal("35.0000"), " ",
                null, null, null, null, null);
        assertUnprocessable(() -> service.evaluate(missingV14),
                AmendmentPricePolicyService.OVERRIDE_V14_FIELDS_REQUIRED);

        // Valid OVERRIDE with complete V14 fields
        AmendmentPricePolicyRequest valid = new AmendmentPricePolicyRequest(
                "USD", AmendmentPriceMode.OVERRIDE, ChargeType.RECURRING, new BigDecimal("10"), null,
                EFFECTIVE, "SKU-PRO", null, null, null,
                true, "vp-alice", "STRATEGIC_DEAL", new BigDecimal("35.0000"), "APR-42",
                null, null, null, null, null);
        AmendmentPricePolicyResponse resp = service.evaluate(valid);
        assertThat(resp.effectiveUnitPrice()).isEqualByComparingTo("35.0000");
        assertThat(resp.grossAmount()).isEqualByComparingTo("350.00");
        assertThat(resp.overrideEvidence()).isNotNull();
        assertThat(resp.overrideEvidence().overrideActor()).isEqualTo("vp-alice");
        assertThat(resp.overrideEvidence().overrideReasonCode()).isEqualTo("STRATEGIC_DEAL");
        assertThat(resp.overrideEvidence().approvalRef()).isEqualTo("APR-42");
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
