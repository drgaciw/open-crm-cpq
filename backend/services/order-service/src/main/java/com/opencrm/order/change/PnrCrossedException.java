package com.opencrm.order.change;

import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Raised with HTTP {@code 409 PNR_CROSSED} when an in-flight revision or cancellation attempts to mutate
 * an order line that has already crossed its Point of No Return (DRG-467 / ADR-027 D-02).
 */
public class PnrCrossedException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = 1928975403365259295L;

    public static final String ERROR_CODE = "PNR_CROSSED";
    public static final HttpStatus HTTP_STATUS = HttpStatus.CONFLICT;

    private final UUID orderLineId;
    private final Instant pnrCrossedAt;
    private final String pnrStep;

    public PnrCrossedException(UUID orderLineId, Instant pnrCrossedAt, String pnrStep) {
        super("Line has crossed Point of No Return; submit a post-PNR change order instead"
                + (pnrStep != null ? " (line=" + orderLineId + ", step=" + pnrStep + ")" : " (line=" + orderLineId + ")"));
        this.orderLineId = orderLineId;
        this.pnrCrossedAt = pnrCrossedAt;
        this.pnrStep = pnrStep;
    }

    public UUID orderLineId() {
        return orderLineId;
    }

    public Instant pnrCrossedAt() {
        return pnrCrossedAt;
    }

    public String pnrStep() {
        return pnrStep;
    }

    public HttpStatus httpStatus() {
        return HTTP_STATUS;
    }

    public String errorCode() {
        return ERROR_CODE;
    }
}
