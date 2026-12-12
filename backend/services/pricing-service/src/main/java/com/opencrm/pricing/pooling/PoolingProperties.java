package com.opencrm.pricing.pooling;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Server-managed schedules. Neither the switch nor the policy can be set through pricing metadata.
 * Not a component: {@code QuantityPoolingConfiguration} registers the single bean so slices that
 * do not scan this package still see it. {@code enabled} defaults to false.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "opencrm.pricing.pooling")
public class PoolingProperties {
    private boolean enabled;
    private List<PoolSchedule> schedules = List.of();
}
