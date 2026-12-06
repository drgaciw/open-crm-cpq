package com.opencrm.product.catalog;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

/**
 * Client-caching headers for the catalog serving API (DRG-423 / BC-01-06).
 *
 * <p>Spring MVC answers {@code If-None-Match} with 304 for a {@link ResponseEntity} that carries an ETag, but only
 * after the controller has already resolved the tenant-scoped entity, so a 304 never reveals another tenant's data.
 * Responses are tenant-specific, so they are {@code private} and must be revalidated.
 */
public final class CatalogHttpCache {

    public static final String CATALOG_VERSION_HEADER = "X-Catalog-Version";

    private static final JsonMapper CANONICAL = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private CatalogHttpCache() {
    }

    /** Weak ETag (the JSON envelope carries a timestamp) for content derived from an immutable catalog version snapshot. */
    public static <T> ResponseEntity<T> versioned(T body, String catalogVersionId, String qualifier) {
        String tag = qualifier == null ? catalogVersionId : catalogVersionId + ":" + qualifier;
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache().cachePrivate())
                .header(CATALOG_VERSION_HEADER, catalogVersionId)
                .eTag("W/\"" + tag + "\"")
                .body(body);
    }

    /**
     * Weak ETag derived from the DTO payload (not the envelope, which carries a timestamp), for content that is
     * not tied to one catalog version (live bundle structure). The payload is hashed through a Jackson mapper with
     * sorted properties and map keys, so the tag does not depend on {@code toString} formatting.
     */
    public static <T> ResponseEntity<T> contentHashed(T body, Object payload) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache().cachePrivate())
                .eTag("W/\"" + sha256(canonicalJson(payload)) + "\"")
                .body(body);
    }

    private static String canonicalJson(Object payload) {
        return CANONICAL.writeValueAsString(payload);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
