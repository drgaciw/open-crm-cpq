package com.opencrm.product.schemaversion;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.attribute.AttributeDataType;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.AttributeConstraintDef;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.BreakingChangeFinding;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.BreakingChangeReportDto;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.CategoryConstraintLayer;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.PinSchemaReleaseRequest;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.ResolvedAttributeField;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.ResolvedAttributeSchemaDto;
import com.opencrm.product.schemaversion.VersionedSchemaDtos.SkuAttributeUsage;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * DRG-419 (A2.1..A2.2): Versioned category attribute schema resolution, narrowing-only inheritance
 * across all 6 {@link AttributeDataType} values, breaking-change SKU impact analysis, and immutable
 * release pinning.
 */
@Service
public class AttributeSchemaVersioningService {

    public static final String INCOMPATIBLE_SCHEMA_OVERRIDE = "INCOMPATIBLE_SCHEMA_OVERRIDE";
    public static final String CHANGE_ENUM_VALUE_REMOVED = "ENUM_VALUE_REMOVED";
    public static final String CHANGE_BILLING_UNIT_CHANGED = "BILLING_UNIT_CHANGED";
    public static final String CHANGE_DATA_TYPE_CHANGED = "DATA_TYPE_CHANGED";
    public static final String CHANGE_ATTRIBUTE_REMOVED = "ATTRIBUTE_REMOVED";

    private static final JsonMapper CANONICAL = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private final AttributeSchemaReleaseRepository releaseRepository;
    private final Clock clock;

    @Autowired
    public AttributeSchemaVersioningService(AttributeSchemaReleaseRepository releaseRepository) {
        this(releaseRepository, Clock.systemUTC());
    }

