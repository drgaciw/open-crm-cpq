package com.opencrm.pricing.managed;

import java.util.List;

/**
 * Immutable snapshot of one managed pricing policy. {@code actions} are the lowercase endpoint names the current
 * human may call. Status is DRAFT, SUBMITTED, APPROVED, PUBLISHED, or SUPERSEDED.
 */
public record PolicyRevision(
        long id,
        int version,
        String status,
        PolicyDefinition definition,
        String digest,
        String author,
        String approver,
        List<String> actions) {
}
