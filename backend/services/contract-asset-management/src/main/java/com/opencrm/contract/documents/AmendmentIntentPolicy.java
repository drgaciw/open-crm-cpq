package com.opencrm.contract.documents;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.AmendmentIntent;
import com.opencrm.contract.domain.documents.PolicySlot;
import org.springframework.http.HttpStatus;

import java.util.Locale;
import java.util.Optional;

/**
 * DRG-548 / DEC-018 canonical 9-intent validation and code-only {@link PolicySlot} mapping (Adopted E3,
 * zero SQL policy table).
 *
 * <p>Canonical 9 intents: {@code RENEW}, {@code AMEND}, {@code CANCEL}, {@code SUSPEND}, {@code RESUME},
 * {@code TRANSFER}, {@code CONVERT}, {@code TRUE_UP}, {@code RESTRUCTURE}. Non-canonical legacy tokens
 * such as {@code EXTEND}, {@code EXPAND}, {@code EXTENSION}, or {@code EXPANSION} fail closed with HTTP 400
 * {@value #INVALID_AMENDMENT_INTENT}.</p>
 */
public final class AmendmentIntentPolicy {

    public static final String INVALID_AMENDMENT_INTENT = "INVALID_AMENDMENT_INTENT";

    private AmendmentIntentPolicy() {
    }

    /**
     * Parses a canonical {@link AmendmentIntent} token on copy-on-create. Null or blank defaults to
     * {@link AmendmentIntent#AMEND} for backward compatibility with callers that omit {@code intent}.
     */
    public static AmendmentIntent parseCanonical(String raw) {
        if (raw == null || raw.isBlank()) {
            return AmendmentIntent.AMEND;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        try {
            return AmendmentIntent.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(
                    "Invalid or non-canonical amendment intent: " + raw.trim(),
                    HttpStatus.BAD_REQUEST,
                    INVALID_AMENDMENT_INTENT);
        }
    }

    /**
     * Code-only default {@link PolicySlot} mapping per Adopted E3 (zero SQL policy table).
     */
    public static Optional<PolicySlot> defaultPolicySlot(AmendmentIntent intent) {
        if (intent == null) {
            return Optional.empty();
        }
        return switch (intent) {
            case AMEND -> Optional.of(PolicySlot.AMENDMENT);
            case RENEW -> Optional.of(PolicySlot.RENEWAL);
            case CANCEL, SUSPEND, RESUME, TRANSFER, CONVERT, TRUE_UP, RESTRUCTURE -> Optional.empty();
        };
    }
}
