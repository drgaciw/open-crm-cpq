package com.opencrm.crm.retention;

import jakarta.validation.constraints.NotNull;

/** SetRetentionPolicy body: days an archived record is kept before a purge may remove it. */
public record RetentionPolicyRequest(@NotNull Integer retentionDays) {
}
