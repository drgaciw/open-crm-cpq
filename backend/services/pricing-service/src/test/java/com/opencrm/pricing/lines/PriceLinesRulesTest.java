package com.opencrm.pricing.lines;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.ramp.PricedPeriod;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingWaterfallStep;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-433 PriceLines rules")
class PriceLinesRulesTest {

    private static PriceLinesRequest request(String hash, String currency, LocalDate date) {
        return new PriceLinesRequest(hash, "CUST", currency, 12, date, null, "NA", null, null,
                List.of(new PriceLinesRequest.Line("P1", 2, null, null, null)));
    }

    private static final PriceLinesRequest VALID = request("0".repeat(64), "USD", LocalDate.of(2026, 1, 1));

    @Test
    void theWholeContextIsRequiredAndTheHashMustBeSha256Hex() {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        assertThat(validator.validate(VALID)).isEmpty();
        assertThat(validator.validate(request("ABC", "USD", LocalDate.of(2026, 1, 1)))).hasSize(1);
        assertThat(validator.validate(new PriceLinesRequest(null, " ", null, null, null, null, null, null, null,
                List.of(new PriceLinesRequest.Line(null, 0, null, null, null)))))
                .extracting(violation -> violation.getPropertyPath().toString())
                .contains("configurationHash", "customerExternalId", "currency", "durationInMonths", "pricingDate",
                        "lines[0].productExternalId", "lines[0].quantity");
    }

    @Test
    void aFlatLineShowsDiscountSurchargeAndAnyOtherRuleChange() {
        PricingLineResult line = PricingLineResult.builder().productExternalId("P1").quantity(2)
                .listPrice(new BigDecimal("100")).discountAmount(new BigDecimal("30"))
                .surchargeAmount(new BigDecimal("5")).finalPrice(new BigDecimal("160")).build();

        List<PricingWaterfallStep> steps = LineWaterfall.steps(3, line, List.of());

        assertThat(steps).extracting(PricingWaterfallStep::getStepType).containsExactly(
                WaterfallStepType.LIST_PRICE, WaterfallStepType.DISCOUNT, WaterfallStepType.SURCHARGE,
                WaterfallStepType.DISCOUNT, WaterfallStepType.NET_PRICE);
        assertThat(steps).extracting(step -> step.getAmount().toPlainString())
                .containsExactly("200", "-30", "5", "-15", "160");
    }

    @Test
    void aRampLineKeepsItsOwnRecordedPeriodSteps() {
        PricingLineResult line = PricingLineResult.builder().productExternalId("P1").quantity(1)
                .pricedPeriods(List.of(PricedPeriod.builder().sequence(1).build())).build();
        PricingWaterfallStep mine = PricingWaterfallStep.builder()
                .stepType(WaterfallStepType.PERIOD_SELECTION).lineIndex(1).build();
        PricingWaterfallStep other = PricingWaterfallStep.builder()
                .stepType(WaterfallStepType.PERIOD_SELECTION).lineIndex(0).build();
        PricingWaterfallStep total = PricingWaterfallStep.builder().stepType(WaterfallStepType.NET_PRICE).build();

        assertThat(LineWaterfall.steps(1, line, List.of(other, mine, total))).containsExactly(mine);
    }

    @Test
    void aListPriceInAnotherCurrencyIsRefused() {
        PriceBookResolutionClient priceBook = mock(PriceBookResolutionClient.class);
        PricingProductRepository products = mock(PricingProductRepository.class);
        PriceLinesCurrencyCheck check = new PriceLinesCurrencyCheck(priceBook, products);
        when(priceBook.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookCurrency("EUR").entries(Map.of("P1", ProductEntryResolveDto.builder()
                        .entryMatched(true).listPrice(BigDecimal.TEN).build())).build());

        assertThatThrownBy(() -> check.requireSameCurrency("EU", List.of("P1"), "USD"))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("PRICE_LINES_CURRENCY_MISMATCH"));
        assertThatCode(() -> check.requireSameCurrency("EU", List.of("P1"), "EUR")).doesNotThrowAnyException();

        // no price book entry: the catalog product's currency applies
        when(priceBook.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder().build());
        when(products.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(
                PricingProduct.builder().externalId("P1").currency("GBP").build()));
        assertThatThrownBy(() -> check.requireSameCurrency("EU", List.of("P1"), "USD"))
                .hasMessageContaining("GBP");
    }

    @Test
    void serializationConflictsAreRetriedThenReported() {
        PriceLinesTransaction transaction = mock(PriceLinesTransaction.class);
        PriceLinesService service = new PriceLinesService(mock(PriceLinesCurrencyCheck.class), transaction);
        PriceLinesResponse response = mock(PriceLinesResponse.class);
        when(transaction.price(VALID)).thenThrow(new CannotAcquireLockException("conflict")).thenReturn(response);
        assertThat(service.priceLines(VALID)).isSameAs(response);
        verify(transaction, times(2)).price(VALID);

        PriceLinesTransaction always = mock(PriceLinesTransaction.class);
        when(always.price(VALID)).thenThrow(new CannotAcquireLockException("conflict"));
        assertThatThrownBy(() -> new PriceLinesService(mock(PriceLinesCurrencyCheck.class), always).priceLines(VALID))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo("PRICE_LINES_CONFLICT"));
        verify(always, times(PriceLinesService.ATTEMPTS)).price(VALID);
    }

    @Test
    void aCurrencyMismatchPricesNothing() {
        PriceLinesCurrencyCheck check = mock(PriceLinesCurrencyCheck.class);
        PriceLinesTransaction transaction = mock(PriceLinesTransaction.class);
        org.mockito.Mockito.doThrow(new BusinessException("no", "PRICE_LINES_CURRENCY_MISMATCH"))
                .when(check).requireSameCurrency(any(), any(), any());

        assertThatThrownBy(() -> new PriceLinesService(check, transaction).priceLines(VALID))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(transaction);
    }
}
