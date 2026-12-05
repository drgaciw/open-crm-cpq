package com.opencrm.pricing.execution.trace;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Encodes a {@link CalculationTrace} as gzip-compressed JSON with a size cap (DRG-311 AC3).
 *
 * <p>Overflow: when the compressed trace is larger than the cap, the header alone (versions and configHash) is stored
 * and the row is marked {@link TraceStatus#OVERFLOW}. Pricing does not fail, and the legacy text columns of the audit
 * row are still written, so explain keeps working; the calculation is not replayable.
 */
public final class CalculationTraceCodec {

    public static final String ENCODING = "gzip+json/v1";
    public static final int DEFAULT_MAX_COMPRESSED_BYTES = 256 * 1024;
    /** The schema refuses anything larger ({@code pricing_audit_log_calculation_trace_size_check}). */
    public static final int HARD_MAX_COMPRESSED_BYTES = 1024 * 1024;
    /** The smallest cap that still always fits a header-only trace. */
    public static final int MIN_MAX_COMPRESSED_BYTES = 4 * 1024;
    /** Decompression stops here, so a corrupt or hostile row cannot exhaust memory on read. */
    public static final int MAX_UNCOMPRESSED_BYTES = 32 * 1024 * 1024;

    private final ObjectMapper objectMapper;
    private final int maxCompressedBytes;

    public CalculationTraceCodec(ObjectMapper objectMapper) {
        this(objectMapper, DEFAULT_MAX_COMPRESSED_BYTES);
    }

    public CalculationTraceCodec(ObjectMapper objectMapper, int maxCompressedBytes) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        if (maxCompressedBytes < MIN_MAX_COMPRESSED_BYTES || maxCompressedBytes > HARD_MAX_COMPRESSED_BYTES) {
            throw new IllegalArgumentException("opencrm.pricing.trace.max-compressed-bytes must be between "
                    + MIN_MAX_COMPRESSED_BYTES + " and " + HARD_MAX_COMPRESSED_BYTES + ", was " + maxCompressedBytes);
        }
        this.maxCompressedBytes = maxCompressedBytes;
    }

    public EncodedTrace encode(CalculationTrace trace) throws JsonProcessingException {
        byte[] json = utf8(objectMapper.writeValueAsString(trace));
        byte[] compressed = gzip(json);
        TraceStatus status = TraceStatus.CAPTURED;
        // Over either limit the full trace could not be read back (gunzip refuses past MAX_UNCOMPRESSED_BYTES), so it
        // is not kept: a CAPTURED trace is always decodable.
        if (compressed.length > maxCompressedBytes || json.length > MAX_UNCOMPRESSED_BYTES) {
            compressed = gzip(utf8(objectMapper.writeValueAsString(trace.header())));
            status = TraceStatus.OVERFLOW;
        }
        return new EncodedTrace(compressed, status, ENCODING, json.length, sha256(json));
    }

    public CalculationTrace decode(byte[] bytes) {
        try {
            return objectMapper.readerFor(CalculationTrace.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(gunzip(bytes));
        } catch (IOException | RuntimeException e) {
            throw unreadable(e);
        }
    }

    /**
     * The trace as a JSON tree with exact decimals (scale kept, no trailing zeros stripped): the recorded side of a
     * replay comparison.
     */
    public JsonNode decodeTree(byte[] bytes) {
        try {
            return exactTreeReader(objectMapper).readTree(gunzip(bytes));
        } catch (IOException | RuntimeException e) {
            throw unreadable(e);
        }
    }

    /** A tree reader that keeps every decimal exactly as written, scale included. */
    public static ObjectReader exactTreeReader(ObjectMapper objectMapper) {
        return objectMapper.readerFor(JsonNode.class)
                .with(new JsonNodeFactory(true))
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .without(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES);
    }

    private static BusinessException unreadable(Exception cause) {
        BusinessException ex = new BusinessException("Recorded calculation trace is unreadable",
                HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_UNREADABLE");
        ex.initCause(cause);
        return ex;
    }

    private static byte[] utf8(String json) {
        return (json == null ? "null" : json).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] gzip(byte[] raw) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, raw.length / 4));
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(raw);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static byte[] gunzip(byte[] bytes) throws IOException {
        if (bytes == null) {
            throw new IOException("no trace bytes");
        }
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            byte[] inflated = in.readNBytes(MAX_UNCOMPRESSED_BYTES + 1);
            if (inflated.length > MAX_UNCOMPRESSED_BYTES) {
                throw new IOException("trace inflates past " + MAX_UNCOMPRESSED_BYTES + " bytes");
            }
            return inflated;
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
