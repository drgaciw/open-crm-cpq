package com.opencrm.product.schemaversion;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.BreakingChangeReportDto;
import org.springframework.http.HttpStatus;

/**
 * Raised when promoting a versioned attribute schema release would break existing SKU references
 * without migration/prior-release retention and compatible pricing coverage (DRG-419 A2.2).
 */
public class SchemaPromotionBlockedException extends BusinessException {

    public static final String ERROR_CODE = "SCHEMA_BREAKING_CHANGE_BLOCKED";

    private final BreakingChangeReportDto report;

    public SchemaPromotionBlockedException(BreakingChangeReportDto report) {
        super("Schema release " + (report == null ? "" : report.candidateReleaseId())
                + " blocked by breaking changes affecting "
                + (report == null ? 0 : report.affectedSkuCount()) + " SKU(s)",
                HttpStatus.CONFLICT, ERROR_CODE);
        this.report = report;
    }

    public BreakingChangeReportDto getReport() {
        return report;
    }
}
