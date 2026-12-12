package com.opencrm.pricing.contracted;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.deser.std.StdScalarDeserializer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;

/**
 * RecordContractedPrice (DRG-436 / DRG-1027 / BC-03-06): the negotiated unit price of one SKU for one account over an
 * inclusive validity window. Dates are ISO {@code yyyy-MM-dd} strings; an omitted or null {@code validTo} leaves the
 * window open. {@code applicationMode} defaults to {@link ContractedPriceApplicationMode#FINAL}. Duplicate fields are
 * rejected by {@link RecordContractedPriceWebConfiguration}.
 */
public record RecordContractedPriceRequest(
        @NotBlank @Size(max = 255) String customerExternalId,
        @NotBlank @Size(max = 255) String productExternalId,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull @DecimalMin("0") @Digits(integer = 13, fraction = 6) BigDecimal unitPrice,
        @NotNull @JsonDeserialize(using = RecordContractedPriceRequest.IsoDate.class) LocalDate validFrom,
        @JsonDeserialize(using = RecordContractedPriceRequest.IsoDate.class) LocalDate validTo,
        @Size(max = 255) String agreementReference,
        ContractedPriceApplicationMode applicationMode,
        List<String> allowedAdjustments) {

    public RecordContractedPriceRequest {
        applicationMode = applicationMode == null ? ContractedPriceApplicationMode.FINAL : applicationMode;
        allowedAdjustments = allowedAdjustments == null ? List.of() : List.copyOf(allowedAdjustments);
    }

    /** Backward-compatible 7-arg constructor defaulting to FINAL mode with no downstream adjustments. */
    public RecordContractedPriceRequest(
            String customerExternalId,
            String productExternalId,
            String currency,
            BigDecimal unitPrice,
            LocalDate validFrom,
            LocalDate validTo,
            String agreementReference) {
        this(customerExternalId, productExternalId, currency, unitPrice, validFrom, validTo, agreementReference,
                ContractedPriceApplicationMode.FINAL, List.of());
    }

    /** A misspelled {@code validTo} must not silently record an open-ended price that cannot be taken back. */
    @JsonAnySetter
    void unknownField(String name, Object value) {
        throw new IllegalArgumentException("Unknown field " + name);
    }

    /**
     * Only a {@code yyyy-MM-dd} string is a date. The default deserializer also reads a blank string as null, which
     * here would mean open-ended, and accepts numbers, arrays and date-times. JSON null never reaches this class.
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
}
