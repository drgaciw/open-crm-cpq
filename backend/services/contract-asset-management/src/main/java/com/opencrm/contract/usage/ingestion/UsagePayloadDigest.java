package com.opencrm.contract.usage.ingestion;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Deterministic 64-hex SHA-256 payload digest for DRG-470 idempotent usage ingestion.
 *
 * <p>Covers canonical {@code (tenantId, subscriptionId, contractId, metricCode, normalizedQuantity,
 * windowStart, windowEnd, sourceSystem, sourceReference)} so identical retries replay cleanly while
 * mutated payloads reusing an idempotency key fail closed with {@code 409 IDEMPOTENCY_CONFLICT}.</p>
 */
public final class UsagePayloadDigest {

    public static final int QUANTITY_SCALE = 4;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    private UsagePayloadDigest() {
    }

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
        BigDecimal normalizedQuantity = quantity.setScale(QUANTITY_SCALE, ROUNDING);
        Instant start = windowStart.truncatedTo(ChronoUnit.MICROS);
        Instant end = windowEnd.truncatedTo(ChronoUnit.MICROS);

        String canonical = "v1"
                + '|' + tenantId
                + '|' + normalize(subscriptionId)
                + '|' + normalize(contractId)
                + '|' + normalize(metricCode)
                + '|' + normalizedQuantity.toPlainString()
                + '|' + start
                + '|' + end
                + '|' + normalize(sourceSystem)
                + '|' + normalize(sourceReference);

        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 MessageDigest unavailable", ex);
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }
}
