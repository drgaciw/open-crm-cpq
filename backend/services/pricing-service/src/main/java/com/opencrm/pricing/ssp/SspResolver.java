package com.opencrm.pricing.ssp;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.ssp.SspProperties.Entry;
import com.opencrm.pricing.ssp.SspProperties.Release;
import com.opencrm.pricing.ssp.SspRequest.Inputs;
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
        String originalId = null;
        if (request.original() != null) {
            // Rebuild revision zero in this tenant and contract; never echo an unverified link.
            originalId = basis(tenantId, request, 0, request.original().inputs(), null).basisId();
            if (!originalId.equals(request.original().basisId())) {
                throw mismatch();
            }
        }
        SspBasis result = basis(tenantId, request, request.revision(), request.inputs(), originalId);
        if (request.expectedBasisId() != null && !result.basisId().equals(request.expectedBasisId())) {
            throw mismatch();
        }
        return result;
    }

    private SspBasis basis(String tenantId, SspRequest request, int revision, Inputs inputs, String originalId) {
        Release release = unique(approved.stream().filter(r ->
                r.tenantId().equals(tenantId) && r.version().equals(inputs.version())), "release");
        var ids = new HashSet<String>();
        var lines = new ArrayList<SspBasis.Line>();
        for (var obligation : inputs.obligations()) {
            if (!ids.add(obligation.obligationId())) {
                throw new BusinessException("Duplicate obligation ID", HttpStatus.UNPROCESSABLE_CONTENT,
                        "SSP_DUPLICATE_OBLIGATION");
            }
            Entry entry = unique(release.entries().stream().filter(e ->
                    e.matches(obligation, request.currencyCode(), inputs.asOfDate())), "obligation " + lines.size());
            lines.add(new SspBasis.Line(obligation.obligationId(), entry.productExternalId(), entry.unit(),
                    entry.segment(), entry.ssp(), entry.source(), release.version(), entry.validFrom(), entry.validTo()));
        }
        StringBuilder canonical = new StringBuilder();
        append(canonical, "ssp-v1", tenantId, request.contractId(), revision, originalId, request.currencyCode(),
                inputs.asOfDate(), release.approvalRef());
        for (var line : lines) {
            append(canonical, line.obligationId(), line.productExternalId(), line.unit(), line.segment(),
                    line.ssp().toPlainString(), line.source(), line.version(), line.validFrom(), line.validTo());
        }
        return new SspBasis(digest(canonical), originalId, request.contractId(), revision, request.currencyCode(),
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
