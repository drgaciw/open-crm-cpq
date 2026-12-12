package com.opencrm.contract.commitment;

import com.fasterxml.jackson.annotation.JsonAnySetter;

import java.time.LocalDate;
import java.util.UUID;

/** Select a recorded period and a complete billed statement, never caller-defined amounts. */
public record ClosePeriod(String agreementId, int agreementVersion, LocalDate periodStart,
                          int revision, UUID supersedes, String billedEvidenceRef) {
    @JsonAnySetter
    void unknownField(String name, Object value) {
        throw new IllegalArgumentException("Unknown close field: " + name);
    }
}
