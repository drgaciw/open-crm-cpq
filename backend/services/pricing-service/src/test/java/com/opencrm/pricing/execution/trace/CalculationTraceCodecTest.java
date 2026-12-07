package com.opencrm.pricing.execution.trace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.waterfall.ContractedUnitPrice;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.pricing.waterfall.PricingWaterfall;
import com.opencrm.pricing.waterfall.PricingWaterfallStep;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DRG-311 AC3: the stored trace is gzip-compressed, bounded, and has a defined overflow form. */
@Tag("unit")
@DisplayName("DRG-311 calculation trace codec")
class CalculationTraceCodecTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String HASH = "c".repeat(64);

    @Test
    @DisplayName("round-trips context, price book, contracted prices and every step with exact decimals")
    void roundTripsExactly() throws Exception {
        CalculationTrace trace = trace(3);
        CalculationTraceCodec codec = new CalculationTraceCodec(MAPPER);

        EncodedTrace encoded = codec.encode(trace);
        CalculationTrace decoded = codec.decode(encoded.bytes());

        assertThat(encoded.status()).isEqualTo(TraceStatus.CAPTURED);
        assertThat(encoded.encoding()).isEqualTo(CalculationTraceCodec.ENCODING);
        assertThat(decoded.traceVersion()).isEqualTo(CalculationTrace.CURRENT_VERSION);
        assertThat(decoded.configHash()).isEqualTo(HASH);
        assertThat(decoded.priceBookVersion()).isEqualTo("pricebook:7:sha256:" + "a".repeat(64));
        assertThat(decoded.procedureVersion()).isEqualTo("ruleset:none");
        assertThat(decoded.pricedAt()).isEqualTo(Instant.parse("2026-12-05T10:00:00Z"));
        assertThat(decoded.zone()).isEqualTo("Z");
        assertThat(decoded.context()).isEqualTo(trace.context());
        assertThat(decoded.priceBook()).isEqualTo(trace.priceBook());
        assertThat(decoded.contractedPrices()).isEqualTo(trace.contractedPrices());
        // each WaterfallStep output, scale included (10.50 is not 10.5)
        assertThat(decoded.result().getWaterfall().getSteps()).isEqualTo(trace.result().getWaterfall().getSteps());
        assertThat(decoded.result().getWaterfall().getSteps().get(1).getAmount()).isEqualTo(new BigDecimal("-10.50"));
        assertThat(decoded.replayable()).isTrue();
    }

    @Test
    @DisplayName("stores gzip bytes, smaller than the JSON, with the uncompressed size and SHA-256 of the JSON")
    void storesGzipWithSizeAndDigest() throws Exception {
        CalculationTrace trace = trace(200);
        byte[] json = MAPPER.writeValueAsString(trace).getBytes(StandardCharsets.UTF_8);

        EncodedTrace encoded = new CalculationTraceCodec(MAPPER).encode(trace);

        assertThat(encoded.bytes()[0]).isEqualTo((byte) 0x1f);
        assertThat(encoded.bytes()[1]).isEqualTo((byte) 0x8b);
        assertThat(encoded.bytes().length).isLessThan(json.length / 4);
        assertThat(gunzip(encoded.bytes())).isEqualTo(json);
        assertThat(encoded.uncompressedBytes()).isEqualTo(json.length);
        assertThat(encoded.sha256()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json)));
    }

    @Test
    @DisplayName("over the cap, keeps a header-only trace within the cap, marked OVERFLOW and not replayable")
    void overflowKeepsHeaderOnly() throws Exception {
        CalculationTrace trace = noisyTrace(4_000);
        CalculationTraceCodec codec = new CalculationTraceCodec(MAPPER, CalculationTraceCodec.MIN_MAX_COMPRESSED_BYTES);

        EncodedTrace encoded = codec.encode(trace);

        assertThat(encoded.status()).isEqualTo(TraceStatus.OVERFLOW);
        assertThat(encoded.bytes().length).isLessThanOrEqualTo(CalculationTraceCodec.MIN_MAX_COMPRESSED_BYTES);
        byte[] full = MAPPER.writeValueAsString(trace).getBytes(StandardCharsets.UTF_8);
        // size and digest describe the full trace that was not kept
        assertThat(encoded.uncompressedBytes()).isEqualTo(full.length);
        assertThat(encoded.sha256()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(full)));
        CalculationTrace header = codec.decode(encoded.bytes());
        assertThat(header.configHash()).isEqualTo(HASH);
        assertThat(header.priceBookVersion()).isEqualTo(trace.priceBookVersion());
        assertThat(header.procedureVersion()).isEqualTo(trace.procedureVersion());
        assertThat(header.context()).isNull();
        assertThat(header.result()).isNull();
        assertThat(header.replayable()).isFalse();
    }

    @Test
    @DisplayName("a trace that compresses under the cap but inflates past the decode limit is OVERFLOW, not CAPTURED")
    void inflationLimitAlsoOverflows() throws Exception {
        CalculationTrace base = trace(1);
        List<PricingWaterfallStep> steps = new ArrayList<>(base.result().getWaterfall().getSteps());
        steps.add(PricingWaterfallStep.builder().stepType(WaterfallStepType.SURCHARGE)
                .description("a".repeat(CalculationTraceCodec.MAX_UNCOMPRESSED_BYTES + 1))
                .amount(BigDecimal.ONE).runningTotal(BigDecimal.ONE).build());
        PricingResult result = PricingResult.builder().success(true).approvalState("APPROVED")
                .waterfall(PricingWaterfall.builder().steps(steps).explanationCodes(List.of()).build())
                .lineResults(List.of()).explanationCodes(List.of()).build();
        CalculationTrace huge = new CalculationTrace(base.traceVersion(), base.configHash(), base.priceBookVersion(),
                base.procedureVersion(), base.pricedAt(), base.zone(), base.context(), base.priceBook(),
                base.contractedPrices(), result);
        CalculationTraceCodec codec = new CalculationTraceCodec(MAPPER);

        EncodedTrace encoded = codec.encode(huge);

        assertThat(encoded.uncompressedBytes()).isGreaterThan(CalculationTraceCodec.MAX_UNCOMPRESSED_BYTES);
        assertThat(encoded.status()).isEqualTo(TraceStatus.OVERFLOW);
        // whatever is kept must decode
        assertThat(codec.decode(encoded.bytes()).replayable()).isFalse();
    }

    @Test
    @DisplayName("the configured cap is itself bounded")
    void capIsBounded() {
        assertThat(CalculationTraceCodec.DEFAULT_MAX_COMPRESSED_BYTES).isEqualTo(256 * 1024);
        assertThat(CalculationTraceCodec.HARD_MAX_COMPRESSED_BYTES).isEqualTo(1024 * 1024);
        assertThatThrownBy(() -> new CalculationTraceCodec(MAPPER, CalculationTraceCodec.HARD_MAX_COMPRESSED_BYTES + 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CalculationTraceCodec(MAPPER, CalculationTraceCodec.MIN_MAX_COMPRESSED_BYTES - 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("refuses to inflate past the decompression limit, and rejects bytes that are not a trace")
    void decodeIsGuarded() throws Exception {
        CalculationTraceCodec codec = new CalculationTraceCodec(MAPPER);
        byte[] bomb = gzip(new byte[CalculationTraceCodec.MAX_UNCOMPRESSED_BYTES + 1]);

        assertThatThrownBy(() -> codec.decode(bomb)).isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("TRACE_UNREADABLE"));
        assertThatThrownBy(() -> codec.decode("not gzip".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("TRACE_UNREADABLE"));
    }

    @Test
    @DisplayName("versions: price book id plus a digest of the resolved entries; rule set id, version and rules digest")
    void versionsAreDerivedFromWhatWasUsed() {
        ResolveBatchResponse book = book();
        String version = TraceVersions.priceBookVersion(book);
        assertThat(version).matches("pricebook:7:sha256:[0-9a-f]{64}");
        // entry order does not matter, a changed price does
        ResolveBatchResponse reordered = ResolveBatchResponse.builder().priceBookId(7L).priceBookCurrency("USD")
                .entries(new java.util.TreeMap<>(book.getEntries()).descendingMap()).build();
        assertThat(TraceVersions.priceBookVersion(reordered)).isEqualTo(version);
        ResolveBatchResponse changed = book();
        changed.getEntries().get("P-1").setListPrice(new BigDecimal("100.01"));
        assertThat(TraceVersions.priceBookVersion(changed)).isNotEqualTo(version);
        assertThat(TraceVersions.priceBookVersion(ResolveBatchResponse.builder().entries(Map.of()).build()))
                .matches("pricebook:none:sha256:[0-9a-f]{64}");
        assertThat(TraceVersions.priceBookVersion(null)).isEqualTo("pricebook:none");

        assertThat(TraceVersions.procedureVersion(null, List.of())).isEqualTo("ruleset:none");
        com.opencrm.pricing.ruleset.RuleSet ruleSet = com.opencrm.pricing.ruleset.RuleSet.builder().id(4L)
                .ruleSetVersion(3).build();
        com.opencrm.pricing.rule.Rule rule = com.opencrm.pricing.rule.Rule.builder().id(9L).priority(10)
                .content("rule A").build();
        String procedure = TraceVersions.procedureVersion(ruleSet, List.of(rule));
        assertThat(procedure).matches("ruleset:4:v3:sha256:[0-9a-f]{64}");
        com.opencrm.pricing.rule.Rule edited = com.opencrm.pricing.rule.Rule.builder().id(9L).priority(10)
                .content("rule B").build();
        assertThat(TraceVersions.procedureVersion(ruleSet, List.of(edited))).isNotEqualTo(procedure);
        assertThat(procedure.length()).isLessThanOrEqualTo(255);
    }

    // ---- fixtures ----

    static ResolveBatchResponse book() {
        Map<String, ProductEntryResolveDto> entries = new java.util.HashMap<>();
        entries.put("P-1", ProductEntryResolveDto.builder().entryMatched(true).listPrice(new BigDecimal("100.00"))
                .currency("USD").build());
        entries.put("P-2", ProductEntryResolveDto.builder().entryMatched(false).build());
        return ResolveBatchResponse.builder().priceBookId(7L).priceBookCurrency("USD").entries(entries).build();
    }

    private static CalculationTrace trace(int steps) {
        List<PricingWaterfallStep> list = new ArrayList<>();
        list.add(PricingWaterfallStep.builder().stepType(WaterfallStepType.LIST_PRICE).description("List")
                .amount(new BigDecimal("100.00")).runningTotal(new BigDecimal("100.00")).build());
        for (int i = 1; i < steps; i++) {
            list.add(PricingWaterfallStep.builder().stepType(WaterfallStepType.DISCOUNT).description("Discount " + i)
                    .amount(new BigDecimal("-10.50")).runningTotal(new BigDecimal("89.50")).ruleId("R-" + i)
                    .lineIndex(0).productExternalId("P-1").build());
        }
        PricingResult result = PricingResult.builder().success(true).approvalState("APPROVED")
                .waterfall(PricingWaterfall.builder().steps(list).explanationCodes(List.of()).build())
                .lineResults(List.of()).explanationCodes(List.of()).build();
        PricingContext context = PricingContext.builder().customerExternalId("C-1").quoteExternalId("Q-1")
                .region("NA").currency("USD").durationInMonths(12).pricingDate(LocalDate.of(2026, 12, 1))
                .lineItems(List.of(PricingLineRequest.builder().productExternalId("P-1").quantity(2)
                        .lineItemType("SUBSCRIPTION").build()))
                .metadata(Map.of("dealType", "NEW")).build();
        return new CalculationTrace(CalculationTrace.CURRENT_VERSION, HASH, "pricebook:7:sha256:" + "a".repeat(64),
                "ruleset:none", Instant.parse("2026-12-05T10:00:00Z"), "Z", context, book(),
                Map.of("P-1", new ContractedUnitPrice(new BigDecimal("95.000000"), "CP-1")), result);
    }

    /** Incompressible step descriptions, so the gzip output really exceeds a small cap. */
    private static CalculationTrace noisyTrace(int steps) {
        CalculationTrace base = trace(1);
        java.util.Random random = new java.util.Random(311);
        List<PricingWaterfallStep> list = new ArrayList<>(base.result().getWaterfall().getSteps());
        for (int i = 0; i < steps; i++) {
            list.add(PricingWaterfallStep.builder().stepType(WaterfallStepType.SURCHARGE)
                    .description(Long.toHexString(random.nextLong()) + Long.toHexString(random.nextLong()))
                    .amount(BigDecimal.valueOf(random.nextInt(100_000), 2)).runningTotal(BigDecimal.ONE).build());
        }
        base.result().getWaterfall().setSteps(list);
        return base;
    }

    private static byte[] gzip(byte[] raw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(raw);
        }
        return out.toByteArray();
    }

    private static byte[] gunzip(byte[] raw) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new java.io.ByteArrayInputStream(raw))) {
            return in.readAllBytes();
        }
    }
}
