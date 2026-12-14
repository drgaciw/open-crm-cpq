package com.opencrm.order.config;

import com.opencrm.order.saga.config.SagaProperties;
import com.opencrm.order.saga.model.Q2rSagaStep;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.beans.factory.config.YamlProcessor;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.time.Duration;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-994 / DRG-505: validates {@code order-service}'s committed {@code application.yml}.
 * Verifies schema ownership ({@code orders}), port ({@code 8092}), {@code ddl-auto: validate},
 * {@code opencrm.saga.enabled} defaulting to {@code false} (G03), per-step deadlines (ADR-027 D-03),
 * outbox relay remaining off (ADR-025 D-07), and no default datasource password outside local profiles (ADR-016).
 */
@DisplayName("order-service: application.yml configuration invariants")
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
    @DisplayName("the application is order-service on port 8092 and owns exactly the orders schema (ADR-008)")
    void namesTheServiceAndItsSchema() {
        Properties config = load();
        assertThat(config.getProperty("spring.application.name")).isEqualTo("order-service");
        assertThat(config.getProperty("server.port")).isEqualTo("8092");
        assertThat(config.getProperty("spring.flyway.schemas")).isEqualTo("${DB_SCHEMA:orders}");
        assertThat(config.getProperty("spring.flyway.default-schema")).isEqualTo("${DB_SCHEMA:orders}");
        assertThat(config.getProperty("spring.flyway.enabled")).isEqualTo("true");
        assertThat(config.getProperty("spring.flyway.baseline-on-migrate")).isEqualTo("false");
        assertThat(config.getProperty("spring.datasource.url")).contains("currentSchema=${DB_SCHEMA:orders}");
        assertThat(config.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
    }

    @Test
    @DisplayName("only health, info and prometheus are exposed; saga flag defaults to false and outbox relay stays off")
    void exposesOnlyTheScrapedEndpointsAndDefaultsSagaOff() {
        Properties config = load();
        assertThat(config.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health,info,prometheus");
        assertThat(config.getProperty("opencrm.saga.enabled")).isEqualTo("${OPENCRM_SAGA_ENABLED:false}");
        assertThat(config.getProperty("opencrm.saga.backoff-jitter-factor")).isEqualTo("${OPENCRM_SAGA_BACKOFF_JITTER_FACTOR:0.0}");
        assertThat(config.getProperty("opencrm.outbox.relay.enabled")).isNotEqualTo("true");
    }

    @Test
    void bindsDeadlinesByExactSagaStepName() throws IOException {
        var sources = new YamlPropertySourceLoader().load("order", new ClassPathResource("application.yml"));
        var saga = new Binder(ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources))
                .bind("opencrm.saga", SagaProperties.class).get();
        for (Q2rSagaStep step : Q2rSagaStep.values()) {
            Duration expected = Duration.ofMinutes(step == Q2rSagaStep.CREATE_CONTRACT ? 15 : 30);
            assertThat(saga.getStepDeadlines()).containsEntry(step.name(), expected);
            assertThat(saga.deadlineFor(step)).isEqualTo(expected);
        }
    }

    @Test
    @DisplayName("the datasource password has no default outside the dev and test profiles (ADR-016)")
    void passwordHasNoDefaultOutsideLocalProfiles() {
        assertThat(load().getProperty("spring.datasource.password")).isEqualTo("${DB_PASSWORD}");
    }
}
