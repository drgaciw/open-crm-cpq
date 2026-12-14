package com.opencrm.jev.state;

/** A feature was offered that the use case schema does not allow, or its value is not a safe shape. */
public class FeatureNotAllowedException extends IllegalArgumentException {
    @java.io.Serial
    private static final long serialVersionUID = 1198199766760561175L;

    public FeatureNotAllowedException(String message) {
        super(message);
    }
}
