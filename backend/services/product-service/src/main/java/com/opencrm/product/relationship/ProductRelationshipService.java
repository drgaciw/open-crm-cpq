package com.opencrm.product.relationship;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.product.relationship.ProductRelationshipDtos.AllowedTransitionRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.AllowedTransitionResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.CreateEligibilityRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.CreateRelationshipRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.DisputeAuditResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.OpenDisputeRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.ProductEligibilityResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.ProductRelationshipResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.ResolveDisputeRequest;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * DRG-576 + DRG-599 single-home service for catalog product relationships, lifecycle eligibility,
 * sales disputes, contested hold evaluation, and append-only dispute audit.
 *
 * <p>Enforces service-level defense-in-depth RBAC in addition to the HTTP security filter chain:
 * Admin-only writes throw HTTP 403 {@code MAPPING_WRITE_FORBIDDEN}; non-Admin dispute resolution
 * persists a {@code RESOLVE_REFUSED} audit row via {@code REQUIRES_NEW} and throws HTTP 403
 * {@code DISPUTE_RESOLVE_FORBIDDEN}.
 */
@Service
public class ProductRelationshipService {

    static final String ADMIN_AUTHORITY = EntraRoleAuthorities.authorityFor("Admin");
    static final Set<String> COMMERCIAL_AUTHORITIES = Set.of(
            EntraRoleAuthorities.authorityFor("CPQ.User"),
            EntraRoleAuthorities.authorityFor("DealDesk"),
            EntraRoleAuthorities.authorityFor("SalesVP"),
            EntraRoleAuthorities.authorityFor("CFO"),
            ADMIN_AUTHORITY
    );

    public static final String ERR_MAPPING_WRITE_FORBIDDEN = "MAPPING_WRITE_FORBIDDEN";
    public static final String ERR_DISPUTE_OPEN_FORBIDDEN = "DISPUTE_OPEN_FORBIDDEN";
    public static final String ERR_DISPUTE_RESOLVE_FORBIDDEN = "DISPUTE_RESOLVE_FORBIDDEN";

    public static final String REFUSAL_EFFECTIVE_DATE_REQUIRED = "EFFECTIVE_DATE_REQUIRED";
    public static final String REFUSAL_RELATIONSHIP_NOT_FOUND = "RELATIONSHIP_NOT_FOUND";
    public static final String REFUSAL_RELATIONSHIP_RETIRED = "RELATIONSHIP_RETIRED";
    public static final String REFUSAL_RELATIONSHIP_NOT_ACTIVE = "RELATIONSHIP_NOT_ACTIVE";
    public static final String REFUSAL_RELATIONSHIP_NOT_EFFECTIVE = "RELATIONSHIP_NOT_EFFECTIVE";
    public static final String REFUSAL_RELATIONSHIP_VERSION_NOT_FOUND = "RELATIONSHIP_VERSION_NOT_FOUND";
    public static final String REFUSAL_ELIGIBILITY_DENIED = "ELIGIBILITY_DENIED";
    public static final String REFUSAL_MAPPING_CONTESTED = "MAPPING_CONTESTED";

    private final ProductRelationshipRepository relationshipRepository;
    private final ProductEligibilityRepository eligibilityRepository;
    private final ProductRelationshipDisputeAuditRepository auditRepository;
    private final DisputeAuditWriter disputeAuditWriter;
    private final ObjectProvider<CurrentActor> currentActorProvider;

    public ProductRelationshipService(ProductRelationshipRepository relationshipRepository,
                                      ProductEligibilityRepository eligibilityRepository,
                                      ProductRelationshipDisputeAuditRepository auditRepository,
                                      DisputeAuditWriter disputeAuditWriter,
                                      ObjectProvider<CurrentActor> currentActorProvider) {
        this.relationshipRepository = relationshipRepository;
        this.eligibilityRepository = eligibilityRepository;
        this.auditRepository = auditRepository;
        this.disputeAuditWriter = disputeAuditWriter;
        this.currentActorProvider = currentActorProvider;
    }

