package com.opencrm.contract.acl;

public class ErpRateLimitException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = -1689520381537821609L;

    public ErpRateLimitException(String message) {
        super(message);
    }
}
