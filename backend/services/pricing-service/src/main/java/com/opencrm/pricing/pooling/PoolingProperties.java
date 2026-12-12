package com.opencrm.pricing.pooling;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/** Server-managed schedules. Neither the switch nor the policy can be set through pricing metadata. */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "opencrm.pricing.pooling")
public class PoolingProperties {
    private boolean enabled;
    private List<PoolSchedule> schedules = List.of();
}
