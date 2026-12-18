package com.opencrm.contract.usage.rating;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

/** Domain exception for deterministic usage rating and capacity true-up validation/immutability refusals. */
public class UsageRatingException extends BusinessException {
    @java.io.Serial
    private static final long serialVersionUID = 5438130155868698563L;

    public static final String PERIOD_FROZEN = "PERIOD_FROZEN";
    public static final String INVALID_SCHEDULE = "INVALID_RATE_TIER_SCHEDULE";
    public static final String INVALID_QUANTITY = "INVALID_USAGE_QUANTITY";
    public static final String INVALID_INPUT = "INVALID_USAGE_INPUT";
    public static final String INVALID_POLICY = "INVALID_TRUEUP_POLICY";

    public UsageRatingException(String message, HttpStatus status, String errorCode) {
        super(message, status, errorCode);
    }

    public static UsageRatingException periodFrozen(String message) {
        return new UsageRatingException(message, HttpStatus.CONFLICT, PERIOD_FROZEN);
    }

    public static UsageRatingException invalidSchedule(String message) {
        return new UsageRatingException(message, HttpStatus.BAD_REQUEST, INVALID_SCHEDULE);
    }

    public static UsageRatingException invalidQuantity(String message) {
        return new UsageRatingException(message, HttpStatus.BAD_REQUEST, INVALID_QUANTITY);
    }

    public static UsageRatingException invalidInput(String message) {
        return new UsageRatingException(message, HttpStatus.BAD_REQUEST, INVALID_INPUT);
    }

    public static UsageRatingException invalidPolicy(String message) {
        return new UsageRatingException(message, HttpStatus.BAD_REQUEST, INVALID_POLICY);
    }
}
