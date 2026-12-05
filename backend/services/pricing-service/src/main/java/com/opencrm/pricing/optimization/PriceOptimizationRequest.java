package com.opencrm.pricing.optimization;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.deser.jdk.NumberDeserializers;
import tools.jackson.databind.deser.std.StdScalarDeserializer;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;

/**
 * Asks for advice on flat lines (DRG-440 / BC-03-11). There is no client-supplied price, segment, cost or band: the
 * server resolves them. Unknown fields are rejected, so a ramp {@code schedule} is refused rather than priced flat.
 * Dates are ISO {@code yyyy-MM-dd} strings (a blank string is malformed, not absent), and whole numbers may not be
 * written with a fraction or exponent: nothing is coerced or truncated.
 */
public record PriceOptimizationRequest(
        @NotBlank @Size(max = 255) String customerExternalId,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull @Positive @JsonDeserialize(using = WholeNumber.class) Integer durationInMonths,
        @NotNull @JsonDeserialize(using = IsoDate.class) LocalDate pricingDate,
        String quoteExternalId,
        String region,
        String subscriptionType,
        @NotEmpty List<@NotNull @Valid Line> lines) {

    @JsonAnySetter
    void unknownField(String name, Object value) {
        throw new IllegalArgumentException("Unknown field " + name);
    }

    public record Line(
            @NotBlank @Size(max = 255) String productExternalId,
            @NotNull @Positive @JsonDeserialize(using = WholeNumber.class) Integer quantity,
            String lineItemType,
            String billingFrequency) {

        @JsonAnySetter
        void unknownField(String name, Object value) {
            throw new IllegalArgumentException("Unknown field " + name);
        }
    }

    static final class IsoDate extends StdScalarDeserializer<LocalDate> {

        IsoDate() {
            super(LocalDate.class);
        }

        @Override
        public LocalDate deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.hasToken(JsonToken.VALUE_STRING)) {
                try {
                    return LocalDate.parse(parser.getString());
                } catch (DateTimeParseException ex) {
                    // reported below
                }
            }
            return context.reportInputMismatch(LocalDate.class, "Expected an ISO yyyy-MM-dd string");
        }
    }

    static final class WholeNumber extends StdScalarDeserializer<Integer> {

        private static final NumberDeserializers.IntegerDeserializer STANDARD =
                new NumberDeserializers.IntegerDeserializer(Integer.class, null);

        WholeNumber() {
            super(Integer.class);
        }

        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.hasToken(JsonToken.VALUE_NUMBER_FLOAT)) {
                return context.reportInputMismatch(Integer.class, "Expected a whole number");
            }
            return STANDARD.deserialize(parser, context);
        }
    }
}
