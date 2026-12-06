package com.opencrm.contract.signature;

import com.opencrm.common.exception.ResourceNotFoundException;

/**
 * No signature envelope exists for the given id, or it is not visible to the caller (another tenant, or a row without
 * a tenant): both answer 404 so a caller cannot tell the two apart (DRG-959).
 */
public class SignatureEnvelopeNotFoundException extends ResourceNotFoundException {
    public SignatureEnvelopeNotFoundException(String envelopeUuid) {
        super("Signature envelope", envelopeUuid);
    }
}
