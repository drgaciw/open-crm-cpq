package com.opencrm.configuration.dto;

/**
 * A DEFAULT or REQUIRES rule target that ApplyDefaults did not apply (DRG-427, DRG-971). {@code reason} is
 * {@code EXCLUDED} (it conflicts with a selected product), {@code REQUIRES_UNMET} (something it requires is not
 * selected) or {@code DEPTH_EXCEEDED} (a required chain is deeper than the pass cap). {@code source} is
 * {@code DEFAULT} or {@code REQUIRED}. {@code blockedByProductId} is the product the reason applies to: the target
 * itself, or a deeper product in its required chain.
 */
public record SkippedDefaultDto(Long ruleId, Long sourceProductId, Long targetProductId, String reason, String source,
                                Long blockedByProductId) {
}
