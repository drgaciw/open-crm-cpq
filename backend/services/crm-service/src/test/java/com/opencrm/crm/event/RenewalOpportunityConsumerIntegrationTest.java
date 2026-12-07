package com.opencrm.crm.event;

import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.dto.RenewalOpportunityCreatedEvent;
import com.opencrm.crm.BaseIntegrationTest;
import com.opencrm.crm.deal.Deal;
import com.opencrm.crm.deal.DealRepository;
import com.opencrm.crm.deal.DealStage;
import com.opencrm.crm.deal.DealType;
import com.opencrm.crm.organization.Organization;
import com.opencrm.crm.organization.OrganizationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-462 / BC-07-05 Slice 3 PostgreSQL 16 integration tests for CRM renewal opportunity creation:
 * real {@code KafkaInbox}, {@code V27} {@code crm.deals} columns + partial unique index, {@code crm.outbox_events}
 * {@code DealCreated} emission, duplicate redelivery idempotency, missing-org graceful handling, multi-term /
 * cross-contract isolation, and default feature-flag gating ({@code opencrm.crm.renewal-opportunity.kafka.enabled=false}).
 */
@DisplayName("DRG-462: CRM renewal opportunity consumer & idempotency IT")
class RenewalOpportunityConsumerIntegrationTest extends BaseIntegrationTest {

    @Autowired RenewalOpportunityDealProcessor processor;
    @Autowired DealRepository dealRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired ApplicationContext applicationContext;
    @Autowired ObjectMapper objectMapper;

    @BeforeEach
    void clearInbox() {
        jdbcTemplate.update("DELETE FROM crm.processed_events WHERE consumer_group = ?",
                RenewalOpportunityDealProcessor.CLAIM_NAMESPACE);
    }

    @Test
    @DisplayName("Kafka listener bean is absent by default when opencrm.crm.renewal-opportunity.kafka.enabled is false")
    void kafkaListenerIsDisabledByDefault() {
        assertThat(applicationContext.getBeansOfType(RenewalOpportunityKafkaListener.class)).isEmpty();
    }

