package com.opencrm.pricing.pooling;

import jakarta.validation.constraints.AssertTrue;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * Server-managed schedules. Neither the switch nor the policy can be set through pricing metadata.
 * Not a component: {@code QuantityPoolingConfiguration} registers the single bean so slices that
 * do not scan this package still see it. {@code enabled} defaults to false.
 */
@Validated
@Getter
@Setter
@ConfigurationProperties(prefix = "opencrm.pricing.pooling")
public class PoolingProperties {
    private boolean enabled;
    private String quoteClientId;
    private List<PoolSchedule> schedules = List.of();

    @AssertTrue(message = "Pooling requires quote-client-id and a ceiling and minimum margin per schedule")
    public boolean isPolicyComplete() {
        return !enabled || (quoteClientId != null && !quoteClientId.isBlank()
                && schedules != null && !schedules.isEmpty()
                && schedules.stream().allMatch(s -> s != null && s.ceiling() != null && s.minimumMargin() != null));
    }
}
