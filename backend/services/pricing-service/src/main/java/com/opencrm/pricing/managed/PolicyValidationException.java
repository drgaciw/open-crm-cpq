package com.opencrm.pricing.managed;

/**
 * A managed policy failed structural validation before any Drools text was executed.
 */
public class PolicyValidationException extends IllegalArgumentException {

    private final String code;

    public PolicyValidationException(String code, String message) {
        super(code + ": " + message);
        this.code = code;
    }

    public PolicyValidationException(String code, String message, Throwable cause) {
        super(code + ": " + message, cause);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
