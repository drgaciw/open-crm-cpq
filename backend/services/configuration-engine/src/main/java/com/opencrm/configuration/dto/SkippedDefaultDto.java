package com.opencrm.configuration.dto;

/**
 * A DEFAULT rule target that ApplyDefaults did not apply (DRG-427). {@code reason} is {@code EXCLUDED} (it conflicts
 * with a selected product) or {@code REQUIRES_UNMET} (something it requires is not selected).
 */
public record SkippedDefaultDto(Long ruleId, Long sourceProductId, Long targetProductId, String reason) {
}
