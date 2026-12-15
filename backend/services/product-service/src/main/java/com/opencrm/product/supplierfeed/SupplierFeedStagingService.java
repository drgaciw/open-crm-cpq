package com.opencrm.product.supplierfeed;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.ExistingCatalogState;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.ExistingProductRecord;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.FeedApplyResultDto;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.FeedOperation;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.FeedPreviewResultDto;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.FieldOwnership;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.FieldOwnershipConflict;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.RowValidationError;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.SupplierFeedRequest;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.SupplierFeedRow;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-1066 (N4.1..N4.2): Stages supplier feeds and bulk catalog change sets with deterministic row-level
 * validation, unit normalization, per-field local ownership enforcement, stale base-revision detection,
 * omitted-row preservation, and atomic idempotent draft application.
 */
@Service
public class SupplierFeedStagingService {

    public static final String ERR_STALE_BASE_REVISION = "STALE_BASE_REVISION";
    public static final String ERR_FEED_CONTAINS_ERRORS = "SUPPLIER_FEED_VALIDATION_ERRORS";

    private static final Map<String, String> NORMALIZED_UNITS = Map.of(
            "seat", "SEAT",
            "seats", "SEAT",
            "user", "SEAT",
            "pack", "PACK",
            "packs", "PACK",
            "license", "LICENSE",
            "gb", "GB",
            "unit", "UNIT",
            "each", "UNIT");

    private static final JsonMapper CANONICAL = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private final SupplierFeedBatchRepository batchRepository;
    private final SupplierFeedStagedDraftItemRepository itemRepository;
    private final Clock clock;

    @Autowired
    public SupplierFeedStagingService(
            SupplierFeedBatchRepository batchRepository,
            SupplierFeedStagedDraftItemRepository itemRepository) {
        this(batchRepository, itemRepository, Clock.systemUTC());
    }