    @Transactional
    public ProductRelationshipResponse createRelationship(CreateRelationshipRequest request) {
        requireAdminForWrite();
        String tenantId = ProductTenantResolver.currentTenantId();
        if (request == null) {
            throw new BusinessException("Request body is required", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String sourceSku = requireSku(request.sourceSku(), "sourceSku");
        String targetSku = requireSku(request.targetSku(), "targetSku");
        if (sourceSku.equals(targetSku)) {
            throw new BusinessException("sourceSku and targetSku must differ",
                    HttpStatus.UNPROCESSABLE_CONTENT, "SELF_RELATIONSHIP_NOT_ALLOWED");
        }
        if (request.relationshipType() == null) {
            throw new BusinessException("relationshipType is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "RELATIONSHIP_TYPE_REQUIRED");
        }
        if (request.effectiveFrom() == null) {
            throw new BusinessException("effectiveFrom is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, REFUSAL_EFFECTIVE_DATE_REQUIRED);
        }
        if (request.effectiveTo() != null && request.effectiveTo().isBefore(request.effectiveFrom())) {
            throw new BusinessException("effectiveTo must be on or after effectiveFrom",
                    HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_EFFECTIVE_DATE_RANGE");
        }

        int version;
        if (request.relationshipVersion() != null) {
            if (request.relationshipVersion() < 1) {
                throw new BusinessException("relationshipVersion must be >= 1",
                        HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_RELATIONSHIP_VERSION");
            }
            if (relationshipRepository.existsVersion(tenantId, sourceSku, targetSku,
                    request.relationshipType(), request.relationshipVersion())) {
                throw new BusinessException(
                        "Relationship version already exists; create a new version instead of mutating an existing version",
                        HttpStatus.CONFLICT, "DUPLICATE_RELATIONSHIP_VERSION");
            }
            version = request.relationshipVersion();
        } else {
            version = relationshipRepository.findMaxVersion(tenantId, sourceSku, targetSku,
                    request.relationshipType()).orElse(0) + 1;
        }

        String actor = resolveActorId();
        ProductRelationship entity = ProductRelationship.builder()
                .tenantId(tenantId)
                .sourceSku(sourceSku)
                .targetSku(targetSku)
                .relationshipType(request.relationshipType())
                .relationshipVersion(version)
                .lifecycleStatus(RelationshipLifecycleStatus.DRAFT)
                .disputeStatus(RelationshipDisputeStatus.ACTIVE)
                .effectiveFrom(request.effectiveFrom())
                .effectiveTo(request.effectiveTo())
                .catalogVersion(normalizeNullable(request.catalogVersion()))
                .quantityMapping(normalizeNullable(request.quantityMapping()))
                .createdAt(Instant.now())
                .createdBy(actor)
                .build();
        return ProductRelationshipResponse.from(relationshipRepository.save(entity));
    }

    @Transactional
    public ProductRelationshipResponse activateRelationship(Long id) {
        requireAdminForWrite();
        String tenantId = ProductTenantResolver.currentTenantId();
        ProductRelationship rel = requireOwned(id, tenantId);
        if (rel.getLifecycleStatus() != RelationshipLifecycleStatus.DRAFT) {
            throw new BusinessException(
                    "Only DRAFT relationships can be activated (current status: " + rel.getLifecycleStatus() + ")",
                    HttpStatus.CONFLICT, "INVALID_LIFECYCLE_TRANSITION");
        }
        rel.setLifecycleStatus(RelationshipLifecycleStatus.ACTIVE);
        rel.setUpdatedAt(Instant.now());
        rel.setUpdatedBy(resolveActorId());
        return ProductRelationshipResponse.from(relationshipRepository.save(rel));
    }

    @Transactional
    public ProductRelationshipResponse retireRelationship(Long id) {
        requireAdminForWrite();
        String tenantId = ProductTenantResolver.currentTenantId();
        ProductRelationship rel = requireOwned(id, tenantId);
        if (rel.getLifecycleStatus() == RelationshipLifecycleStatus.RETIRED) {
            throw new BusinessException("Relationship is already RETIRED",
                    HttpStatus.CONFLICT, "INVALID_LIFECYCLE_TRANSITION");
        }
        rel.setLifecycleStatus(RelationshipLifecycleStatus.RETIRED);
        rel.setUpdatedAt(Instant.now());
        rel.setUpdatedBy(resolveActorId());
        return ProductRelationshipResponse.from(relationshipRepository.save(rel));
    }

    @Transactional
    public ProductEligibilityResponse createEligibility(CreateEligibilityRequest request) {
        requireAdminForWrite();
        String tenantId = ProductTenantResolver.currentTenantId();
        if (request == null) {
            throw new BusinessException("Request body is required", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String sku = requireSku(request.sku(), "sku");
        if (request.lifecycleAction() == null) {
            throw new BusinessException("lifecycleAction is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "LIFECYCLE_ACTION_REQUIRED");
        }
        if (request.eligible() == null) {
            throw new BusinessException("eligible flag is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "ELIGIBLE_FLAG_REQUIRED");
        }
        if (request.effectiveFrom() == null) {
            throw new BusinessException("effectiveFrom is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, REFUSAL_EFFECTIVE_DATE_REQUIRED);
        }
        if (request.effectiveTo() != null && request.effectiveTo().isBefore(request.effectiveFrom())) {
            throw new BusinessException("effectiveTo must be on or after effectiveFrom",
                    HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_EFFECTIVE_DATE_RANGE");
        }

        String actor = resolveActorId();
        ProductEligibility entity = ProductEligibility.builder()
                .tenantId(tenantId)
                .sku(sku)
                .lifecycleAction(request.lifecycleAction())
                .eligible(request.eligible())
                .effectiveFrom(request.effectiveFrom())
                .effectiveTo(request.effectiveTo())
                .refusalReason(normalizeRefusalReason(request.refusalReason()))
                .catalogVersion(normalizeNullable(request.catalogVersion()))
                .createdAt(Instant.now())
                .createdBy(actor)
                .build();
        return ProductEligibilityResponse.from(eligibilityRepository.save(entity));
    }

    @Transactional
    public ProductRelationshipResponse openDispute(Long id, OpenDisputeRequest request) {
        requireCommercialForDispute();
        String tenantId = ProductTenantResolver.currentTenantId();
        if (request == null || request.reason() == null || request.reason().isBlank()) {
            throw new BusinessException("Dispute reason is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "DISPUTE_REASON_REQUIRED");
        }
        ProductRelationship rel = requireOwned(id, tenantId);
        if (rel.getLifecycleStatus() != RelationshipLifecycleStatus.ACTIVE) {
            throw new BusinessException(
                    "Only ACTIVE relationships can be disputed (current lifecycleStatus: " + rel.getLifecycleStatus() + ")",
                    HttpStatus.CONFLICT, "RELATIONSHIP_NOT_ACTIVE");
        }
        if (rel.getDisputeStatus() != RelationshipDisputeStatus.ACTIVE) {
            throw new BusinessException(
                    "Relationship cannot be disputed from disputeStatus " + rel.getDisputeStatus(),
                    HttpStatus.CONFLICT, "RELATIONSHIP_NOT_DISPUTABLE");
        }

        RelationshipDisputeStatus previous = rel.getDisputeStatus();
        String trimmedReason = request.reason().trim();
        String actor = resolveActorId();
        rel.setDisputeStatus(RelationshipDisputeStatus.CONTESTED);
        rel.setDisputeReason(trimmedReason);
        rel.setUpdatedAt(Instant.now());
        rel.setUpdatedBy(actor);
        ProductRelationship saved = relationshipRepository.save(rel);

        disputeAuditWriter.appendInCurrentTransaction(
                saved.getTenantId(),
                saved.getId(),
                saved.getRelationshipVersion(),
                DisputeAuditEventType.DISPUTE_OPENED,
                actor,
                resolveActorRoles(),
                previous,
                RelationshipDisputeStatus.CONTESTED,
                trimmedReason
        );
        return ProductRelationshipResponse.from(saved);
    }

    @Transactional
    public ProductRelationshipResponse resolveDispute(Long id, ResolveDisputeRequest request) {
        if (!isAdmin()) {
            String callerTenant = resolveTenantWithoutThrowing();
            Optional<ProductRelationship> owned = relationshipRepository.findOwned(id, callerTenant);
            if (owned.isPresent()) {
                ProductRelationship target = owned.get();
                disputeAuditWriter.recordRefusedResolution(
                        target.getTenantId(),
                        target.getId(),
                        target.getRelationshipVersion(),
                        resolveActorId(),
                        resolveActorRoles(),
                        target.getDisputeStatus(),
                        request != null ? normalizeNullable(request.resolutionNote()) : null
                );
            }
            throw new BusinessException("Dispute resolution requires Admin role",
                    HttpStatus.FORBIDDEN, ERR_DISPUTE_RESOLVE_FORBIDDEN);
        }

        String tenantId = ProductTenantResolver.currentTenantId();
        if (request == null || request.resolutionNote() == null || request.resolutionNote().isBlank()) {
            throw new BusinessException("Resolution note is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "RESOLUTION_NOTE_REQUIRED");
        }
        ProductRelationship rel = requireOwned(id, tenantId);
        if (rel.getDisputeStatus() != RelationshipDisputeStatus.CONTESTED) {
            throw new BusinessException(
                    "Only CONTESTED relationships can be resolved (current disputeStatus: " + rel.getDisputeStatus() + ")",
                    HttpStatus.CONFLICT, "RELATIONSHIP_NOT_CONTESTED");
        }

        RelationshipDisputeStatus previous = rel.getDisputeStatus();
        String trimmedNote = request.resolutionNote().trim();
        String actor = resolveActorId();
        rel.setDisputeStatus(RelationshipDisputeStatus.RESOLVED);
        rel.setResolutionNote(trimmedNote);
        rel.setUpdatedAt(Instant.now());
        rel.setUpdatedBy(actor);
        ProductRelationship saved = relationshipRepository.save(rel);

        disputeAuditWriter.appendInCurrentTransaction(
                saved.getTenantId(),
                saved.getId(),
                saved.getRelationshipVersion(),
                DisputeAuditEventType.DISPUTE_RESOLVED,
                actor,
                resolveActorRoles(),
                previous,
                RelationshipDisputeStatus.RESOLVED,
                trimmedNote
        );
        return ProductRelationshipResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<ProductRelationshipResponse> listRelationships(String sourceSku,
                                                               ProductRelationshipType relationshipType) {
        String tenantId = ProductTenantResolver.currentTenantId();
        return relationshipRepository.findByTenantFiltered(tenantId, normalizeNullable(sourceSku), relationshipType)
                .stream()
                .map(ProductRelationshipResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<DisputeAuditResponse> getDisputeAudit(Long id) {
        String tenantId = ProductTenantResolver.currentTenantId();
        requireOwned(id, tenantId);
        return auditRepository.findAuditTrail(id, tenantId).stream()
                .map(DisputeAuditResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ProductEligibilityResponse> listEligibility(String sku, LifecycleAction lifecycleAction) {
        String tenantId = ProductTenantResolver.currentTenantId();
        return eligibilityRepository.findByTenantFiltered(tenantId, normalizeNullable(sku), lifecycleAction)
                .stream()
                .map(ProductEligibilityResponse::from)
                .toList();
    }

    /**
     * Read-only internal evaluation of whether a product relationship transition is permitted on
     * {@code effectiveDate}. Never mutates state and never returns any price, amount, or currency field.
     */
    @Transactional(readOnly = true)
    public AllowedTransitionResponse evaluateAllowedTransition(AllowedTransitionRequest request) {
        if (request == null || request.effectiveDate() == null) {
            return denied(null, null, AllowedTransitionResponse.HOLD_NONE,
                    REFUSAL_EFFECTIVE_DATE_REQUIRED, null, null);
        }
        String sourceSku = normalizeNullable(request.sourceSku());
        String targetSku = normalizeNullable(request.targetSku());
        if (sourceSku == null || targetSku == null || request.relationshipType() == null) {
            return denied(null, null, AllowedTransitionResponse.HOLD_NONE,
                    REFUSAL_RELATIONSHIP_NOT_FOUND, null, null);
        }

        String callerTenant = ProductTenantResolver.currentTenantId();
        String tenantId = callerTenant != null ? callerTenant : normalizeNullable(request.tenantId());
        LocalDate effectiveDate = request.effectiveDate();

        List<ProductRelationship> versions = relationshipRepository.findVersions(
                tenantId, sourceSku, targetSku, request.relationshipType());

        ProductRelationship resolved;
        if (request.pinnedVersion() != null) {
            Optional<ProductRelationship> pinned = versions.stream()
                    .filter(r -> request.pinnedVersion().equals(r.getRelationshipVersion()))
                    .findFirst();
            if (pinned.isEmpty()) {
                return denied(null, null, AllowedTransitionResponse.HOLD_NONE,
                        REFUSAL_RELATIONSHIP_VERSION_NOT_FOUND, null, null);
            }
            resolved = pinned.get();
            if (resolved.getLifecycleStatus() == RelationshipLifecycleStatus.RETIRED) {
                return denied(resolved.getRelationshipVersion(), resolved.getDisputeStatus(),
                        holdStateOf(resolved.getDisputeStatus()), REFUSAL_RELATIONSHIP_RETIRED,
                        resolved.getQuantityMapping(), resolved.getCatalogVersion());
            }
            if (resolved.getLifecycleStatus() != RelationshipLifecycleStatus.ACTIVE) {
                return denied(resolved.getRelationshipVersion(), resolved.getDisputeStatus(),
                        holdStateOf(resolved.getDisputeStatus()), REFUSAL_RELATIONSHIP_NOT_ACTIVE,
                        resolved.getQuantityMapping(), resolved.getCatalogVersion());
            }
            if (!isEffectiveOn(resolved.getEffectiveFrom(), resolved.getEffectiveTo(), effectiveDate)) {
                return denied(resolved.getRelationshipVersion(), resolved.getDisputeStatus(),
                        holdStateOf(resolved.getDisputeStatus()), REFUSAL_RELATIONSHIP_NOT_EFFECTIVE,
                        resolved.getQuantityMapping(), resolved.getCatalogVersion());
            }
        } else {
            if (versions.isEmpty()) {
                return denied(null, null, AllowedTransitionResponse.HOLD_NONE,
                        REFUSAL_RELATIONSHIP_NOT_FOUND, null, null);
            }
            Optional<ProductRelationship> activeEffective = versions.stream()
                    .filter(r -> r.getLifecycleStatus() == RelationshipLifecycleStatus.ACTIVE)
                    .filter(r -> isEffectiveOn(r.getEffectiveFrom(), r.getEffectiveTo(), effectiveDate))
                    .findFirst();
            if (activeEffective.isEmpty()) {
                Optional<ProductRelationship> retired = versions.stream()
                        .filter(r -> r.getLifecycleStatus() == RelationshipLifecycleStatus.RETIRED)
                        .findFirst();
                if (retired.isPresent()) {
                    ProductRelationship r = retired.get();
                    return denied(r.getRelationshipVersion(), r.getDisputeStatus(),
                            holdStateOf(r.getDisputeStatus()), REFUSAL_RELATIONSHIP_RETIRED,
                            r.getQuantityMapping(), r.getCatalogVersion());
                }
                Optional<ProductRelationship> activeOtherDates = versions.stream()
                        .filter(r -> r.getLifecycleStatus() == RelationshipLifecycleStatus.ACTIVE)
                        .findFirst();
                if (activeOtherDates.isPresent()) {
                    ProductRelationship r = activeOtherDates.get();
                    return denied(r.getRelationshipVersion(), r.getDisputeStatus(),
                            holdStateOf(r.getDisputeStatus()), REFUSAL_RELATIONSHIP_NOT_EFFECTIVE,
                            r.getQuantityMapping(), r.getCatalogVersion());
                }
                ProductRelationship latest = versions.getFirst();
                return denied(latest.getRelationshipVersion(), latest.getDisputeStatus(),
                        holdStateOf(latest.getDisputeStatus()), REFUSAL_RELATIONSHIP_NOT_FOUND,
                        latest.getQuantityMapping(), latest.getCatalogVersion());
            }
            resolved = activeEffective.get();
        }

        // Check lifecycle eligibility rule on source SKU when lifecycleAction is provided
        if (request.lifecycleAction() != null) {
            List<ProductEligibility> rules = eligibilityRepository.findEffectiveRules(
                    tenantId, sourceSku, request.lifecycleAction(), effectiveDate);
            if (!rules.isEmpty() && !rules.getFirst().isEligible()) {
                String refusal = normalizeRefusalReason(rules.getFirst().getRefusalReason());
                return denied(
                        resolved.getRelationshipVersion(),
                        resolved.getDisputeStatus(),
                        holdStateOf(resolved.getDisputeStatus()),
                        refusal != null ? refusal : REFUSAL_ELIGIBILITY_DENIED,
                        resolved.getQuantityMapping(),
                        resolved.getCatalogVersion()
                );
            }
        }

        // Contested mapping places a whole-document MAPPING_HOLD with applyAllowed=false
        if (resolved.getDisputeStatus() == RelationshipDisputeStatus.CONTESTED) {
            return new AllowedTransitionResponse(
                    false,
                    resolved.getRelationshipVersion(),
                    RelationshipDisputeStatus.CONTESTED,
                    AllowedTransitionResponse.HOLD_MAPPING,
                    false,
                    REFUSAL_MAPPING_CONTESTED,
                    resolved.getQuantityMapping(),
                    resolved.getCatalogVersion()
            );
        }

        return new AllowedTransitionResponse(
                true,
                resolved.getRelationshipVersion(),
                resolved.getDisputeStatus(),
                AllowedTransitionResponse.HOLD_NONE,
                true,
                null,
                resolved.getQuantityMapping(),
                resolved.getCatalogVersion()
        );
    }

    private ProductRelationship requireOwned(Long id, String tenantId) {
        return relationshipRepository.findOwned(id, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductRelationship", id));
    }

    private void requireAdminForWrite() {
        if (!isAdmin()) {
            throw new BusinessException("Catalog relationship writes require Admin role",
                    HttpStatus.FORBIDDEN, ERR_MAPPING_WRITE_FORBIDDEN);
        }
    }

    private void requireCommercialForDispute() {
        Optional<Caller> caller = SecurityUtils.getCurrentCaller();
        boolean permitted = caller.isPresent()
                && caller.get().authorities().stream().anyMatch(COMMERCIAL_AUTHORITIES::contains);
        if (!permitted) {
            throw new BusinessException("Opening a relationship dispute requires a commercial role",
                    HttpStatus.FORBIDDEN, ERR_DISPUTE_OPEN_FORBIDDEN);
        }
    }

    private boolean isAdmin() {
        return SecurityUtils.getCurrentCaller()
                .map(caller -> caller.authorities().contains(ADMIN_AUTHORITY))
                .orElse(false);
    }

    private String resolveActorId() {
        return SecurityUtils.getCurrentCaller()
                .map(Caller::actorId)
                .orElseGet(() -> {
                    CurrentActor currentActor = currentActorProvider != null ? currentActorProvider.getIfAvailable() : null;
                    return currentActor != null ? currentActor.self() : Caller.SERVICE_PREFIX + "product-service";
                });
    }

    private String resolveActorRoles() {
        return SecurityUtils.getCurrentCaller()
                .map(caller -> caller.authorities().stream().sorted().collect(Collectors.joining(",")))
                .orElse("");
    }

    private String resolveTenantWithoutThrowing() {
        return SecurityUtils.getCurrentUser()
                .map(UserContext::getTenantId)
                .filter(t -> t != null && !t.isBlank())
                .map(String::strip)
                .orElse(null);
    }

    private static boolean isEffectiveOn(LocalDate from, LocalDate to, LocalDate targetDate) {
        return !targetDate.isBefore(from) && (to == null || !targetDate.isAfter(to));
    }

    private static String holdStateOf(RelationshipDisputeStatus disputeStatus) {
        return disputeStatus == RelationshipDisputeStatus.CONTESTED
                ? AllowedTransitionResponse.HOLD_MAPPING
                : AllowedTransitionResponse.HOLD_NONE;
    }

    private static AllowedTransitionResponse denied(Integer relationshipVersion,
                                                    RelationshipDisputeStatus disputeStatus,
                                                    String holdState,
                                                    String refusalReason,
                                                    String quantityMapping,
                                                    String catalogVersion) {
        return new AllowedTransitionResponse(
                false,
                relationshipVersion,
                disputeStatus,
                holdState,
                false,
                refusalReason,
                quantityMapping,
                catalogVersion
        );
    }

    private static String requireSku(String sku, String fieldName) {
        if (sku == null || sku.isBlank()) {
            throw new BusinessException(fieldName + " is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "SKU_REQUIRED");
        }
        return sku.trim();
    }

    private static String normalizeNullable(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static String normalizeRefusalReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        return reason.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]+", "_");
    }
}
