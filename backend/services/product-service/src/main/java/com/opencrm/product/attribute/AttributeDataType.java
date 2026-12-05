package com.opencrm.product.attribute;

public enum AttributeDataType {
    STRING,
    NUMBER,
    BOOLEAN,
    DATE,
    ENUM,
    /** An amount and its currency, written {@code <decimal> <ISO-4217 code>}, e.g. {@code 19.99 USD}. */
    MONEY
}
