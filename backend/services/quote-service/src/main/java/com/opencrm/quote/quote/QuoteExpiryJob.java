package com.opencrm.quote.quote;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;

/** DRG-451 / BC-05-05: scheduled ExpireQuote. Not implemented yet. */
@Component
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
        this.batchSize = batchSize;
        this.clock = clock;
    }

    public void tick() {
    }

    public int runOnce() {
        return 0;
    }
}
