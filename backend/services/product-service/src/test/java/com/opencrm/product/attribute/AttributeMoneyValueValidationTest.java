package com.opencrm.product.attribute;

import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DRG-419 AC1: the money attribute type, written as {@code <decimal> <ISO-4217 code>}. */
@Tag("unit")
class AttributeMoneyValueValidationTest {

    private final AttributeValueValidator validator = new AttributeValueValidator();

    @ParameterizedTest(name = "{0} is a money value")
    @ValueSource(strings = {"19.99 USD", "0 EUR", "-5.5 GBP", "1000 JPY", "1.2345 KWD"})
    void acceptsAmountWithCurrency(String value) {
        assertThatCode(() -> validator.validate(money(), value)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0} is rejected")
    @ValueSource(strings = {
            "19.99", "USD", "19.99USD", "19.99 usd", "19.99 ABC", "USD 19.99",
            "1e5 USD", "19,99 USD", ".5 USD", "19.99999 USD", "1234567890123456 USD", "19.99  USD"
    })
    void rejectsMalformedMoney(String value) {
        assertThatThrownBy(() -> validator.validate(money(), value))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo("ATTRIBUTE_MONEY_VALUE_INVALID");
    }

    private static ProductAttribute money() {
        return ProductAttribute.builder().name("setupFee").dataType(AttributeDataType.MONEY).build();
    }
}
