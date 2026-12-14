package com.opencrm.pricing.contracted;

import com.opencrm.pricing.procedure.LineInputs;
import com.opencrm.pricing.procedure.LineInputs.Adjustment;
import com.opencrm.pricing.procedure.LineInputs.Guidance;
import com.opencrm.pricing.procedure.LineInputs.VolumeTier;
import com.opencrm.pricing.procedure.PriceElement;
import com.opencrm.pricing.procedure.ProcedureDefinition;
import com.opencrm.pricing.procedure.ProcedureStageType;
import com.opencrm.pricing.procedure.WaterfallExecution;
import com.opencrm.pricing.procedure.WaterfallExecutor;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static com.opencrm.pricing.procedure.ProcedureStageType.ADJUSTMENTS;
import static com.opencrm.pricing.procedure.ProcedureStageType.CONTRACTED_PRICE;
import static com.opencrm.pricing.procedure.ProcedureStageType.LIST_PRICE;
import static com.opencrm.pricing.procedure.ProcedureStageType.MARGIN_GUIDANCE;
import static com.opencrm.pricing.procedure.ProcedureStageType.TIER_VOLUME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
@DisplayName("DRG-436 contracted price in the procedure waterfall")
class ContractedLineInputsResolverTest {

    private static final String CUSTOMER = "ACC-1";
    private static final String PRODUCT = "SKU-1";
    private static final String CURRENCY = "USD";
    private static final LocalDate AS_OF = LocalDate.of(2026, 12, 2);

    @Mock
    private ContractedPriceLookup lookup;

    private final WaterfallExecutor executor = new WaterfallExecutor();

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    /** List 100, quantity 10, a 10% tier from 10 and 2 off per unit. */
    private static LineInputs base() {
        return new LineInputs(PRODUCT, 10, d("100"), null,
                List.of(new VolumeTier("t10", 10, d("0.10"))),
                List.of(new Adjustment("off", null, Adjustment.Kind.AMOUNT_DISCOUNT, d("2"), 0)),
                d("50"), new Guidance(d("0.20"), d("0.30"), d("0.50"), "2026-H2"));
    }

    private static ContractedPriceDto record(String unitPrice, String currency) {
        return new ContractedPriceDto("record-1", CUSTOMER, PRODUCT, currency, d(unitPrice),
                LocalDate.of(2026, 1, 1), null, "MSA-1", Instant.parse("2026-01-01T00:00:00Z"));
    }

    private void lookupReturns(ContractedPriceDto price) {
        when(lookup.find(CUSTOMER, PRODUCT, CURRENCY, AS_OF)).thenReturn(Optional.ofNullable(price));
    }

    private LineInputs resolve(LineInputs inputs) {
        return new ContractedLineInputsResolver(lookup).resolve(inputs, CUSTOMER, CURRENCY, AS_OF);
    }

    private WaterfallExecution run(LineInputs inputs, ProcedureStageType... stages) {
        return executor.execute(new ProcedureDefinition("standard", 1, List.of(stages)), inputs);
    }

    private static PriceElement contractedElement(WaterfallExecution execution) {
        return execution.elements().stream()
                .filter(element -> element.stage() == CONTRACTED_PRICE)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void contractedPriceReplacesListAndIsTraced() {
        lookupReturns(record("80", CURRENCY));
        LineInputs base = base();

        LineInputs resolved = resolve(base);
        WaterfallExecution result = run(resolved, LIST_PRICE, CONTRACTED_PRICE);

        verify(lookup).find(CUSTOMER, PRODUCT, CURRENCY, AS_OF);
        assertThat(resolved)
                .usingRecursiveComparison().ignoringFields("contractedUnitPrice").isEqualTo(base);
        assertThat(resolved.contractedUnitPrice()).isEqualByComparingTo("80");
        assertThat(result.netUnitPrice()).isEqualByComparingTo("80");
        assertThat(result.netLinePrice()).isEqualByComparingTo("800");
        assertThat(result.elements()).hasSize(2);
        PriceElement contracted = contractedElement(result);
        assertThat(contracted.description()).isEqualTo("Contracted price");
        assertThat(contracted.stepType()).isEqualTo(WaterfallStepType.BASE_PRICE);
        assertThat(contracted.amount()).isEqualByComparingTo("-20");
        assertThat(contracted.runningUnitPrice()).isEqualByComparingTo("80");
    }

    @Test
    void laterTierAndAdjustmentsStackOnTheContractedPrice() {
        lookupReturns(record("80", CURRENCY));

        WaterfallExecution result = run(resolve(base()), LIST_PRICE, CONTRACTED_PRICE, TIER_VOLUME, ADJUSTMENTS);

        // 100 list -> 80 contracted -> 72 tier -> 70 adjustment
        assertThat(result.netUnitPrice()).isEqualByComparingTo("70");
        assertThat(result.elements()).extracting(priceElement -> priceElement.stage())
                .containsExactly(LIST_PRICE, CONTRACTED_PRICE, TIER_VOLUME, ADJUSTMENTS);
    }

    @Test
    void contractedStageAfterTierAndAdjustmentsReplacesTheirResult() {
        lookupReturns(record("80", CURRENCY));

        WaterfallExecution result = run(resolve(base()), LIST_PRICE, TIER_VOLUME, ADJUSTMENTS, CONTRACTED_PRICE);

        assertThat(result.netUnitPrice()).isEqualByComparingTo("80");
        // replaces the 88 left by the earlier stages
        assertThat(contractedElement(result).amount()).isEqualByComparingTo("-8");
    }

    @Test
    void noRecordLeavesTheResultAsWithoutTheResolver() {
        lookupReturns(null);
        LineInputs base = base();

        LineInputs resolved = resolve(base);

        assertThat(resolved).isSameAs(base);
        assertThat(run(resolved, LIST_PRICE, CONTRACTED_PRICE, TIER_VOLUME, ADJUSTMENTS, MARGIN_GUIDANCE))
                .isEqualTo(run(base, LIST_PRICE, CONTRACTED_PRICE, TIER_VOLUME, ADJUSTMENTS, MARGIN_GUIDANCE));
    }

    @Test
    void contractedPriceAboveListStillApplies() {
        lookupReturns(record("120", CURRENCY));

        WaterfallExecution result = run(resolve(base()), LIST_PRICE, CONTRACTED_PRICE);

        assertThat(result.netUnitPrice()).isEqualByComparingTo("120");
        assertThat(contractedElement(result).amount()).isEqualByComparingTo("20");
    }

    @Test
    void procedureWithoutTheContractedStageIgnoresThePrice() {
        lookupReturns(record("80", CURRENCY));
        LineInputs base = base();

        WaterfallExecution result = run(resolve(base), LIST_PRICE, TIER_VOLUME, ADJUSTMENTS);

        assertThat(result.netUnitPrice()).isEqualByComparingTo("88");
        assertThat(result).isEqualTo(run(base, LIST_PRICE, TIER_VOLUME, ADJUSTMENTS));
    }

    @Test
    void rejectsARecordInAnotherCurrency() {
        lookupReturns(record("80", "EUR"));

        assertThatThrownBy(() -> resolve(base()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("record-1")
                .hasMessageContaining("EUR")
                .hasMessageContaining(CURRENCY);
    }
}
