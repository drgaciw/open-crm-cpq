package com.opencrm.quote.approval;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.util.Map;
import java.util.Set;

/**
 * Comment and reason only. Tier, verdict and approver come from the server.
 */
public record AmendmentDecisionRequest(String comment, String reason) {

    private static final Set<String> ALLOWED_FIELDS = Set.of("comment", "reason");

    /** Shared annotation is honored by both Jackson 2 and Spring Boot 4 HTTP Jackson 3. */
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static AmendmentDecisionRequest fromJson(Map<String, Object> fields) {
        if (fields == null) {
            return new AmendmentDecisionRequest(null, null);
        }
        for (String key : fields.keySet()) {
            if (!ALLOWED_FIELDS.contains(key)) {
                throw new BusinessException(
                        "Unknown field '" + key + "' is not allowed on amendment approval decision",
                        HttpStatus.BAD_REQUEST,
                        "UNKNOWN_REQUEST_FIELD");
            }
        }
        return new AmendmentDecisionRequest(
                asOptionalString(fields, "comment"),
                asOptionalString(fields, "reason"));
    }

    private static String asOptionalString(Map<String, Object> fields, String name) {
        Object value = fields.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof String str) {
            return str;
        }
        throw new BusinessException(
                "Field '" + name + "' must be a string",
                HttpStatus.BAD_REQUEST,
                "INVALID_REQUEST_FIELD");
    }
}
