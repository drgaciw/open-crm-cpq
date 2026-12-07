package com.opencrm.order.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.beans.factory.config.YamlProcessor;
import org.springframework.core.io.ClassPathResource;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-994 AC-1 and AC-2: the scaffold's own {@code application.yml}. The service is an empty actuator-only app whose
 * schema is {@code orders}; it declares no Kafka consumer and exposes only the scraped actuator endpoints.
 * No flag is present: a later story adds its flags, and they default to false.
 */
@DisplayName("order-service: application.yml of the scaffold")
class ApplicationConfigurationTest {

    private static Properties load() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        // The default document only: the dev | test document carries the local password default.
        yaml.setDocumentMatchers(properties -> properties.getProperty("spring.config.activate.on-profile") == null
                ? YamlProcessor.MatchStatus.FOUND : YamlProcessor.MatchStatus.NOT_FOUND);
        yaml.setResources(new ClassPathResource("application.yml"));
        return yaml.getObject();
    }

    @Test
    @DisplayName("the application is order-service and owns exactly the orders schema (ADR-008)")
    void namesTheServiceAndItsSchema() {
        Properties config = load();
        assertThat(config.getProperty("spring.application.name")).isEqualTo("order-service");
        assertThat(config.getProperty("spring.flyway.schemas")).isEqualTo("${DB_SCHEMA:orders}");
        assertThat(config.getProperty("spring.flyway.default-schema")).isEqualTo("${DB_SCHEMA:orders}");
        assertThat(config.getProperty("spring.flyway.enabled")).isEqualTo("true");
        assertThat(config.getProperty("spring.flyway.baseline-on-migrate")).isEqualTo("false");
        assertThat(config.getProperty("spring.datasource.url")).contains("currentSchema=${DB_SCHEMA:orders}");
    }

    @Test
    @DisplayName("only health, info and prometheus are exposed; there is no Kafka or flag configuration yet")
    void exposesOnlyTheScrapedEndpointsAndDeclaresNoConsumer() {
        Properties config = load();
        assertThat(config.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health,info,prometheus");
        assertThat(config.stringPropertyNames()).noneMatch(key -> key.startsWith("spring.kafka"));
        assertThat(config.stringPropertyNames()).noneMatch(key -> key.startsWith("opencrm.saga"));
    }

    @Test
    @DisplayName("the datasource password has no default outside the dev and test profiles (ADR-016)")
    void passwordHasNoDefaultOutsideLocalProfiles() {
        assertThat(load().getProperty("spring.datasource.password")).isEqualTo("${DB_PASSWORD}");
    }
}
