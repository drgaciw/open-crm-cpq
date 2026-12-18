package com.opencrm.contract.signature;

/** The requested status transition is not valid from the envelope's current status (see {@link SignatureEnvelopeStatus}). */
public class InvalidSignatureTransitionException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = 866876479537025611L;

    public InvalidSignatureTransitionException(SignatureEnvelopeStatus from, SignatureEnvelopeStatus to) {
        super("Cannot transition signature envelope from " + from + " to " + to);
    }
}
