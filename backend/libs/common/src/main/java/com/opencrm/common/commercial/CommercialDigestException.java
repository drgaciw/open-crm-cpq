package com.opencrm.common.commercial;

/** A commercial projection cannot be canonicalized under CAM-COMMERCIAL-1. */
public class CommercialDigestException extends IllegalArgumentException {
    @java.io.Serial
    private static final long serialVersionUID = 2514461518756888528L;

    public CommercialDigestException(String message) {
        super(message);
    }
}
