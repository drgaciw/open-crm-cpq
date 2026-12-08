package com.opencrm.crm.reforecast;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.reforecast.AmendmentReforecastDtos.AuditSafeReforecastSummary;
import com.opencrm.crm.reforecast.AmendmentReforecastDtos.ReforecastRequest;
import com.opencrm.crm.reforecast.AmendmentReforecastDtos.ReforecastResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * DRG-600 default-off amendment CRM re-forecast calculator and guard.
 *
 * <p>Read-only preview works even while {@code opencrm.crm.amendment-reforecast.enabled} is
 * {@code false}. Live trigger fails closed with HTTP 503 {@code REFORECAST_DISABLED} while the
 * flag remains default-off. Never mutates CRM deals or publishes asynchronous events.
 */
@Service
public class AmendmentReforecastService {

    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String REFORECAST_DISABLED = "REFORECAST_DISABLED";
    public static final String DEAL_AMOUNT_ARR_DERIVATION_BLOCKED = "DEAL_AMOUNT_ARR_DERIVATION_BLOCKED";
    public static final String CURRENCY_MISMATCH = "CURRENCY_MISMATCH";
    public static final String INVALID_REFORECAST_REQUEST = "INVALID_REFORECAST_REQUEST";

    private static final BigDecimal MONTHS_PER_YEAR = BigDecimal.valueOf(12);

    private final boolean enabled;

    public AmendmentReforecastService(
            @Value("${opencrm.crm.amendment-reforecast.enabled:false}") boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Pure read-only dry-run re-forecast projection; works while live re-forecast is default-off.
     */
    public ReforecastResponse preview(String tenantId, String principalId, ReforecastRequest request) {
        String verifiedTenant = requireTenant(tenantId);
        AuditSafeReforecastSummary summary = computeSummary(verifiedTenant, request);
        return new ReforecastResponse(
                true,
                enabled,
                false,
                true,
                principalId,
                summary);
    }

    /**
     * Guarded trigger path: fails closed 503 {@code REFORECAST_DISABLED} while default-off.
     * When explicitly enabled, performs the same validation/projection without mutating deals.
     */
    public ReforecastResponse trigger(String tenantId, String principalId, ReforecastRequest request) {
        String verifiedTenant = requireTenant(tenantId);
        if (!enabled) {
            throw new BusinessException(
                    "Amendment CRM re-forecast is disabled (opencrm.crm.amendment-reforecast.enabled=false)",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    REFORECAST_DISABLED);
        }
        AuditSafeReforecastSummary summary = computeSummary(verifiedTenant, request);
        return new ReforecastResponse(
                false,
                true,
                false,
                true,
                principalId,
                summary);
    }

    private AuditSafeReforecastSummary computeSummary(String tenantId, ReforecastRequest request) {
        if (request == null) {
            throw new BusinessException("Re-forecast request is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_REFORECAST_REQUEST);
        }
        if (Boolean.TRUE.equals(request.deriveArrFromDealAmount()) || request.camArr() == null) {
            throw new BusinessException(
                    "Deriving ARR from CRM deal Amount is blocked (DRG-636 / OQ-600-10); supply authoritative camArr",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    DEAL_AMOUNT_ARR_DERIVATION_BLOCKED);
        }
        if (request.dealId() == null || request.dealId().isBlank()
                || request.documentId() == null
                || request.revisionNo() == null || request.revisionNo() < 1
                || request.contentDigest() == null || request.contentDigest().isBlank()
                || request.termMonths() == null || request.termMonths() < 1
                || request.amendmentCurrency() == null || request.amendmentCurrency().isBlank()
                || request.dealCurrency() == null || request.dealCurrency().isBlank()) {
            throw new BusinessException(
                    "dealId, documentId, positive revisionNo, contentDigest, positive termMonths, amendmentCurrency, and dealCurrency are required",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    INVALID_REFORECAST_REQUEST);
        }

        String amendmentCur = request.amendmentCurrency().trim().toUpperCase(Locale.ROOT);
        String dealCur = request.dealCurrency().trim().toUpperCase(Locale.ROOT);
        if (!amendmentCur.equals(dealCur)) {
            throw new BusinessException(
                    "Cross-currency silent FX is refused (OQ-600-11): amendmentCurrency "
                            + amendmentCur + " does not match dealCurrency " + dealCur,
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    CURRENCY_MISMATCH);
        }

        int impactedLineCount = request.impactedLineCount() == null ? 0 : request.impactedLineCount();
        if (impactedLineCount < 0) {
            throw new BusinessException(
                    "impactedLineCount must be non-negative",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    INVALID_REFORECAST_REQUEST);
        }

        BigDecimal normalizedArr = request.camArr().setScale(2, RoundingMode.HALF_UP);
        BigDecimal tcvDelta = request.camArr()
                .multiply(BigDecimal.valueOf(request.termMonths()))
                .divide(MONTHS_PER_YEAR, 2, RoundingMode.HALF_UP);

        String idempotencyKey = sha256Hex(
                tenantId + ":" + request.documentId() + ":" + request.revisionNo() + ":" + request.contentDigest().trim());

        Integer priorRev = request.priorRevisionNo();
        boolean supersedesPrior = priorRev != null && request.revisionNo() > priorRev;
        boolean staleIgnored = priorRev != null && request.revisionNo() <= priorRev;

        return new AuditSafeReforecastSummary(
                request.dealId().trim(),
                request.documentId(),
                request.revisionNo(),
                priorRev,
                idempotencyKey,
                dealCur,
                normalizedArr,
                request.termMonths(),
                tcvDelta,
                impactedLineCount,
                supersedesPrior,
                staleIgnored);
    }

    private static String requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
        return tenantId.trim();
    }

    static String sha256Hex(String payload) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
