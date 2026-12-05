package com.opencrm.pricing.execution.trace;

/**
 * A trace ready to store.
 *
 * @param bytes             gzip bytes, at most the codec's cap
 * @param uncompressedBytes UTF-8 size of the full trace JSON, also when only the header was kept
 * @param sha256            SHA-256 (64 lowercase hex) of the full trace JSON, also when only the header was kept
 */
public record EncodedTrace(byte[] bytes, TraceStatus status, String encoding, int uncompressedBytes, String sha256) {
}
