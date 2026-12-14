package com.opencrm.product.bundlesnapshot;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.BundleWritePath;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.FreezeBundleSnapshotRequest;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.FrozenBundleSnapshotDto;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.HistoricalResolutionRequest;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.HistoricalResolutionResult;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.HistoricalStructureRepairCaseDto;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.ResolvedFrozenNode;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * DRG-420 (A3.1..A3.3): Freezes complete multi-level bundle structures into immutable release snapshots,
 * enforces atomic graph bounds across every write path, and surfaces missing historical structures as
 * explicit repair cases without silently expanding mutable live drafts.
 */
@Service
public class FrozenBundleSnapshotService {

    public static final String ERR_MISSING_HISTORICAL_STRUCTURE = "MISSING_HISTORICAL_STRUCTURE";
    public static final String ERR_SNAPSHOT_ALREADY_FROZEN = "BUNDLE_SNAPSHOT_ALREADY_FROZEN";

    private static final JsonMapper CANONICAL = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private final FrozenBundleSnapshotRepository snapshotRepository;
    private final BundleStructureRepairCaseRepository repairCaseRepository;
    private final Clock clock;

    @Autowired
    public FrozenBundleSnapshotService(
            FrozenBundleSnapshotRepository snapshotRepository,
            BundleStructureRepairCaseRepository repairCaseRepository) {
        this(snapshotRepository, repairCaseRepository, Clock.systemUTC());
    }

