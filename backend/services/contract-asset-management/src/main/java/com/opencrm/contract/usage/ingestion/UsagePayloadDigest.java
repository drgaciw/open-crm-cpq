package com.opencrm.contract.usage.ingestion;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

/**
 * Deterministic 64-hex SHA-256 payload digest for DRG-470 / DRG-1019 idempotent usage ingestion.
 *
 * <p>Uses unambiguous UTF-8 byte-length-prefixed canonical encoding covering
 * {@code (tenantId, subscriptionId, contractId, metricCode, normalizedQuantity, normalizedUnitOfMeasure,
 * windowStart, windowEnd, sourceSystem, sourceReference, callerLateArrival)} so identical retries
 * replay cleanly across ingestion-time differences while mutated or delimiter-injected payloads reusing
 * an idempotency key fail closed with {@code 409 IDEMPOTENCY_CONFLICT}.</p>
 */
public final class UsagePayloadDigest {

    public static final int QUANTITY_SCALE = 4;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    private UsagePayloadDigest() {
    }

    /**
     * Backward-compatible overload defaulting {@code unitOfMeasure} to empty and {@code callerLateArrival}
     * to {@code false}.
     */
    public static String compute(
            UUID tenantId,
            String subscriptionId,
            String contractId,
            String metricCode,
            BigDecimal quantity,
            Instant windowStart,
            Instant windowEnd,
            String sourceSystem,
            String sourceReference) {
        return compute(tenantId, subscriptionId, contractId, metricCode, quantity,
                "", windowStart, windowEnd, sourceSystem, sourceReference, false);
    }

    public static String compute(
            UUID tenantId,
            String subscriptionId,
            String contractId,
            String metricCode,
            BigDecimal quantity,
            String unitOfMeasure,
            Instant windowStart,
            Instant windowEnd,
            String sourceSystem,
            String sourceReference,
            boolean callerLateArrival) {
        BigDecimal normalizedQuantity = quantity.setScale(QUANTITY_SCALE, ROUNDING);
        Instant start = windowStart.truncatedTo(ChronoUnit.MICROS);
        Instant end = windowEnd.truncatedTo(ChronoUnit.MICROS);

        StringBuilder canonical = new StringBuilder(192);
        appendField(canonical, "v2");
        appendField(canonical, tenantId == null ? "" : tenantId.toString());
        appendField(canonical, normalize(subscriptionId));
        appendField(canonical, normalize(contractId));
        appendField(canonical, normalize(metricCode));
        appendField(canonical, normalizedQuantity.toPlainString());
        appendField(canonical, normalizeUnit(unitOfMeasure));
        appendField(canonical, start.toString());
        appendField(canonical, end.toString());
        appendField(canonical, normalize(sourceSystem));
        appendField(canonical, normalize(sourceReference));
        appendField(canonical, Boolean.toString(callerLateArrival));

        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 MessageDigest unavailable", ex);
        }
    }

    /** Appends an unambiguous UTF-8 byte-length-prefixed field token {@code <byteLen>:<value>;}. */
    public static void appendField(StringBuilder target, String value) {
        String safe = value == null ? "" : value;
        int byteLen = safe.getBytes(StandardCharsets.UTF_8).length;
        target.append(byteLen).append(':').append(safe).append(';');
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    private static String normalizeUnit(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }
}
