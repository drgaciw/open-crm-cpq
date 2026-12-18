package com.opencrm.pricing.ssp;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.ssp.SspProperties.Entry;
import com.opencrm.pricing.ssp.SspProperties.Release;
import com.opencrm.pricing.ssp.SspRequest.Inputs;
import com.opencrm.pricing.ssp.SspRequest.Original;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

@Service
@ConditionalOnProperty(name = "opencrm.pricing.ssp.enabled", havingValue = "true")
class SspResolver {
    private final List<Release> approved;

    SspResolver(SspProperties properties) {
        approved = properties.releases().stream().filter(release -> release.financeApproved()).toList();
    }

    SspBasis resolve(String tenantId, SspRequest request) {
        if ((request.revision() == 0) != (request.original() == null)) {
            throw new BusinessException("Omit original for revision zero and supply it for later revisions",
                    HttpStatus.UNPROCESSABLE_CONTENT, "SSP_INVALID_REVISION");
        }
        String originalId = request.original() == null ? null : verifyOriginal(tenantId, request);
        SspBasis result = basis(tenantId, request.contractId(), request.revision(), request.currencyCode(),
                request.inputs(), originalId);
        if (request.expectedBasisId() != null && !result.basisId().equals(request.expectedBasisId())) {
            throw mismatch();
        }
        return result;
    }

    private String verifyOriginal(String tenantId, SspRequest request) {
        Original original = request.original();
        Release release = uniqueRelease(tenantId, original.inputs().version());
        if (original.currencyCode() != null) {
            // Verify revision zero in this tenant, contract and pinned original currency before classifying changes.
            String originalId = basis(tenantId, request.contractId(), 0, original.currencyCode(),
                    original.inputs(), null, release).basisId();
            if (!originalId.equals(original.basisId())) {
                throw mismatch();
            }
            if (!original.currencyCode().equals(request.currencyCode())) {
                throw currencyChange();
            }
            return originalId;
        }
        // Legacy request without original.currencyCode: check the requested currency first, then probe only
        // other currencies in this tenant's approved original release before classifying a currency change.
        BusinessException currentFailure;
        try {
            String originalId = basis(tenantId, request.contractId(), 0, request.currencyCode(),
                    original.inputs(), null, release).basisId();
            if (originalId.equals(original.basisId())) {
                return originalId;
            }
            currentFailure = mismatch();
        } catch (BusinessException ex) {
            if (!isFinanceHold(ex)) {
                throw ex;
            }
            currentFailure = ex;
        }
        for (String candidateCurrency : otherCurrencies(release, request.currencyCode())) {
            if (matchesOriginalBasis(tenantId, request.contractId(), candidateCurrency, original, release)) {
                throw currencyChange();
            }
        }
        throw currentFailure;
    }

    private boolean matchesOriginalBasis(String tenantId, String contractId, String currencyCode,
                                         Original original, Release release) {
        try {
            return basis(tenantId, contractId, 0, currencyCode, original.inputs(), null, release)
                    .basisId()
                    .equals(original.basisId());
        } catch (BusinessException ex) {
            if (isFinanceHold(ex)) {
                return false;
            }
            throw ex;
        }
    }

    private static List<String> otherCurrencies(Release release, String excludedCurrency) {
        return release.entries().stream()
                .map(Entry::currencyCode)
                .filter(currency -> !currency.equals(excludedCurrency))
                .distinct()
                .toList();
    }

    private static boolean isFinanceHold(BusinessException ex) {
        return ex.getErrorCode() != null && ex.getErrorCode().startsWith("FINANCE_SSP_");
    }

    private Release uniqueRelease(String tenantId, String version) {
        return unique(approved.stream().filter(r ->
                r.tenantId().equals(tenantId) && r.version().equals(version)), "release");
    }

    private SspBasis basis(String tenantId, String contractId, int revision, String currencyCode,
                           Inputs inputs, String originalId) {
        Release release = uniqueRelease(tenantId, inputs.version());
        return basis(tenantId, contractId, revision, currencyCode, inputs, originalId, release);
    }

    private SspBasis basis(String tenantId, String contractId, int revision, String currencyCode,
                           Inputs inputs, String originalId, Release release) {
        var ids = new HashSet<String>();
        for (var obligation : inputs.obligations()) {
            if (!ids.add(obligation.obligationId())) {
                throw new BusinessException("Duplicate obligation ID", HttpStatus.UNPROCESSABLE_CONTENT,
                        "SSP_DUPLICATE_OBLIGATION");
            }
        }
        var lines = new ArrayList<SspBasis.Line>();
        for (var obligation : inputs.obligations()) {
            Entry entry = unique(release.entries().stream().filter(e ->
                    e.matches(obligation, currencyCode, inputs.asOfDate())), "obligation " + lines.size());
            lines.add(new SspBasis.Line(obligation.obligationId(), entry.productExternalId(), entry.unit(),
                    entry.segment(), entry.ssp(), entry.source(), release.version(), entry.validFrom(), entry.validTo()));
        }
        StringBuilder canonical = new StringBuilder();
        append(canonical, "ssp-v1", tenantId, contractId, revision, originalId, currencyCode,
                inputs.asOfDate(), release.approvalRef());
        for (var line : lines) {
            append(canonical, line.obligationId(), line.productExternalId(), line.unit(), line.segment(),
                    line.ssp().toPlainString(), line.source(), line.version(), line.validFrom(), line.validTo());
        }
        return new SspBasis(digest(canonical), originalId, contractId, revision, currencyCode,
                inputs.asOfDate(), release.approvalRef(), List.copyOf(lines));
    }

    private static <T> T unique(Stream<T> candidates, String subject) {
        var matches = candidates.limit(2).toList();
        if (matches.size() != 1) {
            String reason = matches.isEmpty() ? "MISSING" : "AMBIGUOUS";
            throw new BusinessException("Allocation held for Finance: " + reason + " SSP for " + subject,
                    HttpStatus.CONFLICT, "FINANCE_SSP_" + reason);
        }
        return matches.getFirst();
    }

    private static BusinessException mismatch() {
        return new BusinessException("Allocation held for Finance: SSP basis does not match the pin",
                HttpStatus.CONFLICT, "FINANCE_SSP_BASIS_MISMATCH");
    }

    private static BusinessException currencyChange() {
        return new BusinessException("Allocation held for Finance: SSP revision cannot change currency",
                HttpStatus.CONFLICT, "FINANCE_SSP_CURRENCY_CHANGE");
    }

    // Length framing distinguishes embedded separators, empty strings and absent fields.
    private static void append(StringBuilder out, Object... fields) {
        for (Object field : fields) {
            String value = field == null ? "" : field.toString();
            out.append(field == null ? -1 : value.length()).append(':').append(value);
        }
    }

    private static String digest(StringBuilder canonical) {
        try {
            byte[] bytes = canonical.toString().getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
