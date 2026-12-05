package com.opencrm.quote.lineitem;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.QuoteLineAddedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.ramp.RampEscalatorExpander;
import com.opencrm.quote.ramp.RampPricingProperties;
import com.opencrm.quote.ramp.RampScheduleAttacher;
import com.opencrm.quote.ramp.RampScheduleGuard;
import com.opencrm.quote.ramp.RampScheduleValidator;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-448 / BC-05-02. AddLine, RemoveLine and GroupLines compose a quote from validated configurations.
 *
 * <ul>
 *   <li>AC1: a line references exactly one frozen ConfigurationHash (set at AddLine, never swapped).</li>
 *   <li>AC2: LineNumber is stable: assigned once per quote, never reused or renumbered.</li>
 *   <li>AC3: AddLine writes QuoteLineAdded to the outbox in its transaction.</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("DRG-448 / BC-05-02: compose a quote from frozen configurations")
class QuoteLineCompositionTest {

    private static final long QUOTE_ID = 1L;
    /** A ConfigurationHash as configuration-engine computes it: lowercase-hex SHA-256 (DRG-428). */
    private static final String HASH = "0123456789abcdef".repeat(4);
    private static final String OTHER_HASH = "fedcba9876543210".repeat(4);

    @Mock
    private QuoteLineItemRepository lines;
    @Mock
    private QuoteRepository quotes;
    @Mock
    private OutboxEventPublisher outbox;

    private QuoteLineItemService service;

    @BeforeEach
    void setUp() {
        RampScheduleAttacher attacher = new RampScheduleAttacher(
                new RampPricingProperties(), new RampScheduleValidator(), new RampEscalatorExpander());
        service = new QuoteLineItemService(lines, quotes, attacher, mock(RampScheduleGuard.class),
                mock(QuoteTermExtensionAuditWriter.class), outbox);
        ReflectionTestUtils.setField(service, "entityManager", mock(EntityManager.class));
    }

    @Nested
    @DisplayName("AddLine")
    class AddLine {

        @Test
        @DisplayName("stores the frozen ConfigurationHash the line references (AC1)")
        void storesTheConfigurationHash() {
            when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote(QuoteStatus.DRAFT)));
            ArgumentCaptor<QuoteLineItem> saved = stubSave(10L);

            QuoteLineItemDto dto = service.addLineItem(QUOTE_ID, request(HASH));

