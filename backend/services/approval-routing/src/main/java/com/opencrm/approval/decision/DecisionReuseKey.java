package com.opencrm.approval.decision;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

/**
 * DRG-310 (A3.1): strict canonical reuse scope for decision records.
 *
 * <p>Every dimension participates in the length-prefixed SHA-256 digest:
 * {@code (tenantId, authorizedScope, subjectId, quoteVersion, intent, effectiveAt, featureHash,
 * rubricDigest, evaluatorVersion, calibrationVersion)}. Changing any single field (e.g., rubric version,
 * subject, or tenant) produces a distinct digest and guarantees ZERO cross-subject, cross-rubric,
 * or cross-tenant reuse.
 */
public record DecisionReuseKey(
        String tenantId,
        String authorizedScope,
        String subjectId,
        String quoteVersion,
        String intent,
        Instant effectiveAt,
        String featureHash,
        String rubricDigest,
        String evaluatorVersion,
        String calibrationVersion) {

    private static final String SCHEMA_TAG = "decision-reuse-scope-v1";

    public boolean isComplete() {
        return hasText(tenantId)
                && hasText(authorizedScope)
                && hasText(subjectId)
                && hasText(quoteVersion)
                && hasText(intent)
                && effectiveAt != null
                && hasText(featureHash)
                && hasText(rubricDigest)
                && hasText(evaluatorVersion)
                && hasText(calibrationVersion);
    }

    public String canonicalDigest() {
        StringBuilder sb = new StringBuilder(256);
        appendField(sb, "schema", SCHEMA_TAG);
        appendField(sb, "tenantId", normalize(tenantId));
        appendField(sb, "authorizedScope", normalize(authorizedScope));
        appendField(sb, "subjectId", normalize(subjectId));
        appendField(sb, "quoteVersion", normalize(quoteVersion));
        appendField(sb, "intent", normalize(intent));
        appendField(sb, "effectiveAt", effectiveAt == null ? null : effectiveAt.toString());
        appendField(sb, "featureHash", normalize(featureHash));
        appendField(sb, "rubricDigest", normalize(rubricDigest));
        appendField(sb, "evaluatorVersion", normalize(evaluatorVersion));
        appendField(sb, "calibrationVersion", normalize(calibrationVersion));
        return sha256Hex(sb.toString());
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String normalize(String value) {
        return value == null ? null : value.trim();
    }

    private static void appendField(StringBuilder out, String key, String value) {
        out.append(key.length()).append(':').append(key).append('=');
        if (value == null) {
            out.append("null;");
        } else {
            out.append(value.length()).append(':').append(value).append(';');
        }
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 MessageDigest unavailable", ex);
        }
    }
}
