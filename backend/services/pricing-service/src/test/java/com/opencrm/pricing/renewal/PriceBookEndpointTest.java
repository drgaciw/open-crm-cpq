package com.opencrm.pricing.renewal;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class PriceBookEndpointTest {
    @Test
    void renewalUsesTheBatchPriceBookAddressUnlessExplicitlyOverridden() {
        var parameter = RestPriceBookAsOfClient.class.getConstructors()[0].getParameters()[0];
        String placeholder = parameter.getAnnotation(Value.class).value();
        var environment = new MockEnvironment();
        assertThat(environment.resolveRequiredPlaceholders(placeholder)).isEqualTo("http://localhost:8089");
        environment.setProperty("opencrm.pricebook.base-url", "http://book.test");
        assertThat(environment.resolveRequiredPlaceholders(placeholder)).isEqualTo("http://book.test");
        environment.setProperty("opencrm.services.pricebook.url", "http://override.test");
        assertThat(environment.resolveRequiredPlaceholders(placeholder)).isEqualTo("http://override.test");
    }
}
