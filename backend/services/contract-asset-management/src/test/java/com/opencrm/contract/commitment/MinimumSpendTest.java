package com.opencrm.contract.commitment;

import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static com.opencrm.contract.commitment.MinimumSpend.*;
import static com.opencrm.contract.commitment.MinimumSpend.Treatment.*;
import static org.assertj.core.api.Assertions.*;

class MinimumSpendTest {
    static final LocalDate START = LocalDate.of(2026, 1, 1);
    static final LocalDate END = LocalDate.of(2026, 12, 31);
    static final Agreement TERMS = terms(Billing.ARREARS, Carry.CARRY, "USD");

    static Agreement terms(Billing billing, Carry carry, String currency) {
        return new Agreement("A", 4, START, END, currency, Rounding.USD_TIER_HALF_UP_V1,
                new BigDecimal("10000"), billing, carry, List.of("API"), List.of("SETUP"));
    }

    static Charge usage(String amount) {
        return new Charge("line", "API", "USAGE", START, "USD", "rates", 3, List.of(new BigDecimal(amount)));
    }

    static Credit credit(String id, int priority, int amount, LocalDate expiry, Treatment treatment) {
        return new Credit(id, priority, BigDecimal.valueOf(amount), expiry, treatment);
    }

    @Test
    void n4Ac1_annualArrearsAndPrepaidAreNotDoubleBilled() {
        var low = calculate(TERMS, List.of(usage("8700")), List.of());
        assertThat(low.due()).isEqualByComparingTo("1300.00");
        assertThat(calculate(TERMS, List.of(usage("11200")), List.of()).due()).isZero();
        var prepaid = calculate(terms(Billing.PREPAID, Carry.EXPIRE, "USD"), List.of(usage("8700")), List.of());
        assertThat(prepaid.remainingMinimum()).isEqualByComparingTo("1300");
        assertThat(prepaid.due()).isZero();
    }

    @Test
    void n4Ac2_priorityThenExpiryEligibleOnlyAndPaymentIsNotADiscount() {
        var lines = List.of(usage("80"),
                new Charge("setup", "API", "SETUP", START, "USD", "rates", 3, List.of(BigDecimal.TEN)),
                new Charge("other", "X", "USAGE", START, "USD", "rates", 3, List.of(BigDecimal.TEN)),
                new Charge("late", "API", "USAGE", END.plusDays(1), "USD", "rates", 3, List.of(BigDecimal.TEN)));
        var credits = List.of(credit("last", 2, 100, END.plusDays(2), PRICE_REDUCTION),
                credit("first", 1, 40, END.plusDays(3), PAYMENT),
                credit("expired", 0, 500, END.minusDays(1), PAYMENT), credit("second", 2, 30, END, PAYMENT));
        var result = calculate(TERMS, lines, credits);
        assertThat(result.drawdowns()).extracting(d -> d.credit().id()).containsExactly("expired", "first", "second", "last");
        assertThat(result.drawdowns().getFirst().used()).isZero();
        assertThat(result.payment()).isEqualByComparingTo("70");
        assertThat(result.priceReduction()).isEqualByComparingTo("10");
        assertThat(result.eligibleBilled()).isEqualByComparingTo("70");
        assertThat(result.due()).isEqualByComparingTo("9930");
        assertThat(result.carryForward()).singleElement().satisfies(c -> assertThat(c.amount()).isEqualByComparingTo("90"));
        assertThat(result.lines()).extracting(item -> item.reason()).containsExactlyInAnyOrder(
                Reason.ELIGIBLE, Reason.FEE, Reason.SKU, Reason.WINDOW);
        assertThat(calculate(TERMS, lines.reversed(), credits.reversed())).isEqualTo(result);
        assertThat(calculate(terms(Billing.ARREARS, Carry.EXPIRE, "USD"), lines, credits).carryForward()).isEmpty();
    }

    @Test
    void n4Ac2_sameSourceCannotBeBothPaymentAndPriceReduction() {
        var credits = List.of(credit("same", 1, 100, END, PAYMENT), credit("same", 2, 100, END, PRICE_REDUCTION));
        assertThatThrownBy(() -> calculate(TERMS, List.of(usage("500")), credits)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> calculate(TERMS, List.of(usage("5"), usage("6")), List.of()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void a6_signedTierReplayRejectsUnsupportedCurrencyAndMissingRateEvidence() {
        var half = new BigDecimal("0.005");
        var line = new Charge("c", "API", "USAGE", START, "USD", "rates", 3, List.of(half, half));
        var result = calculate(TERMS, List.of(line), List.of());
        assertThat(result.eligibleBilled()).isEqualByComparingTo("0.02");
        assertThat(half.add(half).setScale(2)).isEqualByComparingTo("0.01");
        for (String currency : List.of("JPY", "KWD")) {
            assertThatThrownBy(() -> calculate(terms(Billing.ARREARS, Carry.EXPIRE, currency), List.of(), List.of()))
                    .isInstanceOf(BusinessException.class);
            var foreign = new Charge("c", "API", "USAGE", START, currency, "rates", 3, List.of(
                    new BigDecimal(currency.equals("JPY") ? "3023.4875" : "12.3456")));
            assertThatThrownBy(() -> calculate(TERMS, List.of(foreign), List.of())).isInstanceOf(BusinessException.class);
        }
        var missing = new Charge("c", "API", "USAGE", START, "USD", null, 0, List.of());
        assertThatThrownBy(() -> calculate(TERMS, List.of(missing), List.of())).isInstanceOf(BusinessException.class);
    }
}
