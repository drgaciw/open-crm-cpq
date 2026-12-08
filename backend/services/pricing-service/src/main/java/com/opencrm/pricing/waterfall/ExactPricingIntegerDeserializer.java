package com.opencrm.pricing.waterfall;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/** Rejects fractional numbers through context validation so Bulk can isolate the invalid row. */
public final class ExactPricingIntegerDeserializer extends ValueDeserializer<Integer> {

    @Override
    public Integer deserialize(JsonParser parser, DeserializationContext context) {
        if (parser.hasToken(JsonToken.VALUE_NUMBER_FLOAT)
                && parser.getDecimalValue().stripTrailingZeros().scale() > 0) {
            return null;
        }
        return context.readValue(parser, Integer.class);
    }
}
