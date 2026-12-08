package com.opencrm.quote.lifecycle;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.quote.QuoteContinuationRequest;
import org.springframework.http.HttpStatus;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * DRG-548 canonical 9-intent vocabulary, continuation-to-intent mapping, slice support allow-list,
 * and code-only {@code PolicySlot} mapping (Adopted E3; zero SQL policy table).
 */
public final class LifecycleIntentMapper {

    public enum CanonicalIntent {
        RENEW,
        AMEND,
        CANCEL,
        SUSPEND,
        RESUME,
        TRANSFER,
        CONVERT,
        TRUE_UP,
        RESTRUCTURE
    }

    public static final Set<String> CANONICAL_INTENTS = Set.of(
            "RENEW", "AMEND", "CANCEL", "SUSPEND", "RESUME",
            "TRANSFER", "CONVERT", "TRUE_UP", "RESTRUCTURE");

    public static final Set<String> SUPPORTED_IN_SLICE = Set.of("AMEND", "RENEW");

    private static final Map<String, String> DEFAULT_POLICY_SLOTS = Map.of(
            "AMEND", "AMENDMENT",
            "RENEW", "RENEWAL");

    private LifecycleIntentMapper() {
    }

    /**
     * Maps continuation operations into canonical lifecycle intents:
     * {@code AMENDMENT -> AMEND}, {@code EXPANSION -> AMEND},
     * {@code RENEWAL -> RENEW}, {@code EXTENSION -> RENEW}.
     * Never invents {@code EXTEND} or {@code EXPAND}.
     */
    public static String fromContinuationOperation(QuoteContinuationRequest.Operation operation) {
        if (operation == null) {
            throw unsupportedIntent("Continuation operation is required");
        }
        return switch (operation) {
            case AMENDMENT, EXPANSION -> CanonicalIntent.AMEND.name();
            case RENEWAL, EXTENSION -> CanonicalIntent.RENEW.name();
        };
    }

    /**
     * Normalizes and validates one of the exact 9 canonical intent tokens.
     * Rejects null, blank, unknown, and non-canonical legacy tokens ({@code EXTEND}, {@code EXPAND},
     * {@code EXTENSION}, {@code EXPANSION}).
     */
    public static String normalizeCanonical(String raw) {
        if (raw == null || raw.isBlank()) {
            throw unsupportedIntent("Lifecycle intent is required");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!CANONICAL_INTENTS.contains(normalized)) {
            throw unsupportedIntent("Lifecycle intent '" + raw + "' is not a canonical intent");
        }
        return normalized;
    }

    /**
     * Returns {@code true} only for intents enabled in the current slice ({@code AMEND} and {@code RENEW}).
     */
    public static boolean isSupportedInSlice(String canonicalIntent) {
        if (canonicalIntent == null || canonicalIntent.isBlank()) {
            return false;
        }
        return SUPPORTED_IN_SLICE.contains(canonicalIntent.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * Code-only default {@code policySlot} mapping per Adopted E3 (no SQL policy table):
     * {@code AMEND -> "AMENDMENT"}, {@code RENEW -> "RENEWAL"}, other 7 -> {@link Optional#empty()}.
     */
    public static Optional<String> defaultPolicySlot(String canonicalIntent) {
        if (canonicalIntent == null || canonicalIntent.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(DEFAULT_POLICY_SLOTS.get(canonicalIntent.trim().toUpperCase(Locale.ROOT)));
    }

    private static BusinessException unsupportedIntent(String message) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, "INTENT_NOT_SUPPORTED_IN_SLICE");
    }
}
