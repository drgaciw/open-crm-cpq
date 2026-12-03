package com.opencrm.quote.lineitem;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.quote.quote.Quote;
import com.opencrm.security.CurrentActor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * DRG-716 P04 audit entry for a saved quote term extension (CPQ Decision 2026-11-01: an extension changes contract
 * value and dates). One append-only {@code commercial_decision_audit} row per saved extension, at the same quote-level
 * grain as the renewal draft-open writers. It runs in the caller's transaction, so the row commits or rolls back with
 * the term and schedule. No price body is recorded.
 */
@Component
public class QuoteTermExtensionAuditWriter {

    public static final String DECISION_KIND = "QUOTE_TERM_EXTENSION";
    public static final String OPERATION = "EXTEND_TERM";
    public static final String MODE = "RAMP_EXTEND";
    public static final String POLICY_ID = "quote-term-extension/v1";

    static final String INSERT = """
            INSERT INTO commercial_decision_audit (
                quote_id, quote_number, decision_kind, decided_by, policy_id, operation, mode,
                subscription_id, event_id, inputs_json, outputs_json)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";

    /** Key order comes from the LinkedHashMaps below, so the stored JSON is deterministic. */
    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final CurrentActor actor;

    public QuoteTermExtensionAuditWriter(JdbcTemplate jdbc, CurrentActor actor) {
        this.jdbc = jdbc;
        this.actor = actor;
    }

    /**
     * Records the saved extension. Throws when the insert does not write exactly one row, so the caller's transaction
     * rolls the whole save back (fail closed).
     *
     * @param saved the quote after the flushed save, carrying the new term, end date and version
     */
    void record(Quote saved, Long lineItemId, Long expectedQuoteVersion, int previousDurationInMonths,
                LocalDate previousEndDate, int schedulePeriodCount) {
        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("quoteId", saved.getId());
        inputs.put("lineItemId", lineItemId);
        inputs.put("expectedQuoteVersion", expectedQuoteVersion);
        inputs.put("previousDurationInMonths", previousDurationInMonths);
        inputs.put("startDate", text(saved.getStartDate()));
        inputs.put("previousEndDate", text(previousEndDate));
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("durationInMonths", saved.getDurationInMonths());
        outputs.put("endDate", text(saved.getEndDate()));
        outputs.put("quoteVersion", saved.getVersion());
        outputs.put("schedulePeriodCount", schedulePeriodCount);
        // ADR-016: the verified caller from the token, or this service when there is none. Never a request field.
        // A standalone quote has no subscription: NULL, never a sentinel.
        int inserted = jdbc.update(INSERT, saved.getId(), saved.getQuoteNumber(), DECISION_KIND, actor.id(),
                POLICY_ID, OPERATION, MODE, saved.getTargetSubscriptionNumber(), null, write(inputs), write(outputs));
        if (inserted != 1) {
            throw new IllegalStateException("Quote term extension commercial decision was not recorded");
        }
    }

    private static String text(LocalDate date) {
        return date == null ? null : date.toString();
    }

    private static String write(Map<String, Object> value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot serialize the quote term extension commercial decision", ex);
        }
    }
}
