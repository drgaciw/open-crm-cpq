package com.opencrm.contract.documents;

import java.util.List;

/**
 * Paginated collection response for {@code GET /api/v1/contracts/{contractId}/amendments}.
 */
public record AmendmentPageView(
        List<AmendmentSummaryView> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {
}
