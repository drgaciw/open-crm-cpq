package com.opencrm.quote.quote;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** DRG-451 / BC-05-05: ExpireQuote runs from a scheduler (AC-2), behind a flag, idempotently. */
@ExtendWith(MockitoExtension.class)
@DisplayName("DRG-451: the scheduled quote expiry job")
class QuoteExpiryJobTest {

    /** 23:30 on 2026-12-04 in Chicago is already 2026-12-05 in UTC: the job's "today" is the UTC date. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-05T05:30:00Z"), ZoneId.of("America/Chicago"));
    private static final LocalDate TODAY_UTC = LocalDate.of(2026, 12, 5);

    @Mock private QuoteRepository quotes;
    @Mock private QuoteService quoteService;

    @Test
    @DisplayName("while the flag is off the tick does nothing")
    void disabledTickDoesNothing() {
        QuoteExpiryJob job = new QuoteExpiryJob(quotes, quoteService, false, 50, CLOCK);

        job.tick();

        verifyNoInteractions(quotes, quoteService);
    }

    @Test
    @DisplayName("an enabled tick expires every SENT candidate past validUntil, page by page, using the UTC date")
    void enabledTickExpiresEveryCandidate() {
        QuoteExpiryJob job = new QuoteExpiryJob(quotes, quoteService, true, 2, CLOCK);
        when(quotes.findExpiryCandidateIds(eq(QuoteStatus.SENT), eq(TODAY_UTC), eq(0L), any(Pageable.class)))
                .thenReturn(List.of(11L, 12L));
        when(quotes.findExpiryCandidateIds(eq(QuoteStatus.SENT), eq(TODAY_UTC), eq(12L), any(Pageable.class)))
                .thenReturn(List.of(13L));
        when(quoteService.expireDue(any(), eq(TODAY_UTC))).thenReturn(true);

        job.tick();

        verify(quoteService).expireDue(11L, TODAY_UTC);
        verify(quoteService).expireDue(12L, TODAY_UTC);
        verify(quoteService).expireDue(13L, TODAY_UTC);
    }

    @Test
    @DisplayName("one failing quote (e.g. a concurrent writer) does not stop the others, and is retried next tick")
    void oneFailureDoesNotStopTheSweep() {
        QuoteExpiryJob job = new QuoteExpiryJob(quotes, quoteService, true, 10, CLOCK);
        when(quotes.findExpiryCandidateIds(eq(QuoteStatus.SENT), eq(TODAY_UTC), eq(0L), any(Pageable.class)))
                .thenReturn(List.of(21L, 22L, 23L));
        when(quoteService.expireDue(21L, TODAY_UTC)).thenReturn(true);
        when(quoteService.expireDue(22L, TODAY_UTC))
                .thenThrow(new ObjectOptimisticLockingFailureException(Quote.class, 22L));
        when(quoteService.expireDue(23L, TODAY_UTC)).thenReturn(false);

        assertThat(job.runOnce()).as("only quotes actually moved to EXPIRED are counted").isEqualTo(1);

        verify(quoteService).expireDue(23L, TODAY_UTC);
    }

    @Test
    @DisplayName("nothing due: one query, no transitions")
    void nothingDue() {
        QuoteExpiryJob job = new QuoteExpiryJob(quotes, quoteService, true, 10, CLOCK);
        when(quotes.findExpiryCandidateIds(eq(QuoteStatus.SENT), eq(TODAY_UTC), eq(0L), any(Pageable.class)))
                .thenReturn(List.of());

        assertThat(job.runOnce()).isZero();

        verifyNoInteractions(quoteService);
    }
}
