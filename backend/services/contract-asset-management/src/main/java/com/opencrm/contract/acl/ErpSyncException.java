package com.opencrm.contract.acl;

public class ErpSyncException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = -6152999571735791425L;

    public ErpSyncException(String message) {
        super(message);
    }
    
    public ErpSyncException(String message, Throwable cause) {
        super(message, cause);
    }
}
