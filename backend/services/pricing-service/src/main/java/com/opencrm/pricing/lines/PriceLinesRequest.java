package com.opencrm.pricing.lines;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.opencrm.common.pricing.RampStep;
import com.opencrm.pricing.pooling.PoolLine;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.deser.std.StdScalarDeserializer;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;

/**
 * PriceLines(configHash, context). Account, currency, quantity, term and date are all required. There is no
 * client-supplied price: list prices are resolved by the server. Dates are real {@code yyyy-MM-dd} strings and counts
 * are not JSON decimals, so that nothing is priced from a value the caller did not send.
 */
public record PriceLinesRequest(
        @NotNull @Pattern(regexp = "[0-9a-f]{64}") String configurationHash,
        @NotBlank String customerExternalId,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull @Positive @JsonDeserialize(using = PriceLinesRequest.WholeNumber.class) Integer durationInMonths,
        @NotNull @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd")
        @JsonDeserialize(using = PriceLinesRequest.IsoDate.class) LocalDate pricingDate,
        String quoteExternalId,
        String region,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd")
        @JsonDeserialize(using = PriceLinesRequest.IsoDate.class) LocalDate termStartDate,
        String subscriptionType,
        @NotEmpty List<@NotNull @Valid Line> lines) {

    public record Line(
            @NotBlank String productExternalId,
            @NotNull @Positive @JsonDeserialize(using = PriceLinesRequest.WholeNumber.class) Integer quantity,
            String lineItemType,
            String billingFrequency,
            List<RampStep> schedule,
            @JsonInclude(JsonInclude.Include.NON_NULL) PoolLine pool) {
        public Line(String productExternalId, Integer quantity, String lineItemType, String billingFrequency,
                    List<RampStep> schedule) {
            this(productExternalId, quantity, lineItemType, billingFrequency, schedule, null);
        }
    }

    /**
     * Only a {@code yyyy-MM-dd} string naming a real day. The default deserializer reads 2026 as a day in 1975, accepts
     * arrays, and moves 30 February to the 28th. JSON null never reaches this class.
     */
    static final class IsoDate extends StdScalarDeserializer<LocalDate> {

        private static final java.util.regex.Pattern SHAPE = java.util.regex.Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

        IsoDate() {
            super(LocalDate.class);
        }

        @Override
        public LocalDate deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.hasToken(JsonToken.VALUE_STRING) && SHAPE.matcher(parser.getString()).matches()) {
                try {
                    return LocalDate.parse(parser.getString());
                } catch (DateTimeParseException impossibleDate) {
                    // reported below
                }
            }
            return context.reportInputMismatch(LocalDate.class, "Expected a yyyy-MM-dd date string");
        }
    }

    /** A JSON decimal or exponent is refused rather than truncated; everything else is read as usual. */
    static final class WholeNumber extends StdScalarDeserializer<Integer> {

        WholeNumber() {
            super(Integer.class);
        }

        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.hasToken(JsonToken.VALUE_NUMBER_FLOAT)) {
                return context.reportInputMismatch(Integer.class, "Expected a whole number");
            }
            return context.readValue(parser, Integer.class);
        }
    }
}
