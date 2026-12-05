package com.opencrm.pricing.execution;

import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code opencrm.pricing.trace.max-compressed-bytes}: the cap on a stored calculation trace (DRG-311), between
 * {@link CalculationTraceCodec#MIN_MAX_COMPRESSED_BYTES} and {@link CalculationTraceCodec#HARD_MAX_COMPRESSED_BYTES}.
 * A larger trace keeps its header only and is marked {@code OVERFLOW}.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "opencrm.pricing.trace")
public class CalculationTraceProperties {

    private int maxCompressedBytes = CalculationTraceCodec.DEFAULT_MAX_COMPRESSED_BYTES;
}
