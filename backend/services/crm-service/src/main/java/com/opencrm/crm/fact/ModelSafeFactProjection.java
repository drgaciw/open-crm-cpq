package com.opencrm.crm.fact;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * DRG-512 (A4.2) PII-free model-facing fact projection.
 *
 * <p>Uses strictly opaque subject references ({@code contact:<id>} / {@code org:<id>}) and replaces any
 * raw contact identifier (email, phone, personal name, or sensitive ownership field value) with an opaque
 * SHA-256 digest ({@code val:<16-hex>}) so raw contact PII is NEVER exposed to downstream models.</p>
 */
public record ModelSafeFactProjection(
        Long factId,
        String subjectRef,
        String fieldKey,
        String opaqueValueDigest,
        BigDecimal score,
        FactBand band,
        FactStatus status,
        boolean sensitive,
        boolean contradicting,
        boolean stewardHold,
        List<EvidenceKind> evidenceKinds,
        int evidenceCount,
        Instant observedAt) {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE_PATTERN = Pattern.compile(
            "(?<![0-9A-Za-z:])(?:\\+\\d{1,3}[\\s.-]?)?(?:\\(\\d{2,4}\\)[\\s.-]?|\\d{3}[\\s.-])\\d{3,4}[\\s.-]\\d{4}(?![0-9A-Za-z])");
    private static final Set<String> DIRECT_PII_FIELDS = Set.of(
            "email", "phone", "mobile", "firstname", "lastname", "fullname", "name",
            "ownerid", "accountid", "organizationid", "parentorganizationid");

    public ModelSafeFactProjection {
        evidenceKinds = evidenceKinds == null ? List.of() : List.copyOf(evidenceKinds);
    }

    public static ModelSafeFactProjection from(CrmFact fact) {
        Objects.requireNonNull(fact, "fact is required");
        List<EvidenceKind> kinds = fact.getEvidence() == null
                ? List.of()
                : fact.getEvidence().stream().map(CrmFactEvidence::getKind).filter(Objects::nonNull).toList();
        return new ModelSafeFactProjection(
                fact.getId(),
                opaqueSubjectRef(fact.getSubjectType(), fact.getSubjectId()),
                fact.getFieldKey(),
                digestValue(fact.getFieldKey(), fact.getFactValue()),
                fact.getScore(),
                fact.getBand(),
                fact.getStatus(),
                fact.isSensitive(),
                fact.isContradicting(),
                fact.getStatus() == FactStatus.UNRESOLVED,
                kinds,
                kinds.size(),
                fact.getObservedAt());
    }

    public static ModelSafeFactProjection from(FactResponse response) {
        Objects.requireNonNull(response, "response is required");
        List<EvidenceKind> kinds = response.getEvidence() == null
                ? List.of()
                : response.getEvidence().stream().map(FactEvidenceResponse::getKind).filter(Objects::nonNull).toList();
        return new ModelSafeFactProjection(
                response.getId(),
                opaqueSubjectRef(response.getSubjectType(), response.getSubjectId()),
                response.getFieldKey(),
                digestValue(response.getFieldKey(), response.getValue()),
                response.getScore(),
                response.getBand(),
                response.getStatus(),
                response.isSensitive(),
                response.isContradicting(),
                response.isStewardHold() || response.getStatus() == FactStatus.UNRESOLVED,
                kinds,
                kinds.size(),
                response.getObservedAt());
    }

    public static boolean containsRawContactIdentifier(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        return EMAIL_PATTERN.matcher(text).find() || PHONE_PATTERN.matcher(text).find();
    }

    public static void requireNoRawContactIdentifiers(String payload) {
        if (containsRawContactIdentifier(payload)) {
            throw new IllegalArgumentException(
                    "Model-facing fact payload must not contain raw contact identifiers (email or phone)");
        }
    }

    private static String opaqueSubjectRef(FactSubjectType subjectType, String subjectId) {
        String prefix = subjectType == FactSubjectType.ORGANIZATION ? "org" : "contact";
        return prefix + ":" + (subjectId == null ? "unknown" : subjectId.trim());
    }

    private static String digestValue(String fieldKey, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String canonicalField = fieldKey == null ? "" : StandardFactFields.canonical(fieldKey);
        if (DIRECT_PII_FIELDS.contains(canonicalField) || containsRawContactIdentifier(value)) {
            return "val:" + sha256Hex(canonicalField + "|" + value.trim().toLowerCase(Locale.ROOT)).substring(0, 16);
        }
        return "val:" + sha256Hex(canonicalField + "|" + value.trim().toLowerCase(Locale.ROOT)).substring(0, 16);
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
