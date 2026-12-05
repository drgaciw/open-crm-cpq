package com.opencrm.quote.quote;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

/**
 * DRG-451 / BC-05-05: scheduled ExpireQuote. Moves every live SENT quote whose {@code validUntil} is before today (UTC)
 * to EXPIRED through {@link QuoteService#expireDue}, which writes the {@code QuoteExpired} outbox row in the same
 * transaction.
 *
 * <p>Inert by default ({@code opencrm.quote.expiry.enabled=false}), like the service's other new flags. There is no
 * ShedLock in this repository; running on several instances is still safe without it: each quote is expired in its
 * own transaction that re-checks the status, the quote's {@code @Version} makes a concurrent second writer fail and
 * roll back, and the event id is stable per quote, so a duplicate outbox row cannot be written. Expiry is terminal, so
 * a repeated sweep is a no-op. A failure on one quote is logged and retried on the next tick.
 */
@Component
@Slf4j
public class QuoteExpiryJob {

    private final QuoteRepository quotes;
    private final QuoteService quoteService;
    private final boolean enabled;
    private final int batchSize;
    private final Clock clock;

    @Autowired
    public QuoteExpiryJob(QuoteRepository quotes, QuoteService quoteService,
                          @Value("${opencrm.quote.expiry.enabled:false}") boolean enabled,
                          @Value("${opencrm.quote.expiry.batch-size:100}") int batchSize) {
        this(quotes, quoteService, enabled, batchSize, Clock.systemUTC());
    }

    QuoteExpiryJob(QuoteRepository quotes, QuoteService quoteService, boolean enabled, int batchSize, Clock clock) {
        this.quotes = quotes;
        this.quoteService = quoteService;
        this.enabled = enabled;
        this.batchSize = Math.max(1, batchSize);
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${opencrm.quote.expiry.poll-interval:PT15M}",
            initialDelayString = "${opencrm.quote.expiry.initial-delay:PT1M}")
    public void tick() {
        if (!enabled) {
            return;
        }
        try {
            int expired = runOnce();
            if (expired > 0) {
                log.info("Quote expiry sweep moved {} quote(s) to EXPIRED", expired);
            }
        } catch (RuntimeException e) {
            // The candidate query itself failed; the next tick starts a fresh sweep.
            log.warn("Quote expiry sweep deferred ({})", e.getClass().getSimpleName());
        }
    }

    /** One full sweep, keyset-paged by id. Returns how many quotes this sweep moved to EXPIRED. */
    public int runOnce() {
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        int expired = 0;
        long afterId = 0L;
        while (true) {
            List<Long> ids = quotes.findExpiryCandidateIds(QuoteStatus.SENT, today, afterId,
                    PageRequest.of(0, batchSize));
            for (Long id : ids) {
                afterId = id;
                try {
                    if (quoteService.expireDue(id, today)) {
                        expired++;
                    }
                } catch (RuntimeException e) {
                    log.warn("Quote {} expiry deferred to the next sweep ({})", id, e.getClass().getSimpleName());
                }
            }
            if (ids.size() < batchSize) {
                return expired;
            }
        }
    }
}
