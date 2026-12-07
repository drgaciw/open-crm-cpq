package com.opencrm.product.modelversion;

import java.time.Instant;

/** The version currently live for an artefact in one environment (GetActiveVersion). */
public record ActiveVersionDto(String environment, ModelVersionDto version, Instant activatedAt, String activatedBy) {
}
