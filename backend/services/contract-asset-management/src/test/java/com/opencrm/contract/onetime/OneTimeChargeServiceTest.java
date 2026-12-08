package com.opencrm.contract.onetime;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.ChargeType;
import com.opencrm.contract.onetime.OneTimeChargeDtos.BillingChargeFieldContractDto;
import com.opencrm.contract.onetime.OneTimeChargeDtos.ValidateOneTimeChargeRequest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for DRG-572 {@link OneTimeChargeLineValidator} and {@link OneTimeChargeService}.
 */
@Tag("unit")
class OneTimeChargeServiceTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");

    private final OneTimeChargeService service = new OneTimeChargeService(new OneTimeChargeLineValidator());

    @Test
    void validatesAddOneTimeRetroactiveChargeWithContractEffectiveFallbackAndReadOnlyContract() {
        BillingChargeFieldContractDto dto = service.validateAndProject(TENANT, new ValidateOneTimeChargeRequest(
                "ONE_TIME", ActionCode.ADD,
                LocalDate.of(2026, 6, 1), null,
                LocalDate.of(2026, 4, 1), LocalDate.of(2026, 5, 31),
                new BigDecimal("2"), new BigDecimal("500.00"), null,
                "USD", "TAX-SVC", "SKU-ONBOARD"));

        assertThat(dto.contractVersion()).isEqualTo("1.0");
        assertThat(dto.outboundDispatchEnabled()).isFalse();
        assertThat(dto.chargeType()).isEqualTo(ChargeType.ONE_TIME);
        assertThat(dto.actionCode()).isEqualTo(ActionCode.ADD);
        assertThat(dto.effectiveDate()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(dto.servicePeriodStart()).isEqualTo(LocalDate.of(2026, 4, 1));
        assertThat(dto.servicePeriodEnd()).isEqualTo(LocalDate.of(2026, 5, 31));
        assertThat(dto.netAmount()).isEqualByComparingTo("1000.0000");
        assertThat(dto.retroactiveServicePeriod()).isTrue();
    }

    @Test
    void rejectsClosedChargeTypeViolationsUnpairedOrReversedServicePeriodEarlyRecurringAndNegativeOneTime() {
        // 1. Unknown / CREDIT charge type -> 422 INVALID_CHARGE_TYPE
        assertThatThrownBy(() -> service.validateAndProject(TENANT, new ValidateOneTimeChargeRequest(
                "CREDIT", ActionCode.ADD, LocalDate.of(2026, 6, 1), null, null, null,
                BigDecimal.ONE, BigDecimal.TEN, null, "USD", null, "SKU-1")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(OneTimeChargeLineValidator.INVALID_CHARGE_TYPE);
                });

        // 2. Unpaired service period -> 422 INVALID_SERVICE_PERIOD
        assertThatThrownBy(() -> service.validateAndProject(TENANT, new ValidateOneTimeChargeRequest(
                "ONE_TIME", ActionCode.ADD, LocalDate.of(2026, 6, 1), null,
                LocalDate.of(2026, 5, 1), null,
                BigDecimal.ONE, BigDecimal.TEN, null, "USD", null, "SKU-1")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(OneTimeChargeLineValidator.INVALID_SERVICE_PERIOD));

        // 3. Reversed service period (end < start) -> 422 INVALID_SERVICE_PERIOD
        assertThatThrownBy(() -> service.validateAndProject(TENANT, new ValidateOneTimeChargeRequest(
                "ONE_TIME", ActionCode.ADD, LocalDate.of(2026, 6, 1), null,
                LocalDate.of(2026, 5, 31), LocalDate.of(2026, 5, 1),
                BigDecimal.ONE, BigDecimal.TEN, null, "USD", null, "SKU-1")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(OneTimeChargeLineValidator.INVALID_SERVICE_PERIOD));

        // 4. Early service period on RECURRING/USAGE -> 422 EARLY_SERVICE_PERIOD_ONLY_FOR_ONE_TIME
        assertThatThrownBy(() -> service.validateAndProject(TENANT, new ValidateOneTimeChargeRequest(
                "RECURRING", ActionCode.ADD, LocalDate.of(2026, 6, 1), null,
                LocalDate.of(2026, 4, 1), LocalDate.of(2026, 5, 31),
                BigDecimal.ONE, BigDecimal.TEN, null, "USD", null, "SKU-1")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(OneTimeChargeLineValidator.EARLY_SERVICE_PERIOD_ONLY_FOR_ONE_TIME));

        // 5. Negative ONE_TIME charge / credit-line behavior -> 422 NEGATIVE_ONE_TIME_FORBIDDEN
        assertThatThrownBy(() -> service.validateAndProject(TENANT, new ValidateOneTimeChargeRequest(
                "ONE_TIME", ActionCode.ADD, LocalDate.of(2026, 6, 1), null, null, null,
                BigDecimal.ONE, new BigDecimal("-100.00"), null, "USD", null, "SKU-1")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(OneTimeChargeLineValidator.NEGATIVE_ONE_TIME_FORBIDDEN));
    }

    @Test
    void strictlyZeroOutboundBillingOutboxKafkaOrSagaDependencies() {
        for (Field field : OneTimeChargeService.class.getDeclaredFields()) {
            String typeName = field.getType().getName();
            assertThat(typeName).doesNotContain("Outbox").doesNotContain("Kafka").doesNotContain("Saga");
        }
    }
}
