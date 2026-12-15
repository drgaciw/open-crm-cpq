package com.opencrm.quote.lineitem;

import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.ramp.HybridMigrationContext;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import static org.assertj.core.api.Assertions.assertThat;

class QuoteLineItemMapperTest {
    private final QuoteLineItemMapper mapper = Mappers.getMapper(QuoteLineItemMapper.class);

    @Test
    void roundTripsAuthoredMigrationOnCreateAndUpdate() {
        var migration = new HybridMigrationContext("pair", "RISING", 1, 6, null);
        var line = mapper.toEntity(LineItemCreateRequest.builder().hybridMigration(migration).build());
        assertThat(mapper.toDto(line).getHybridMigration()).isEqualTo(migration);

        var revised = new HybridMigrationContext("pair", "RISING", 2, 5, null);
        mapper.updateEntity(LineItemCreateRequest.builder().hybridMigration(revised).build(), line);
        assertThat(mapper.toDto(line).getHybridMigration()).isEqualTo(revised);
    }

    @Test
    void returnsStoredProrationOnlyWhilePricingIsCurrent() {
        var quote = Quote.builder().build();
        var line = QuoteLineItem.builder().quote(quote).initialProrationJson("{\"quantity\":3}").build();
        assertThat(mapper.toDto(line).getInitialProration().getQuantity()).isEqualTo(3);

        quote.setRampScheduleStale(true);
        assertThat(mapper.toDto(line).getInitialProration()).isNull();
    }
}
