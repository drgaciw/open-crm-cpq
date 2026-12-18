package com.opencrm.configuration.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.OutboxEvent;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.configuration.constraint.ConstraintSolver;
import com.opencrm.configuration.dto.ConfigurationSessionDto;
import com.opencrm.configuration.mapper.ConfigurationSessionMapperImpl;
import com.opencrm.configuration.model.ConfigurationModelCache;
import com.opencrm.configuration.model.ConfigurationModelCompiler;
import com.opencrm.configuration.product.ProductConfigurationRuleClient;
import com.opencrm.configuration.product.ProductConfigurationRuleDto;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * DRG-425 / BC-02-02: a SelectOption or DeselectOption and its {@code OptionSelected} outbox row commit together and
 * roll back together, on real PostgreSQL with the configuration-engine Flyway schema ({@code ddl-auto=validate}).
 * product-service rules are the only collaborator replaced: {@link ProductConfigurationRuleClient} is a mock.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = OptionSelectedOutboxIntegrationTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.profiles.active=test",
                "opencrm.security.mode=dev",
                "opencrm.kafka.inbox.enabled=false",
                "opencrm.outbox.relay.enabled=false",
                "spring.kafka.listener.auto-startup=false",
                "spring.datasource.driver-class-name=org.postgresql.Driver",
                "spring.datasource.hikari.maximum-pool-size=4",
                // Mirrors application.yml; the Surefire system property would otherwise drop the Event Hubs Kafka exclude.
                "spring.autoconfigure.exclude="
                        + "com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
        })
class OptionSelectedOutboxIntegrationTest {

