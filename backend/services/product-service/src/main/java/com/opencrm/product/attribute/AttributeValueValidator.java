package com.opencrm.product.attribute;

import com.opencrm.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Currency;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

/**
 * Validates product attribute values against enum and regex rules at write time.
 */
@Component
public class AttributeValueValidator {

    /** At most 15 integer and 4 fraction digits (the DECIMAL(19,4) shape), a space, a currency code. */
    private static final Pattern MONEY = Pattern.compile("-?\\d{1,15}(?:\\.\\d{1,4})? ([A-Z]{3})");

    private static final Set<String> CURRENCY_CODES = Currency.getAvailableCurrencies().stream()
            .map(item -> item.getCurrencyCode())
            .collect(Collectors.toUnmodifiableSet());

    public void validate(ProductAttribute attribute, String value) {
        if (value == null || value.isBlank()) {
            if (attribute.isRequired()) {
                throw new BusinessException(
                        "Attribute '" + attribute.getName() + "' is required",
                        "ATTRIBUTE_VALUE_REQUIRED"
                );
            }
            return;
        }

        if (attribute.getDataType() == AttributeDataType.ENUM) {
            validateEnumValue(attribute, value);
        } else if (attribute.getDataType() == AttributeDataType.MONEY) {
            validateMoneyValue(attribute, value);
        }

        if (attribute.getValidationRegex() != null && !attribute.getValidationRegex().isBlank()) {
            validateRegex(attribute, value);
        }
    }

    private void validateEnumValue(ProductAttribute attribute, String value) {
        if (attribute.getEnumValues() == null || attribute.getEnumValues().isBlank()) {
            throw new BusinessException(
                    "Enum attribute '" + attribute.getName() + "' has no allowed values configured",
                    "ATTRIBUTE_ENUM_NOT_CONFIGURED"
            );
        }
        Set<String> allowed = Arrays.stream(attribute.getEnumValues().split(","))
                .map(text -> text.trim())
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
        if (!allowed.contains(value)) {
            throw new BusinessException(
                    "Value '" + value + "' is not allowed for attribute '" + attribute.getName() + "'",
                    "ATTRIBUTE_ENUM_VALUE_INVALID"
            );
        }
    }

    private void validateMoneyValue(ProductAttribute attribute, String value) {
        Matcher money = MONEY.matcher(value);
        if (!money.matches() || !CURRENCY_CODES.contains(money.group(1))) {
            throw new BusinessException(
                    "Value for money attribute '" + attribute.getName()
                            + "' must be an amount and an ISO-4217 currency code, e.g. '19.99 USD'",
                    "ATTRIBUTE_MONEY_VALUE_INVALID"
            );
        }
    }

    private void validateRegex(ProductAttribute attribute, String value) {
        try {
            if (!Pattern.matches(attribute.getValidationRegex(), value)) {
                throw new BusinessException(
                        "Value does not match validation pattern for attribute '" + attribute.getName() + "'",
                        "ATTRIBUTE_VALUE_PATTERN_INVALID"
                );
            }
        } catch (PatternSyntaxException ex) {
            throw new BusinessException(
                    "Invalid validation regex configured for attribute '" + attribute.getName() + "'",
                    "ATTRIBUTE_VALIDATION_REGEX_INVALID"
            );
        }
    }
}
