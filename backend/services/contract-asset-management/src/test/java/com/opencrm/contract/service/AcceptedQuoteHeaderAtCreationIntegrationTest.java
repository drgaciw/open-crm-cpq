package com.opencrm.contract.service;

import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.documents.ContractHeaderBackfill;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-585 AC-S7-3 on real PostgreSQL: the quote-accepted NEW path creates the thin contract
 * header in the same transaction, using only the tenant already stored on the subscription.
 * The function is not called for ineligible rows, so the sale still commits with no header.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test", "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false", "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false", "opencrm.assets.legacy-acceptance-write-enabled=false"})
class AcceptedQuoteHeaderAtCreationIntegrationTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired AcceptedQuoteSubscriptionService acceptedQuotes;
    @Autowired JdbcTemplate jdbc;

    @Test
    void newSaleWithTenantAndCanonicalCustomerCreatesHeaderAtCreation() throws Exception {
        String quoteId = UUID.randomUUID().toString();
        String customer = UUID.randomUUID().toString();
        long documentsBefore = count("amendment_documents");
        long outboxBefore = count("outbox_events");

        acceptedQuotes.apply(legacyNew(quoteId, customer), TENANT.toString());

        long subscriptionId = subscriptionId(quoteId);
        UUID contractId = contractId(subscriptionId);
        assertThat(contractId).isNotNull();
        assertThat(jdbc.queryForObject("SELECT tenant_id FROM subscriptions WHERE id = ?",
                UUID.class, subscriptionId)).isEqualTo(TENANT);
        Map<String, Object> header = jdbc.queryForMap("""
                SELECT tenant_id, contract_number, customer_account_id, status, created_by
                FROM contracts WHERE id = ?
                """, contractId);
        assertThat(header.get("tenant_id")).isEqualTo(TENANT);
        assertThat(header.get("customer_account_id")).isEqualTo(UUID.fromString(customer));
        assertThat(header.get("contract_number")).isEqualTo("C-" + subscriptionUuid(subscriptionId));
        assertThat(header.get("status")).isEqualTo("ACTIVE");
        assertThat(header.get("created_by")).isEqualTo(ContractHeaderBackfill.CREATION_ACTOR);
        assertThat(count("amendment_documents")).isEqualTo(documentsBefore);
        assertThat(count("outbox_events")).isEqualTo(outboxBefore);
    }

    @Test
    void replayingTheSameNewSaleKeepsOneHeader() throws Exception {
        String quoteId = UUID.randomUUID().toString();
        String customer = UUID.randomUUID().toString();
        long headersBefore = countCreatedBy(ContractHeaderBackfill.CREATION_ACTOR);

        acceptedQuotes.apply(legacyNew(quoteId, customer), TENANT.toString());
        UUID first = contractId(subscriptionId(quoteId));
        acceptedQuotes.apply(legacyNew(quoteId, customer), TENANT.toString());
        UUID second = contractId(subscriptionId(quoteId));

        assertThat(first).isNotNull();
        assertThat(second).isEqualTo(first);
        assertThat(count("SELECT count(*) FROM contracts WHERE contract_number = ?",
                "C-" + subscriptionUuid(subscriptionId(quoteId)))).isEqualTo(1L);
        assertThat(countCreatedBy(ContractHeaderBackfill.CREATION_ACTOR)).isEqualTo(headersBefore + 1);
    }

    @Test
    void newSaleWithoutTenantLeavesContractIdNullAndStillCommits() throws Exception {
        String quoteId = UUID.randomUUID().toString();
        long contractsBefore = count("contracts");

        acceptedQuotes.apply(legacyNew(quoteId, UUID.randomUUID().toString()), null);

        long subscriptionId = subscriptionId(quoteId);
        assertThat(jdbc.queryForObject("SELECT tenant_id FROM subscriptions WHERE id = ?",
                UUID.class, subscriptionId)).isNull();
        assertThat(contractId(subscriptionId)).isNull();
        assertThat(count("contracts")).isEqualTo(contractsBefore);
    }

    @Test
    void newSaleWithNonUuidCustomerLeavesContractIdNullAndStillCommits() throws Exception {
        String quoteId = UUID.randomUUID().toString();
        long contractsBefore = count("contracts");

        acceptedQuotes.apply(legacyNew(quoteId, "C-001"), TENANT.toString());

        long subscriptionId = subscriptionId(quoteId);
        assertThat(jdbc.queryForObject("SELECT tenant_id FROM subscriptions WHERE id = ?",
                UUID.class, subscriptionId)).isEqualTo(TENANT);
        assertThat(contractId(subscriptionId)).isNull();
        assertThat(count("contracts")).isEqualTo(contractsBefore);
    }

    private static QuoteAcceptedEvent legacyNew(String quoteId, String customerId) throws Exception {
        QuoteAcceptedEvent event = AcceptedRampValidatorTest.fixture("ramp-new");
        event.setQuoteId(quoteId);
        if (event.getQuote() != null) {
            event.getQuote().setQuoteId(quoteId);
        }
        event.setCustomerId(customerId);
        if (event.getCustomer() != null) {
            event.getCustomer().setCustomerId(customerId);
        }
        event.getLineItems().getFirst().setRamp(null);
        event.getLineItems().getFirst().setProductType(null);
        return event;
    }

    private long subscriptionId(String quoteId) {
        return jdbc.queryForObject("SELECT id FROM subscriptions WHERE subscription_number = ?",
                Long.class, "SUB-" + quoteId);
    }

    private String subscriptionUuid(long subscriptionId) {
        return jdbc.queryForObject("SELECT uuid FROM subscriptions WHERE id = ?",
                String.class, subscriptionId);
    }

    private UUID contractId(long subscriptionId) {
        return jdbc.queryForObject("SELECT contract_id FROM subscriptions WHERE id = ?",
                UUID.class, subscriptionId);
    }

    private long countCreatedBy(String actor) {
        return count("SELECT count(*) FROM contracts WHERE created_by = ?", actor);
    }

    private long count(String table) {
        Long value = jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
        return value == null ? 0L : value;
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }
}