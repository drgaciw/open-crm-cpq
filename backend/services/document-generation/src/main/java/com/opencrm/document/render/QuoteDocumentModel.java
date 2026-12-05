package com.opencrm.document.render;

import java.util.List;

/** Format-neutral, already localised text. Both renderers draw exactly these strings. */
public record QuoteDocumentModel(String languageTag, String title, List<Field> header, List<String> columns,
        List<List<String>> rows, Field total, List<Section> clauses) {

    public record Field(String label, String value) {
    }

    public record Section(String title, String body) {
    }
}
