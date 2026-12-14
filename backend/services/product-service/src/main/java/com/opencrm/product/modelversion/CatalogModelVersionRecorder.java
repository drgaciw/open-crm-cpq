package com.opencrm.product.modelversion;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.opencrm.product.catalog.CatalogVersion;
import com.opencrm.product.catalog.CatalogVersionFrozen;
import com.opencrm.product.catalog.CatalogVersionProduct;
import com.opencrm.product.catalog.CatalogVersionProductRepository;
import com.opencrm.product.catalog.CatalogVersionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * DRG-314 P9: the catalog is the one artefact owned by the BC-18 host itself, so PublishCatalog records its
 * ModelVersion in process, in the same transaction, with no new service edge. The owner supplies what BC-18
 * cannot compute (P3, P5): a content hash over the frozen products and a change set against the previous
 * catalog version.
 *
 * <p>PublishCatalog announces the frozen version with an in-process {@link CatalogVersionFrozen} event instead of
 * calling this class, so the catalog package does not depend on BC-18 and slices that load only the catalog beans
 * are unaffected. The listener is synchronous, so it runs inside the publish transaction: if recording fails, the
 * publish rolls back with it.
 *
 * <p>The hash covers content only: SKU-sorted product fields, without database ids, the catalog version id or the
 * version number. Publishing an unchanged catalog therefore yields the same hash, which BC-18 treats as a no-op
 * duplicate (P3); the earlier ModelVersion stays the one that references the content.
 */
@Component
@RequiredArgsConstructor
public class CatalogModelVersionRecorder {

    static final String ARTEFACT_KEY = "catalog";

    private static final ObjectMapper CANONICAL = JsonMapper.builder()
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
            .build();

    private final ModelVersionService modelVersionService;
    private final CatalogVersionRepository catalogVersionRepository;
    private final CatalogVersionProductRepository catalogVersionProductRepository;

    @EventListener
    public void onCatalogVersionFrozen(CatalogVersionFrozen event) {
        record(event.version(), event.entries());
    }

    /** Records the just-frozen catalog version (runs inside the PublishCatalog transaction). */
    public void record(CatalogVersion saved, List<CatalogVersionProduct> entries) {
        Map<String, String> current = itemHashes(entries);
        Map<String, String> previous = catalogVersionRepository
                .findByTenantAndNumber(saved.getTenantId(), saved.getVersionNumber() - 1)
                .map(prior -> itemHashes(catalogVersionProductRepository
                        .findByCatalogVersionIdOrderBySkuAsc(prior.getId())))
                .orElse(Map.of());

        modelVersionService.record(saved.getTenantId(), new RecordModelVersionCommand(
                ArtefactType.CATALOG,
                ARTEFACT_KEY,
                saved.getUuid(),
                contentHash(current),
                "v" + saved.getVersionNumber(),
                changeSet(previous, current),
                "Catalog version " + saved.getVersionNumber() + ": " + entries.size() + " products"));
    }

    private static List<ChangeItem> changeSet(Map<String, String> previous, Map<String, String> current) {
        List<ChangeItem> changes = new ArrayList<>();
        current.forEach((sku, hash) -> {
            String before = previous.get(sku);
            if (before == null) {
                changes.add(new ChangeItem(sku, ChangeKind.ADDED));
            } else if (!before.equals(hash)) {
                changes.add(new ChangeItem(sku, ChangeKind.CHANGED));
            }
        });
        previous.keySet().stream().filter(sku -> !current.containsKey(sku))
                .forEach(sku -> changes.add(new ChangeItem(sku, ChangeKind.REMOVED)));
        return changes;
    }

    /** sku -> sha256 of the product's canonical content, in SKU order. */
    private static Map<String, String> itemHashes(List<CatalogVersionProduct> entries) {
        Map<String, String> hashes = new TreeMap<>();
        for (CatalogVersionProduct entry : entries) {
            hashes.put(entry.getSku(), sha256(canonicalJson(canonicalFields(entry))));
        }
        return hashes;
    }

    private static String contentHash(Map<String, String> itemHashes) {
        return "sha256:" + sha256(canonicalJson(itemHashes));
    }

    private static Map<String, Object> canonicalFields(CatalogVersionProduct entry) {
        Map<String, Object> fields = new TreeMap<>();
        fields.put("sku", entry.getSku());
        fields.put("name", entry.getName());
        fields.put("description", entry.getDescription());
        fields.put("productType", entry.getProductType() == null ? null : entry.getProductType().name());
        fields.put("category", entry.getCategory() == null ? null : entry.getCategory().name());
        fields.put("status", entry.getStatus() == null ? null : entry.getStatus().name());
        fields.put("listPrice", plain(entry.getListPrice()));
        fields.put("currency", entry.getCurrency());
        fields.put("billingFrequency",
                entry.getBillingFrequency() == null ? null : entry.getBillingFrequency().name());
        fields.put("unitOfMeasure", entry.getUnitOfMeasure());
        fields.put("effectiveFrom", entry.getEffectiveFrom() == null ? null : entry.getEffectiveFrom().toString());
        fields.put("effectiveTo", entry.getEffectiveTo() == null ? null : entry.getEffectiveTo().toString());
        fields.put("configurable", entry.isConfigurable());
        fields.put("bundle", entry.isBundle());
        return fields;
    }

    /** 2.0 and 2.00 are the same price, so they hash the same. */
    private static String plain(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    private static String canonicalJson(Object value) {
        try {
            return CANONICAL.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot canonicalize catalog content", e);
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