    @Test
    @DisplayName("happy path with organization: creates RENEWAL deal, persists V27 link columns, emits DealCreated once, ignores duplicate redelivery")
    void happyPathWithOrganizationAndDuplicateIdempotency() {
        Organization org = organizationRepository.saveAndFlush(Organization.builder()
                .name("Renewal Account Co")
                .build());

        String renewalOppId = UUID.randomUUID().toString();
        String contractId = UUID.randomUUID().toString();
        RenewalOpportunityCreatedEvent event = event(
                renewalOppId, contractId, "C-REN-100", org.getUuid().toUpperCase(),
                LocalDate.of(2026, 12, 31), new BigDecimal("50000.00"), new BigDecimal("54000.00"), "EUR");

        // Round-trip through Jackson 3 ObjectMapper just like RenewalOpportunityKafkaListener does
        String json = objectMapper.writeValueAsString(event);
        RenewalOpportunityCreatedEvent deserialized = objectMapper.readValue(json, RenewalOpportunityCreatedEvent.class);

        assertThat(processor.createRenewalDeal(deserialized)).isEqualTo(RenewalOpportunityOutcome.CREATED);

        String dedupeKey = "renewal-opportunity:" + renewalOppId;
        Deal saved = dealRepository.findByRenewalDedupeKeyAndDeletedFalse(dedupeKey).orElseThrow();
        assertThat(saved.getType()).isEqualTo(DealType.RENEWAL);
        assertThat(saved.getStage()).isEqualTo(DealStage.PROSPECTING);
        assertThat(saved.getAmount()).isEqualByComparingTo("54000.00");
        assertThat(saved.getCurrency()).isEqualTo("EUR");
        assertThat(saved.getExpectedCloseDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(saved.getTermMonths()).isEqualTo(12);
        assertThat(saved.getSourceContractId()).isEqualTo(contractId);
        assertThat(saved.getSourceTermEnd()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(saved.getRenewalOpportunityId()).isEqualTo(renewalOppId);
        assertThat(saved.getRenewalDedupeKey()).isEqualTo(dedupeKey);
        assertThat(saved.getOrganization()).isNotNull();
        assertThat(saved.getOrganization().getUuid()).isEqualTo(org.getUuid());
        assertThat(saved.getName()).contains("C-REN-100");
        assertThat(saved.getDescription())
                .contains("priorArr=50000.00 EUR")
                .contains("upliftedArr=54000.00 EUR")
                .contains("upliftMode=UPLIFT_PCT")
                .contains("upliftPrecedenceLevel=AGREEMENT");

        List<Map<String, Object>> outboxRows = jdbcTemplate.queryForList(
                "SELECT aggregate_type, aggregate_id, topic, published FROM crm.outbox_events WHERE aggregate_id = ?",
                saved.getUuid());
        assertThat(outboxRows).hasSize(1);
        assertThat(outboxRows.getFirst().get("aggregate_type")).isEqualTo("Deal");
        assertThat(outboxRows.getFirst().get("topic")).isEqualTo(KafkaTopics.DEAL_CREATED);
        assertThat(outboxRows.getFirst().get("published")).isEqualTo(false);

        // Duplicate redelivery returns DUPLICATE and creates zero extra deals or outbox rows
        assertThat(processor.createRenewalDeal(deserialized)).isEqualTo(RenewalOpportunityOutcome.DUPLICATE);
        assertThat(dealRepository.count()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM crm.outbox_events WHERE topic = ?",
                Integer.class, KafkaTopics.DEAL_CREATED)).isEqualTo(1);
    }

    @Test
    @DisplayName("missing organization creates RENEWAL deal gracefully with null organization")
    void createsRenewalDealWhenOrganizationAbsent() {
        String renewalOppId = UUID.randomUUID().toString();
        String contractId = UUID.randomUUID().toString();
        RenewalOpportunityCreatedEvent event = event(
                renewalOppId, contractId, "C-NO-ORG", UUID.randomUUID().toString(),
                LocalDate.of(2026, 12, 31), new BigDecimal("25000.00"), new BigDecimal("26250.00"), "USD");

        assertThat(processor.createRenewalDeal(event)).isEqualTo(RenewalOpportunityOutcome.CREATED);

        Deal saved = dealRepository.findByRenewalDedupeKeyAndDeletedFalse("renewal-opportunity:" + renewalOppId)
                .orElseThrow();
        assertThat(saved.getOrganization()).isNull();
        assertThat(saved.getType()).isEqualTo(DealType.RENEWAL);
        assertThat(saved.getAmount()).isEqualByComparingTo("26250.00");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM crm.outbox_events WHERE aggregate_id = ? AND topic = ?",
                Integer.class, saved.getUuid(), KafkaTopics.DEAL_CREATED)).isEqualTo(1);
    }

    @Test
    @DisplayName("distinct terms on the same contract and distinct contracts create separate renewal deals")
    void multiTermAndCrossContractIsolation() {
        String contractA = UUID.randomUUID().toString();
        String contractB = UUID.randomUUID().toString();
        RenewalOpportunityCreatedEvent term1 = event(
                UUID.randomUUID().toString(), contractA, "C-MULTI-A", null,
                LocalDate.of(2026, 12, 31), new BigDecimal("10000.00"), new BigDecimal("10500.00"), "USD");
        RenewalOpportunityCreatedEvent term2 = event(
                UUID.randomUUID().toString(), contractA, "C-MULTI-A", null,
                LocalDate.of(2027, 12, 31), new BigDecimal("10500.00"), new BigDecimal("11025.00"), "USD");
        RenewalOpportunityCreatedEvent otherContract = event(
                UUID.randomUUID().toString(), contractB, "C-MULTI-B", null,
                LocalDate.of(2026, 12, 31), new BigDecimal("20000.00"), new BigDecimal("21000.00"), "USD");

        assertThat(processor.createRenewalDeal(term1)).isEqualTo(RenewalOpportunityOutcome.CREATED);
        assertThat(processor.createRenewalDeal(term2)).isEqualTo(RenewalOpportunityOutcome.CREATED);
        assertThat(processor.createRenewalDeal(otherContract)).isEqualTo(RenewalOpportunityOutcome.CREATED);

        assertThat(dealRepository.count()).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM crm.outbox_events WHERE topic = ?",
                Integer.class, KafkaTopics.DEAL_CREATED)).isEqualTo(3);
    }

    private static RenewalOpportunityCreatedEvent event(
            String renewalOppId, String contractId, String contractNumber, String accountId,
            LocalDate currentEndDate, BigDecimal priorArr, BigDecimal upliftedArr, String currency) {
        return new RenewalOpportunityCreatedEvent(
                renewalOppId,
                contractId,
                contractNumber,
                "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                accountId,
                "CUST-IT",
                currentEndDate,
                currentEndDate.plusDays(1),
                currentEndDate.plusYears(1),
                12,
                currency,
                priorArr,
                upliftedArr,
                "UPLIFT_PCT",
                new BigDecimal("8.0000"),
                "CONTRACTED_NET",
                "AGREEMENT",
                false,
                false,
                UUID.randomUUID().toString(),
                1,
                "am-it",
                Instant.parse("2026-11-01T12:00:00Z"));
    }
}