    SupplierFeedStagingService(
            SupplierFeedBatchRepository batchRepository,
            SupplierFeedStagedDraftItemRepository itemRepository,
            Clock clock) {
        this.batchRepository = batchRepository;
        this.itemRepository = itemRepository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * N4.1 &amp; N4.2: Validates all rows and previews inserts, revisions, retirements, row-level errors,
     * local-ownership conflicts, and preserved omitted active SKUs with ZERO live catalog writes and
     * ZERO automatic merges.
     */
    @Transactional(readOnly = true)
    public FeedPreviewResultDto previewFeed(SupplierFeedRequest request, ExistingCatalogState catalogState) {
        requireValidEnvelope(request);
        requireTenant(request.tenantId());
        Evaluation eval = evaluateRows(request, catalogState, false);
        return eval.preview;
    }

    /**
     * N4.1 &amp; N4.2: Atomically applies a validated batch to ONE draft catalog candidate. Retrying with the
     * same {@code (tenantId, source, idempotencyKey)} replays idempotently with zero duplicate rows or events.
     * Rejects stale {@code baseRevision} with {@code 409 STALE_BASE_REVISION}.
     */
    @Transactional
    public FeedApplyResultDto applyToDraft(SupplierFeedRequest request, ExistingCatalogState catalogState) {
        requireValidEnvelope(request);
        String tenantId = requireTenant(request.tenantId());
        String source = request.source().trim();
        String idemKey = request.idempotencyKey().trim();

        Optional<SupplierFeedBatch> existingBatch = batchRepository
                .findByTenantIdAndSourceAndIdempotencyKeyAndDeletedFalse(tenantId, source, idemKey);
        if (existingBatch.isPresent() && "APPLIED_DRAFT".equals(existingBatch.get().getStatus())) {
            SupplierFeedBatch prior = existingBatch.get();
            return new FeedApplyResultDto(
                    prior.getId(),
                    prior.getDraftId(),
                    prior.getIdempotencyKey(),
                    true,
                    prior.getAppliedChangeCount(),
                    0,
                    List.of(),
                    List.of());
        }

        Evaluation eval = evaluateRows(request, catalogState, true);
        if (eval.preview.errorCount() > 0) {
            throw new BusinessException(
                    "Supplier feed batch has " + eval.preview.errorCount()
                            + " validation error(s); correct all invalid rows before applying to draft",
                    HttpStatus.UNPROCESSABLE_CONTENT, ERR_FEED_CONTAINS_ERRORS);
        }

        String draftId = "draft-" + UUID.randomUUID();
        String actor = currentActorId();

        SupplierFeedBatch batch = SupplierFeedBatch.builder()
                .tenantId(tenantId)
                .source(source)
                .externalId(request.externalId().trim())
                .revision(request.revision().trim())
                .idempotencyKey(idemKey)
                .status("APPLIED_DRAFT")
                .draftId(draftId)
                .totalRows(eval.preview.totalRows())
                .validRows(eval.preview.validRows())
                .errorRows(0)
                .appliedChangeCount(eval.stagedPayloads.size())
                .summaryJson(CANONICAL.writeValueAsString(eval.preview))
                .appliedBy(actor)
                .appliedAt(clock.instant())
                .build();
        batch.setCreatedBy(actor);
        SupplierFeedBatch savedBatch = batchRepository.save(batch);

        List<SupplierFeedStagedDraftItem> draftItems = new ArrayList<>(eval.stagedPayloads.size());
        for (StagedRow staged : eval.stagedPayloads) {
            SupplierFeedStagedDraftItem item = SupplierFeedStagedDraftItem.builder()
                    .tenantId(tenantId)
                    .batchId(savedBatch.getId())
                    .draftId(draftId)
                    .rowNumber(staged.rowNumber)
                    .sku(staged.sku)
                    .operation(staged.operation.name())
                    .normalizedUnit(staged.normalizedUnit)
                    .baseRevision(staged.baseRevision)
                    .payloadJson(CANONICAL.writeValueAsString(staged.effectivePayload))
                    .sourceLineage(source + ":" + request.externalId().trim() + ":" + request.revision().trim()
                            + "#row=" + staged.rowNumber)
                    .build();
            item.setCreatedBy(actor);
            draftItems.add(item);
        }
        itemRepository.saveAll(draftItems);

        return new FeedApplyResultDto(
                savedBatch.getId(),
                draftId,
                idemKey,
                false,
                draftItems.size(),
                0,
                eval.preview.ownershipConflicts(),
                eval.preview.preservedOmittedActiveSkus());
    }

    private Evaluation evaluateRows(
            SupplierFeedRequest request,
            ExistingCatalogState catalogState,
            boolean enforceFreshBaseRevision) {
        List<SupplierFeedRow> rows = request.rows() == null ? List.of() : request.rows();
        Map<String, ExistingProductRecord> existingBySku = catalogState == null || catalogState.existingBySku() == null
                ? Map.of() : catalogState.existingBySku();
        Set<String> ambiguousSkus = catalogState == null || catalogState.ambiguousSkus() == null
                ? Set.of() : catalogState.ambiguousSkus();
        Set<String> validComponents = catalogState == null || catalogState.validComponentSkus() == null
                ? Set.of() : catalogState.validComponentSkus();
        Map<String, FieldOwnership> ownership = catalogState == null || catalogState.fieldOwnership() == null
                ? Map.of() : catalogState.fieldOwnership();

        List<RowValidationError> errors = new ArrayList<>();
        List<FieldOwnershipConflict> conflicts = new ArrayList<>();
        List<StagedRow> staged = new ArrayList<>();
        Set<String> seenSkus = new LinkedHashSet<>();

        int inserts = 0;
        int revisions = 0;
        int retirements = 0;

        for (SupplierFeedRow row : rows) {
            boolean rowValid = true;
            String sku = row.sku() == null ? "" : row.sku().trim();

            if (sku.isEmpty() || ambiguousSkus.contains(sku)) {
                errors.add(new RowValidationError(
                        row.rowNumber(), sku, "sku", "AMBIGUOUS_SKU",
                        "SKU '" + sku + "' matches multiple or ambiguous catalog records; requires human review"));
                rowValid = false;
            }

            String normalizedUnit = normalizeUnit(row.unit());
            if (normalizedUnit == null) {
                errors.add(new RowValidationError(
                        row.rowNumber(), sku, "unit", "INVALID_UNIT",
                        "Unit '" + row.unit() + "' is not a supported normalized billing unit"));
                rowValid = false;
            }

            if (row.componentSku() != null && !row.componentSku().isBlank()
                    && !validComponents.isEmpty() && !validComponents.contains(row.componentSku().trim())) {
                errors.add(new RowValidationError(
                        row.rowNumber(), sku, "componentSku", "MISSING_COMPONENT",
                        "Referenced component '" + row.componentSku() + "' does not exist"));
                rowValid = false;
            }

            if (!rowValid) {
                continue;
            }

            seenSkus.add(sku);
            ExistingProductRecord existing = existingBySku.get(sku);
            FeedOperation op = row.operation() == null
                    ? (existing == null ? FeedOperation.INSERT : FeedOperation.REVISE)
                    : row.operation();

            // N4.2: Stale base revision check when applying revisions/retirements against modified catalog records
            if (enforceFreshBaseRevision && existing != null
                    && row.baseRevision() != null && !row.baseRevision().isBlank()
                    && !Objects.equals(existing.currentRevision(), row.baseRevision().trim())) {
                throw new BusinessException(
                        "Stale baseRevision for SKU " + sku + ": expected " + row.baseRevision().trim()
                                + " but current catalog revision is " + existing.currentRevision()
                                + "; refresh comparison before applying",
                        HttpStatus.CONFLICT, ERR_STALE_BASE_REVISION);
            }

            // N4.2: Per-field ownership enforcement — preserve LOCALLY_OWNED values and flag conflict
            String effectiveDescription = row.description();
            if (existing != null
                    && ownership.getOrDefault("description", FieldOwnership.SUPPLIER_OWNED) == FieldOwnership.LOCALLY_OWNED
                    && row.description() != null
                    && !Objects.equals(existing.localDescription(), row.description())) {
                conflicts.add(new FieldOwnershipConflict(
                        row.rowNumber(), sku, "description", row.description(), existing.localDescription()));
                effectiveDescription = existing.localDescription();
            }

            switch (op) {
                case INSERT -> inserts++;
                case REVISE -> revisions++;
                case RETIRE -> retirements++;
            }

            Map<String, Object> effectivePayload = new LinkedHashMap<>();
            effectivePayload.put("sku", sku);
            effectivePayload.put("operation", op.name());
            effectivePayload.put("description", effectiveDescription);
            effectivePayload.put("unit", normalizedUnit);
            effectivePayload.put("componentSku", row.componentSku());
            effectivePayload.put("attributes", row.attributes() == null ? Map.of() : row.attributes());

            staged.add(new StagedRow(row.rowNumber(), sku, op, normalizedUnit, row.baseRevision(), effectivePayload));
        }

        // N4.2: Rows omitted from a partial feed remain active unless explicitly marked RETIRE
        List<String> preservedOmitted = existingBySku.values().stream()
                .filter(ExistingProductRecord::active)
                .map(ExistingProductRecord::sku)
                .filter(sku -> !seenSkus.contains(sku))
                .toList();

        FeedPreviewResultDto preview = new FeedPreviewResultDto(
                request.source().trim(),
                request.externalId().trim(),
                request.revision().trim(),
                rows.size(),
                staged.size(),
                errors.size(),
                inserts,
                revisions,
                retirements,
                0,
                0,
                List.copyOf(errors),
                List.copyOf(conflicts),
                preservedOmitted);

        return new Evaluation(preview, staged);
    }

    private static String normalizeUnit(String rawUnit) {
        if (rawUnit == null || rawUnit.isBlank()) {
            return null;
        }
        return NORMALIZED_UNITS.get(rawUnit.trim().toLowerCase(Locale.ROOT));
    }

    private static void requireValidEnvelope(SupplierFeedRequest request) {
        if (request == null || isBlank(request.source()) || isBlank(request.externalId())
                || isBlank(request.revision()) || isBlank(request.idempotencyKey())) {
            throw new BusinessException("source, externalId, revision, and idempotencyKey are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
    }

    private static String requireTenant(String bodyTenantId) {
        String callerTenant = ProductTenantResolver.currentTenantId();
        if (callerTenant == null || callerTenant.isBlank()) {
            throw new BusinessException("Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        if (!isBlank(bodyTenantId) && !Objects.equals(callerTenant, bodyTenantId.trim())) {
            throw new BusinessException("Feed tenantId does not match caller tenant",
                    HttpStatus.FORBIDDEN, "TENANT_MISMATCH");
        }
        return callerTenant;
    }

    private static String currentActorId() {
        return SecurityUtils.getCurrentCaller()
                .map(Caller::actorId)
                .filter(id -> !id.isBlank())
                .orElse("service:product-service");
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private record StagedRow(
            int rowNumber,
            String sku,
            FeedOperation operation,
            String normalizedUnit,
            String baseRevision,
            Map<String, Object> effectivePayload) {
    }

    private record Evaluation(
            FeedPreviewResultDto preview,
            List<StagedRow> stagedPayloads) {
    }
}
