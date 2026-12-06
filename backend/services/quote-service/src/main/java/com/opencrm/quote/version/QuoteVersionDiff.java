package com.opencrm.quote.version;

import java.util.List;

/** DRG-450 / BC-05-04. CompareVersions: what changed going from version {@code from} to version {@code to}. */
public record QuoteVersionDiff(Long quoteId, int from, int to, List<FieldChange> headerChanges,
                               List<LineDiff> lines, int unchangedLineCount) {

    public enum Change { ADDED, REMOVED, CHANGED }

    /**
     * One differing line, keyed by its stable line number (DRG-448). {@code before} is absent for an added line and
     * {@code after} for a removed one; {@code changes} is filled for a changed line.
     */
    public record LineDiff(Change change, Integer lineNumber, QuoteSnapshot.Line before, QuoteSnapshot.Line after,
                           List<FieldChange> changes) {
    }

    public record FieldChange(String field, Object before, Object after) {
    }
}
