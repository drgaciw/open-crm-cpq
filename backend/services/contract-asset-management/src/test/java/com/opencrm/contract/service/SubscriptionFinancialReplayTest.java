package com.opencrm.contract.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.KafkaInbox;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.contract.documents.ContractHeaderBackfill;
import com.opencrm.contract.domain.AppliedQuoteAcceptance;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionRatePeriod;
import com.opencrm.contract.event.QuoteAcceptedEventConsumer;
import com.opencrm.contract.repository.AppliedQuoteAcceptanceRepository;
import com.opencrm.contract.repository.SubscriptionRatePeriodRepository;
import com.opencrm.contract.repository.SubscriptionRepository;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SubscriptionFinancialReplayTest {
    @Test
    void redeliveryPreservesOneRateScheduleAndConflictingReplayIsRejected() throws Exception {
        checkReplay("accepted-quote-financial.json", true);
    }

    @Test
    void flatAcceptanceShouldCreateTheSubscription() throws Exception {
        checkReplay("flat-quote-financial.json", false);
    }

    private QuoteAcceptedEvent flatQuoteFixture() throws Exception {
        var mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        var fixture = Path.of("../../contracts/scenarios/flat-quote-financial.json");
        return mapper.treeToValue(mapper.readTree(fixture.toFile()).required("quoteAccepted"), QuoteAcceptedEvent.class);
    }

    @Test
    void flatPricingAlsoSupportsTermYearsWithoutExitArr() throws Exception {
        var event = flatQuoteFixture();
        event.getPricing().setAcv(new BigDecimal("1015.80"));
        var result = new AcceptedRampValidator().validate(event, null, 0);
        assertThat(result.exitMrr()).isEqualByComparingTo("84.65");
        assertThat(result.periods()).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"arr", "acv", "tcv", "exit", "amendment", "quantity", "unitPrice", "sourceLine"})
    void implicitPeriodsCannotExcuseMismatchedFacts(String changed) throws Exception {
        var event = flatQuoteFixture();
        var line = event.getLineItems().getFirst();
        switch (changed) {
            case "arr" -> event.getPricing().setArr(new BigDecimal("1015.81"));
            case "acv" -> event.getPricing().setAcv(new BigDecimal("169.31"));
            case "tcv" -> event.getPricing().setTcv(new BigDecimal("2031.61"));
            case "exit" -> event.getPricing().setExitArr(new BigDecimal("1015.81"));
            case "amendment" -> event.getDeal().setDealType("AMENDMENT");
            case "quantity" -> line.setQuantity(4);
            case "unitPrice" -> line.setNetPrice(new BigDecimal("20.00"));
            case "sourceLine" -> line.setSourceSubscriptionLineUuid(line.getLineUuid());
            default -> throw new AssertionError(changed);
        }
        assertThatThrownBy(() -> new AcceptedRampValidator().validate(event, null, 0))
                .isInstanceOf(NonRetryableEventException.class);
    }

    private void checkReplay(String scenario, boolean ramp) throws Exception {
        var mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        var fixture = Path.of("../../contracts/scenarios", scenario);
        var accepted = mapper.readTree(fixture.toFile()).required("quoteAccepted");
        var subscriptions = mock(SubscriptionRepository.class);
        var rates = mock(SubscriptionRatePeriodRepository.class);
        var ledger = mock(AppliedQuoteAcceptanceRepository.class);
        var entries = new HashMap<String, AppliedQuoteAcceptance>();
        when(ledger.findByAcceptedQuoteId(anyString())).thenAnswer(call -> Optional.ofNullable(entries.get(call.getArgument(0))));
        when(ledger.save(any())).thenAnswer(call -> {
            AppliedQuoteAcceptance row = call.getArgument(0);
            entries.put(row.getAcceptedQuoteId(), row);
            return row;
        });
        when(subscriptions.save(any())).thenAnswer(call -> {
            Subscription row = call.getArgument(0);
            row.setId(7L);
            return row;
        });
        var service = new AcceptedQuoteSubscriptionService(subscriptions, rates, ledger,
                new AcceptedRampValidator(), mapper, mock(JdbcTemplate.class), mock(ContractHeaderBackfill.class));
        // Different offsets bypass transport deduplication, exercising the commercial digest.
        var inbox = mock(KafkaInbox.class);
        when(inbox.claim(anyString(), any())).thenReturn(true);
        var consumer = new QuoteAcceptedEventConsumer(mapper, inbox, service);
        String topic = KafkaTopics.QUOTE_STATUS_ACCEPTED;
        String key = accepted.required("quoteId").asText();
        consumer.handleQuoteAccepted(new ConsumerRecord<>(topic, 0, 1, key, accepted.toString()));
        consumer.handleQuoteAccepted(new ConsumerRecord<>(topic, 0, 2, key, accepted.toString()));
        ((ObjectNode) accepted.required("pricing")).put("tcv", new BigDecimal("2271.49"));
        assertThatThrownBy(() -> consumer.handleQuoteAccepted(new ConsumerRecord<>(topic, 0, 3, key, accepted.toString())))
                .isInstanceOf(NonRetryableEventException.class).hasMessageContaining("changed commercial facts");

        verify(ledger).save(any());
        var root = ArgumentCaptor.forClass(Subscription.class);
        verify(subscriptions).save(root.capture());
        assertThat(root.getValue().getQuoteId()).isEqualTo(key);
        assertThat(root.getValue().getCurrencyCode()).isEqualTo("EUR");
        assertThat(root.getValue().getArr()).isEqualByComparingTo("1015.80");
        assertThat(root.getValue().getMrr()).isEqualByComparingTo("84.65");
        ArgumentCaptor<List<SubscriptionRatePeriod>> saved = ArgumentCaptor.captor();
        verify(rates).saveAll(saved.capture());
        var periods = saved.getValue();
        assertThat(periods).hasSize(ramp ? 3 : 2).allSatisfy(period -> {
            assertThat(period.getSubscriptionId()).isEqualTo(7L);
            assertThat(period.getAcceptedQuoteId()).isEqualTo(key);
            assertThat(period.getPeriodAmount()).isEqualByComparingTo(period.getNetUnitPrice()
                    .multiply(period.getQuantity()).multiply(BigDecimal.valueOf(period.getMonths())));
        });
        assertThat(periods.stream().map(SubscriptionRatePeriod::getPeriodAmount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(ramp ? "2271.48" : "2031.60");
        assertThat(periods.stream().filter(p -> p.getEndDate().equals(root.getValue().getEndDate()))
                .map(SubscriptionRatePeriod::getAnnualRunRate).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(ramp ? "1255.68" : "1015.80");
    }
}
