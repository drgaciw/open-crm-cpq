package com.opencrm.contract.service;

/** The unique policy version was already inserted by another writer. */
public class RenewalPolicyVersionConflictException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = 7067601773074004014L;

    public RenewalPolicyVersionConflictException(String message) {
        super(message);
    }

    public RenewalPolicyVersionConflictException(Throwable cause) {
        super("renewal policy version conflict", cause);
    }
}
