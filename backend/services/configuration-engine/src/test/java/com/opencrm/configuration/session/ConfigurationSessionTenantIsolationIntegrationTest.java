package com.opencrm.configuration.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.OutboxEvent;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.configuration.config.GlobalExceptionHandler;
import com.opencrm.configuration.constraint.ConstraintSolver;
import com.opencrm.configuration.mapper.ConfigurationSessionMapperImpl;
import com.opencrm.configuration.model.ConfigurationModelCache;
import com.opencrm.configuration.model.ConfigurationModelCompiler;
import com.opencrm.configuration.product.ProductConfigurationRuleClient;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-950 cross-tenant negative test (DoD C17): every {@code /api/v1/configurations/{id}} route, through the real
 * controller, exception handler, service and Flyway schema on PostgreSQL. A tenant-b caller gets 404 for a tenant-a
 * session and for a legacy session with no tenant, and the rows are left unchanged; a caller with no tenant gets
 * 403; within tenant-a, any caller may read and change the session (DRG-973 removed the owner-only rule). The signed-in caller is
 * put in the security context directly ({@link TestCallers}); the token filter chain itself is covered by
 * {@code SecurityBaselineTest}.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ConfigurationSessionTenantIsolationIntegrationTest.App.class,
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
@DisplayName("DRG-950/DRG-973 configuration session routes: cross-tenant isolation on PostgreSQL")
class ConfigurationSessionTenantIsolationIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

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
    @Autowired JdbcTemplate jdbc;
    @MockitoBean ProductConfigurationRuleClient rules;
    @MockitoBean com.opencrm.configuration.product.ProductOwnershipClient productOwnership;

    private MockMvc mvc;
    private String alice;
    private Long aliceSession;

    @BeforeEach
    void aliceStartsASessionInTenantA() {
        mvc = MockMvcBuilders.standaloneSetup(new ConfigurationSessionController(sessions,
                        new CurrentActor("service:configuration-engine", false)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
        alice = TestCallers.signInUserInTenant("alice", TENANT_A, null, "CPQ.User");
        aliceSession = sessions.create("10", alice).getId();
        sessions.addSelection(aliceSession, "color", "red");
    }

    @AfterEach
    void signOut() {
        TestCallers.clear();
    }

    private static List<RequestBuilder> idRoutes(Long id) {
        return List.of(
                get("/api/v1/configurations/{id}", id),
                post("/api/v1/configurations/{id}/selections", id).param("optionKey", "color").param("optionValue", "blue"),
                delete("/api/v1/configurations/{id}/selections/{optionKey}", id, "color"),
                post("/api/v1/configurations/{id}/defaults", id),
                post("/api/v1/configurations/{id}/validate", id),
                post("/api/v1/configurations/{id}/complete", id),
                post("/api/v1/configurations/{id}/freeze", id),
                post("/api/v1/configurations/{id}/cancel", id));
    }

    private Map<String, Object> row(Long id) {
        return jdbc.queryForMap("SELECT status, tenant_id, user_id, configuration_hash FROM configuration_sessions "
                + "WHERE id=?", id);
    }

    private Map<String, String> selections(Long id) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT option_key, option_value FROM configuration_selections WHERE session_id=?", id)) {
            out.put(String.valueOf(r.get("option_key")), String.valueOf(r.get("option_value")));
        }
        return out;
    }

    private long outboxRows(Long id) {
        Long count = jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id=?", Long.class,
                String.valueOf(id));
        return count == null ? 0 : count;
    }

    @Test
    @DisplayName("a tenant-b caller gets 404 on every {id} route for a tenant-a session, and nothing changes")
    void tenantBCallerCannotReachTenantASession() throws Exception {
        Map<String, Object> before = row(aliceSession);
        long outboxBefore = outboxRows(aliceSession);
        TestCallers.signInUserInTenant("bob", TENANT_B, null, "CPQ.User");

        for (RequestBuilder route : idRoutes(aliceSession)) {
            mvc.perform(route).andExpect(status().isNotFound());
        }

        assertThat(row(aliceSession)).isEqualTo(before);
        assertThat(selections(aliceSession)).containsExactly(Map.entry("color", "red"));
        assertThat(outboxRows(aliceSession)).isEqualTo(outboxBefore);
    }

    @Test
    @DisplayName("a legacy session with no tenant is 404 on every {id} route for a tenant caller")
    void nullTenantLegacySessionIsNotVisible() throws Exception {
        jdbc.update("UPDATE configuration_sessions SET tenant_id = NULL WHERE id=?", aliceSession);
        Map<String, Object> before = row(aliceSession);

        for (RequestBuilder route : idRoutes(aliceSession)) {
            mvc.perform(route).andExpect(status().isNotFound());
        }

        assertThat(row(aliceSession)).isEqualTo(before);
    }

    @Test
    @DisplayName("a caller with no tenant gets 403 CONFIGURATION_TENANT_REQUIRED on every {id} route")
    void callerWithoutTenantIsForbidden() throws Exception {
        Map<String, Object> before = row(aliceSession);
        TestCallers.signInUser("carol", "CPQ.User");

        for (RequestBuilder route : idRoutes(aliceSession)) {
            mvc.perform(route)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("CONFIGURATION_TENANT_REQUIRED"));
        }

        assertThat(row(aliceSession)).isEqualTo(before);
    }

    @Test
    @DisplayName("DRG-973 behaviour change: a second tenant-a user can now change the first user's session")
    void secondUserInSameTenantCanNowChangeFirstUsersSession() throws Exception {
        TestCallers.signInUserInTenant("dave", TENANT_A, null, "DealDesk");

        mvc.perform(get("/api/v1/configurations/{id}", aliceSession)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/configurations/{id}/selections", aliceSession)
                        .param("optionKey", "color").param("optionValue", "blue"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/configurations/{id}/validate", aliceSession)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/configurations/{id}/cancel", aliceSession)).andExpect(status().isOk());

        assertThat(selections(aliceSession)).containsExactly(Map.entry("color", "blue"));
        assertThat(row(aliceSession).get("status")).isEqualTo("CANCELLED");
        assertThat(row(aliceSession).get("user_id")).as("the recorded creator is not changed").isEqualTo(alice);
    }

    @Test
    @DisplayName("AC-4: the owner keeps the same status codes on her own session")
    void ownerIsServedAsBefore() throws Exception {
        mvc.perform(get("/api/v1/configurations/{id}", aliceSession)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/configurations/{id}/validate", aliceSession)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/configurations/{id}/cancel", aliceSession)).andExpect(status().isOk());

        assertThat(row(aliceSession).get("status")).isEqualTo("CANCELLED");
    }
}