            assertThat(saved.getValue().getConfigurationHash()).isEqualTo(HASH);
            assertThat(dto.getConfigurationHash()).isEqualTo(HASH);
        }

        @Test
        @DisplayName("still accepts a legacy line without a configuration")
        void acceptsAnUnconfiguredLine() {
            when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote(QuoteStatus.DRAFT)));
            ArgumentCaptor<QuoteLineItem> saved = stubSave(10L);

            QuoteLineItemDto dto = service.addLineItem(QUOTE_ID, request(null));

            assertThat(saved.getValue().getConfigurationHash()).isNull();
            assertThat(dto.getConfigurationHash()).isNull();
            assertThat(dto.getLineNumber()).isEqualTo(1);
        }

        @ParameterizedTest
        @ValueSource(strings = {"abc", "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcde",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef0", " "})
        @DisplayName("refuses a value that is not a ConfigurationHash, before writing anything")
        void refusesAMalformedHash(String hash) {
            when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote(QuoteStatus.DRAFT)));

            assertThatThrownBy(() -> service.addLineItem(QUOTE_ID, request(hash)))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getErrorCode()).isEqualTo("INVALID_CONFIGURATION_HASH");
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    });

            verify(lines, never()).save(any());
            verifyNoInteractions(outbox);
        }

        @Test
        @DisplayName("the first line of a quote is line 1")
        void firstLineIsOne() {
            when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote(QuoteStatus.DRAFT)));
            ArgumentCaptor<QuoteLineItem> saved = stubSave(10L);

            service.addLineItem(QUOTE_ID, request(HASH));

            assertThat(saved.getValue().getLineNumber()).isEqualTo(1);
        }

        @Test
        @DisplayName("continues after the highest number ever assigned, removed lines included, so none is reused (AC2)")
        void neverReusesARemovedLinesNumber() {
            when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote(QuoteStatus.DRAFT)));
            // Lines 1..3 were added and line 3 was removed: the highest number ever assigned is still 3.
            when(lines.findMaxLineNumberIncludingRemoved(QUOTE_ID)).thenReturn(3);
            ArgumentCaptor<QuoteLineItem> saved = stubSave(11L);

            QuoteLineItemDto dto = service.addLineItem(QUOTE_ID, request(HASH));

            assertThat(saved.getValue().getLineNumber()).isEqualTo(4);
            assertThat(dto.getLineNumber()).isEqualTo(4);
        }

        @Test
        @DisplayName("writes QuoteLineAdded to the outbox, with the line number and ConfigurationHash (AC3)")
        void writesQuoteLineAdded() {
            Quote quote = quote(QuoteStatus.DRAFT);
            quote.setTenantId("tenant-a");
            when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote));
            when(lines.findMaxLineNumberIncludingRemoved(QUOTE_ID)).thenReturn(1);
            stubSave(10L);

            service.addLineItem(QUOTE_ID, request(HASH));

            ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
            verify(outbox).publish(eq("Quote"), eq(String.valueOf(QUOTE_ID)),
                    eq(EventContractRegistry.QUOTE_LINE_ADDED_V1), payload.capture());
            assertThat(payload.getValue()).isInstanceOfSatisfying(QuoteLineAddedEvent.class, event -> {
                assertThat(event.getEventType()).isEqualTo("QuoteLineAdded");
                assertThat(event.getEventVersion()).isEqualTo(1);
                assertThat(event.getOccurredAt()).isNotNull();
                assertThat(event.getQuoteId()).isEqualTo("1");
                assertThat(event.getQuoteNumber()).isEqualTo("Q-448");
                assertThat(event.getTenantId()).isEqualTo("tenant-a");
                assertThat(event.getLineItemId()).isEqualTo("10");
                assertThat(event.getLineNumber()).isEqualTo(2);
                assertThat(event.getConfigurationHash()).isEqualTo(HASH);
                assertThat(event.getProductExternalId()).isEqualTo("PROD-CFG");
                assertThat(event.getQuantity()).isEqualTo(3);
            });
        }

        @Test
        @DisplayName("writes no event when the quote cannot be edited")
        void noEventWhenRefused() {
            when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote(QuoteStatus.SENT)));

            assertThatThrownBy(() -> service.addLineItem(QUOTE_ID, request(HASH)))
                    .isInstanceOfSatisfying(BusinessException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo("QUOTE_NOT_EDITABLE"));

            verify(lines, never()).save(any());
            verifyNoInteractions(outbox);
        }
    }

    @Nested
    @DisplayName("UpdateLine and RemoveLine")
    class UpdateAndRemove {

        @Test
        @DisplayName("an update without a hash keeps the line's number and ConfigurationHash")
        void updateKeepsNumberAndHash() {
            Quote quote = quote(QuoteStatus.DRAFT);
            QuoteLineItem line = line(quote, 20L, 2, HASH);
            when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote));
            when(lines.findByIdAndDeletedFalse(20L)).thenReturn(Optional.of(line));
            when(lines.save(any(QuoteLineItem.class))).thenAnswer(inv -> inv.getArgument(0));

            QuoteLineItemDto dto = service.updateLineItem(QUOTE_ID, 20L, request(null));

            assertThat(line.getLineNumber()).isEqualTo(2);
            assertThat(line.getConfigurationHash()).isEqualTo(HASH);
            assertThat(dto.getLineNumber()).isEqualTo(2);
            assertThat(dto.getConfigurationHash()).isEqualTo(HASH);
            verifyNoInteractions(outbox);
        }

        @Test
        @DisplayName("DRG-449: an update that resets the line's price drops the margin from the earlier calculate")
        void updateDropsStaleMargin() {
            Quote quote = quote(QuoteStatus.DRAFT);
            QuoteLineItem line = line(quote, 20L, 2, HASH);
            line.setMarginFraction(new java.math.BigDecimal("0.35"));
            when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote));
            when(lines.findByIdAndDeletedFalse(20L)).thenReturn(Optional.of(line));
            when(lines.save(any(QuoteLineItem.class))).thenAnswer(inv -> inv.getArgument(0));

            QuoteLineItemDto dto = service.updateLineItem(QUOTE_ID, 20L, request(null));

            assertThat(line.getMarginFraction()).isNull();
            assertThat(dto.getMarginFraction()).isNull();
        }

        @Test
        @DisplayName("an update repeating the same hash is accepted")
        void updateWithSameHash() {
            Quote quote = quote(QuoteStatus.DRAFT);
            QuoteLineItem line = line(quote, 20L, 2, HASH);
            when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote));
            when(lines.findByIdAndDeletedFalse(20L)).thenReturn(Optional.of(line));
            when(lines.save(any(QuoteLineItem.class))).thenAnswer(inv -> inv.getArgument(0));

            service.updateLineItem(QUOTE_ID, 20L, request(HASH));

            assertThat(line.getConfigurationHash()).isEqualTo(HASH);
        }

        @Test
        @DisplayName("an update cannot swap or attach a configuration: a line references exactly one (AC1)")
        void updateCannotSwapTheConfiguration() {
            Quote quote = quote(QuoteStatus.DRAFT);
            QuoteLineItem configured = line(quote, 20L, 2, HASH);
            QuoteLineItem legacy = line(quote, 21L, 3, null);
            when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote));
            when(lines.findByIdAndDeletedFalse(20L)).thenReturn(Optional.of(configured));
            when(lines.findByIdAndDeletedFalse(21L)).thenReturn(Optional.of(legacy));

            assertThatThrownBy(() -> service.updateLineItem(QUOTE_ID, 20L, request(OTHER_HASH)))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getErrorCode()).isEqualTo("LINE_CONFIGURATION_IMMUTABLE");
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    });
            assertThatThrownBy(() -> service.updateLineItem(QUOTE_ID, 21L, request(HASH)))
                    .isInstanceOfSatisfying(BusinessException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo("LINE_CONFIGURATION_IMMUTABLE"));

            assertThat(configured.getConfigurationHash()).isEqualTo(HASH);
            assertThat(legacy.getConfigurationHash()).isNull();
            verify(lines, never()).save(any());
        }

        @Test
        @DisplayName("RemoveLine soft-deletes and leaves every line number in place (AC2)")
        void removeKeepsNumbers() {
            Quote quote = quote(QuoteStatus.DRAFT);
            QuoteLineItem first = line(quote, 30L, 1, HASH);
            QuoteLineItem second = line(quote, 31L, 2, HASH);
            QuoteLineItem third = line(quote, 32L, 3, null);
            when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote));
            when(lines.findByIdAndDeletedFalse(31L)).thenReturn(Optional.of(second));

            service.removeLineItem(QUOTE_ID, 31L);

            assertThat(second.isDeleted()).isTrue();
            assertThat(List.of(first, second, third)).extracting(QuoteLineItem::getLineNumber)
                    .containsExactly(1, 2, 3);
            verifyNoInteractions(outbox);
        }
    }

    @Nested
    @DisplayName("GroupLines")
    class GroupLines {

        @Test
        @DisplayName("labels the selected lines with a trimmed group and leaves numbers and order alone")
        void labelsSelectedLines() {
            Quote quote = quote(QuoteStatus.DRAFT);
            QuoteLineItem first = line(quote, 40L, 1, HASH);
            QuoteLineItem second = line(quote, 41L, 2, HASH);
            QuoteLineItem third = line(quote, 42L, 4, null);
            third.setSortOrder(7);
            stubGroupable(quote, first, second, third);

            List<QuoteLineItemDto> result = service.groupLines(QUOTE_ID,
                    new GroupLinesRequest(List.of(40L, 42L), "  Hardware  ", 5L));

            assertThat(first.getGroupName()).isEqualTo("Hardware");
            assertThat(second.getGroupName()).isNull();
            assertThat(third.getGroupName()).isEqualTo("Hardware");
            assertThat(List.of(first, second, third)).extracting(QuoteLineItem::getLineNumber)
                    .containsExactly(1, 2, 4);
            assertThat(third.getSortOrder()).isEqualTo(7);
            assertThat(result).extracting(QuoteLineItemDto::getGroupName)
                    .containsExactly("Hardware", null, "Hardware");
            verifyNoInteractions(outbox);
        }

        @Test
        @DisplayName("a blank or absent group name ungroups the selected lines")
        void blankNameUngroups() {
            Quote quote = quote(QuoteStatus.DRAFT);
            QuoteLineItem first = line(quote, 40L, 1, HASH);
            first.setGroupName("Hardware");
            QuoteLineItem second = line(quote, 41L, 2, HASH);
            second.setGroupName("Hardware");
            stubGroupable(quote, first, second);

            service.groupLines(QUOTE_ID, new GroupLinesRequest(List.of(40L), "   ", 5L));
            service.groupLines(QUOTE_ID, new GroupLinesRequest(List.of(41L), null, 5L));

            assertThat(first.getGroupName()).isNull();
            assertThat(second.getGroupName()).isNull();
        }

        @Test
        @DisplayName("refuses a line that is not an active line of the quote, changing nothing")
        void refusesForeignLine() {
            Quote quote = quote(QuoteStatus.DRAFT);
            QuoteLineItem first = line(quote, 40L, 1, HASH);
            stubGroupable(quote, first);

            assertThatThrownBy(() -> service.groupLines(QUOTE_ID,
                    new GroupLinesRequest(List.of(40L, 99L), "Hardware", 5L)))
                    .isInstanceOfSatisfying(BusinessException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo("LINE_ITEM_QUOTE_MISMATCH"));

            assertThat(first.getGroupName()).isNull();
        }

        @Test
        @DisplayName("refuses duplicate ids")
        void refusesDuplicates() {
            assertThatThrownBy(() -> service.groupLines(QUOTE_ID,
                    new GroupLinesRequest(List.of(40L, 40L), "Hardware", 5L)))
                    .isInstanceOfSatisfying(BusinessException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo("INVALID_LINE_ITEM_SELECTION"));
            verifyNoInteractions(lines);
        }

        @Test
        @DisplayName("refuses a stale quote version with 409")
        void refusesStaleVersion() {
            Quote quote = quote(QuoteStatus.DRAFT);
            when(quotes.findByIdAndTenantIdAndDeletedFalse(eq(QUOTE_ID), isNull())).thenReturn(Optional.of(quote));

            assertThatThrownBy(() -> service.groupLines(QUOTE_ID,
                    new GroupLinesRequest(List.of(40L), "Hardware", 4L)))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getErrorCode()).isEqualTo("QUOTE_VERSION_CONFLICT");
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    });
        }

        @Test
        @DisplayName("refuses a quote that cannot be edited")
        void refusesNonEditableQuote() {
            Quote quote = quote(QuoteStatus.SENT);
            when(quotes.findByIdAndTenantIdAndDeletedFalse(eq(QUOTE_ID), isNull())).thenReturn(Optional.of(quote));

            assertThatThrownBy(() -> service.groupLines(QUOTE_ID,
                    new GroupLinesRequest(List.of(40L), "Hardware", 5L)))
                    .isInstanceOfSatisfying(BusinessException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo("QUOTE_NOT_EDITABLE"));
        }

        private void stubGroupable(Quote quote, QuoteLineItem... active) {
            when(quotes.findByIdAndTenantIdAndDeletedFalse(eq(QUOTE_ID), isNull())).thenReturn(Optional.of(quote));
            when(lines.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(QUOTE_ID)).thenReturn(List.of(active));
        }
    }

    private ArgumentCaptor<QuoteLineItem> stubSave(long id) {
        ArgumentCaptor<QuoteLineItem> captor = ArgumentCaptor.forClass(QuoteLineItem.class);
        when(lines.save(captor.capture())).thenAnswer(inv -> {
            QuoteLineItem item = inv.getArgument(0);
            item.setId(id);
            return item;
        });
        return captor;
    }

    private static Quote quote(QuoteStatus status) {
        Quote quote = Quote.builder()
                .quoteNumber("Q-448")
                .name("Configured quote")
                .customerExternalId("CUST-448")
                .status(status)
                .durationInMonths(12)
                .build();
        quote.setId(QUOTE_ID);
        quote.setVersion(5L);
        return quote;
    }

    private static QuoteLineItem line(Quote quote, long id, int lineNumber, String hash) {
        QuoteLineItem line = QuoteLineItem.builder()
                .quote(quote)
                .productExternalId("PROD-CFG")
                .quantity(1)
                .listPrice(new BigDecimal("10.00"))
                .lineNumber(lineNumber)
                .configurationHash(hash)
                .build();
        line.setId(id);
        return line;
    }

    private static LineItemCreateRequest request(String configurationHash) {
        return LineItemCreateRequest.builder()
                .productExternalId("PROD-CFG")
                .quantity(3)
                .listPrice(new BigDecimal("25.00"))
                .configurationHash(configurationHash)
                .build();
    }
}