    static final String TOPIC = "cpq.configuration.option.selected";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=configuration");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackageClasses = {ConfigurationSession.class, OutboxEvent.class})
    @EnableJpaRepositories(basePackageClasses = {ConfigurationSessionRepository.class, OutboxEventRepository.class})
    @Import({ConfigurationSessionService.class, ConstraintSolver.class, ConfigurationModelCache.class,
            ConfigurationModelCompiler.class, ConfigurationSessionMapperImpl.class, OutboxEventPublisher.class})
    static class App {
        @Bean
        ObjectMapper outboxObjectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }
    }

    @Autowired ConfigurationSessionService sessions;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean ProductConfigurationRuleClient rules;
    @MockitoBean com.opencrm.configuration.product.ProductOwnershipClient productOwnership;

    private final ObjectMapper json = new ObjectMapper();

    /** DRG-950: the {id} routes are tenant- and owner-scoped, so the owner signs in, in a tenant. */
    private String owner;

    @AfterEach
    void signOut() {
        TestCallers.clear();
    }

    /**
     * 10 recommends 30 and 40; 30 excludes 40 and recommends 50. Selecting 30 under {@code addon} therefore makes
     * 40 newly unavailable and 50 newly available, and leaves only soft RECOMMENDS violations.
     */
    @BeforeEach
    void productRules() {
        owner = TestCallers.signInUserInTenant("user-425", "tenant-a", null, "CPQ.User");
        when(rules.getRulesForProduct(10L)).thenReturn(List.of(
                rule(1L, "RECOMMENDS", 10L, 30L),
                rule(2L, "RECOMMENDS", 10L, 40L)));
        when(rules.getRulesForProduct(30L)).thenReturn(List.of(
                rule(3L, "EXCLUDES", 30L, 40L),
                rule(4L, "RECOMMENDS", 30L, 50L)));
    }

    @Test
    void selectCommitsTheSelectionAndOneOptionSelectedRowTogether() throws Exception {
        Long id = sessions.create("10", owner).getId();

        ConfigurationSessionDto verdict = sessions.addSelection(id, "addon", "30");

        assertThat(verdict.isValid()).isTrue();
        assertThat(verdict.getOpenViolations()).isNotEmpty()
                .allSatisfy(v -> assertThat(v.getRuleType()).isEqualTo("RECOMMENDS"));
        assertThat(verdict.getAvailableOptionIds()).containsExactly(50L);
        assertThat(verdict.getNewlyAvailableOptionIds()).containsExactly(50L);
        assertThat(verdict.getNewlyUnavailableOptionIds()).containsExactly(40L);

        assertThat(selections(id)).containsExactly(Map.entry("addon", "30"));
        assertThat(optionRows(id)).isEqualTo(1L);
        Map<String, Object> row = jdbc.queryForMap("SELECT aggregate_type, event_version, correlation_id, payload "
                + "FROM outbox_events WHERE aggregate_id=? AND topic=?", String.valueOf(id), TOPIC);
        JsonNode payload = json.readTree(String.valueOf(row.get("payload")));
        assertThat(row.get("aggregate_type")).isEqualTo("ConfigurationSession");
        assertThat(((Number) row.get("event_version")).intValue()).isEqualTo(1);
        assertThat(payload.get("eventType").asText()).isEqualTo("OptionSelected");
        assertThat(payload.get("eventVersion").asInt()).isEqualTo(1);
        assertThat(payload.get("action").asText()).isEqualTo("SELECTED");
        assertThat(payload.get("sessionId").asText()).isEqualTo(String.valueOf(id));
        assertThat(payload.get("optionKey").asText()).isEqualTo("addon");
        assertThat(payload.get("optionValue").asText()).isEqualTo("30");
        assertThat(payload.get("valid").asBoolean()).isTrue();
        assertThat(row.get("correlation_id")).as("envelope correlation equals the payload snapshot")
                .isEqualTo(payload.get("correlation").get("correlationId").asText());
    }

    @Test
    void deselectCommitsTheRemovalAndADeselectedRowTogether() throws Exception {
        Long id = sessions.create("10", owner).getId();
        sessions.addSelection(id, "addon", "30");

        ConfigurationSessionDto verdict = sessions.removeSelection(id, "addon");

        assertThat(verdict.getAvailableOptionIds()).containsExactlyInAnyOrder(30L, 40L);
        assertThat(verdict.getNewlyAvailableOptionIds()).containsExactlyInAnyOrder(30L, 40L);
        assertThat(verdict.getNewlyUnavailableOptionIds()).containsExactly(50L);
        assertThat(selections(id)).isEmpty();
        assertThat(optionRows(id)).isEqualTo(2L);
        JsonNode last = json.readTree(jdbc.queryForObject("SELECT payload FROM outbox_events "
                + "WHERE aggregate_id=? AND topic=? ORDER BY id DESC LIMIT 1", String.class, String.valueOf(id), TOPIC));
        assertThat(last.get("action").asText()).isEqualTo("DESELECTED");
        assertThat(last.get("previousOptionValue").asText()).isEqualTo("30");
    }

    @Test
    void selectionChangeAndOptionSelectedRowRollBackTogether() {
        Long id = sessions.create("10", owner).getId();

        tx().executeWithoutResult(status -> {
            sessions.addSelection(id, "addon", "30");
            assertThat(optionRows(id)).as("written inside the selection's transaction").isEqualTo(1L);
            status.setRollbackOnly();
        });

        assertThat(selections(id)).isEmpty();
        assertThat(optionRows(id)).isZero();
    }

    @Test
    void unchangedSelectionWritesNoRow() {
        Long id = sessions.create("10", owner).getId();
        sessions.addSelection(id, "addon", "30");

        sessions.addSelection(id, "addon", "30");
        sessions.removeSelection(id, "never-selected");

        assertThat(optionRows(id)).isEqualTo(1L);
    }

    private Map<String, String> selections(Long id) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT option_key, option_value FROM configuration_selections WHERE session_id=?", id)) {
            out.put(String.valueOf(row.get("option_key")), String.valueOf(row.get("option_value")));
        }
        return out;
    }

    private long optionRows(Long id) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id=? AND topic=?",
                Long.class, String.valueOf(id), TOPIC);
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactions);
    }

    private static ProductConfigurationRuleDto rule(Long id, String type, Long source, Long target) {
        return ProductConfigurationRuleDto.builder()
                .id(id).ruleType(type).sourceProductId(source).targetProductId(target).build();
    }
}
