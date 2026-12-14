package com.opencrm.pricing.rule;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/** Precompute the small reviewed catalog matches, leaving filtering and paging to PostgreSQL. */
public record RuleLibraryFilter(
        String text, RuleStatus status, RuleType type, Long setId, String readiness,
        LocalDate day, boolean restrictDate, Long selectedSet, boolean linesEnabled,
        List<String> lineBodies, List<String> summaries, boolean restrictScope, List<String> scopes) {

    static RuleLibraryFilter of(String text, RuleStatus status, RuleType type, Long setId, RuleReadiness readiness,
            LocalDate day, boolean restrictDate, Long selectedSet, boolean linesEnabled, String applicability, String owner) {
        String query = normalized(text);
        String scope = normalized(applicability).replace('_', ' ');
        String team = normalized(owner);
        boolean restrict = !scope.isEmpty() || !team.isEmpty();
        List<String> summaries = query.isEmpty() ? List.of() : SeededRuleCatalog.bodiesMatching(review ->
                normalized(String.join(" ", review.summary(), String.join(" ", review.tierEffects()),
                        review.templateId(), review.stage(), review.owner(), String.join(" ", review.applicability()),
                        String.join(" ", review.eligibleQuoteTypes()))).contains(query));
        List<String> scopes = !restrict ? List.of() : SeededRuleCatalog.bodiesMatching(review ->
                normalized(review.owner()).contains(team)
                        && normalized(String.join(" ", review.stage(), String.join(" ", review.applicability()),
                        String.join(" ", review.eligibleQuoteTypes()))).replace('_', ' ').contains(scope));
        return new RuleLibraryFilter(RuleService.likeQuery(text), status, type, setId,
                readiness == null ? null : readiness.name(), day, restrictDate, selectedSet, linesEnabled,
                SeededRuleCatalog.bodiesMatching(review -> "LINE".equals(review.stage())), summaries, restrict, scopes);
    }

    // Bind line breaks as parameters because JPQL parsers normalize whitespace in query strings.
    public String crlf() { return "\r\n"; }
    public String lf() { return "\n"; }

    private static String normalized(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
