package com.opencrm.quote.lineitem;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * DRG-448 / BC-05-02 GroupLines. Puts the selected active lines of the displayed quote version in one group, or takes
 * them out of their group when {@code groupName} is blank or absent. Line numbers and order are left alone.
 */
public record GroupLinesRequest(
        @NotEmpty List<@NotNull @Positive Long> lineItemIds,
        @Size(max = 100) String groupName,
        @NotNull @PositiveOrZero Long expectedQuoteVersion) {
}
