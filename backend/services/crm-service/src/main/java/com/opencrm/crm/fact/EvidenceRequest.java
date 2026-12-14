package com.opencrm.crm.fact;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * One evidence observation. Weight is assigned from {@link EvidenceWeights}, never from this body.
 */
@Getter
@Setter
@JsonIgnoreProperties(ignoreUnknown = false)
public class EvidenceRequest {

    @NotNull
    private EvidenceKind kind;

    @Size(max = 2000)
    private String url;

    private Instant observedAt;

    @Size(max = 4000)
    private String assertedValue;

    /**
     * DRG-512 / DRG-513 A4.1: optional canonical primary-observation key so repeated syndications of one original
     * source are counted once before {@code 1 − Π(1 − wᵢ)} scoring.
     */
    @Size(max = 256)
    private String primaryObservationKey;

    /** Optional canonical primary origin-source identifier alias (DRG-512 A4.1). */
    @Size(max = 256)
    private String originSource;

    /** Optional canonical provenance identifier alias (DRG-512 A4.1). */
    @Size(max = 256)
    private String provenanceId;

    /** Resolves the first non-blank primary provenance identifier supplied for this observation. */
    public String resolvedObservationKey() {
        if (primaryObservationKey != null && !primaryObservationKey.isBlank()) {
            return primaryObservationKey.trim();
        }
        if (provenanceId != null && !provenanceId.isBlank()) {
            return provenanceId.trim();
        }
        if (originSource != null && !originSource.isBlank()) {
            return originSource.trim();
        }
        return null;
    }

    @JsonAnySetter
    public void rejectClientSuppliedProperty(String name, Object ignored) {
        throw new IllegalArgumentException(
                "Do not send " + name + "; the service computes the score and each evidence weight");
    }
}
