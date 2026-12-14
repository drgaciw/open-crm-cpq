package com.opencrm.document.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.document.config.GlobalExceptionHandler;
import com.opencrm.document.domain.DocumentGenerationJob;
import com.opencrm.document.domain.DocumentType;
import com.opencrm.document.domain.JobStatus;
import com.opencrm.document.dto.ClauseSelectionContext;
import com.opencrm.document.dto.GenerateRenditionRequest;
import com.opencrm.document.event.QuoteAcceptedEventConsumer;
import com.opencrm.document.mapper.DocumentGenerationJobMapperImpl;
import com.opencrm.document.repository.DocumentGenerationJobRepository;
import com.opencrm.document.service.ClauseConditionEvaluator;
import com.opencrm.document.service.ClauseLibraryService;
import com.opencrm.document.service.ClauseSelectionService;
import com.opencrm.document.service.ClauseTenant;
import com.opencrm.document.service.DocumentGenerationService;
import com.opencrm.document.service.DocumentRenditionService;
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
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-951 cross-tenant negative test (DoD C17): every document job route, through the real controller, exception
 * handler, service, repository and Flyway schema on PostgreSQL, plus both paths that create jobs. The caller is put
 * in the security context directly ({@link TestCallers}); {@code SecurityBaselineTest} covers the token chain.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = DocumentJobTenantIsolationIntegrationTest.App.class,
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
@DisplayName("DRG-951 document job routes: cross-tenant isolation on PostgreSQL")
class DocumentJobTenantIsolationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=document");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableAsync
    @EnableJpaAuditing
    @EntityScan(basePackageClasses = DocumentGenerationJob.class)
    @EnableJpaRepositories(basePackageClasses = DocumentGenerationJobRepository.class)
    @Import({DocumentGenerationService.class, DocumentRenditionService.class, ClauseSelectionService.class,
            ClauseLibraryService.class, ClauseConditionEvaluator.class, ClauseTenant.class,
            QuoteAcceptedEventConsumer.class, DocumentGenerationJobMapperImpl.class})
    static class App {
        @Bean
        ObjectMapper documentObjectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }
    }

    @Autowired DocumentGenerationService jobs;
    @Autowired DocumentRenditionService renditions;
    @Autowired QuoteAcceptedEventConsumer consumer;
    @Autowired DocumentGenerationJobRepository repository;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager transactionManager;

    private MockMvc mvc;
    private String quoteId;
    private Long tenantAJob;
    private Long tenantBJob;
    private Long legacyJob;

    @BeforeEach
    void seedFailedJobs() {
        mvc = MockMvcBuilders.standaloneSetup(new DocumentController(jobs))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
        jdbc.update("DELETE FROM rendition_selected_clauses");
        jdbc.update("DELETE FROM document_renditions");
        jdbc.update("DELETE FROM document_generation_jobs");
        quoteId = "Q-" + UUID.randomUUID();
        tenantAJob = failedJob("tenant-a");
        tenantBJob = failedJob("tenant-b");
        legacyJob = failedJob(null);
    }

    @AfterEach
    void signOut() {
        TestCallers.clear();
    }

    private Long failedJob(String tenantId) {
        return repository.save(DocumentGenerationJob.builder()
                .tenantId(tenantId).quoteId(quoteId).customerId("C-1").documentType(DocumentType.QUOTE_PDF)
                .status(JobStatus.FAILED).errorMessage("boom").retryCount(1)
                .idempotencyKey("it-" + UUID.randomUUID()).build()).getId();
    }

    private Map<String, Object> row(Long id) {
        return jdbc.queryForMap("SELECT status, tenant_id, error_message, retry_count, document_url, version "
                + "FROM document_generation_jobs WHERE id=?", id);
    }

    private static void signInTenant(String tenantId) {
        TestCallers.signInUserInTenant("user-" + tenantId, tenantId, null, "CPQ.User");
    }

    @Test
    @DisplayName("GET /jobs/{id}: another tenant's job and a legacy job are 404")
    void getByIdIsTenantScoped() throws Exception {
        signInTenant("tenant-b");

        mvc.perform(get("/api/v1/documents/jobs/{id}", tenantAJob)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/documents/jobs/{id}", legacyJob)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/documents/jobs/{id}", tenantBJob))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(tenantBJob));
    }

    @Test
    @DisplayName("GET /jobs/quote/{quoteId}: only the caller's tenant's jobs")
    void listByQuoteIsTenantScoped() throws Exception {
        signInTenant("tenant-b");
        mvc.perform(get("/api/v1/documents/jobs/quote/{quoteId}", quoteId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(tenantBJob));

        signInTenant("tenant-c");
        mvc.perform(get("/api/v1/documents/jobs/quote/{quoteId}", quoteId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    @DisplayName("GET /jobs/status/{status}: only the caller's tenant's jobs")
    void listByStatusIsTenantScoped() throws Exception {
        signInTenant("tenant-b");
        mvc.perform(get("/api/v1/documents/jobs/status/{status}", "FAILED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(tenantBJob));

        signInTenant("tenant-c");
        mvc.perform(get("/api/v1/documents/jobs/status/{status}", "FAILED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    @DisplayName("POST /jobs/{id}/retry: another tenant's job and a legacy job are 404 and unchanged")
    void retryIsTenantScoped() throws Exception {
        Map<String, Object> foreign = row(tenantAJob);
        Map<String, Object> legacy = row(legacyJob);
        signInTenant("tenant-b");

        mvc.perform(post("/api/v1/documents/jobs/{id}/retry", tenantAJob)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/documents/jobs/{id}/retry", legacyJob)).andExpect(status().isNotFound());

        assertThat(row(tenantAJob)).isEqualTo(foreign);
        assertThat(row(legacyJob)).isEqualTo(legacy);
    }

    @Test
    @DisplayName("POST /jobs/{id}/retry: the owning tenant still retries, and the tenant is kept")
    void ownerTenantRetries() throws Exception {
        signInTenant("tenant-a");

        mvc.perform(post("/api/v1/documents/jobs/{id}/retry", tenantAJob)).andExpect(status().isOk());

        awaitCompleted(tenantAJob);
        assertThat(row(tenantAJob).get("tenant_id")).isEqualTo("tenant-a");
    }

    @Test
    @DisplayName("a caller with no tenant is 403 on all four routes and nothing changes")
    void callerWithoutTenantIsForbidden() throws Exception {
        Map<String, Object> before = row(tenantAJob);
        TestCallers.signInUser("carol", "CPQ.User");

        mvc.perform(get("/api/v1/documents/jobs/{id}", tenantAJob)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/documents/jobs/quote/{quoteId}", quoteId)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/documents/jobs/status/{status}", "FAILED")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/documents/jobs/{id}/retry", tenantAJob)).andExpect(status().isForbidden());

        assertThat(row(tenantAJob)).isEqualTo(before);
    }

    @Test
    @DisplayName("a job created from QuoteAccepted is visible to the event's tenant only, also after async processing")
    void eventCreatedJobIsOwnedByEventTenant() throws Exception {
        String quote = "evt-" + UUID.randomUUID();
        consumer.handleQuoteAccepted(
                "{\"quoteId\":\"" + quote + "\",\"customerId\":\"C-1\",\"tenantId\":\"tenant-a\"}");
        Long id = jdbc.queryForObject("SELECT id FROM document_generation_jobs WHERE quote_id=?", Long.class, quote);

        awaitCompleted(id);

        assertThat(row(id).get("tenant_id")).isEqualTo("tenant-a");
        signInTenant("tenant-b");
        mvc.perform(get("/api/v1/documents/jobs/{id}", id)).andExpect(status().isNotFound());
        signInTenant("tenant-a");
        mvc.perform(get("/api/v1/documents/jobs/{id}", id)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("a job created by rendition generation is owned by the requesting tenant")
    void renditionJobIsOwnedByRequester() throws Exception {
        signInTenant("tenant-a");
        Long id = renditions.generate(new GenerateRenditionRequest("Q-r", "C-1", DocumentType.QUOTE_PDF,
                new ClauseSelectionContext("EU", "Enterprise", Map.of()))).jobId();

        awaitCompleted(id);

        assertThat(row(id).get("tenant_id")).isEqualTo("tenant-a");
        signInTenant("tenant-b");
        mvc.perform(get("/api/v1/documents/jobs/{id}", id)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("P02: the V1_7 rollback script removes the column and its indexes")
    void rollbackScriptDropsTenantColumn() {
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            new ResourceDatabasePopulator(new ClassPathResource("db/rollback/V1_7__drop_document_job_tenant.sql"))
                    .execute(dataSource);
            assertThat(tenantSchemaObjects()).isZero();
            tx.setRollbackOnly();
        });
        assertThat(tenantSchemaObjects()).isEqualTo(3);
    }

    /** The tenant column plus its two indexes. */
    private Integer tenantSchemaObjects() {
        return jdbc.queryForObject("SELECT (SELECT count(*) FROM information_schema.columns WHERE table_schema='document' "
                + "AND table_name='document_generation_jobs' AND column_name='tenant_id') "
                + "+ (SELECT count(*) FROM pg_indexes WHERE schemaname='document' "
                + "AND indexname IN ('idx_doc_job_tenant_quote','idx_doc_job_tenant_status'))", Integer.class);
    }

    private void awaitCompleted(Long id) throws InterruptedException {
        Instant deadline = Instant.now().plusSeconds(30);
        while (Instant.now().isBefore(deadline)) {
            if ("COMPLETED".equals(row(id).get("status"))) {
                return;
            }
            Thread.sleep(250);
        }
        throw new AssertionError("job " + id + " did not complete within 30s");
    }
}
