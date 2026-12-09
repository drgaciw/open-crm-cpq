package com.opencrm.approval.service;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.Caller;
import org.springframework.http.HttpStatus;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * DRG-980: the person a submitting service names. It is an Entra object id, the same value {@code Caller.User}
 * gives for that person, so the self-approval guard compares like with like. The GUID shape is required and the
 * value is stored lower-case; a service actor id, a blank or anything else is refused.
 */
public final class ActingUser {

    private static final Pattern GUID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private ActingUser() {
    }

    public static String require(String raw) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty() || value.startsWith(Caller.SERVICE_PREFIX) || !GUID.matcher(value).matches()) {
            throw new BusinessException("actingUserId must be the person's object id",
                    HttpStatus.BAD_REQUEST, "INVALID_ACTING_USER");
        }
        return value.toLowerCase(Locale.ROOT);
    }
}
