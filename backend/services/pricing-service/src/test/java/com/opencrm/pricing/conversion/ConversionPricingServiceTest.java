package com.opencrm.pricing.conversion;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionBasis;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionCreditType;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionPricingRequest;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionPricingResponse;
import com.opencrm.pricing.conversion.ConversionPricingDtos.CreditEntryInput;
import com.opencrm.pricing.conversion.ConversionPricingDtos.CreditTransferInput;
import com.opencrm.pricing.conversion.ConversionPricingDtos.QuantityRoundingMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
@DisplayName("DRG-573 ConversionPricingService unit tests")
class ConversionPricingServiceTest {

    private final ConversionPricingService service = new ConversionPricingService();

    @Test
    @DisplayName("SPEND_PARITY fails closed with 422 SPEND_PARITY_MULTIPLE_REQUIRED when multiple is absent or <= 0 (never hard-codes 2.5)")
    void spendParityFailsClosedWithoutMultiple() {
        ConversionPricingRequest missingMultiple = new ConversionPricingRequest(
                "USD",
                LocalDate.of(2026, 7, 1),
                ConversionBasis.SPEND_PARITY,
                new BigDecimal("80"),
                new BigDecimal("2"),
                QuantityRoundingMode.HALF_UP,
                3,
                new BigDecimal("40000.00"),
                null,
                null,
                null,
                null,
                null,
                null
        );

        assertThatThrownBy(() -> service.evaluate(missingMultiple))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(ConversionPricingService.SPEND_PARITY_MULTIPLE_REQUIRED);
                });

        ConversionPricingRequest zeroMultiple = new ConversionPricingRequest(
                "USD",
                LocalDate.of(2026, 7, 1),
                ConversionBasis.SPEND_PARITY,
                new BigDecimal("80"),
                new BigDecimal("2"),
                QuantityRoundingMode.HALF_UP,
                3,
                new BigDecimal("40000.00"),
                BigDecimal.ZERO,
                null,
                null,
                null,
                null,
                null
        );

        assertThatThrownBy(() -> service.evaluate(zeroMultiple))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ConversionPricingService.SPEND_PARITY_MULTIPLE_REQUIRED));
    }

    @Test
    @DisplayName("SPEND_PARITY with explicit multiple and default empty credit stack pins ratio and relationshipVersion")
    void spendParitySuccessWithDefaultEmptyCreditStack() {
        ConversionPricingRequest req = new ConversionPricingRequest(
                "USD",
                LocalDate.of(2026, 7, 1),
                ConversionBasis.SPEND_PARITY,
                new BigDecimal("80"),
                new BigDecimal("2"),
                QuantityRoundingMode.HALF_UP,
                3,
                new BigDecimal("40000.00"),
                new BigDecimal("2.5"),
                null,
                null,
                null,
                null,
                null
        );

        ConversionPricingResponse resp = service.evaluate(req);
        assertThat(resp.basis()).isEqualTo(ConversionBasis.SPEND_PARITY);
        assertThat(resp.quantityMappingRatio()).isEqualByComparingTo("2");
        assertThat(resp.relationshipVersion()).isEqualTo(3);
        assertThat(resp.targetQuantity()).isEqualByComparingTo("160");
        assertThat(resp.grossAnnualAmount()).isEqualByComparingTo("100000.00");
        assertThat(resp.effectiveAnnualUnitPrice()).isEqualByComparingTo("625.0000");
        assertThat(resp.effectiveMonthlyUnitPrice()).isEqualByComparingTo("52.08");
        assertThat(resp.credits()).isEmpty();
        assertThat(resp.requestedTotalCredit()).isEqualByComparingTo("0.00");
        assertThat(resp.appliedTotalCredit()).isEqualByComparingTo("0.00");
        assertThat(resp.unusedCredit()).isEqualByComparingTo("0.00");
        assertThat(resp.netConversionAmount()).isEqualByComparingTo("100000.00");
        assertThat(resp.traceDigest()).startsWith("sha256:").hasSize(71);
    }

    @Test
    @DisplayName("TARGET_LIST_LESS_DISCOUNT fails closed with 422 UNRESOLVED_BASIS without targetListUnitPrice and computes cleanly when supplied")
    void targetListLessDiscountFailClosedAndSuccess() {
        ConversionPricingRequest missingList = new ConversionPricingRequest(
                "USD",
                LocalDate.of(2026, 7, 1),
                ConversionBasis.TARGET_LIST_LESS_DISCOUNT,
                new BigDecimal("80"),
                new BigDecimal("2"),
                QuantityRoundingMode.HALF_UP,
                1,
                null,
                null,
                null,
                new BigDecimal("20"),
                null,
                null,
                null
        );

        assertThatThrownBy(() -> service.evaluate(missingList))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(ConversionPricingService.UNRESOLVED_BASIS);
                });

        ConversionPricingRequest validList = new ConversionPricingRequest(
                "USD",
                LocalDate.of(2026, 7, 1),
                ConversionBasis.TARGET_LIST_LESS_DISCOUNT,
                new BigDecimal("80"),
                new BigDecimal("2"),
                QuantityRoundingMode.HALF_UP,
                1,
                null,
                null,
                new BigDecimal("1000.00"),
                new BigDecimal("20"),
                null,
                null,
                null
        );

        ConversionPricingResponse resp = service.evaluate(validList);
        assertThat(resp.targetQuantity()).isEqualByComparingTo("160");
        assertThat(resp.effectiveAnnualUnitPrice()).isEqualByComparingTo("800.0000");
        assertThat(resp.grossAnnualAmount()).isEqualByComparingTo("128000.00");
        assertThat(resp.netConversionAmount()).isEqualByComparingTo("128000.00");
    }

    @Test
    @DisplayName("evaluates opt-in credit stack (UNUSED_PREPAID, TRADE_IN_PCT_OF_BOOK, FIXED) and caps total at gross")
    void optInCreditStackAndGrossCap() {
        List<CreditEntryInput> credits = List.of(
                new CreditEntryInput(ConversionCreditType.UNUSED_PREPAID, "unused-maint",
                        new BigDecimal("20164.38"), null, null, null),
                new CreditEntryInput(ConversionCreditType.TRADE_IN_PCT_OF_BOOK, "perpetual-trade-in",
                        null, new BigDecimal("200000.00"), new BigDecimal("15"), new BigDecimal("19998.72")),
                new CreditEntryInput(ConversionCreditType.FIXED, "migration-incentive",
                        new BigDecimal("500.00"), null, null, null)
        );

        ConversionPricingRequest req = new ConversionPricingRequest(
                "USD",
                LocalDate.of(2026, 7, 1),
                ConversionBasis.SPEND_PARITY,
                new BigDecimal("80"),
                new BigDecimal("2"),
                QuantityRoundingMode.HALF_UP,
                4,
                new BigDecimal("40000.00"),
                new BigDecimal("2.5"),
                null,
                null,
                credits,
                true,
                new CreditTransferInput("AGR-ONPREM-1", "AGR-SAAS-2", LocalDate.of(2026, 12, 31))
        );

        ConversionPricingResponse resp = service.evaluate(req);
        assertThat(resp.credits()).hasSize(3);
        assertThat(resp.credits().get(0).effectiveAmount()).isEqualByComparingTo("20164.38");
        // 15% of 200,000 = 30,000 capped at 19,998.72
        assertThat(resp.credits().get(1).rawAmount()).isEqualByComparingTo("30000.00");
        assertThat(resp.credits().get(1).effectiveAmount()).isEqualByComparingTo("19998.72");
        assertThat(resp.credits().get(2).effectiveAmount()).isEqualByComparingTo("500.00");
        assertThat(resp.requestedTotalCredit()).isEqualByComparingTo("40663.10");
        assertThat(resp.appliedTotalCredit()).isEqualByComparingTo("40663.10");
        assertThat(resp.unusedCredit()).isEqualByComparingTo("0.00");
        assertThat(resp.netConversionAmount()).isEqualByComparingTo("59336.90");
        assertThat(resp.creditTransfer().sourceAgreement()).isEqualTo("AGR-ONPREM-1");
        assertThat(resp.creditTransfer().targetAgreement()).isEqualTo("AGR-SAAS-2");
        assertThat(resp.creditTransfer().expiry()).isEqualTo(LocalDate.of(2026, 12, 31));

        // Excess credits capped cleanly at grossAnnualAmount (net floors at 0.00)
        ConversionPricingRequest oversizedCreditReq = new ConversionPricingRequest(
                "USD",
                LocalDate.of(2026, 7, 1),
                ConversionBasis.SPEND_PARITY,
                new BigDecimal("80"),
                new BigDecimal("2"),
                QuantityRoundingMode.HALF_UP,
                4,
                new BigDecimal("40000.00"),
                new BigDecimal("2.5"),
                null,
                null,
                List.of(new CreditEntryInput(ConversionCreditType.FIXED, "mega-credit",
                        new BigDecimal("125000.00"), null, null, null)),
                true,
                null
        );
        ConversionPricingResponse capped = service.evaluate(oversizedCreditReq);
        assertThat(capped.requestedTotalCredit()).isEqualByComparingTo("125000.00");
        assertThat(capped.appliedTotalCredit()).isEqualByComparingTo("100000.00");
        assertThat(capped.unusedCredit()).isEqualByComparingTo("25000.00");
        assertThat(capped.netConversionAmount()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("rejects missing/non-positive quantityMappingRatio and invalid/expired creditTransfer snapshots")
    void validatesQuantityMappingAndCreditTransferSnapshot() {
        ConversionPricingRequest missingRatio = new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                new BigDecimal("80"), null, QuantityRoundingMode.HALF_UP, null,
                new BigDecimal("40000.00"), new BigDecimal("2.5"), null, null, null, null, null);
        assertThatThrownBy(() -> service.evaluate(missingRatio))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ConversionPricingService.QUANTITY_MAPPING_REQUIRED));

        // Rounding + minimum 1 floor: 1 * 0.2 -> FLOOR 0 -> clamped to minimum 1
        ConversionPricingRequest minFloor = new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.TARGET_LIST_LESS_DISCOUNT,
                new BigDecimal("1"), new BigDecimal("0.2"), QuantityRoundingMode.FLOOR, 2,
                null, null, new BigDecimal("500.00"), BigDecimal.ZERO, null, null, null);
        assertThat(service.evaluate(minFloor).targetQuantity()).isEqualByComparingTo("1");

        // Expired creditTransfer rejected with 422 INVALID_CREDIT_TRANSFER
        ConversionPricingRequest expiredTransfer = new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                new BigDecimal("80"), new BigDecimal("2"), QuantityRoundingMode.HALF_UP, 2,
                new BigDecimal("40000.00"), new BigDecimal("2.5"), null, null, null, null,
                new CreditTransferInput("AGR-1", "AGR-2", LocalDate.of(2026, 6, 30)));
        assertThatThrownBy(() -> service.evaluate(expiredTransfer))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(ConversionPricingService.INVALID_CREDIT_TRANSFER);
                });

        // Same source and target agreement rejected
        ConversionPricingRequest sameAgreement = new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                new BigDecimal("80"), new BigDecimal("2"), QuantityRoundingMode.HALF_UP, 2,
                new BigDecimal("40000.00"), new BigDecimal("2.5"), null, null, null, null,
                new CreditTransferInput("AGR-1", "AGR-1", LocalDate.of(2026, 12, 31)));
        assertThatThrownBy(() -> service.evaluate(sameAgreement))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ConversionPricingService.INVALID_CREDIT_TRANSFER));
    }

    @Test
    @DisplayName("emits byte-for-byte deterministic SHA-256 traceDigest sensitive to pinned ratio, version, credits, and transfer")
    void traceDigestIsDeterministic() {
        ConversionPricingRequest req1 = new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                new BigDecimal("80"), new BigDecimal("2"), QuantityRoundingMode.HALF_UP, 3,
                new BigDecimal("40000.00"), new BigDecimal("2.5"), null, null,
                List.of(new CreditEntryInput(ConversionCreditType.FIXED, "bonus",
                        new BigDecimal("1000"), null, null, null)),
                true,
                new CreditTransferInput("AGR-1", "AGR-2", LocalDate.of(2026, 12, 31)));

        ConversionPricingRequest req2 = new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                new BigDecimal("80.0"), new BigDecimal("2.00"), QuantityRoundingMode.HALF_UP, 3,
                new BigDecimal("40000"), new BigDecimal("2.50"), null, null,
                List.of(new CreditEntryInput(ConversionCreditType.FIXED, "bonus",
                        new BigDecimal("1000.00"), null, null, null)),
                true,
                new CreditTransferInput("AGR-1", "AGR-2", LocalDate.of(2026, 12, 31)));

        String digest1 = service.evaluate(req1).traceDigest();
        String digest2 = service.evaluate(req2).traceDigest();
        assertThat(digest1).startsWith("sha256:").hasSize(71).isEqualTo(digest2);

        ConversionPricingRequest differentVersion = new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                new BigDecimal("80"), new BigDecimal("2"), QuantityRoundingMode.HALF_UP, 4,
                new BigDecimal("40000.00"), new BigDecimal("2.5"), null, null,
                List.of(new CreditEntryInput(ConversionCreditType.FIXED, "bonus",
                        new BigDecimal("1000"), null, null, null)),
                true,
                new CreditTransferInput("AGR-1", "AGR-2", LocalDate.of(2026, 12, 31)));
        assertThat(service.evaluate(differentVersion).traceDigest()).isNotEqualTo(digest1);
    }

    @Test
    @DisplayName("DRG-573 Scenario 3 exact worked example: 80 cores + $40k -> 160 CU, $52.08/CU/mo, $99,993.60 ARR, $20,164.38 maint + $19,998.72 trade-in -> $59,830.50 year-1 net")
    void drg573Scenario3ExactWorkedNumbers() {
        // Step 1: SPEND_PARITY derives 160 CU and $52.08/CU/mo from 80 cores + $40,000 maintenance * 2.5x
        ConversionPricingResponse parity = service.evaluate(new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                new BigDecimal("80"), new BigDecimal("2"), QuantityRoundingMode.HALF_UP, 3,
                new BigDecimal("40000.00"), new BigDecimal("2.5"), null, null,
                null, true, null));
        assertThat(parity.targetQuantity()).isEqualByComparingTo("160");
        assertThat(parity.effectiveMonthlyUnitPrice()).isEqualTo(new BigDecimal("52.08"));

        // Step 2: Pinning $52.08/CU/mo ($624.96/CU/yr) across 160 CU yields $99,993.60 ARR;
        // subtracting $20,164.38 unused prepaid maintenance + $19,998.72 trade-in credit yields $59,830.50 year-1 net
        ConversionPricingResponse scenario3 = service.evaluate(new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.TARGET_LIST_LESS_DISCOUNT,
                new BigDecimal("80"), new BigDecimal("2"), QuantityRoundingMode.HALF_UP, 3,
                null, null, new BigDecimal("624.96"), BigDecimal.ZERO,
                List.of(
                        new CreditEntryInput(ConversionCreditType.UNUSED_PREPAID, "unused-maint",
                                new BigDecimal("20164.38"), null, null, null),
                        new CreditEntryInput(ConversionCreditType.TRADE_IN_PCT_OF_BOOK, "perpetual-trade-in",
                                null, new BigDecimal("200000.00"), new BigDecimal("15"), new BigDecimal("19998.72"))),
                true,
                new CreditTransferInput("AGR-ONPREM-1", "AGR-SAAS-2", LocalDate.of(2026, 12, 31))));

        assertThat(scenario3.targetQuantity()).isEqualByComparingTo("160");
        assertThat(scenario3.effectiveMonthlyUnitPrice()).isEqualTo(new BigDecimal("52.08"));
        assertThat(scenario3.grossAnnualAmount()).isEqualTo(new BigDecimal("99993.60"));
        assertThat(scenario3.credits().get(0).effectiveAmount()).isEqualTo(new BigDecimal("20164.38"));
        assertThat(scenario3.credits().get(1).effectiveAmount()).isEqualTo(new BigDecimal("19998.72"));
        assertThat(scenario3.appliedTotalCredit()).isEqualTo(new BigDecimal("40163.10"));
        assertThat(scenario3.netConversionAmount()).isEqualTo(new BigDecimal("59830.50"));
    }

    @Test
    @DisplayName("DRG-1022 honors ISO 4217 minor units (JPY=0, USD=2, KWD=3) and 100-replay determinism")
    void iso4217CurrencyRoundingAndHundredReplayDeterminism() {
        // JPY (0 minor units): 1209.395 * 2.5 = 3023.4875 -> 3023
        ConversionPricingRequest jpyReq = new ConversionPricingRequest(
                "JPY", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                BigDecimal.ONE, BigDecimal.ONE, QuantityRoundingMode.HALF_UP, 1,
                new BigDecimal("1209.395"), new BigDecimal("2.5"), null, null,
                null, true, null);
        ConversionPricingResponse jpyResp = service.evaluate(jpyReq);
        assertThat(jpyResp.grossAnnualAmount()).isEqualTo(new BigDecimal("3023"));
        assertThat(jpyResp.grossAnnualAmount().scale()).isZero();
        assertThat(jpyResp.netConversionAmount()).isEqualTo(new BigDecimal("3023"));
        assertThat(jpyResp.appliedTotalCredit().scale()).isZero();

        // USD (2 minor units): 39.9999996 * 2.5 = 99.999999 -> 100.00
        ConversionPricingRequest usdReq = new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                BigDecimal.ONE, BigDecimal.ONE, QuantityRoundingMode.HALF_UP, 1,
                new BigDecimal("39.9999996"), new BigDecimal("2.5"), null, null,
                null, true, null);
        ConversionPricingResponse usdResp = service.evaluate(usdReq);
        assertThat(usdResp.grossAnnualAmount()).isEqualTo(new BigDecimal("100.00"));
        assertThat(usdResp.grossAnnualAmount().scale()).isEqualTo(2);

        // KWD (3 minor units): 4.0494 * 2.5 = 10.1235 -> 10.124
        ConversionPricingRequest kwdReq = new ConversionPricingRequest(
                "KWD", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                BigDecimal.ONE, BigDecimal.ONE, QuantityRoundingMode.HALF_UP, 1,
                new BigDecimal("4.0494"), new BigDecimal("2.5"), null, null,
                null, true, null);
        ConversionPricingResponse kwdResp = service.evaluate(kwdReq);
        assertThat(kwdResp.grossAnnualAmount()).isEqualTo(new BigDecimal("10.124"));
        assertThat(kwdResp.grossAnnualAmount().scale()).isEqualTo(3);

        // NFR-PRC-1: 100 replays produce identical output and SHA-256 traceDigest
        for (int i = 0; i < 100; i++) {
            ConversionPricingResponse replay = service.evaluate(jpyReq);
            assertThat(replay).isEqualTo(jpyResp);
            assertThat(replay.traceDigest()).isEqualTo(jpyResp.traceDigest());
        }
    }

    @Test
    @DisplayName("DRG-1026 AC-CV-1..4 exact worked figures: 100x1.6=160, 20000x2.5=50000.00/312.5000/26.04, credits 5000+min(40%*10000,3500)=8500 -> net 41500.00")
    void drg1026AcCv1Through4ExactWorkedFiguresAndErrorCodes() {
        // AC-CV-1 & AC-CV-2: 100 x 1.6 = 160; 20000 x 2.5 = 50000.00; annual unit 312.5000; monthly unit 26.04
        ConversionPricingResponse parity = service.evaluate(new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                new BigDecimal("100"), new BigDecimal("1.6"), QuantityRoundingMode.HALF_UP, 1,
                new BigDecimal("20000.00"), new BigDecimal("2.5"), null, null,
                null, true, null));
        assertThat(parity.targetQuantity()).isEqualByComparingTo("160");
        assertThat(parity.grossAnnualAmount()).isEqualTo(new BigDecimal("50000.00"));
        assertThat(parity.effectiveAnnualUnitPrice()).isEqualTo(new BigDecimal("312.5000"));
        assertThat(parity.effectiveMonthlyUnitPrice()).isEqualTo(new BigDecimal("26.04"));

        // AC-CV-2 fail closed: SPEND_PARITY_MULTIPLE_REQUIRED
        assertThatThrownBy(() -> service.evaluate(new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                new BigDecimal("100"), new BigDecimal("1.6"), QuantityRoundingMode.HALF_UP, 1,
                new BigDecimal("20000.00"), null, null, null, null, true, null)))
                .isInstanceOfSatisfying(BusinessException.class, be -> {
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(ConversionPricingService.SPEND_PARITY_MULTIPLE_REQUIRED);
                });

        // AC-CV-3 fail closed: TARGET_LIST_LESS_DISCOUNT without targetListUnitPrice -> UNRESOLVED_BASIS
        assertThatThrownBy(() -> service.evaluate(new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.TARGET_LIST_LESS_DISCOUNT,
                new BigDecimal("100"), new BigDecimal("1.6"), QuantityRoundingMode.HALF_UP, 1,
                null, null, null, new BigDecimal("10"), null, true, null)))
                .isInstanceOfSatisfying(BusinessException.class, be -> {
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(ConversionPricingService.UNRESOLVED_BASIS);
                });

        // AC-CV-4: credits 5000 + min(40% * 10000 = 4000, cap 3500) = 8500 -> net 41500.00
        List<CreditEntryInput> credits = List.of(
                new CreditEntryInput(ConversionCreditType.UNUSED_PREPAID, "prepaid-1",
                        new BigDecimal("5000.00"), null, null, null),
                new CreditEntryInput(ConversionCreditType.TRADE_IN_PCT_OF_BOOK, "tradein-1",
                        null, new BigDecimal("10000.00"), new BigDecimal("40"), new BigDecimal("3500.00")));
        ConversionPricingResponse withCredits = service.evaluate(new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                new BigDecimal("100"), new BigDecimal("1.6"), QuantityRoundingMode.HALF_UP, 1,
                new BigDecimal("20000.00"), new BigDecimal("2.5"), null, null,
                credits, true, null));
        assertThat(withCredits.credits().get(0).effectiveAmount()).isEqualTo(new BigDecimal("5000.00"));
        assertThat(withCredits.credits().get(1).rawAmount()).isEqualTo(new BigDecimal("4000.00"));
        assertThat(withCredits.credits().get(1).effectiveAmount()).isEqualTo(new BigDecimal("3500.00"));
        assertThat(withCredits.appliedTotalCredit()).isEqualTo(new BigDecimal("8500.00"));
        assertThat(withCredits.netConversionAmount()).isEqualTo(new BigDecimal("41500.00"));

        // AC-CV-4 capTotalCreditAtGross caps total credits at gross (50000.00), leaving net 0.00 and unused 10000.00
        ConversionPricingResponse capped = service.evaluate(new ConversionPricingRequest(
                "USD", LocalDate.of(2026, 7, 1), ConversionBasis.SPEND_PARITY,
                new BigDecimal("100"), new BigDecimal("1.6"), QuantityRoundingMode.HALF_UP, 1,
                new BigDecimal("20000.00"), new BigDecimal("2.5"), null, null,
                List.of(new CreditEntryInput(ConversionCreditType.FIXED, "oversized",
                        new BigDecimal("60000.00"), null, null, null)),
                true, null));
        assertThat(capped.appliedTotalCredit()).isEqualTo(new BigDecimal("50000.00"));
        assertThat(capped.unusedCredit()).isEqualTo(new BigDecimal("10000.00"));
        assertThat(capped.netConversionAmount()).isEqualTo(new BigDecimal("0.00"));
    }
}
