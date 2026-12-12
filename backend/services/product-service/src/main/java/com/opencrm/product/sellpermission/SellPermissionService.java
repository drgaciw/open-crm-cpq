package com.opencrm.product.sellpermission;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.catalog.Product;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductService;
import com.opencrm.product.catalog.ProductStatus;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.product.eligibility.EligibilityVerdict;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.CandidateEligibilityResult;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityResponse;
import com.opencrm.product.eligibility.ScopedEligibilityService;
import com.opencrm.product.sellpermission.SellPermissionDtos.AdminSellPermissionPreviewDto;
import com.opencrm.product.sellpermission.SellPermissionDtos.RetireProductCommand;
import com.opencrm.product.sellpermission.SellPermissionDtos.RetirementRecordDto;
import com.opencrm.product.sellpermission.SellPermissionDtos.SellPermissionCheckRequest;
import com.opencrm.product.sellpermission.SellPermissionDtos.SellPermissionDecisionDto;
import com.opencrm.product.sellpermission.SellPermissionDtos.UpsertSellPermissionRequest;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * DRG-418 (A1.1..A1.3): Evaluates dated commercial sell permissions independently from product lifecycle state
 * ({@code DRAFT -> ACTIVE -> DEPRECATED -> RETIRED}), validates successor suggestions via {@link ScopedEligibilityService},
 * and persists append-only retirement audit records on dedicated retirement.
 */
@Service
public class SellPermissionService {

    public static final String ERR_SKU_NOT_AVAILABLE_FOR_NEW_BUSINESS = "ERR_SKU_NOT_AVAILABLE_FOR_NEW_BUSINESS";
    public static final String ERR_SKU_ACTION_NOT_PERMITTED = "ERR_SKU_ACTION_NOT_PERMITTED";
    public static final String ERR_INCUMBENT_ENTITLEMENT_REQUIRED = "ERR_INCUMBENT_ENTITLEMENT_REQUIRED";
    public static final String ERR_SKU_RETIRED_OR_UNAVAILABLE = "ERR_SKU_RETIRED_OR_UNAVAILABLE";
    public static final String ERR_RETIREMENT_METADATA_REQUIRED = "ERR_RETIREMENT_METADATA_REQUIRED";

    private final ProductRepository productRepository;
    private final ProductSellPermissionRepository permissionRepository;
    private final ProductRetirementRecordRepository retirementRepository;
    private final ScopedEligibilityService eligibilityService;
    private final ProductService productService;
    private final Clock clock;

    @Autowired
    public SellPermissionService(
            ProductRepository productRepository,
            ProductSellPermissionRepository permissionRepository,
            ProductRetirementRecordRepository retirementRepository,
            ScopedEligibilityService eligibilityService,
            ProductService productService) {
        this(productRepository, permissionRepository, retirementRepository, eligibilityService, productService, Clock.systemUTC());
    }

