package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Published when a legal hold is placed on one CRM record (DRG-313 / BC-20-05).
 * Topic: {@code cpq.crm.retention.legal-hold-placed}.
 *
 * <p>The hold's free-text reason is not on the wire: it can name a matter or a party, and consumers only need to
 * know that the record is held. The reason stays in {@code crm.legal_hold}.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class LegalHoldPlacedEvent {

    /** Public id of the hold. */
    private String holdId;
    /** Verified {@code tid} the hold was placed under. */
    private String tenantId;
    /** {@code CONTACT}, {@code ORGANIZATION}, {@code DEAL} or {@code LEAD}. */
    private String recordType;
    /** Public UUID of the held record. */
    private String recordId;
    /** Actor id of the person who placed it. */
    private String placedBy;
    private Instant placedAt;
}
