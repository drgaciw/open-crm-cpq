package com.opencrm.quote.version;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.QuoteRevisedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.ramp.QuoteRampStep;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@DisplayName("DRG-450 / BC-05-04: revise, GetVersion and CompareVersions")
class QuoteVersionServiceTest {

    private static final long QUOTE_ID = 1L;

    private QuoteRepository quotes;
    private QuoteLineItemRepository lines;
    private QuoteVersionRepository versions;
    private EntityManager entityManager;
    private OutboxEventPublisher outbox;
    private QuoteVersionService service;

    private Quote quote;
    private final List<QuoteLineItem> liveLines = new ArrayList<>();
    private final List<QuoteVersion> stored = new ArrayList<>();

    @BeforeEach
    void setUp() {
        quotes = mock(QuoteRepository.class);
        lines = mock(QuoteLineItemRepository.class);
        versions = mock(QuoteVersionRepository.class);
        entityManager = mock(EntityManager.class);
        outbox = mock(OutboxEventPublisher.class);
        service = new QuoteVersionService(quotes, lines, versions, entityManager,
                new ObjectMapper().registerModule(new JavaTimeModule()), outbox);

        quote = Quote.builder().id(QUOTE_ID).uuid("uuid-1").quoteNumber("Q-1").name("Deal").tenantId("tenant-a")
                .customerExternalId("account-a").status(QuoteStatus.SENT).approvalState(ApprovalState.APPROVED)
                .approvalTier("SALES_VP").approvalSubmissionId(9L).approvalSubmissionVersion(2L)
                .validUntil(LocalDate.of(2027, 1, 31)).totalAmount(new BigDecimal("500.00")).version(4L).build();
        liveLines.add(line(11L, 1, "PROD-SEAT", 5, "100.00"));
        liveLines.add(line(12L, 2, "PROD-SUPPORT", 1, "200.00"));

        when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote));
        when(lines.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(QUOTE_ID))
                .thenAnswer(_ -> List.copyOf(liveLines));
        when(versions.save(any())).thenAnswer(i -> {
            stored.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(versions.findMaxVersionNumber(QUOTE_ID)).thenAnswer(_ -> stored.size());
        when(versions.findByQuoteIdOrderByVersionNumberAsc(QUOTE_ID)).thenAnswer(_ -> List.copyOf(stored));
        when(versions.findByQuoteIdAndVersionNumber(eq(QUOTE_ID), anyInt())).thenAnswer(i -> stored.stream()
                .filter(v -> v.getVersionNumber() == (int) i.getArgument(1)).findFirst());
    }

    @Test
    @DisplayName("revise freezes version 1 and reopens the quote as a draft with its approval withdrawn")
    void reviseFreezesAndReopens() {
        QuoteRevisionDto result = service.revise(QUOTE_ID, new ReviseQuoteRequest(4L, "  customer asked  "));

        assertThat(result.revisedVersionNumber()).isEqualTo(1);
        assertThat(result.currentVersionNumber()).isEqualTo(2);
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(quote.getApprovalState()).isEqualTo(ApprovalState.NONE);
        assertThat(quote.getApprovalTier()).isNull();
        assertThat(quote.getApprovalSubmissionId()).isNull();
        assertThat(quote.getApprovalSubmissionVersion()).isNull();
        assertThat(stored).singleElement().satisfies(v -> {
            assertThat(v.getQuoteStatus()).isEqualTo("SENT");
            assertThat(v.getTenantId()).isEqualTo("tenant-a");
            assertThat(v.getRevisionReason()).isEqualTo("customer asked");
        });
        verify(entityManager).refresh(quote, LockModeType.PESSIMISTIC_WRITE);
        verify(quotes).saveAndFlush(quote);
    }

    @Test
    @DisplayName("AC1: a frozen version keeps its content when the live quote changes afterwards")
    void frozenVersionIsStable() {
        liveLines.getFirst().getRampSteps().add(QuoteRampStep.builder().sequence(1).startMonth(1).months(12)
                .quantity(5).priceBasis("LIST").unitPrice(new BigDecimal("100.0000")).build());
        service.revise(QUOTE_ID, new ReviseQuoteRequest(4L, null));

        quote.setName("Changed");
        liveLines.getFirst().setQuantity(50);
        liveLines.getFirst().getRampSteps().clear();
        liveLines.removeLast();

        QuoteVersionDto frozen = service.get(QUOTE_ID, 1);
        assertThat(frozen.current()).isFalse();
        assertThat(frozen.snapshot().name()).isEqualTo("Deal");
        assertThat(frozen.snapshot().status()).isEqualTo("SENT");
        assertThat(frozen.snapshot().approvalState()).isEqualTo("APPROVED");
        assertThat(frozen.snapshot().validUntil()).isEqualTo(LocalDate.of(2027, 1, 31));
        assertThat(frozen.snapshot().lines()).hasSize(2);
        assertThat(frozen.snapshot().lines().getFirst().quantity()).isEqualTo(5);
        assertThat(frozen.snapshot().lines().getFirst().rampSteps()).hasSize(1);

        QuoteVersionDto working = service.get(QUOTE_ID, 2);
        assertThat(working.current()).isTrue();
        assertThat(working.snapshot().lines()).singleElement()
                .satisfies(l -> assertThat(l.quantity()).isEqualTo(50));
    }

    @Test
    @DisplayName("versions are numbered 1, 2, ... and the list ends with the working version")
    void numbersAdvanceAndListEndsWithWorkingVersion() {
        service.revise(QUOTE_ID, new ReviseQuoteRequest(4L, null));
        QuoteRevisionDto second = service.revise(QUOTE_ID, new ReviseQuoteRequest(4L, null));

        assertThat(second.revisedVersionNumber()).isEqualTo(2);
        assertThat(service.list(QUOTE_ID)).extracting(quoteVersion -> quoteVersion.versionNumber()).containsExactly(1, 2, 3);
        assertThat(service.list(QUOTE_ID)).extracting(quoteVersion -> quoteVersion.current()).containsExactly(false, false, true);
        assertThat(service.list(QUOTE_ID)).allSatisfy(v -> assertThat(v.snapshot()).isNull());
    }

    @Test
    @DisplayName("AC3: QuoteRevised carries the version numbers, once per revision, with the quote's stored tenant")
    void emitsQuoteRevised() {
        service.revise(QUOTE_ID, new ReviseQuoteRequest(4L, null));

        ArgumentCaptor<QuoteRevisedEvent> event = ArgumentCaptor.forClass(QuoteRevisedEvent.class);
        ArgumentCaptor<UUID> id = ArgumentCaptor.forClass(UUID.class);
        verify(outbox, times(1)).publish(eq("Quote"), eq("1"), eq(EventContractRegistry.QUOTE_REVISED_V1),
                event.capture(), id.capture());
        assertThat(event.getValue().getRevisedVersionNumber()).isEqualTo(1);
        assertThat(event.getValue().getCurrentVersionNumber()).isEqualTo(2);
        assertThat(event.getValue().getPreviousStatus()).isEqualTo("SENT");
        assertThat(event.getValue().getTenantId()).isEqualTo("tenant-a");
        assertThat(event.getValue().getQuoteNumber()).isEqualTo("Q-1");
        assertThat(event.getValue().getEventId()).isEqualTo(id.getValue().toString());
        assertThat(id.getValue()).isEqualTo(QuoteVersionService.revisedEventIdFor("uuid-1", 1));
    }

    @Test
    @DisplayName("a stale expectedQuoteVersion is 409 QUOTE_VERSION_CONFLICT and nothing is written")
    void staleVersionConflicts() {
        assertRefused(new ReviseQuoteRequest(3L, null), "QUOTE_VERSION_CONFLICT");
    }

    @ParameterizedTest
    @EnumSource(value = QuoteStatus.class, names = {"ACCEPTED", "EXPIRED", "CANCELLED"})
    @DisplayName("a terminal quote cannot be revised")
    void terminalQuoteCannotBeRevised(QuoteStatus status) {
        quote.setStatus(status);
        assertRefused(new ReviseQuoteRequest(4L, null), "QUOTE_NOT_REVISABLE");
    }

    @Test
    @DisplayName("a quote waiting on a tiered approval cannot be revised")
    void pendingApprovalCannotBeRevised() {
        quote.setStatus(QuoteStatus.PENDING_APPROVAL);
        assertRefused(new ReviseQuoteRequest(4L, null), "APPROVAL_PENDING");
    }

    @ParameterizedTest
    @EnumSource(value = QuoteStatus.class, names = {"DRAFT", "IN_REVIEW", "APPROVED", "SENT", "REJECTED"})
    @DisplayName("a live quote can be revised")
    void liveQuoteCanBeRevised(QuoteStatus status) {
        quote.setStatus(status);
        assertThat(service.revise(QUOTE_ID, new ReviseQuoteRequest(4L, null)).quoteStatus()).isEqualTo("DRAFT");
    }

    @Test
    @DisplayName("AC2: compare reports added, removed and changed lines by line number")
    void compareIsLineLevel() {
        liveLines.add(line(13L, 3, "PROD-SAME", 2, "10.00"));
        service.revise(QUOTE_ID, new ReviseQuoteRequest(4L, null));
        liveLines.getFirst().setQuantity(8);
        liveLines.get(2).setListPrice(new BigDecimal("10.0000"));
        liveLines.remove(1);
        liveLines.add(line(14L, 4, "PROD-NEW", 1, "50.00"));
        quote.setTotalAmount(new BigDecimal("870.00"));

        QuoteVersionDiff diff = service.compare(QUOTE_ID, 1, 2);

        assertThat(diff.lines())
                .extracting(lineDiff -> lineDiff.lineNumber(), lineDiff -> lineDiff.change())
                .containsExactly(
                        Tuple.tuple(1, QuoteVersionDiff.Change.CHANGED),
                        Tuple.tuple(2, QuoteVersionDiff.Change.REMOVED),
                        Tuple.tuple(4, QuoteVersionDiff.Change.ADDED));
        assertThat(diff.lines().getFirst().changes()).singleElement().satisfies(c -> {
            assertThat(c.field()).isEqualTo("quantity");
            assertThat(c.before()).isEqualTo(5);
            assertThat(c.after()).isEqualTo(8);
        });
        assertThat(diff.lines().get(1).after()).isNull();
        assertThat(diff.lines().get(2).before()).isNull();
        // 10.00 and 10.0000 are the same price, so line 3 is unchanged.
        assertThat(diff.unchangedLineCount()).isEqualTo(1);
        assertThat(diff.headerChanges()).extracting(fieldChange -> fieldChange.field())
                .containsExactly("status", "totalAmount", "approvalState", "approvalTier");
    }

    @Test
    @DisplayName("AC2: lines written before line numbers existed are matched by their own identity")
    void unnumberedLinesMatchByUuid() {
        liveLines.forEach(l -> l.setLineNumber(null));
        service.revise(QUOTE_ID, new ReviseQuoteRequest(4L, null));
        liveLines.getLast().setQuantity(3);

        QuoteVersionDiff diff = service.compare(QUOTE_ID, 1, 2);

        assertThat(diff.lines()).singleElement().satisfies(l -> {
            assertThat(l.change()).isEqualTo(QuoteVersionDiff.Change.CHANGED);
            assertThat(l.before().lineItemId()).isEqualTo(12L);
        });
        assertThat(diff.unchangedLineCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("AC2: a changed ramp schedule is a line change, and equal steps at another scale are not")
    void rampStepChangesAreDetected() {
        QuoteRampStep step = QuoteRampStep.builder().sequence(1).startMonth(1).months(12).quantity(5)
                .priceBasis("LIST").unitPrice(new BigDecimal("100")).build();
        liveLines.getFirst().getRampSteps().add(step);
        service.revise(QUOTE_ID, new ReviseQuoteRequest(4L, null));

        step.setUnitPrice(new BigDecimal("100.0000"));
        assertThat(service.compare(QUOTE_ID, 1, 2).lines()).isEmpty();

        step.setMonths(24);
        assertThat(service.compare(QUOTE_ID, 1, 2).lines()).singleElement()
                .satisfies(l -> assertThat(l.changes()).extracting(fieldChange -> fieldChange.field())
                        .containsExactly("rampSteps"));
    }

    @Test
    @DisplayName("an unknown version number is 404")
    void unknownVersionIsNotFound() {
        assertThatThrownBy(() -> service.get(QUOTE_ID, 2)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.get(QUOTE_ID, 0)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.compare(QUOTE_ID, 1, 7)).isInstanceOf(ResourceNotFoundException.class);
    }

    private void assertRefused(ReviseQuoteRequest request, String code) {
        QuoteStatus before = quote.getStatus();
        assertThatThrownBy(() -> service.revise(QUOTE_ID, request))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo(code);
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
        assertThat(quote.getStatus()).isEqualTo(before);
        verify(versions, never()).save(any());
        verifyNoInteractions(outbox);
    }

    private QuoteLineItem line(long id, int number, String product, int quantity, String price) {
        return QuoteLineItem.builder().id(id).uuid("line-" + id).quote(quote).lineNumber(number)
                .productExternalId(product).quantity(quantity).listPrice(new BigDecimal(price)).sortOrder(number)
                .build();
    }
}
