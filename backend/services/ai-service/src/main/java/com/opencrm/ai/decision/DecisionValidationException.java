package com.opencrm.ai.decision;

import com.opencrm.ai.decision.DecisionModels.ValidationError;
import org.springframework.http.HttpStatus;

import java.util.List;

/** Structured validation exception returning every field/question constraint violation without mutating state. */
public class DecisionValidationException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = -2776664658080640595L;

    private final HttpStatus status;
    private final String errorCode;
    private final List<ValidationError> errors;

    public DecisionValidationException(HttpStatus status, String errorCode, String message, List<ValidationError> errors) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
        this.errors = errors == null ? List.of() : List.copyOf(errors);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public List<ValidationError> getErrors() {
        return errors;
    }
}
