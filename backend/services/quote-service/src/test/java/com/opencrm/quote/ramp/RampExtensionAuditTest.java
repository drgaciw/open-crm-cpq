package com.opencrm.quote.ramp;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.lineitem.*;
import com.opencrm.quote.quote.*;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

/** DRG-716: a saved quote term extension is a P04 commercial decision with exactly one audit row. */
@DisplayName("DRG-716 term extension P04 audit")
class RampExtensionAuditTest {
    final QuoteRepository quotes = mock(QuoteRepository.class);
    final QuoteLineItemRepository lines = mock(QuoteLineItemRepository.class);
    final RampScheduleGuard guard = mock(RampScheduleGuard.class);
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final RampPricingProperties properties = new RampPricingProperties();
    Quote quote;
    QuoteLineItem line;
    RampScheduleQueryService service;

    @BeforeEach void setup() {
        properties.setEnabled(true);
        quote = Quote.builder().quoteNumber("Q-7").durationInMonths(12).version(3L)
                .startDate(LocalDate.of(2027, 1, 31)).endDate(LocalDate.of(2028, 1, 30)).build();
        quote.setId(7L);
        line = QuoteLineItem.builder().quote(quote).productExternalId("seats").quantity(2)
                .billingFrequency("MONTHLY").lineItemType("SAAS_SEAT_NAMED")
                .listPrice(new BigDecimal("40")).build();
        line.setId(9L);
        when(quotes.findByIdAndDeletedFalse(7L)).thenReturn(Optional.of(quote));
        when(lines.findByIdAndDeletedFalse(9L)).thenReturn(Optional.of(line));
        when(lines.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(7L)).thenReturn(List.of(line));
        when(quotes.saveAndFlush(quote)).thenAnswer(call -> { quote.setVersion(4L); return quote; });
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);
        // ADR-016: the acting user comes from the verified token, not from the request body.
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("oid-seller-716", null, "ROLE_USER"));
        var expander = new RampEscalatorExpander();
        var lineService = new QuoteLineItemService(lines, quotes,
                new RampScheduleAttacher(properties, new RampScheduleValidator(), expander), guard,
                new QuoteTermExtensionAuditWriter(jdbc, new CurrentActor("service:quote-service", false)),
                mock(com.opencrm.common.event.OutboxEventPublisher.class));
        org.springframework.test.util.ReflectionTestUtils.setField(lineService, "entityManager",
                mock(jakarta.persistence.EntityManager.class));
        service = new RampScheduleQueryService(quotes, properties, expander, lineService);
    }

    @AfterEach void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("a paired save inserts exactly one QUOTE_TERM_EXTENSION row attributed to the caller")
    void pairedSaveRecordsOneTermExtensionDecision() {
        service.extend(7L, RampExtensionSaveTest.request());

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> inputs = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> outputs = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(1)).update(sql.capture(), eq(7L), eq("Q-7"), eq("QUOTE_TERM_EXTENSION"),
                eq("oid-seller-716"), eq("quote-term-extension/v1"), eq("EXTEND_TERM"), eq("RAMP_EXTEND"),
                isNull(), isNull(), inputs.capture(), outputs.capture());
        assertThat(sql.getValue()).startsWith("INSERT INTO commercial_decision_audit");
        assertThat(inputs.getValue()).isEqualTo("{\"quoteId\":7,\"lineItemId\":9,\"expectedQuoteVersion\":3,"
                + "\"previousDurationInMonths\":12,\"startDate\":\"2027-01-31\",\"previousEndDate\":\"2028-01-30\"}");
        assertThat(outputs.getValue()).isEqualTo("{\"durationInMonths\":24,\"endDate\":\"2029-01-30\","
                + "\"quoteVersion\":4,\"schedulePeriodCount\":2}");
        assertThat(inputs.getValue()).doesNotContain("Price").doesNotContain("unitPrice");
    }

    @Test
    @DisplayName("a continuation quote records its target subscription; never a fabricated sentinel")
    void continuationQuoteRecordsTargetSubscription() {
        quote.setTargetSubscriptionNumber("SUB-716");
        service.extend(7L, RampExtensionSaveTest.request());
        verify(jdbc).update(anyString(), eq(7L), eq("Q-7"), eq("QUOTE_TERM_EXTENSION"), eq("oid-seller-716"),
                any(), any(), any(), eq("SUB-716"), isNull(), any(), any());
    }

    @Test
    @DisplayName("without a verified caller the row is attributed to the service, never to a body field")
    void noCallerIsAttributedToTheService() {
        SecurityContextHolder.clearContext();
        service.extend(7L, RampExtensionSaveTest.request());
        verify(jdbc).update(anyString(), any(), any(), any(), eq("service:quote-service"),
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("an insert that writes zero rows fails the save closed")
    void zeroRowInsertThrows() {
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0);
        assertThatThrownBy(() -> service.extend(7L, RampExtensionSaveTest.request()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("term extension");
    }

    @Test
    @DisplayName("a stale version is a 409 and records nothing")
    void staleVersionRecordsNothing() {
        var request = RampExtensionSaveTest.request();
        request.setExpectedQuoteVersion(2L);
        assertThatThrownBy(() -> service.extend(7L, request)).isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getStatus().value()).isEqualTo(409))
                .extracting("errorCode").isEqualTo("QUOTE_VERSION_CONFLICT");
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("a flush-time version race is a 409 and records nothing")
    void flushRaceRecordsNothing() {
        when(quotes.saveAndFlush(quote)).thenThrow(new org.springframework.dao.OptimisticLockingFailureException("raced"));
        assertThatThrownBy(() -> service.extend(7L, RampExtensionSaveTest.request()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo("QUOTE_VERSION_CONFLICT");
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("an unpaired preview writes nothing")
    void unpairedPreviewRecordsNothing() {
        var request = RampExtensionSaveTest.request();
        request.setLineItemId(null);
        request.setExpectedQuoteVersion(null);
        assertThat(service.extend(7L, request).getQuoteVersion()).isNull();
        verifyNoInteractions(jdbc);
        verify(quotes, never()).saveAndFlush(any());
    }
}
