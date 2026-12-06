package com.opencrm.contract.obligation;

import java.time.LocalDate;

/** RecordObligation body. Tenant, actor and status are never taken from it. */
public record RecordObligationRequest(String type, String title, String description, LocalDate dueDate) {
}