    FrozenBundleSnapshotService(
            FrozenBundleSnapshotRepository snapshotRepository,
            BundleStructureRepairCaseRepository repairCaseRepository,
            Clock clock) {
        this.snapshotRepository = snapshotRepository;
        this.repairCaseRepository = repairCaseRepository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * Atomically validates graph limits on the given write path and persists an immutable frozen bundle snapshot.
     */
    @Transactional
    public FrozenBundleSnapshotDto freezeSnapshot(BundleWritePath writePath, FreezeBundleSnapshotRequest request) {
        if (request == null || request.releaseVersion() == null || request.releaseVersion().isBlank()
                || request.rootBundleId() == null || request.root() == null) {
            throw new BusinessException("releaseVersion, rootBundleId, and root node are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        String releaseVersion = request.releaseVersion().trim();

        // Validate atomically BEFORE any repository write so invalid graphs leave zero persisted mutations.
        FrozenBundleGraphValidator.ValidatedGraph validated =
                FrozenBundleGraphValidator.validateAndResolve(writePath, request.root());

        Long rootProductId = validated.root().productId();
        if (snapshotRepository.findByTenantIdAndReleaseVersionAndRootProductIdAndDeletedFalse(
                tenantId, releaseVersion, rootProductId).isPresent()) {
            throw new BusinessException(
                    "Frozen bundle snapshot already exists for release " + releaseVersion + " and product " + rootProductId,
                    HttpStatus.CONFLICT, ERR_SNAPSHOT_ALREADY_FROZEN);
        }

        String structureDigest = "sha256:" + sha256Hex(CANONICAL.writeValueAsString(validated.root()));
        FrozenBundleSnapshotDto dto = new FrozenBundleSnapshotDto(
                releaseVersion,
                request.rootBundleId(),
                rootProductId,
                validated.root().sku(),
                validated.maxDepth(),
                validated.totalNodeCount(),
                validated.effectiveQuantitiesBySku(),
                validated.root(),
                structureDigest);

        FrozenBundleSnapshot entity = FrozenBundleSnapshot.builder()
                .tenantId(tenantId)
                .releaseVersion(releaseVersion)
                .rootBundleId(request.rootBundleId())
                .rootProductId(rootProductId)
                .rootSku(validated.root().sku())
                .maxDepth(validated.maxDepth())
                .totalNodeCount(validated.totalNodeCount())
                .structureJson(CANONICAL.writeValueAsString(dto))
                .structureDigest(structureDigest)
                .status("FROZEN")
                .frozenBy(currentActorId())
                .frozenAt(clock.instant())
                .build();
        entity.setCreatedBy(currentActorId());
        snapshotRepository.save(entity);
        return dto;
    }

    /**
     * Resolves an immutable frozen bundle snapshot strictly from its release record (never mutable draft state).
     */
    @Transactional(readOnly = true)
    public FrozenBundleSnapshotDto resolveFrozenRelease(String releaseVersion, Long rootProductId) {
        if (releaseVersion == null || releaseVersion.isBlank() || rootProductId == null) {
            throw new BusinessException("releaseVersion and rootProductId are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        FrozenBundleSnapshot snapshot = snapshotRepository
                .findByTenantIdAndReleaseVersionAndRootProductIdAndDeletedFalse(
                        tenantId, releaseVersion.trim(), rootProductId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "FrozenBundleSnapshot", releaseVersion + ":" + rootProductId));
        return CANONICAL.readValue(snapshot.getStructureJson(), FrozenBundleSnapshotDto.class);
    }

    /**
     * A3.3: Resolves a historical release or records an explicit {@code MISSING_HISTORICAL_STRUCTURE} repair case
     * when a historical snapshot or referenced component revision is absent, blocking silent draft expansion
     * while keeping accepted order evidence intact.
     */
    @Transactional
    public HistoricalResolutionResult resolveHistoricalOrRecordRepair(HistoricalResolutionRequest request) {
        if (request == null || request.releaseVersion() == null || request.releaseVersion().isBlank()
                || request.rootProductId() == null) {
            throw new BusinessException("releaseVersion and rootProductId are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        String releaseVersion = request.releaseVersion().trim();
        Map<String, String> preservedEvidence = request.acceptedOrderEvidence() == null
                ? Map.of() : Map.copyOf(request.acceptedOrderEvidence());

        Optional<FrozenBundleSnapshot> snapshotOpt = snapshotRepository
                .findByTenantIdAndReleaseVersionAndRootProductIdAndDeletedFalse(
                        tenantId, releaseVersion, request.rootProductId());

        if (snapshotOpt.isPresent()) {
            FrozenBundleSnapshotDto dto = CANONICAL.readValue(
                    snapshotOpt.get().getStructureJson(), FrozenBundleSnapshotDto.class);
            if (request.expectedComponentSku() == null
                    || containsComponentRevision(dto.root(), request.expectedComponentSku(), request.expectedRevision())) {
                return new HistoricalResolutionResult(false, dto, null, preservedEvidence);
            }
        }

        String missingSku = request.expectedComponentSku() != null && !request.expectedComponentSku().isBlank()
                ? request.expectedComponentSku().trim() : "ROOT:" + request.rootProductId();
        String missingRevision = request.expectedRevision() != null && !request.expectedRevision().isBlank()
                ? request.expectedRevision().trim() : releaseVersion;
        String detail = "Frozen historical structure missing for release " + releaseVersion
                + ", component " + missingSku + " (revision " + missingRevision
                + "); silent expansion from live draft is blocked and accepted order evidence is preserved.";

        BundleStructureRepairCase repairEntity = BundleStructureRepairCase.builder()
                .tenantId(tenantId)
                .releaseVersion(releaseVersion)
                .rootProductId(request.rootProductId())
                .missingComponentSku(missingSku)
                .missingRevision(missingRevision)
                .orderReference(request.orderReference())
                .errorCode(ERR_MISSING_HISTORICAL_STRUCTURE)
                .detail(detail)
                .status("OPEN")
                .build();
        repairEntity.setCreatedBy(currentActorId());
        repairCaseRepository.save(repairEntity);

        HistoricalStructureRepairCaseDto repairDto = new HistoricalStructureRepairCaseDto(
                ERR_MISSING_HISTORICAL_STRUCTURE,
                releaseVersion,
                request.rootProductId(),
                missingSku,
                missingRevision,
                request.orderReference(),
                true,
                true,
                detail);
        return new HistoricalResolutionResult(true, null, repairDto, preservedEvidence);
    }

    private static boolean containsComponentRevision(ResolvedFrozenNode node, String sku, String revision) {
        if (node == null) {
            return false;
        }
        if (Objects.equals(node.sku(), sku)
                && (revision == null || Objects.equals(node.componentVersion(), revision))) {
            return true;
        }
        if (node.children() != null) {
            for (ResolvedFrozenNode child : node.children()) {
                if (containsComponentRevision(child, sku, revision)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String requireTenant() {
        String tenantId = ProductTenantResolver.currentTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return tenantId;
    }

    private static String currentActorId() {
        return SecurityUtils.getCurrentCaller()
                .map(Caller::actorId)
                .filter(id -> !id.isBlank())
                .orElse("service:product-service");
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