    AttributeSchemaVersioningService(AttributeSchemaReleaseRepository releaseRepository, Clock clock) {
        this.releaseRepository = releaseRepository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * A2.1: Resolves category hierarchy layers from root to leaf enforcing strictly narrowing-only
     * child overrides and tracking inheritance provenance on every resolved field.
     */
    public ResolvedAttributeSchemaDto resolveHierarchy(
            String releaseId,
            int schemaVersion,
            Long categoryNodeId,
            List<CategoryConstraintLayer> layers) {
        if (releaseId == null || releaseId.isBlank()) {
            throw new BusinessException("releaseId is required", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        if (layers == null || layers.isEmpty()) {
            throw new BusinessException("At least one category layer is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }

        List<CategoryConstraintLayer> ordered = layers.stream()
                .sorted(Comparator.comparingInt(CategoryConstraintLayer::depth))
                .toList();

        Map<String, ResolvedAttributeField> resolved = new LinkedHashMap<>();
        for (CategoryConstraintLayer layer : ordered) {
            List<AttributeConstraintDef> attrs = layer.attributes() == null ? List.of() : layer.attributes();
            for (AttributeConstraintDef def : attrs) {
                if (def == null || def.attributeKey() == null || def.attributeKey().isBlank()) {
                    throw new BusinessException("attributeKey is required",
                            HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
                }
                if (def.dataType() == null) {
                    throw new BusinessException("dataType is required for attributes." + def.attributeKey(),
                            HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
                }
                String key = def.attributeKey().trim();
                List<String> enumCodes = cleanList(def.allowedEnumCodes());
                List<String> units = cleanList(def.allowedUnits());

                ResolvedAttributeField existing = resolved.get(key);
                if (existing == null) {
                    validateDefaultAgainstEnums(key, def.dataType(), enumCodes, def.defaultValue());
                    resolved.put(key, new ResolvedAttributeField(
                            key,
                            def.dataType(),
                            def.required(),
                            enumCodes,
                            units,
                            def.defaultValue(),
                            layer.categoryId(),
                            layer.depth(),
                            null));
                } else {
                    resolved.put(key, narrowExisting(existing, def, enumCodes, units, layer.categoryId()));
                }
            }
        }

        List<ResolvedAttributeField> fields = List.copyOf(resolved.values());
        String digest = "sha256:" + sha256Hex(CANONICAL.writeValueAsString(fields));
        return new ResolvedAttributeSchemaDto(releaseId.trim(), schemaVersion, categoryNodeId, fields, digest);
    }

    /**
     * A2.2: Compares candidate schema against a prior pinned release and returns every SKU impacted by
     * removed enum values, billing unit changes, attribute removals, or incompatible type changes.
     */
    public BreakingChangeReportDto analyzeBreakingChanges(
            ResolvedAttributeSchemaDto prior,
            ResolvedAttributeSchemaDto candidate,
            List<SkuAttributeUsage> referencedSkus,
            Set<String> retainedOnPriorReleaseSkus,
            boolean compatiblePricingCoverage) {
        List<SkuAttributeUsage> usages = referencedSkus == null ? List.of() : referencedSkus;
        Set<String> retained = retainedOnPriorReleaseSkus == null ? Set.of() : retainedOnPriorReleaseSkus;

        Map<String, ResolvedAttributeField> priorByKey = indexByKey(prior);
        Map<String, ResolvedAttributeField> candidateByKey = indexByKey(candidate);

        List<BreakingChangeFinding> findings = new ArrayList<>();
        Set<String> allAffectedSkus = new LinkedHashSet<>();
        boolean billingUnitChanged = false;

        for (Map.Entry<String, ResolvedAttributeField> entry : priorByKey.entrySet()) {
            String key = entry.getKey();
            ResolvedAttributeField before = entry.getValue();
            ResolvedAttributeField after = candidateByKey.get(key);

            if (after == null) {
                List<String> affected = usages.stream()
                        .filter(u -> key.equals(u.attributeKey()))
                        .map(SkuAttributeUsage::sku)
                        .distinct()
                        .toList();
                if (!affected.isEmpty()) {
                    allAffectedSkus.addAll(affected);
                    findings.add(new BreakingChangeFinding(
                            key, CHANGE_ATTRIBUTE_REMOVED,
                            "Attribute '" + key + "' removed while referenced by " + affected.size() + " SKU(s)",
                            affected));
                }
                continue;
            }

            if (before.dataType() != after.dataType()) {
                List<String> affected = usages.stream()
                        .filter(u -> key.equals(u.attributeKey()))
                        .map(SkuAttributeUsage::sku)
                        .distinct()
                        .toList();
                allAffectedSkus.addAll(affected);
                findings.add(new BreakingChangeFinding(
                        key, CHANGE_DATA_TYPE_CHANGED,
                        "Attribute '" + key + "' changed type from " + before.dataType() + " to " + after.dataType(),
                        affected));
            }

            // Detect removed enum values referenced by SKUs
            Set<String> afterEnums = new LinkedHashSet<>(after.allowedEnumCodes());
            for (String priorEnum : before.allowedEnumCodes()) {
                if (!afterEnums.contains(priorEnum)) {
                    List<String> affected = usages.stream()
                            .filter(u -> key.equals(u.attributeKey()) && priorEnum.equals(u.enumCode()))
                            .map(SkuAttributeUsage::sku)
                            .distinct()
                            .toList();
                    if (!affected.isEmpty()) {
                        allAffectedSkus.addAll(affected);
                        findings.add(new BreakingChangeFinding(
                                key, CHANGE_ENUM_VALUE_REMOVED,
                                "Enum value '" + priorEnum + "' removed from '" + key + "' (referenced by " + affected.size() + " SKU(s))",
                                affected));
                    }
                }
            }

            // Detect billing unit changes referenced by SKUs (e.g., seat -> pack)
            Set<String> afterUnits = new LinkedHashSet<>(after.allowedUnits());
            for (String priorUnit : before.allowedUnits()) {
                if (!afterUnits.contains(priorUnit)) {
                    billingUnitChanged = true;
                    List<String> affected = usages.stream()
                            .filter(u -> key.equals(u.attributeKey()) && priorUnit.equals(u.billingUnit()))
                            .map(SkuAttributeUsage::sku)
                            .distinct()
                            .toList();
                    if (!affected.isEmpty()) {
                        allAffectedSkus.addAll(affected);
                        findings.add(new BreakingChangeFinding(
                                key, CHANGE_BILLING_UNIT_CHANGED,
                                "Billing unit '" + priorUnit + "' replaced by " + after.allowedUnits()
                                        + " on '" + key + "' (referenced by " + affected.size() + " SKU(s))",
                                affected));
                    }
                }
            }
        }

        boolean hasBreaking = !findings.isEmpty();
        boolean hasUnretainedSku = allAffectedSkus.stream().anyMatch(sku -> !retained.contains(sku));
        boolean blocked = hasBreaking && (hasUnretainedSku || (billingUnitChanged && !compatiblePricingCoverage));

        return new BreakingChangeReportDto(
                prior == null ? null : prior.releaseId(),
                candidate.releaseId(),
                hasBreaking,
                blocked,
                compatiblePricingCoverage,
                allAffectedSkus.size(),
                List.copyOf(allAffectedSkus),
                List.copyOf(findings));
    }

    /**
     * Pins an immutable attribute schema release, enforcing narrowing-only inheritance and blocking
     * promotion whenever breaking changes lack full migration/retention and compatible pricing coverage.
     */
    @Transactional
    public ResolvedAttributeSchemaDto pinRelease(PinSchemaReleaseRequest request) {
        if (request == null || request.releaseId() == null || request.releaseId().isBlank()) {
            throw new BusinessException("releaseId is required", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        String releaseId = request.releaseId().trim();

        List<AttributeSchemaRelease> existingForRelease = releaseRepository
                .findByTenantIdAndReleaseIdAndDeletedFalseOrderBySchemaVersionDesc(tenantId, releaseId);
        int nextVersion = existingForRelease.isEmpty() ? 1 : existingForRelease.getFirst().getSchemaVersion() + 1;

        ResolvedAttributeSchemaDto candidate = resolveHierarchy(
                releaseId, nextVersion, request.categoryNodeId(), request.layers());

        if (request.priorReleaseId() != null && !request.priorReleaseId().isBlank()) {
            ResolvedAttributeSchemaDto prior = getPinnedRelease(request.priorReleaseId().trim());
            BreakingChangeReportDto report = analyzeBreakingChanges(
                    prior,
                    candidate,
                    request.referencedSkus(),
                    request.retainedOnPriorReleaseSkus(),
                    request.compatiblePricingCoverage());
            if (report.promotionBlocked()) {
                throw new SchemaPromotionBlockedException(report);
            }
        }

        String json = CANONICAL.writeValueAsString(candidate);
        AttributeSchemaRelease entity = AttributeSchemaRelease.builder()
                .tenantId(tenantId)
                .releaseId(releaseId)
                .schemaVersion(nextVersion)
                .categoryNodeId(request.categoryNodeId())
                .status("PINNED")
                .resolvedSchemaJson(json)
                .schemaDigest(candidate.schemaDigest())
                .pinnedBy(currentActorId())
                .pinnedAt(clock.instant())
                .build();
        entity.setCreatedBy(currentActorId());
        releaseRepository.save(entity);
        return candidate;
    }

    @Transactional(readOnly = true)
    public ResolvedAttributeSchemaDto getPinnedRelease(String releaseId) {
        if (releaseId == null || releaseId.isBlank()) {
            throw new BusinessException("releaseId is required", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        List<AttributeSchemaRelease> rows = releaseRepository
                .findByTenantIdAndReleaseIdAndDeletedFalseOrderBySchemaVersionDesc(tenantId, releaseId.trim());
        if (rows.isEmpty()) {
            throw new ResourceNotFoundException("AttributeSchemaRelease", releaseId);
        }
        AttributeSchemaRelease latest = rows.getFirst();
        return CANONICAL.readValue(latest.getResolvedSchemaJson(), ResolvedAttributeSchemaDto.class);
    }

    private static ResolvedAttributeField narrowExisting(
            ResolvedAttributeField parent,
            AttributeConstraintDef child,
            List<String> childEnums,
            List<String> childUnits,
            Long childCategoryId) {
        String key = parent.attributeKey();

        if (parent.dataType() != child.dataType()) {
            throw new BusinessException(
                    "Child category cannot change dataType for attributes." + key + ".dataType from "
                            + parent.dataType() + " to " + child.dataType(),
                    HttpStatus.UNPROCESSABLE_CONTENT, INCOMPATIBLE_SCHEMA_OVERRIDE);
        }

        if (parent.required() && !child.required()) {
            throw new BusinessException(
                    "Child category cannot relax required=true on attributes." + key + ".required",
                    HttpStatus.UNPROCESSABLE_CONTENT, INCOMPATIBLE_SCHEMA_OVERRIDE);
        }

        List<String> effectiveEnums = parent.allowedEnumCodes();
        if (!childEnums.isEmpty()) {
            if (!parent.allowedEnumCodes().isEmpty()) {
                Set<String> parentAllowed = new LinkedHashSet<>(parent.allowedEnumCodes());
                for (String code : childEnums) {
                    if (!parentAllowed.contains(code)) {
                        throw new BusinessException(
                                "Child category cannot widen options on attributes." + key
                                        + ".allowedEnumCodes with unsupported code '" + code + "'",
                                HttpStatus.UNPROCESSABLE_CONTENT, INCOMPATIBLE_SCHEMA_OVERRIDE);
                    }
                }
            }
            effectiveEnums = childEnums;
        }

        List<String> effectiveUnits = parent.allowedUnits();
        if (!childUnits.isEmpty()) {
            if (!parent.allowedUnits().isEmpty()) {
                Set<String> parentUnits = new LinkedHashSet<>(parent.allowedUnits());
                for (String unit : childUnits) {
                    if (!parentUnits.contains(unit)) {
                        throw new BusinessException(
                                "Child category cannot widen units on attributes." + key
                                        + ".allowedUnits with unsupported unit '" + unit + "'",
                                HttpStatus.UNPROCESSABLE_CONTENT, INCOMPATIBLE_SCHEMA_OVERRIDE);
                    }
                }
            }
            effectiveUnits = childUnits;
        }

        String effectiveDefault = child.defaultValue() != null ? child.defaultValue() : parent.defaultValue();
        validateDefaultAgainstEnums(key, parent.dataType(), effectiveEnums, effectiveDefault);

        boolean effectiveRequired = parent.required() || child.required();
        boolean narrowed = !Objects.equals(effectiveEnums, parent.allowedEnumCodes())
                || !Objects.equals(effectiveUnits, parent.allowedUnits())
                || effectiveRequired != parent.required()
                || !Objects.equals(effectiveDefault, parent.defaultValue());

        return new ResolvedAttributeField(
                key,
                parent.dataType(),
                effectiveRequired,
                effectiveEnums,
                effectiveUnits,
                effectiveDefault,
                parent.inheritedFromCategoryId(),
                parent.sourceLevel(),
                narrowed ? childCategoryId : parent.narrowedByCategoryId());
    }

    private static void validateDefaultAgainstEnums(
            String key,
            AttributeDataType dataType,
            List<String> allowedEnumCodes,
            String defaultValue) {
        if (dataType == AttributeDataType.ENUM && defaultValue != null && !defaultValue.isBlank()
                && !allowedEnumCodes.isEmpty() && !allowedEnumCodes.contains(defaultValue.trim())) {
            throw new BusinessException(
                    "Default value '" + defaultValue + "' is outside allowed options for attributes."
                            + key + ".defaultValue",
                    HttpStatus.UNPROCESSABLE_CONTENT, INCOMPATIBLE_SCHEMA_OVERRIDE);
        }
    }

    private static Map<String, ResolvedAttributeField> indexByKey(ResolvedAttributeSchemaDto schema) {
        Map<String, ResolvedAttributeField> map = new LinkedHashMap<>();
        if (schema != null && schema.fields() != null) {
            for (ResolvedAttributeField f : schema.fields()) {
                map.put(f.attributeKey(), f);
            }
        }
        return map;
    }

    private static List<String> cleanList(List<String> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                seen.add(v.trim());
            }
        }
        return List.copyOf(seen);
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
