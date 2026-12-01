package com.opencrm.pricing.currency;

import java.math.RoundingMode;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code opencrm.pricing.currency}. {@code rounding-mode} defaults to HALF_UP.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "opencrm.pricing.currency")
public class CurrencyRoundingProperties {

    private RoundingMode roundingMode = RoundingMode.HALF_UP;
}