    SellPermissionService(
            ProductRepository productRepository,
            ProductSellPermissionRepository permissionRepository,
            ProductRetirementRecordRepository retirementRepository,
            ScopedEligibilityService eligibilityService,
            ProductService productService,
            Clock clock) {
        this.productRepository = productRepository;
        this.permissionRepository = permissionRepository;
        this.retirementRepository = retirementRepository;
        this.eligibilityService = eligibilityService;
        this.productService = productService;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional
    public AdminSellPermissionPreviewDto upsertPermission(Long productId, UpsertSellPermissionRequest request) {
        if (request == null) {
            throw new BusinessException("Sell permission payload is required", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        if (request.newSalesEffectiveFrom() != null && request.newSalesCutoffDate() != null
                && request.newSalesCutoffDate().isBefore(request.newSalesEffectiveFrom())) {
            throw new BusinessException(
                    "newSalesCutoffDate must be on or after newSalesEffectiveFrom",
                    HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_SELL_WINDOW");
        }
        Product product = ProductTenantResolver.requireOwned(productRepository, productId, "Product");
        String tenantId = requireTenant(product.getTenantId());
        if (request.successorProductId() != null) {
            if (Objects.equals(request.successorProductId(), productId)) {
                throw new BusinessException("Product cannot be its own successor",
                        HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_SUCCESSOR");
            }
            ProductTenantResolver.requireOwned(productRepository, request.successorProductId(), "SuccessorProduct");
        }

        ProductSellPermission entity = permissionRepository
                .findByTenantIdAndProductIdAndDeletedFalse(tenantId, productId)
                .orElseGet(() -> ProductSellPermission.builder()
                        .tenantId(tenantId)
                        .productId(productId)
                        .build());
        entity.setSuccessorProductId(request.successorProductId());
        entity.setNewSalesAllowed(request.newSalesAllowed());
        entity.setNewSalesEffectiveFrom(request.newSalesEffectiveFrom());
        entity.setNewSalesCutoffDate(request.newSalesCutoffDate());
        entity.setNewSalesExceptionIntent(normalizeBlank(request.newSalesExceptionIntent()));
        entity.setRenewalsAllowed(request.renewalsAllowed());
        entity.setRenewalsCutoffDate(request.renewalsCutoffDate());
        entity.setCoTermsAllowed(request.coTermsAllowed());
        entity.setCoTermsCutoffDate(request.coTermsCutoffDate());
        entity.setExpansionAllowed(request.expansionAllowed());
        entity.setExpansionCutoffDate(request.expansionCutoffDate());
        entity.setSupportAllowed(request.supportAllowed());
        entity.setSupportCutoffDate(request.supportCutoffDate());
        entity.setRequireIncumbentEntitlement(request.requireIncumbentEntitlement());
        entity.setUpdatedBy(currentActorId());
        if (entity.getCreatedBy() == null) {
            entity.setCreatedBy(currentActorId());
        }
        ProductSellPermission saved = permissionRepository.save(entity);
        return toAdminPreview(product, saved);
    }

    @Transactional(readOnly = true)
    public AdminSellPermissionPreviewDto adminPreview(Long productId) {
        Product product = ProductTenantResolver.requireOwned(productRepository, productId, "Product");
        String tenantId = requireTenant(product.getTenantId());
        ProductSellPermission permission = permissionRepository
                .findByTenantIdAndProductIdAndDeletedFalse(tenantId, productId)
                .orElse(null);
        return toAdminPreview(product, permission);
    }

    /**
     * A1.1: Returns true iff a product is visible in standard prospect search on {@code asOf}.
     * Renewal-only / new-sales-disabled / expired-sales-window / non-ACTIVE products are hidden from prospect search.
     */
    public boolean isVisibleInProspectSearch(Product product, ProductSellPermission permission, LocalDate asOf) {
        if (product == null || product.getStatus() != ProductStatus.ACTIVE) {
            return false;
        }
        LocalDate effectiveDate = asOf != null ? asOf : LocalDate.now(clock);
        if (permission == null) {
            return true;
        }
        return isWithinWindow(permission.isNewSalesAllowed(), permission.getNewSalesEffectiveFrom(),
                permission.getNewSalesCutoffDate(), effectiveDate);
    }

    /**
     * Evaluates a direct commercial action against lifecycle state + dated sell permissions (A1.1 & A1.2).
     */
    @Transactional(readOnly = true)
    public SellPermissionDecisionDto evaluateAction(SellPermissionCheckRequest request) {
        if (request == null || request.productId() == null || request.action() == null) {
            throw new BusinessException("productId and action are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        Product product = ProductTenantResolver.requireOwned(productRepository, request.productId(), "Product");
        String tenantId = requireTenant(product.getTenantId());
        LocalDate asOf = request.asOf() != null ? request.asOf() : LocalDate.now(clock);
        ProductSellPermission perm = permissionRepository
                .findByTenantIdAndProductIdAndDeletedFalse(tenantId, product.getId())
                .orElse(null);
        LocalDate supportThrough = perm == null ? null : perm.getSupportCutoffDate();

        if (product.getStatus() == ProductStatus.DRAFT) {
            return denied(product, request.action(), ERR_SKU_RETIRED_OR_UNAVAILABLE,
                    "Draft product is not commercially available", null, null, supportThrough);
        }

        if (product.getStatus() == ProductStatus.RETIRED && request.action() != CommercialAction.SUPPORT) {
            Product eligibleSuccessor = resolveEligibleSuccessor(tenantId, perm, request, asOf);
            return denied(product, request.action(), ERR_SKU_RETIRED_OR_UNAVAILABLE,
                    "Product is retired and cannot be transacted",
                    eligibleSuccessor == null ? null : eligibleSuccessor.getId(),
                    eligibleSuccessor == null ? null : eligibleSuccessor.getSku(),
                    supportThrough);
        }

        return switch (request.action()) {
            case NEW_SALES -> evaluateNewSales(tenantId, product, perm, request, asOf, supportThrough);
            case RENEWAL -> evaluateIncumbentAction(product, perm, request, CommercialAction.RENEWAL,
                    perm == null || perm.isRenewalsAllowed(),
                    perm == null ? null : perm.getRenewalsCutoffDate(), asOf, supportThrough);
            case CO_TERM -> evaluateIncumbentAction(product, perm, request, CommercialAction.CO_TERM,
                    perm == null || perm.isCoTermsAllowed(),
                    perm == null ? null : perm.getCoTermsCutoffDate(), asOf, supportThrough);
            case EXPANSION -> evaluateIncumbentAction(product, perm, request, CommercialAction.EXPANSION,
                    perm == null || perm.isExpansionAllowed(),
                    perm == null ? null : perm.getExpansionCutoffDate(), asOf, supportThrough);
            case SUPPORT -> evaluateSupport(product, perm, asOf, supportThrough);
        };
    }

    /**
     * A1.3: Dedicated retirement command delegating lifecycle transition to {@link ProductService#retire(Long)}
     * and persisting exactly one immutable {@link ProductRetirementRecord}.
     */
    @Transactional
    public RetirementRecordDto retireProduct(Long productId, RetireProductCommand command) {
        if (command == null || command.effectiveDate() == null
                || command.reason() == null || command.reason().isBlank()) {
            throw new BusinessException("Retirement effectiveDate and non-blank reason are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, ERR_RETIREMENT_METADATA_REQUIRED);
        }
        String actorId = normalizeBlank(command.actorId());
        if (actorId == null) {
            actorId = currentActorId();
        }
        Product product = ProductTenantResolver.requireOwned(productRepository, productId, "Product");
        String tenantId = requireTenant(product.getTenantId());
        if (retirementRepository.findByTenantIdAndProductId(tenantId, productId).isPresent()) {
            throw new BusinessException("Product retirement record already exists",
                    HttpStatus.CONFLICT, "ALREADY_RETIRED");
        }

        productService.retire(productId, command.reason().trim());

        ProductRetirementRecord record = ProductRetirementRecord.builder()
                .tenantId(tenantId)
                .productId(product.getId())
                .sku(product.getSku())
                .actorId(actorId)
                .effectiveDate(command.effectiveDate())
                .reason(command.reason().trim())
                .recordedAt(clock.instant())
                .build();
        return RetirementRecordDto.from(retirementRepository.save(record));
    }

    @Transactional(readOnly = true)
    public RetirementRecordDto getRetirementRecord(Long productId) {
        Product product = ProductTenantResolver.requireOwned(productRepository, productId, "Product");
        String tenantId = requireTenant(product.getTenantId());
        return retirementRepository.findByTenantIdAndProductId(tenantId, productId)
                .map(RetirementRecordDto::from)
                .orElseThrow(() -> new ResourceNotFoundException("ProductRetirementRecord", productId));
    }

    private SellPermissionDecisionDto evaluateNewSales(
            String tenantId,
            Product product,
            ProductSellPermission perm,
            SellPermissionCheckRequest request,
            LocalDate asOf,
            LocalDate supportThrough) {
        boolean exceptionAllowed = perm != null
                && perm.getNewSalesExceptionIntent() != null
                && request.exceptionIntent() != null
                && perm.getNewSalesExceptionIntent().equalsIgnoreCase(request.exceptionIntent().trim());

        boolean windowOpen = product.getStatus() == ProductStatus.ACTIVE
                && (perm == null || isWithinWindow(
                        perm.isNewSalesAllowed(), perm.getNewSalesEffectiveFrom(), perm.getNewSalesCutoffDate(), asOf));

        if (windowOpen || (product.getStatus() != ProductStatus.RETIRED && exceptionAllowed)) {
            return permitted(product, CommercialAction.NEW_SALES, supportThrough);
        }

        Product eligibleSuccessor = resolveEligibleSuccessor(tenantId, perm, request, asOf);
        return denied(product, CommercialAction.NEW_SALES, ERR_SKU_NOT_AVAILABLE_FOR_NEW_BUSINESS,
                "SKU " + product.getSku() + " is not available for new business on " + asOf,
                eligibleSuccessor == null ? null : eligibleSuccessor.getId(),
                eligibleSuccessor == null ? null : eligibleSuccessor.getSku(),
                supportThrough);
    }

    private SellPermissionDecisionDto evaluateIncumbentAction(
            Product product,
            ProductSellPermission perm,
            SellPermissionCheckRequest request,
            CommercialAction action,
            boolean actionAllowed,
            LocalDate cutoffDate,
            LocalDate asOf,
            LocalDate supportThrough) {
        if (!actionAllowed || (cutoffDate != null && asOf.isAfter(cutoffDate))) {
            return denied(product, action, ERR_SKU_ACTION_NOT_PERMITTED,
                    action.name() + " is not permitted for SKU " + product.getSku() + " on " + asOf,
                    null, null, supportThrough);
        }
        boolean requiresIncumbent = perm != null && perm.isRequireIncumbentEntitlement();
        if (requiresIncumbent) {
            if (!request.incumbentEntitled()) {
                return denied(product, action, ERR_INCUMBENT_ENTITLEMENT_REQUIRED,
                        action.name() + " requires an active incumbent entitlement for SKU " + product.getSku(),
                        null, null, supportThrough);
            }
            if (request.incumbentEntitlementEndDate() != null && asOf.isAfter(request.incumbentEntitlementEndDate())) {
                return denied(product, action, ERR_INCUMBENT_ENTITLEMENT_REQUIRED,
                        "Incumbent entitlement expired before " + asOf,
                        null, null, supportThrough);
            }
        }
        return permitted(product, action, supportThrough);
    }

    private SellPermissionDecisionDto evaluateSupport(
            Product product,
            ProductSellPermission perm,
            LocalDate asOf,
            LocalDate supportThrough) {
        boolean allowed = perm == null || isWithinWindow(perm.isSupportAllowed(), null, perm.getSupportCutoffDate(), asOf);
        if (allowed) {
            return permitted(product, CommercialAction.SUPPORT, supportThrough);
        }
        return denied(product, CommercialAction.SUPPORT, ERR_SKU_ACTION_NOT_PERMITTED,
                "Support is no longer permitted for SKU " + product.getSku() + " on " + asOf,
                null, null, supportThrough);
    }

    /**
     * A1.1: Suggest a configured successor ONLY when the successor belongs to the same tenant AND passes
     * DRG-422 {@link ScopedEligibilityService} evaluation with {@link EligibilityVerdict#ELIGIBLE}.
     */
    private Product resolveEligibleSuccessor(
            String tenantId,
            ProductSellPermission perm,
            SellPermissionCheckRequest request,
            LocalDate asOf) {
        if (perm == null || perm.getSuccessorProductId() == null) {
            return null;
        }
        Optional<Product> successorOpt = productRepository.findByIdAndDeletedFalse(perm.getSuccessorProductId())
                .filter(p -> Objects.equals(p.getTenantId(), tenantId));
        if (successorOpt.isEmpty()) {
            return null;
        }
        Product successor = successorOpt.get();
        EvaluateEligibilityResponse eval = eligibilityService.evaluate(new EvaluateEligibilityRequest(
                List.of(successor.getId()),
                request.accountId(),
                request.segment(),
                request.region(),
                request.sellingChannel(),
                "NEW_BUSINESS",
                request.releaseVersion(),
                asOf,
                tenantId));
        if (eval == null || eval.results() == null) {
            return null;
        }
        boolean eligible = eval.results().stream()
                .filter(r -> Objects.equals(r.productId(), successor.getId()))
                .map(CandidateEligibilityResult::verdict)
                .anyMatch(v -> v == EligibilityVerdict.ELIGIBLE);
        return eligible ? successor : null;
    }

    private AdminSellPermissionPreviewDto toAdminPreview(Product product, ProductSellPermission perm) {
        String tenantId = requireTenant(product.getTenantId());
        RetirementRecordDto retirementDto = retirementRepository
                .findByTenantIdAndProductId(tenantId, product.getId())
                .map(RetirementRecordDto::from)
                .orElse(null);

        Long successorId = perm == null ? null : perm.getSuccessorProductId();
        String successorSku = null;
        if (successorId != null) {
            successorSku = productRepository.findByIdAndDeletedFalse(successorId)
                    .filter(p -> Objects.equals(p.getTenantId(), tenantId))
                    .map(Product::getSku)
                    .orElse(null);
        }

        return new AdminSellPermissionPreviewDto(
                product.getId(),
                product.getSku(),
                product.getStatus(),
                successorId,
                successorSku,
                perm == null || perm.isNewSalesAllowed(),
                perm == null ? null : perm.getNewSalesEffectiveFrom(),
                perm == null ? null : perm.getNewSalesCutoffDate(),
                perm == null ? null : perm.getNewSalesExceptionIntent(),
                perm == null || perm.isRenewalsAllowed(),
                perm == null ? null : perm.getRenewalsCutoffDate(),
                perm == null || perm.isCoTermsAllowed(),
                perm == null ? null : perm.getCoTermsCutoffDate(),
                perm == null || perm.isExpansionAllowed(),
                perm == null ? null : perm.getExpansionCutoffDate(),
                perm == null || perm.isSupportAllowed(),
                perm == null ? null : perm.getSupportCutoffDate(),
                perm != null && perm.isRequireIncumbentEntitlement(),
                retirementDto);
    }

    private static boolean isWithinWindow(boolean allowed, LocalDate from, LocalDate cutoff, LocalDate asOf) {
        if (!allowed) {
            return false;
        }
        if (from != null && asOf.isBefore(from)) {
            return false;
        }
        return cutoff == null || !asOf.isAfter(cutoff);
    }

    private static SellPermissionDecisionDto permitted(Product product, CommercialAction action, LocalDate supportThrough) {
        return new SellPermissionDecisionDto(
                product.getId(), product.getSku(), product.getStatus(), action,
                true, null, "Permitted", null, null, supportThrough);
    }

    private static SellPermissionDecisionDto denied(
            Product product,
            CommercialAction action,
            String errorCode,
            String message,
            Long successorId,
            String successorSku,
            LocalDate supportThrough) {
        return new SellPermissionDecisionDto(
                product.getId(), product.getSku(), product.getStatus(), action,
                false, errorCode, message, successorId, successorSku, supportThrough);
    }

    private static String requireTenant(String productTenantId) {
        String callerTenant = ProductTenantResolver.currentTenantId();
        String resolved = callerTenant != null ? callerTenant : productTenantId;
        if (resolved == null || resolved.isBlank()) {
            throw new BusinessException("Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return resolved.strip();
    }

    private static String currentActorId() {
        return SecurityUtils.getCurrentCaller()
                .map(Caller::actorId)
                .filter(id -> !id.isBlank())
                .orElse("service:product-service");
    }

    private static String normalizeBlank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
