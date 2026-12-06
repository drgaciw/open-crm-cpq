package com.opencrm.crm.consent;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Purpose and source keys. Input may carry surrounding spaces and upper case; stored keys are trimmed lower case
 * and match V24's CHECK constraints.
 */
final class ConsentKeys {

    static final String PURPOSE_INPUT = "^\\s*[A-Za-z][A-Za-z0-9_.-]{0,63}\\s*$";
    static final String SOURCE_INPUT = "^\\s*[A-Za-z][A-Za-z0-9_.:-]{0,99}\\s*$";

    private static final Pattern PURPOSE = Pattern.compile("^[a-z][a-z0-9_.-]{0,63}$");
    private static final Pattern SOURCE = Pattern.compile("^[a-z][a-z0-9_.:-]{0,99}$");

    private ConsentKeys() {
    }

    static String purpose(String value) {
        return normalise(value, PURPOSE, "purpose");
    }

    static String source(String value) {
        return normalise(value, SOURCE, "source");
    }

    private static String normalise(String value, Pattern pattern, String field) {
        String key = value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
        if (!pattern.matcher(key).matches()) {
            throw new BusinessException(field + " must be a lower-case key", HttpStatus.UNPROCESSABLE_CONTENT,
                    "CONSENT_KEY_INVALID");
        }
        return key;
    }
}
