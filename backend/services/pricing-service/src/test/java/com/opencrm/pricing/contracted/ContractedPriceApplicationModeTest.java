package com.opencrm.pricing.contracted;

import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.procedure.LineInputs;
import com.opencrm.pricing.procedure.LineInputs.Adjustment;
import com.opencrm.pricing.procedure.LineInputs.Guidance;
import com.opencrm.pricing.procedure.LineInputs.VolumeTier;
import com.opencrm.pricing.procedure.MarginFacts.BandPosition;
import com.opencrm.pricing.procedure.PriceElement;
import com.opencrm.pricing.procedure.ProcedureDefinition;
import com.opencrm.pricing.procedure.ProcedureStageType;
import com.opencrm.pricing.procedure.WaterfallExecution;
import com.opencrm.pricing.procedure.WaterfallExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static com.opencrm.pricing.procedure.ProcedureStageType.ADJUSTMENTS;
import static com.opencrm.pricing.procedure.ProcedureStageType.CONTRACTED_PRICE;
import static com.opencrm.pricing.procedure.ProcedureStageType.LIST_PRICE;
import static com.opencrm.pricing.procedure.ProcedureStageType.MARGIN_GUIDANCE;
import static com.opencrm.pricing.procedure.ProcedureStageType.TIER_VOLUME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-1027 (A1, T01..T03): Contracted price FINAL vs explicit BASE application modes")
class ContractedPriceApplicationModeTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
    private static final LocalDate AS_OF = LocalDate.of(2026, 12, 12);
    private static final List<ProcedureStageType> FULL_STAGES =
            List.of(LIST_PRICE, CONTRACTED_PRICE, TIER_VOLUME, ADJUSTMENTS, MARGIN_GUIDANCE);

    private final WaterfallExecutor executor = new WaterfallExecutor();

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    @Test
    @DisplayName("T01: FINAL contracted price ($80 vs $100 list, qty=120, 8% tier) yields $80.000000 ($9,600.00), suppresses tier/discounts, still evaluates margin")
    void t01FinalContractedPriceSuppressesTierAndDiscountsWhileEvaluatingMargin() {
        ContractedPriceLookup lookup = mock(ContractedPriceLookup.class);
        when(lookup.find("ACC-1", "SKU-1", "USD", AS_OF)).thenReturn(Optional.of(new ContractedPriceDto(
                "cp-final-1", "ACC-1", "SKU-1", "USD", d("80.000000"),
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), "MSA-1", NOW,
                ContractedPriceApplicationMode.FINAL, List.of())));

        LineInputs base = new LineInputs(
                "SKU-1", 120, d("100.00"), null,
                List.of(new VolumeTier("tier-100", 100, d("0.08"))),
                List.of(new Adjustment("seller-disc", "Seller 10%", Adjustment.Kind.PERCENT_DISCOUNT, d("0.10"), 10)),
                d("55.00"),
                new Guidance(d("0.25"), d("0.35"), d("0.50"), "2026-H2"));

        LineInputs resolved = new ContractedLineInputsResolver(lookup).resolve(base, "ACC-1", "USD", AS_OF);
        WaterfallExecution result = executor.execute(new ProcedureDefinition("standard", 1, FULL_STAGES), resolved);

        assertThat(resolved.contractedApplicationMode()).isEqualTo(ContractedPriceApplicationMode.FINAL);
        assertThat(result.netUnitPrice()).isEqualTo(d("80.000000"));
        assertThat(result.netLinePrice()).isEqualByComparingTo("9600.00");
        assertThat(result.elements()).extracting(PriceElement::stage)
                .containsExactly(LIST_PRICE, CONTRACTED_PRICE);
        // Margin guidance still evaluates against $80 unit price / $55 cost -> (80-55)/80 = 0.3125 BELOW_TARGET
        assertThat(result.margin()).isNotNull();
        assertThat(result.margin().marginPct()).isEqualTo(d("0.3125"));
        assertThat(result.margin().position()).isEqualTo(BandPosition.BELOW_TARGET);
    }

    @Test
    @DisplayName("T02: explicit BASE contracted price permitting TIER_VOLUME yields $73.600000 ($8,832.00) with TIER_VOLUME element and suppresses non-enumerated discounts")
    void t02ExplicitBasePermitsOnlyEnumeratedAdjustments() {
        ContractedPriceLookup lookup = mock(ContractedPriceLookup.class);
        when(lookup.find("ACC-1", "SKU-1", "USD", AS_OF)).thenReturn(Optional.of(new ContractedPriceDto(
                "cp-base-1", "ACC-1", "SKU-1", "USD", d("80.000000"),
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), "MSA-2", NOW,
                ContractedPriceApplicationMode.BASE, List.of("TIER_VOLUME"))));

        LineInputs base = new LineInputs(
                "SKU-1", 120, d("100.00"), null,
                List.of(new VolumeTier("tier-100", 100, d("0.08"))),
                List.of(new Adjustment("unapproved-disc", "Unapproved", Adjustment.Kind.PERCENT_DISCOUNT, d("0.05"), 10)),
                d("55.00"),
                new Guidance(d("0.25"), d("0.35"), d("0.50"), "2026-H2"));

        LineInputs resolved = new ContractedLineInputsResolver(lookup).resolve(base, "ACC-1", "USD", AS_OF);
        WaterfallExecution result = executor.execute(new ProcedureDefinition("standard", 1, FULL_STAGES), resolved);

        assertThat(resolved.contractedApplicationMode()).isEqualTo(ContractedPriceApplicationMode.BASE);
        assertThat(result.netUnitPrice()).isEqualTo(d("73.600000"));
        assertThat(result.netLinePrice()).isEqualByComparingTo("8832.00");
        assertThat(result.elements()).extracting(PriceElement::stage)
                .containsExactly(LIST_PRICE, CONTRACTED_PRICE, TIER_VOLUME);
        // Margin at $73.60 / $55.00 -> (73.60 - 55.00) / 73.60 = 0.2527 BELOW_TARGET (>= 0.25 floor)
        assertThat(result.margin()).isNotNull();
        assertThat(result.margin().position()).isEqualTo(BandPosition.BELOW_TARGET);
    }

    @Test
    @DisplayName("T03: rule attempting to reset a FINAL contracted price back to list is rejected fail-closed")
    void t03RejectsRuleResettingFinalContractedPriceBackToList() {
        LineInputs inputs = new LineInputs(
                "SKU-1", 120, d("100.00"), d("80.00"),
                List.of(),
                List.of(new Adjustment("reset-list", "Reset to list", Adjustment.Kind.RESET_TO_LIST, BigDecimal.ZERO, 100)),
                d("55.00"),
                new Guidance(d("0.25"), d("0.35"), d("0.50"), "2026-H2"),
                ContractedPriceApplicationMode.FINAL,
                List.of());

        assertThatThrownBy(() -> executor.execute(new ProcedureDefinition("standard", 1, FULL_STAGES), inputs))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("CONTRACTED_PRICE_FINAL_RESET_FORBIDDEN");
                });
    }

    @Test
    @DisplayName("ContractedPriceService defaults to FINAL, persists BASE allowedAdjustments, and rejects FINAL with allowedAdjustments")
    void contractedPriceServiceDefaultsToFinalAndValidatesModes() {
        ContractedPriceRepository repo = mock(ContractedPriceRepository.class);
        CustomerRepository customers = mock(CustomerRepository.class);
        OutboxEventPublisher outbox = mock(OutboxEventPublisher.class);
        when(customers.findByExternalIdAndDeletedFalse("CUST-1")).thenReturn(Optional.of(mock(Customer.class)));
        when(repo.saveAndFlush(any())).thenAnswer(inv -> {
            ContractedPrice p = inv.getArgument(0);
            p.setUuid("cp-uuid-1");
            return p;
        });
        ContractedPriceService service = new ContractedPriceService(repo, customers, outbox, Clock.fixed(NOW, ZoneOffset.UTC));

        // Legacy 7-arg request defaults to FINAL
        ContractedPriceDto defaultFinal = service.record(new RecordContractedPriceRequest(
                "CUST-1", "SKU-1", "USD", d("80"), LocalDate.of(2026, 1, 1), null, "MSA-1"));
        assertThat(defaultFinal.applicationMode()).isEqualTo(ContractedPriceApplicationMode.FINAL);
        assertThat(defaultFinal.allowedAdjustments()).isEmpty();

        // Explicit BASE persists allowedAdjustments
        ContractedPriceDto baseDto = service.record(new RecordContractedPriceRequest(
                "CUST-1", "SKU-2", "USD", d("80"), LocalDate.of(2026, 1, 1), null, "MSA-2",
                ContractedPriceApplicationMode.BASE, List.of("TIER_VOLUME", "promo-a")));
        assertThat(baseDto.applicationMode()).isEqualTo(ContractedPriceApplicationMode.BASE);
        assertThat(baseDto.allowedAdjustments()).containsExactly("TIER_VOLUME", "promo-a");

        // FINAL with non-empty allowedAdjustments rejected fail-closed
        assertThatThrownBy(() -> service.record(new RecordContractedPriceRequest(
                "CUST-1", "SKU-3", "USD", d("80"), LocalDate.of(2026, 1, 1), null, "MSA-3",
                ContractedPriceApplicationMode.FINAL, List.of("TIER_VOLUME"))))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ContractedPriceService.INVALID_CODE));
    }
}
