package com.opencrm.quote.lifecycle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DRG-552 + DRG-553 PostgreSQL 16 integration proof against real Flyway migrations
 * ({@code V1_14__lifecycle_changes.sql} through {@code V1_29}) with Hibernate {@code ddl-auto=validate}.
 */
@Tag("integration")
@Testcontainers
@ActiveProfiles("lifecycle-trigger-dates")
@SpringBootTest(classes = LifecycleChangeTriggerDatesIntegrationTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.default_schema=quote",
        "spring.flyway.enabled=true",
        "spring.flyway.schemas=quote",
        "spring.flyway.default-schema=quote",
        "spring.datasource.hikari.maximum-pool-size=3",
        "spring.datasource.hikari.minimum-idle=1",
        "spring.autoconfigure.exclude=com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
})
@DisplayName("DRG-552 + DRG-553 PostgreSQL 16 V1_14 trigger dates, backdating guard, and TERMS_AND_CONDITIONS persistence")
class LifecycleChangeTriggerDatesIntegrationTest {

    private static final String TENANT = "tenant-553-it";
    private static final String SUBSCRIPTION = "sub-553-it";

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Profile("lifecycle-trigger-dates")
    @EntityScan(basePackageClasses = LifecycleChange.class)
    @EnableJpaRepositories(basePackageClasses = LifecycleChangeRepository.class)
    static class Config {
        @Bean
        LifecycleChangeAuditWriter audit() {
            return mock(LifecycleChangeAuditWriter.class);
        }

        @Bean
        SubscriptionTargetReader subscriptions() {
            return mock(SubscriptionTargetReader.class);
        }

        @Bean
        PricingServiceClient pricing() {
            return mock(PricingServiceClient.class);
        }

        @Bean
        ObjectMapper json() {
            return new ObjectMapper().findAndRegisterModules();
        }

        @Bean
        LifecycleCreateLock createLock(JdbcTemplate jdbc) {
            return new LifecycleCreateLock(jdbc);
        }

        @Bean
        LifecycleChangeService lifecycleService(LifecycleChangeRepository changes,
                                                LifecycleChangeAuditWriter audit,
                                                SubscriptionTargetReader subscriptions,
                                                PricingServiceClient pricing,
                                                ObjectMapper json,
                                                LifecycleCreateLock lock) {
            return new LifecycleChangeService(changes, audit, subscriptions, pricing, json, lock);
        }
    }

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=quote");
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    LifecycleChangeService service;

    @Autowired
    LifecycleChangeRepository repository;

