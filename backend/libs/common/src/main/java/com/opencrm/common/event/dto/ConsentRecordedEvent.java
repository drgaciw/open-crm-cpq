package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * DRG-308 / BC-19-04. Published when consent for one purpose is recorded on a contact, or revoked.
 * {@code status} is {@code GRANTED} or {@code REVOKED}; a consumer that processes the contact for this purpose
 * must stop on {@code REVOKED}. Ids only: no name or email.
 * Topic: {@code cpq.crm.contact.consent-recorded}.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ConsentRecordedEvent {

    private String consentId;
    private String contactId;
    private String tenantId;
    private String purpose;
    private String status;
    private String source;
    private Instant occurredAt;
}
