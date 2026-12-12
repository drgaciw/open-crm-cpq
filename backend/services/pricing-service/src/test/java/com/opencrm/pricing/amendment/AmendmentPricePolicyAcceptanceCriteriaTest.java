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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-1031 ([Pricing F4] Amendment Pricing &amp; Proration): shipped-behavior acceptance regression tests
 * covering AC-AM-1 through AC-AM-6 without altering AM-1 (NEEDS_OWNER Day vs Month basis).
 */
@Tag("unit")
@DisplayName("DRG-1031: Amendment Pricing & Proration AC-AM-1..6")
class AmendmentPricePolicyAcceptanceCriteriaTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";

    @Nested
    @DisplayName("AC-AM-1: Prorated add-on with RETAIN_CONTRACTED default")
    class AcAm1ProratedAddOn {

        @Test
        @DisplayName("120.00 x +10 x 92/365 -> factor 0.252055 (scale 6 HALF_UP) and gross 302.47")
        void proratedAddOnMatchesExactWorkedFigures() {
            AmendmentPricePolicyService service = AmendmentPricePolicyService.withoutPriceBookClient();

            AmendmentPricePolicyResponse response = service.evaluate(new AmendmentPricePolicyRequest(
                    "USD",
                    null, // defaults to RETAIN_CONTRACTED
                    null, // defaults to RECURRING
                    new BigDecimal("10"),
                    new BigDecimal("120.00"),
                    null, null, null, null, null,
                    null, null, null, null, null,
                    92,
                    365,
                    null, // defaults to NO_CREDIT
                    null, // defaults to NO_FEE
                    null));

            assertThat(response.priceMode()).isEqualTo(AmendmentPriceMode.RETAIN_CONTRACTED);
            assertThat(response.chargeType()).isEqualTo(ChargeType.RECURRING);
            assertThat(response.creditPolicy()).isEqualTo(CreditPolicy.NO_CREDIT);
            assertThat(response.terminationFeePolicy()).isEqualTo(TerminationFeePolicy.NO_FEE);
            assertThat(response.effectiveUnitPrice()).isEqualByComparingTo("120.0000");
            assertThat(response.prorationFactor()).isEqualByComparingTo("0.252055");
            assertThat(response.prorationFactor().scale()).isEqualTo(6);
            assertThat(response.grossAmount()).isEqualByComparingTo("302.47");
            assertThat(response.grossAmount().scale()).isEqualTo(2);
            assertThat(response.creditAmount()).isEqualByComparingTo("0.00");
            assertThat(response.terminationFeeAmount()).isEqualByComparingTo("0.00");
            assertThat(response.netAmount()).isEqualByComparingTo("302.47");
            assertThat(response.traceDigest()).startsWith("sha256:");
        }
    }

    @Nested
    @DisplayName("AC-AM-2: Prorated downsell credit with and without explicit termination fee")
    class AcAm2ProratedCredit {

        @Test
        @DisplayName("120.00 x -4 x 92/365 with PRORATED_CREDIT -> credit 120.99, net -120.99; with EXPLICIT_FEE 50.00 -> net -70.99")
        void proratedCreditWithAndWithoutExplicitFee() {
            AmendmentPricePolicyService service = AmendmentPricePolicyService.withoutPriceBookClient();

            AmendmentPricePolicyResponse withoutFee = service.evaluate(new AmendmentPricePolicyRequest(
                    "USD",
                    AmendmentPriceMode.RETAIN_CONTRACTED,
                    ChargeType.RECURRING,
                    new BigDecimal("-4"),
                    new BigDecimal("120.00"),
                    null, null, null, null, null,
                    null, null, null, null, null,
                    92,
                    365,
                    CreditPolicy.PRORATED_CREDIT,
                    TerminationFeePolicy.NO_FEE,
                    null));

            assertThat(withoutFee.prorationFactor()).isEqualByComparingTo("0.252055");
            assertThat(withoutFee.grossAmount()).isEqualByComparingTo("0.00");
            assertThat(withoutFee.creditAmount()).isEqualByComparingTo("120.99");
            assertThat(withoutFee.terminationFeeAmount()).isEqualByComparingTo("0.00");
            assertThat(withoutFee.netAmount()).isEqualByComparingTo("-120.99");

            AmendmentPricePolicyResponse withFee = service.evaluate(new AmendmentPricePolicyRequest(
                    "USD",
                    AmendmentPriceMode.RETAIN_CONTRACTED,
                    ChargeType.RECURRING,
                    new BigDecimal("-4"),
                    new BigDecimal("120.00"),
                    null, null, null, null, null,
                    null, null, null, null, null,
                    92,
                    365,
                    CreditPolicy.PRORATED_CREDIT,
                    TerminationFeePolicy.EXPLICIT_FEE,
                    new BigDecimal("50.00")));

            assertThat(withFee.prorationFactor()).isEqualByComparingTo("0.252055");
            assertThat(withFee.grossAmount()).isEqualByComparingTo("0.00");
            assertThat(withFee.creditAmount()).isEqualByComparingTo("120.99");
            assertThat(withFee.terminationFeeAmount()).isEqualByComparingTo("50.00");
            assertThat(withFee.netAmount()).isEqualByComparingTo("-70.99");
        }
    }

    @Nested
    @DisplayName("AC-AM-3: Downsell with default NO_CREDIT and EXPLICIT_FEE")
    class AcAm3NoCreditDefault {

        @Test
        @DisplayName("qty -4 with default NO_CREDIT and EXPLICIT_FEE 50.00 -> credit 0.00 and net 50.00")
        void noCreditDefaultYieldsZeroCreditAndPositiveFeeNet() {
            AmendmentPricePolicyService service = AmendmentPricePolicyService.withoutPriceBookClient();

            AmendmentPricePolicyResponse response = service.evaluate(new AmendmentPricePolicyRequest(
                    "USD",
                    AmendmentPriceMode.RETAIN_CONTRACTED,
                    ChargeType.RECURRING,
                    new BigDecimal("-4"),
                    new BigDecimal("120.00"),
                    null, null, null, null, null,
                    null, null, null, null, null,
                    92,
                    365,
                    null, // defaults to NO_CREDIT
                    TerminationFeePolicy.EXPLICIT_FEE,
                    new BigDecimal("50.00")));

            assertThat(response.creditPolicy()).isEqualTo(CreditPolicy.NO_CREDIT);
            assertThat(response.grossAmount()).isEqualByComparingTo("0.00");
            assertThat(response.creditAmount()).isEqualByComparingTo("0.00");
            assertThat(response.terminationFeeAmount()).isEqualByComparingTo("50.00");
            assertThat(response.netAmount()).isEqualByComparingTo("50.00");
        }
    }

    @Nested
    @DisplayName("AC-AM-4: Fail-closed basis checks for LIST and RETAIN_CONTRACTED")
    class AcAm4FailClosedBasis {

        @Test
        @DisplayName("LIST mode fails closed with 422 UNRESOLVED_BASIS when price book cannot resolve (no fallback to contracted price)")
        void listModeFailsClosedWhenPriceBookUnresolved() {
            PriceBookAsOfClient emptyClient = query -> Optional.empty();
            AmendmentPricePolicyService service = AmendmentPricePolicyService.withPriceBookAsOfClient(emptyClient);

            AmendmentPricePolicyRequest request = new AmendmentPricePolicyRequest(
                    "USD",
                    AmendmentPriceMode.LIST,
                    ChargeType.RECURRING,
                    new BigDecimal("5"),
                    new BigDecimal("120.00"), // must NOT fall back to contractedUnitPrice
                    LocalDate.of(2026, 6, 1),
                    "SKU-100",
                    "US",
                    "SEAT",
                    null,
                    null, null, null, null, null,
                    92,
                    365,
                    CreditPolicy.NO_CREDIT,
                    TerminationFeePolicy.NO_FEE,
                    null);

            assertUnprocessable(AmendmentPricePolicyService.UNRESOLVED_BASIS, () -> service.evaluate(request));
        }

        @Test
        @DisplayName("RETAIN_CONTRACTED mode fails closed with 422 CONTRACTED_RATE_REQUIRED when contractedUnitPrice is absent or negative")
        void retainContractedFailsClosedWithoutContractedPrice() {
            AmendmentPricePolicyService service = AmendmentPricePolicyService.withoutPriceBookClient();

            AmendmentPricePolicyRequest missingPrice = new AmendmentPricePolicyRequest(
                    "USD",
                    AmendmentPriceMode.RETAIN_CONTRACTED,
                    ChargeType.RECURRING,
                    new BigDecimal("5"),
                    null,
                    null, null, null, null, null,
                    null, null, null, null, null,
                    92,
                    365,
                    null, null, null);
            assertUnprocessable(AmendmentPricePolicyService.CONTRACTED_RATE_REQUIRED, () -> service.evaluate(missingPrice));

            AmendmentPricePolicyRequest negativePrice = new AmendmentPricePolicyRequest(
                    "USD",
                    AmendmentPriceMode.RETAIN_CONTRACTED,
                    ChargeType.RECURRING,
                    new BigDecimal("5"),
                    new BigDecimal("-1.00"),
                    null, null, null, null, null,
                    null, null, null, null, null,
                    92,
                    365,
                    null, null, null);
            assertUnprocessable(AmendmentPricePolicyService.CONTRACTED_RATE_REQUIRED, () -> service.evaluate(negativePrice));
        }
    }

    @Nested
    @DisplayName("AC-AM-5: OVERRIDE mode V14 fields, legal permission, and DRG-1007 fail-closed approvalRef verification")
    class AcAm5OverrideGuardrails {

        @Test
        @DisplayName("OVERRIDE without legalOverridePermitted=true -> 422 OVERRIDE_LEGAL_PERMISSION_REQUIRED")
        void overrideWithoutLegalPermissionRejected() {
            AmendmentPricePolicyService service = AmendmentPricePolicyService.withApprovalRefVerifier(
                    (ref, tenant) -> ApprovalRefVerificationResult.validApproved(10L, tenant));

            assertUnprocessable(
                    AmendmentPricePolicyService.OVERRIDE_LEGAL_PERMISSION_REQUIRED,
                    () -> service.evaluate(overrideRequest(false, "user:vp-1", "STRATEGIC", new BigDecimal("95.00"), "APR-10"), TENANT_A));
            assertUnprocessable(
                    AmendmentPricePolicyService.OVERRIDE_LEGAL_PERMISSION_REQUIRED,
                    () -> service.evaluate(overrideRequest(null, "user:vp-1", "STRATEGIC", new BigDecimal("95.00"), "APR-10"), TENANT_A));
        }

        @Test
        @DisplayName("OVERRIDE missing actor, reason, value, or approvalRef -> 422 OVERRIDE_V14_FIELDS_REQUIRED")
        void overrideMissingAnyV14FieldRejected() {
            AmendmentPricePolicyService service = AmendmentPricePolicyService.withApprovalRefVerifier(
                    (ref, tenant) -> ApprovalRefVerificationResult.validApproved(10L, tenant));

            assertUnprocessable(
                    AmendmentPricePolicyService.OVERRIDE_V14_FIELDS_REQUIRED,
                    () -> service.evaluate(overrideRequest(true, " ", "STRATEGIC", new BigDecimal("95.00"), "APR-10"), TENANT_A));
            assertUnprocessable(
                    AmendmentPricePolicyService.OVERRIDE_V14_FIELDS_REQUIRED,
                    () -> service.evaluate(overrideRequest(true, "user:vp-1", null, new BigDecimal("95.00"), "APR-10"), TENANT_A));
            assertUnprocessable(
                    AmendmentPricePolicyService.OVERRIDE_V14_FIELDS_REQUIRED,
                    () -> service.evaluate(overrideRequest(true, "user:vp-1", "STRATEGIC", null, "APR-10"), TENANT_A));
            assertUnprocessable(
                    AmendmentPricePolicyService.OVERRIDE_V14_FIELDS_REQUIRED,
                    () -> service.evaluate(overrideRequest(true, "user:vp-1", "STRATEGIC", new BigDecimal("95.00"), " "), TENANT_A));
        }

        @Test
        @DisplayName("OVERRIDE with unverified, cross-tenant, non-APPROVED, or superseded approvalRef fails closed with shipped DRG-1007 422 codes")
        void overrideApprovalRefMustVerifyApprovedForSameTenant() {
            AmendmentPricePolicyRequest validShape = overrideRequest(
                    true, "user:vp-1", "STRATEGIC", new BigDecimal("95.00"), "APR-901");

            // Missing tenant fails closed
            AmendmentPricePolicyService approvingVerifier = AmendmentPricePolicyService.withApprovalRefVerifier(
                    (ref, tenant) -> ApprovalRefVerificationResult.validApproved(901L, tenant));
            assertUnprocessable(
                    AmendmentPricePolicyService.OVERRIDE_APPROVAL_TENANT_REQUIRED,
                    () -> approvingVerifier.evaluate(validShape, null));

            // NOT_FOUND -> 422 APPROVAL_REF_NOT_FOUND
            assertUnprocessable(
                    AmendmentPricePolicyService.APPROVAL_REF_NOT_FOUND,
                    () -> AmendmentPricePolicyService.withApprovalRefVerifier(
                            (ref, tenant) -> ApprovalRefVerificationResult.notFound()).evaluate(validShape, TENANT_A));

            // TENANT_MISMATCH (verifier status or mismatched response tenantId) -> 422 APPROVAL_REF_TENANT_MISMATCH
            assertUnprocessable(
                    AmendmentPricePolicyService.APPROVAL_REF_TENANT_MISMATCH,
                    () -> AmendmentPricePolicyService.withApprovalRefVerifier(
                            (ref, tenant) -> ApprovalRefVerificationResult.tenantMismatch()).evaluate(validShape, TENANT_A));
            assertUnprocessable(
                    AmendmentPricePolicyService.APPROVAL_REF_TENANT_MISMATCH,
                    () -> AmendmentPricePolicyService.withApprovalRefVerifier(
                            (ref, tenant) -> ApprovalRefVerificationResult.validApproved(901L, TENANT_B)).evaluate(validShape, TENANT_A));

            // NOT_APPROVED (e.g. PENDING/REJECTED) -> 422 APPROVAL_REF_NOT_APPROVED
            assertUnprocessable(
                    AmendmentPricePolicyService.APPROVAL_REF_NOT_APPROVED,
                    () -> AmendmentPricePolicyService.withApprovalRefVerifier(
                            (ref, tenant) -> ApprovalRefVerificationResult.notApproved(901L, "PENDING", TENANT_A)).evaluate(validShape, TENANT_A));

            // SUPERSEDED -> 422 APPROVAL_REF_SUPERSEDED
            assertUnprocessable(
                    AmendmentPricePolicyService.APPROVAL_REF_SUPERSEDED,
                    () -> AmendmentPricePolicyService.withApprovalRefVerifier(
                            (ref, tenant) -> ApprovalRefVerificationResult.superseded(901L, TENANT_A)).evaluate(validShape, TENANT_A));

            // Verifier absent or transport failure -> 422 APPROVAL_VERIFIER_UNAVAILABLE
            assertUnprocessable(
                    AmendmentPricePolicyService.APPROVAL_VERIFIER_UNAVAILABLE,
                    () -> AmendmentPricePolicyService.withoutPriceBookClient().evaluate(validShape, TENANT_A));
            assertUnprocessable(
                    AmendmentPricePolicyService.APPROVAL_VERIFIER_UNAVAILABLE,
                    () -> AmendmentPricePolicyService.withApprovalRefVerifier(
                            (ref, tenant) -> ApprovalRefVerificationResult.unavailable()).evaluate(validShape, TENANT_A));

            // Valid APPROVED approval for same tenant succeeds and echoes V14 OverrideEvidence
            AmendmentPricePolicyResponse approved = approvingVerifier.evaluate(validShape, TENANT_A);
            assertThat(approved.effectiveUnitPrice()).isEqualByComparingTo("95.0000");
            assertThat(approved.overrideEvidence()).isNotNull();
            assertThat(approved.overrideEvidence().overrideActor()).isEqualTo("user:vp-1");
            assertThat(approved.overrideEvidence().overrideReasonCode()).isEqualTo("STRATEGIC");
            assertThat(approved.overrideEvidence().approvalRef()).isEqualTo("APR-901");
        }
    }

    @Nested
    @DisplayName("AC-AM-6: Negative ONE_TIME refusal and proration bounds guard")
    class AcAm6OneTimeAndProrationBounds {

        @Test
        @DisplayName("ONE_TIME with negative quantity or negative overrideValue -> 422 NEGATIVE_ONE_TIME_FORBIDDEN")
        void negativeOneTimeForbidden() {
            AmendmentPricePolicyService service = AmendmentPricePolicyService.withApprovalRefVerifier(
                    (ref, tenant) -> ApprovalRefVerificationResult.validApproved(10L, tenant));

            AmendmentPricePolicyRequest negativeQty = new AmendmentPricePolicyRequest(
                    "USD",
                    AmendmentPriceMode.RETAIN_CONTRACTED,
                    ChargeType.ONE_TIME,
                    new BigDecimal("-1"),
                    new BigDecimal("500.00"),
                    null, null, null, null, null,
                    null, null, null, null, null,
                    null, null, null, null, null);
            assertUnprocessable(AmendmentPricePolicyService.NEGATIVE_ONE_TIME_FORBIDDEN, () -> service.evaluate(negativeQty));

            AmendmentPricePolicyRequest negativeOverride = new AmendmentPricePolicyRequest(
                    "USD",
                    AmendmentPriceMode.OVERRIDE,
                    ChargeType.ONE_TIME,
                    new BigDecimal("1"),
                    null,
                    null, null, null, null, null,
                    true,
                    "user:vp-1",
                    "CREDIT_ATTEMPT",
                    new BigDecimal("-250.00"),
                    "APR-10",
                    null, null, null, null, null);
            assertUnprocessable(
                    AmendmentPricePolicyService.NEGATIVE_ONE_TIME_FORBIDDEN,
                    () -> service.evaluate(negativeOverride, TENANT_A));
        }

        @Test
        @DisplayName("remainingDays outside 0..billingPeriodDays or non-positive billingPeriodDays -> 422 INVALID_AMENDMENT_PRICE_INPUT")
        void invalidProrationBoundsRejected() {
            AmendmentPricePolicyService service = AmendmentPricePolicyService.withoutPriceBookClient();

            assertUnprocessable(AmendmentPricePolicyService.INVALID_AMENDMENT_PRICE_INPUT,
                    () -> service.evaluate(prorationRequest(-1, 365)));
            assertUnprocessable(AmendmentPricePolicyService.INVALID_AMENDMENT_PRICE_INPUT,
                    () -> service.evaluate(prorationRequest(366, 365)));
            assertUnprocessable(AmendmentPricePolicyService.INVALID_AMENDMENT_PRICE_INPUT,
                    () -> service.evaluate(prorationRequest(10, 0)));
            assertUnprocessable(AmendmentPricePolicyService.INVALID_AMENDMENT_PRICE_INPUT,
                    () -> service.evaluate(prorationRequest(10, -30)));
            assertUnprocessable(AmendmentPricePolicyService.INVALID_AMENDMENT_PRICE_INPUT,
                    () -> service.evaluate(prorationRequest(10, null)));
            assertUnprocessable(AmendmentPricePolicyService.INVALID_AMENDMENT_PRICE_INPUT,
                    () -> service.evaluate(prorationRequest(null, 365)));

            // Boundary values 0/365 and 365/365 are accepted
            AmendmentPricePolicyResponse zeroStub = service.evaluate(prorationRequest(0, 365));
            assertThat(zeroStub.prorationFactor()).isEqualByComparingTo("0.000000");
            assertThat(zeroStub.grossAmount()).isEqualByComparingTo("0.00");

            AmendmentPricePolicyResponse fullPeriod = service.evaluate(prorationRequest(365, 365));
            assertThat(fullPeriod.prorationFactor()).isEqualByComparingTo("1.000000");
            assertThat(fullPeriod.grossAmount()).isEqualByComparingTo("120.00");
        }
    }

    private static AmendmentPricePolicyRequest overrideRequest(
            Boolean legalOverridePermitted,
            String actor,
            String reasonCode,
            BigDecimal overrideValue,
            String approvalRef) {
        return new AmendmentPricePolicyRequest(
                "USD",
                AmendmentPriceMode.OVERRIDE,
                ChargeType.RECURRING,
                new BigDecimal("2"),
                new BigDecimal("120.00"),
                null, null, null, null, null,
                legalOverridePermitted,
                actor,
                reasonCode,
                overrideValue,
                approvalRef,
                92,
                365,
                CreditPolicy.NO_CREDIT,
                TerminationFeePolicy.NO_FEE,
                null);
    }

    private static AmendmentPricePolicyRequest prorationRequest(Integer remainingDays, Integer billingPeriodDays) {
        return new AmendmentPricePolicyRequest(
                "USD",
                AmendmentPriceMode.RETAIN_CONTRACTED,
                ChargeType.RECURRING,
                BigDecimal.ONE,
                new BigDecimal("120.00"),
                null, null, null, null, null,
                null, null, null, null, null,
                remainingDays,
                billingPeriodDays,
                CreditPolicy.NO_CREDIT,
                TerminationFeePolicy.NO_FEE,
                null);
    }

    private static void assertUnprocessable(String expectedErrorCode, Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(expectedErrorCode);
                });
    }
}
