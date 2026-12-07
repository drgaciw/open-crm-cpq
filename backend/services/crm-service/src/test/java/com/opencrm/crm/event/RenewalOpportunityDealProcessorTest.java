package com.opencrm.crm.event;

import com.opencrm.common.event.KafkaInbox;
import com.opencrm.common.event.dto.RenewalOpportunityCreatedEvent;
import com.opencrm.crm.contact.ContactRepository;
import com.opencrm.crm.deal.Deal;
import com.opencrm.crm.deal.DealCurrencyConverter;
import com.opencrm.crm.deal.DealMapper;
import com.opencrm.crm.deal.DealRepository;
import com.opencrm.crm.deal.DealService;
import com.opencrm.crm.deal.DealStage;
import com.opencrm.crm.deal.DealType;
import com.opencrm.crm.organization.Organization;
import com.opencrm.crm.organization.OrganizationRepository;
import com.opencrm.crm.outbox.CrmDomainEvents;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for {@link RenewalOpportunityDealProcessor} and {@link DealService#createRenewalDeal} (DRG-462 / BC-07-05 Slice 3). */
@Tag("unit")
@ExtendWith(MockitoExtension.class)
@DisplayName("crm RenewalOpportunityDealProcessor (DRG-462)")
class RenewalOpportunityDealProcessorTest {

    @Mock DealRepository dealRepository;
    @Mock ContactRepository contactRepository;
    @Mock OrganizationRepository organizationRepository;
    @Mock DealMapper dealMapper;
    @Mock DealCurrencyConverter currencyConverter;
    @Mock KafkaInbox kafkaInbox;
    @Mock CrmDomainEvents domainEvents;

    private RenewalOpportunityDealProcessor processor;

    @BeforeEach
    void setUp() {
        DealService dealService = new DealService(
                dealRepository, contactRepository, organizationRepository, dealMapper, currencyConverter, domainEvents);
        processor = new RenewalOpportunityDealProcessor(dealRepository, dealService, kafkaInbox);
    }

    @Test
    @DisplayName("creates RENEWAL deal in PROSPECTING linked to resolved organization with BC-09 uplift provenance and emits DealCreated")
    void createsRenewalDealWithOrganizationAndEmitsDealCreated() {
        RenewalOpportunityCreatedEvent event = sampleEvent("ro-1", "ctr-1", "C-2026-001", "ORG-UUID-1", "EUR");
        Organization org = Organization.builder().uuid("org-uuid-1").name("Acme Corp").build();

        String expectedKey = "renewal-opportunity:ro-1";
        when(kafkaInbox.claimKey(RenewalOpportunityDealProcessor.CLAIM_NAMESPACE, expectedKey)).thenReturn(true);
        when(dealRepository.findByRenewalDedupeKeyAndDeletedFalse(expectedKey)).thenReturn(Optional.empty());
        when(organizationRepository.findByUuidIgnoreCase("ORG-UUID-1")).thenReturn(Optional.of(org));
        when(dealRepository.saveAndFlush(any(Deal.class))).thenAnswer(inv -> {
            Deal d = inv.getArgument(0);
            d.setUuid("deal-uuid-1");
            return d;
        });

        RenewalOpportunityOutcome outcome = processor.createRenewalDeal(event);

        assertThat(outcome).isEqualTo(RenewalOpportunityOutcome.CREATED);

        ArgumentCaptor<Deal> captor = ArgumentCaptor.forClass(Deal.class);
        verify(dealRepository).saveAndFlush(captor.capture());
        Deal saved = captor.getValue();
        assertThat(saved.getName()).contains("C-2026-001");
        assertThat(saved.getOrganization()).isSameAs(org);
        assertThat(saved.getType()).isEqualTo(DealType.RENEWAL);
        assertThat(saved.getStage()).isEqualTo(DealStage.PROSPECTING);
        assertThat(saved.getAmount()).isEqualByComparingTo("54000.00");
        assertThat(saved.getCurrency()).isEqualTo("EUR");
        assertThat(saved.getExpectedCloseDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(saved.getTermMonths()).isEqualTo(12);
        assertThat(saved.getSourceContractId()).isEqualTo("ctr-1");
        assertThat(saved.getSourceTermEnd()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(saved.getRenewalOpportunityId()).isEqualTo("ro-1");
        assertThat(saved.getRenewalDedupeKey()).isEqualTo(expectedKey);
        assertThat(saved.getDescription())
                .contains("contractNumber=C-2026-001")
                .contains("priorArr=50000.00 EUR")
                .contains("upliftedArr=54000.00 EUR")
                .contains("upliftMode=UPLIFT_PCT")
                .contains("upliftPercentPoints=8.0000")
                .contains("upliftBasis=CONTRACTED_NET")
                .contains("upliftPrecedenceLevel=AGREEMENT")
                .contains("capApplied=false")
                .contains("floorApplied=false")
                .contains("renewalPolicyId=pol-1")
                .contains("renewalPolicyVersion=2");

        verify(currencyConverter).freeze(saved, event.createdAt());
        verify(domainEvents).dealCreated(saved);
    }

    @Test
    @DisplayName("gracefully creates deal with null organization and USD default when org is absent and currency is blank")
    void createsRenewalDealGracefullyWhenOrganizationMissingAndCurrencyBlank() {
        RenewalOpportunityCreatedEvent event = sampleEvent("ro-2", "ctr-2", "C-2026-002", "missing-org", " ");

        when(kafkaInbox.claimKey(RenewalOpportunityDealProcessor.CLAIM_NAMESPACE, "renewal-opportunity:ro-2"))
                .thenReturn(true);
        when(dealRepository.findByRenewalDedupeKeyAndDeletedFalse("renewal-opportunity:ro-2"))
                .thenReturn(Optional.empty());
        when(organizationRepository.findByUuidIgnoreCase("missing-org")).thenReturn(Optional.empty());
        when(dealRepository.saveAndFlush(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        RenewalOpportunityOutcome outcome = processor.createRenewalDeal(event);

        assertThat(outcome).isEqualTo(RenewalOpportunityOutcome.CREATED);
        ArgumentCaptor<Deal> captor = ArgumentCaptor.forClass(Deal.class);
        verify(dealRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getOrganization()).isNull();
        assertThat(captor.getValue().getCurrency()).isEqualTo("USD");
        verify(domainEvents).dealCreated(captor.getValue());
    }

    @Test
    @DisplayName("returns DUPLICATE without saving deal or emitting DealCreated when inbox already claimed")
    void skipsDuplicateWhenInboxAlreadyClaimed() {
        RenewalOpportunityCreatedEvent event = sampleEvent("ro-dup-1", "ctr-1", "C-1", "org-1", "USD");
        when(kafkaInbox.claimKey(RenewalOpportunityDealProcessor.CLAIM_NAMESPACE, "renewal-opportunity:ro-dup-1"))
                .thenReturn(false);

        RenewalOpportunityOutcome outcome = processor.createRenewalDeal(event);

        assertThat(outcome).isEqualTo(RenewalOpportunityOutcome.DUPLICATE);
        verify(dealRepository, never()).saveAndFlush(any());
        verify(domainEvents, never()).dealCreated(any());
    }

    @Test
    @DisplayName("returns DUPLICATE without saving deal or emitting DealCreated when active deal already exists for dedupe key")
    void skipsDuplicateWhenActiveDealAlreadyExists() {
        RenewalOpportunityCreatedEvent event = sampleEvent("ro-dup-2", "ctr-1", "C-1", "org-1", "USD");
        when(kafkaInbox.claimKey(RenewalOpportunityDealProcessor.CLAIM_NAMESPACE, "renewal-opportunity:ro-dup-2"))
                .thenReturn(true);
        when(dealRepository.findByRenewalDedupeKeyAndDeletedFalse("renewal-opportunity:ro-dup-2"))
                .thenReturn(Optional.of(Deal.builder().name("Existing").build()));

        RenewalOpportunityOutcome outcome = processor.createRenewalDeal(event);

        assertThat(outcome).isEqualTo(RenewalOpportunityOutcome.DUPLICATE);
        verify(dealRepository, never()).saveAndFlush(any());
        verify(domainEvents, never()).dealCreated(any());
    }

    @Test
    @DisplayName("dedupeKey falls back to tenantId:contractId:currentEndDate when renewalOpportunityId is blank")
    void dedupeKeyFallbackFormat() {
        RenewalOpportunityCreatedEvent fallbackEvent = new RenewalOpportunityCreatedEvent(
                " ", "ctr-9", "C-9", "ten-9", "org-9", null,
                LocalDate.of(2027, 6, 30), LocalDate.of(2027, 7, 1), LocalDate.of(2028, 6, 30), 12,
                "USD", new BigDecimal("1000.00"), new BigDecimal("1000.00"),
                "SAME", BigDecimal.ZERO, "CONTRACTED_NET", "DEFAULT",
                false, false, null, null, "actor", Instant.parse("2026-11-01T00:00:00Z"));

        assertThat(RenewalOpportunityDealProcessor.dedupeKey(fallbackEvent))
                .isEqualTo("ten-9:ctr-9:2027-06-30");
    }

    static RenewalOpportunityCreatedEvent sampleEvent(
            String renewalOppId, String contractId, String contractNumber, String accountId, String currency) {
        return new RenewalOpportunityCreatedEvent(
                renewalOppId,
                contractId,
                contractNumber,
                "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                accountId,
                "CUST-EXT-1",
                LocalDate.of(2026, 12, 31),
                LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 12, 31),
                12,
                currency,
                new BigDecimal("50000.00"),
                new BigDecimal("54000.00"),
                "UPLIFT_PCT",
                new BigDecimal("8.0000"),
                "CONTRACTED_NET",
                "AGREEMENT",
                false,
                false,
                "pol-1",
                2,
                "am-1",
                Instant.parse("2026-11-01T12:00:00Z"));
    }
}
