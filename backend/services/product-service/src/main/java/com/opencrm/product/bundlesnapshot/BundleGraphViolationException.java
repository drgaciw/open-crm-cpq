package com.opencrm.product.bundlesnapshot;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.BundleWritePath;
import org.springframework.http.HttpStatus;

import java.util.List;

/**
 * Raised atomically on any bundle write path ({@code CREATE}, {@code ADD_ITEM}, {@code IMPORT}, {@code COMPOSE})
 * when a cycle, depth &gt; 3, or &gt; 1,000 component nodes is detected, carrying the exact offending path (DRG-420 A3.2).
 */
public class BundleGraphViolationException extends BusinessException {

    private final BundleWritePath writePath;
    private final List<String> offendingPath;
    private final int observedDepth;
    private final int observedNodeCount;

    public BundleGraphViolationException(
            String errorCode,
            String message,
            BundleWritePath writePath,
            List<String> offendingPath,
            int observedDepth,
            int observedNodeCount) {
        super(message, HttpStatus.UNPROCESSABLE_CONTENT, errorCode);
        this.writePath = writePath;
        this.offendingPath = offendingPath == null ? List.of() : List.copyOf(offendingPath);
        this.observedDepth = observedDepth;
        this.observedNodeCount = observedNodeCount;
    }

    public BundleWritePath getWritePath() {
        return writePath;
    }

    public List<String> getOffendingPath() {
        return offendingPath;
    }

    public int getObservedDepth() {
        return observedDepth;
    }

    public int getObservedNodeCount() {
        return observedNodeCount;
    }
}