    @Autowired
    SubscriptionTargetReader subscriptions;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        when(subscriptions.read(any())).thenAnswer(invocation ->
                new SubscriptionTarget(invocation.getArgument(0), "ACTIVE", 7L));
        LifecycleCallers.signIn("ops-553", TENANT, "DealDesk");
    }

    @AfterEach
    void tearDown() {
        TestCallers.clear();
    }

    @Test
    void routesOnlyTheBoundPricedRevisionAndReloadsEvidence() {
        UUID id = UUID.randomUUID();
        Long quote = jdbc.queryForObject("""
                INSERT INTO quotes(uuid,quote_number,name,customer_external_id,tenant_id,currency,deal_type,
                    continuation_operation,continuation_request_json,commercial_dependency_digest)
                VALUES (?, 'Q-1039-test','Test','customer',?,'USD','AMENDMENT','AMENDMENT',
                        '{"operation":"AMENDMENT"}','digest-one') RETURNING id
                """, Long.class, UUID.randomUUID().toString(), TENANT);
        jdbc.update("""
                INSERT INTO lifecycle_changes(id,tid,intent,initiation_trigger,status,revision,version,action_date,
                    contract_effective_date,contract_id,currency_code,output_mode,created_by,continuation_quote_id,
                    bound_priced_version,bound_revision,bound_quote_version,bound_customer_id,bound_commercial_digest)
                VALUES (?,?,'AMEND','MANUAL','PRICED',1,2,current_date,current_date,?,'USD','QUOTE','tester',?,1,1,0,'customer','digest-one')
                """, id,TENANT,UUID.randomUUID(),quote);
        var adapter = new BffLifecycleApprovalRouting(mock(com.opencrm.quote.client.ApprovalRoutingClient.class), jdbc);
        var change = repository.findByIdAndTid(id,TENANT).orElseThrow();
        assertThat(adapter.continuationQuoteId(change)).isEqualTo("Q-1039-test");
        jdbc.update("UPDATE quotes SET version=1 WHERE id=?",quote);
        assertThatThrownBy(() -> adapter.continuationQuoteId(change)).hasMessageContaining("verified continuation");
        jdbc.update("UPDATE quotes SET version=0, commercial_dependency_digest='digest-two' WHERE id=?",quote);
        assertThatThrownBy(() -> adapter.continuationQuoteId(change)).hasMessageContaining("verified continuation");
        jdbc.update("UPDATE quotes SET commercial_dependency_digest='digest-one' WHERE id=?",quote);
        jdbc.update("UPDATE lifecycle_changes SET bound_priced_version=0 WHERE id=?",id);
        assertThatThrownBy(() -> adapter.continuationQuoteId(change)).hasMessageContaining("verified continuation");
        jdbc.update("UPDATE lifecycle_changes SET bound_priced_version=1 WHERE id=?",id);
        change.setApprovalRef("APR-1039");
        change.setApprovalTier("DEAL_DESK");
        change.setStatus(LifecycleChangeStatus.IN_APPROVAL);
        repository.saveAndFlush(change);
        var loaded = repository.findByIdAndTid(id,TENANT).orElseThrow();
        assertThat(loaded.getApprovalRef()).isEqualTo("APR-1039");
        assertThat(loaded.getApprovalTier()).isEqualTo("DEAL_DESK");
    }

    @Test
    @DisplayName("V1_14 service_activation_date, customer_acceptance_date, backdating_reason_code, and TERMS_AND_CONDITIONS round-trip on PostgreSQL 16")
    void triggerDatesAndTermsCategoryPersistOnPostgres16() {
        LocalDate actionDate = LocalDate.of(2026, 12, 10);
        LocalDate contractEffective = LocalDate.of(2026, 12, 1);
        LocalDate serviceActivation = LocalDate.of(2026, 12, 4);
        LocalDate customerAcceptance = LocalDate.of(2026, 12, 9);

        CreateLifecycleChangeRequest request = CreateLifecycleChangeRequest.builder()
                .intent("AMEND")
                .initiationTrigger("MANUAL")
                .actionDate(actionDate)
                .contractEffectiveDate(contractEffective)
                .serviceActivationDate(serviceActivation)
                .customerAcceptanceDate(customerAcceptance)
                .backdatingReasonCode("RETROACTIVE_MSA_ADDENDUM")
                .contractId(UUID.randomUUID())
                .currencyCode("USD")
                .outputMode("QUOTE")
                .lines(List.of(
                        ChangeLineWrite.builder()
                                .actionCode("UPDATE")
                                .quantitySemantics("DELTA")
                                .targetSubscriptionId(SUBSCRIPTION)
                                .observedCommercialRevision(7L)
                                .startQty("25.0000")
                                .deltaQty("0.0000")
                                .endQty("25.0000")
                                .effectiveFrom(contractEffective)
                                .effectiveTo(LocalDate.of(2027, 11, 30))
                                .productExternalId("sku-platform")
                                .build()
                ))
                .build();

        LifecycleChangeResponse created = service.create(request, "it-553-backdated-1").body();

        // Read back via service GET (fresh JPA load) and raw SQL against quote.lifecycle_changes
        LifecycleChangeResponse loaded = service.get(created.getId());
        assertThat(loaded.getActionDate()).isEqualTo(actionDate);
        assertThat(loaded.getContractEffectiveDate()).isEqualTo(contractEffective);
        assertThat(loaded.getServiceActivationDate()).isEqualTo(serviceActivation);
        assertThat(loaded.getCustomerAcceptanceDate()).isEqualTo(customerAcceptance);
        assertThat(loaded.getEntitlementEffectiveDate()).isEqualTo(serviceActivation);
        assertThat(loaded.getBackdatingReasonCode()).isEqualTo("RETROACTIVE_MSA_ADDENDUM");

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT service_activation_date, customer_acceptance_date, backdating_reason_code "
                        + "FROM quote.lifecycle_changes WHERE id = ?",
                created.getId());
        assertThat(row.get("service_activation_date").toString()).isEqualTo("2026-12-04");
        assertThat(row.get("customer_acceptance_date").toString()).isEqualTo("2026-12-09");
        assertThat(row.get("backdating_reason_code")).isEqualTo("RETROACTIVE_MSA_ADDENDUM");

        String storedCategory = jdbc.queryForObject(
                "SELECT business_category FROM quote.lifecycle_change_lines WHERE lifecycle_change_id = ?",
                String.class,
                created.getId());
        assertThat(storedCategory).isEqualTo("TERMS_AND_CONDITIONS");
    }

    @Test
    @DisplayName("Backdated request without reason fails closed 422 BACKDATING_REASON_REQUIRED with zero DB rows persisted; null activation falls back to contractEffectiveDate")
    void backdatingGuardAndEntitlementFallbackOnPostgres16() {
        UUID contractId = UUID.randomUUID();
        CreateLifecycleChangeRequest rejected = CreateLifecycleChangeRequest.builder()
                .intent("AMEND")
                .initiationTrigger("MANUAL")
                .actionDate(LocalDate.of(2026, 12, 10))
                .contractEffectiveDate(LocalDate.of(2026, 11, 15))
                .contractId(contractId)
                .currencyCode("USD")
                .outputMode("QUOTE")
                .lines(List.of(
                        ChangeLineWrite.builder()
                                .actionCode("ADD")
                                .quantitySemantics("ABSOLUTE")
                                .startQty("0.0000")
                                .deltaQty("5.0000")
                                .endQty("5.0000")
                                .effectiveFrom(LocalDate.of(2026, 11, 15))
                                .effectiveTo(LocalDate.of(2027, 11, 14))
                                .productExternalId("sku-addon")
                                .build()
                ))
                .build();

        assertThatThrownBy(() -> service.create(rejected, "it-553-rejected"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo("BACKDATING_REASON_REQUIRED");
                });

        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM quote.lifecycle_changes WHERE contract_id = ?",
                Integer.class,
                contractId);
        assertThat(count).isZero();

        CreateLifecycleChangeRequest forwardDated = CreateLifecycleChangeRequest.builder()
                .intent("AMEND")
                .initiationTrigger("MANUAL")
                .actionDate(LocalDate.of(2026, 12, 10))
                .contractEffectiveDate(LocalDate.of(2027, 1, 1))
                .contractId(contractId)
                .currencyCode("USD")
                .outputMode("QUOTE")
                .lines(List.of(
                        ChangeLineWrite.builder()
                                .actionCode("ADD")
                                .quantitySemantics("ABSOLUTE")
                                .startQty("0.0000")
                                .deltaQty("5.0000")
                                .endQty("5.0000")
                                .effectiveFrom(LocalDate.of(2027, 1, 1))
                                .effectiveTo(LocalDate.of(2027, 12, 31))
                                .productExternalId("sku-addon")
                                .build()
                ))
                .build();

        LifecycleChangeResponse created = service.create(forwardDated, "it-553-forward").body();
        LifecycleChangeResponse loaded = service.get(created.getId());
        assertThat(loaded.getServiceActivationDate()).isNull();
        assertThat(loaded.getCustomerAcceptanceDate()).isNull();
        assertThat(loaded.getBackdatingReasonCode()).isNull();
        assertThat(loaded.getEntitlementEffectiveDate()).isEqualTo(LocalDate.of(2027, 1, 1));
    }
}
