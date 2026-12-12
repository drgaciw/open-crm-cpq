package com.opencrm.crm.duplicate;

import com.opencrm.crm.contact.Contact;
import com.opencrm.crm.organization.Organization;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * DRG-517 (BC-12-16, A4.2) strictly minimized duplicate-pair feature projection for downstream advisory
 * model evaluation.
 *
 * <p>Exposes ONLY opaque entity references ({@code org:<id>} / {@code contact:<id>}), SHA-256 hashed
 * non-freemail domain tokens, boolean normalized match indicators, normalized match reason codes, and
 * ownership/human-data conflict flags. NEVER exposes raw emails, phone numbers, names, owner IDs, or
 * other direct contact PII identifiers.</p>
 */
public record MinimizedDuplicatePairFeatures(
        String sourceEntityRef,
        String candidateEntityRef,
        DuplicateCandidateType pairType,
        String hashedDomainToken,
        String hashedEmailDomainToken,
        boolean exactNormalizedEmailMatch,
        boolean exactNormalizedPhoneMatch,
        List<DuplicateMatchReason> matchReasons,
        boolean ownershipVerifiedConflict,
        boolean humanEnteredDataConflict) {

    public MinimizedDuplicatePairFeatures {
        matchReasons = matchReasons == null ? List.of() : List.copyOf(matchReasons);
    }

    public static MinimizedDuplicatePairFeatures forOrganizationPair(
            Organization source,
            Organization candidate,
            boolean humanEnteredDataConflict) {
        Objects.requireNonNull(source, "source organization is required");
        Objects.requireNonNull(candidate, "candidate organization is required");

        String sourceDomain = DuplicateCandidateService.effectiveDomain(source);
        String candidateDomain = DuplicateCandidateService.effectiveDomain(candidate);
        boolean domainMatch = sourceDomain != null
                && !FreeMailDomains.isFreeMail(sourceDomain)
                && sourceDomain.equals(candidateDomain);
        String hashedDomain = domainMatch ? "dom:" + sha256Hex(sourceDomain).substring(0, 24) : null;

        boolean phoneMatch = phonesMatch(source.getPhone(), candidate.getPhone());
        boolean ownershipConflict = distinctNonBlank(source.getOwnerId(), candidate.getOwnerId());

        List<DuplicateMatchReason> reasons = new ArrayList<>();
        if (domainMatch) {
            reasons.add(DuplicateMatchReason.DOMAIN);
        }

        return new MinimizedDuplicatePairFeatures(
                "org:" + source.getId(),
                "org:" + candidate.getId(),
                DuplicateCandidateType.ORGANIZATION,
                hashedDomain,
                null,
                false,
                phoneMatch,
                reasons,
                ownershipConflict,
                humanEnteredDataConflict);
    }

    public static MinimizedDuplicatePairFeatures forContactPair(
            Contact source,
            Contact candidate,
            boolean explicitOwnershipConflict,
            boolean humanEnteredDataConflict) {
        Objects.requireNonNull(source, "source contact is required");
        Objects.requireNonNull(candidate, "candidate contact is required");

        String sourceEmail = DomainNormalizer.normalizeEmail(source.getEmail());
        String candidateEmail = DomainNormalizer.normalizeEmail(candidate.getEmail());
        boolean emailMatch = sourceEmail != null && sourceEmail.equals(candidateEmail);

        String sourceEmailDomain = extractCorporateEmailDomain(sourceEmail);
        String candidateEmailDomain = extractCorporateEmailDomain(candidateEmail);
        String hashedEmailDomain = sourceEmailDomain != null && sourceEmailDomain.equals(candidateEmailDomain)
                ? "edom:" + sha256Hex(sourceEmailDomain).substring(0, 24)
                : null;

        boolean phoneMatch = phonesMatch(source.getPhone(), candidate.getPhone())
                || phonesMatch(source.getMobile(), candidate.getMobile());

        boolean sameOrg = source.getOrganization() != null
                && candidate.getOrganization() != null
                && source.getOrganization().getId() != null
                && source.getOrganization().getId().equals(candidate.getOrganization().getId());
        String sourceName = DomainNormalizer.normalizeName(source.getFirstName(), source.getLastName());
        String candidateName = DomainNormalizer.normalizeName(candidate.getFirstName(), candidate.getLastName());
        boolean nameSameOrg = sameOrg && sourceName != null && sourceName.equals(candidateName);

        boolean ownershipConflict = explicitOwnershipConflict
                || distinctNonBlank(source.getOwnerId(), candidate.getOwnerId());

        List<DuplicateMatchReason> reasons = new ArrayList<>();
        if (emailMatch) {
            reasons.add(DuplicateMatchReason.EMAIL);
        }
        if (nameSameOrg) {
            reasons.add(DuplicateMatchReason.NAME_SAME_ORG);
        }

        return new MinimizedDuplicatePairFeatures(
                "contact:" + source.getId(),
                "contact:" + candidate.getId(),
                DuplicateCandidateType.CONTACT,
                null,
                hashedEmailDomain,
                emailMatch,
                phoneMatch,
                reasons,
                ownershipConflict,
                humanEnteredDataConflict);
    }

    private static String extractCorporateEmailDomain(String normalizedEmail) {
        if (normalizedEmail == null) {
            return null;
        }
        int at = normalizedEmail.lastIndexOf('@');
        if (at < 0 || at == normalizedEmail.length() - 1) {
            return null;
        }
        String domain = normalizedEmail.substring(at + 1).trim().toLowerCase(Locale.ROOT);
        return domain.isBlank() || FreeMailDomains.isFreeMail(domain) ? null : domain;
    }

    private static boolean phonesMatch(String a, String b) {
        String digitsA = normalizePhoneDigits(a);
        String digitsB = normalizePhoneDigits(b);
        return digitsA != null && digitsA.equals(digitsB);
    }

    private static String normalizePhoneDigits(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String digits = raw.replaceAll("\\D", "");
        return digits.length() >= 7 ? digits : null;
    }

    private static boolean distinctNonBlank(String a, String b) {
        if (a == null || a.isBlank() || b == null || b.isBlank()) {
            return false;
        }
        return !a.trim().equalsIgnoreCase(b.trim());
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
