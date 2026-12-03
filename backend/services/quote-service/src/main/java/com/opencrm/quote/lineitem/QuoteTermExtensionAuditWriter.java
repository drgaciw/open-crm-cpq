package com.opencrm.quote.lineitem;

import com.opencrm.quote.quote.Quote;
import com.opencrm.security.CurrentActor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * DRG-716 P04 audit entry for a saved quote term extension. RED stub: records nothing yet.
 */
@Component
public class QuoteTermExtensionAuditWriter {

    public static final String DECISION_KIND = "QUOTE_TERM_EXTENSION";
    public static final String OPERATION = "EXTEND_TERM";
    public static final String MODE = "RAMP_EXTEND";
    public static final String POLICY_ID = "quote-term-extension/v1";

    private final JdbcTemplate jdbc;
    private final CurrentActor actor;

    public QuoteTermExtensionAuditWriter(JdbcTemplate jdbc, CurrentActor actor) {
        this.jdbc = jdbc;
        this.actor = actor;
    }

    /** Records one commercial decision row for the saved extension, in the caller's transaction. */
    void record(Quote saved, Long lineItemId, Long expectedQuoteVersion, int previousDurationInMonths,
                LocalDate previousEndDate, int schedulePeriodCount) {
        // RED stub (DRG-716): intentionally records nothing.
    }
}
