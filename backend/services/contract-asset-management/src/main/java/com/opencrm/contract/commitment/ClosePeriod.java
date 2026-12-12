package com.opencrm.contract.commitment;

import com.fasterxml.jackson.annotation.JsonAnySetter;

import java.time.LocalDate;
import java.util.UUID;

/** The last three fields are optional assertions about CAM's choice, never selectors. */
public record ClosePeriod(String agreementId, int agreementVersion, LocalDate periodStart,
                          Integer revision, UUID supersedes, String billedEvidenceRef) {
    @JsonAnySetter
    void unknownField(String name, Object value) {
        throw new IllegalArgumentException("Unknown close field: " + name);
    }
}
