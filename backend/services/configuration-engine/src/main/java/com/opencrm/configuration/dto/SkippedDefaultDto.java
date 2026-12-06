package com.opencrm.configuration.dto;

/**
 * A DEFAULT or REQUIRES rule target that ApplyDefaults did not apply (DRG-427, DRG-971). {@code reason} is
 * {@code EXCLUDED} (it conflicts with a selected product) or {@code REQUIRES_UNMET} (something it requires is not
 * selected). {@code source} is {@code DEFAULT} or {@code REQUIRED}.
 */
public record SkippedDefaultDto(Long ruleId, Long sourceProductId, Long targetProductId, String reason, String source) {
}
