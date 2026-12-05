package com.opencrm.document.render;

import com.opencrm.document.dto.QuoteVersionSnapshot;
import com.opencrm.document.dto.SelectedClauseDto;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class RenderFixtures {
    private RenderFixtures() {}

    public static QuoteVersionSnapshot snapshot(String currency, String description) {
        return new QuoteVersionSnapshot("Q-2026-001", "Muster GmbH", currency,
                LocalDate.of(2026, 3, 5), LocalDate.of(2026, 4, 4),
                List.of(new QuoteVersionSnapshot.Line(description, new BigDecimal("2"),
                        new BigDecimal("617.25"), new BigDecimal("1234.50"))),
                new BigDecimal("1234.50"));
    }

    public static List<SelectedClauseDto> clauses(String body) {
        return List.of(new SelectedClauseDto(1L, 12L, "terms", 2, "Terms", body, 0));
    }
}
