package com.opencrm.contract.maintenance;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractLine;
import com.opencrm.contract.domain.documents.ContractLineStatus;
import com.opencrm.contract.domain.documents.LicenseModel;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.ContractLineDto;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.RegisterLicensedLineRequest;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.RenewalEligibilityRequest;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.RenewalEligibilityResponse;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.RenewalLineAction;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.opencrm.contract.repository.documents.ContractLineRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * DRG-556 / DEC-018 perpetual licence + maintenance linkage and RN5 renew-maintenance guard.
 *
 * <p>Scope boundary (Adopted A7 / OQ-556-9): linkage and renewal eligibility ONLY. Performs zero
 * maintenance price calculation, zero 20% seeding, and does not touch {@code DRG-571} or
 * {@code perpetual-maintenance.drl}. Catalog {@code MAINTENANCE_FOR} is explicitly not a gate
 * (Adopted A3 / OQ-556-4).</p>
 */
@Service
public class PerpetualMaintenanceLinkageService {

    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String CONTRACT_NOT_FOUND = "CONTRACT_NOT_FOUND";
    public static final String CONTRACT_LINE_NOT_FOUND = "CONTRACT_LINE_NOT_FOUND";
    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    public static final String PERMANENT_FLAG_MISMATCH = "PERMANENT_FLAG_MISMATCH";
    public static final String MAINTENANCE_LINK_REQUIRED = "MAINTENANCE_LINK_REQUIRED";
    public static final String UNEXPECTED_PERPETUAL_LINK = "UNEXPECTED_PERPETUAL_LINK";
    public static final String INVALID_PERPETUAL_LINK = "INVALID_PERPETUAL_LINK";
    public static final String MAINTENANCE_QUANTITY_MISMATCH = "MAINTENANCE_QUANTITY_MISMATCH";
    public static final String PERPETUAL_LINE_NOT_RENEWABLE = "PERPETUAL_LINE_NOT_RENEWABLE";
    public static final String VERSION_DATE_NOT_COMMERCIAL_RENEWAL = "VERSION_DATE_NOT_COMMERCIAL_RENEWAL";

    private final ContractHeaderRepository contractHeaderRepository;
    private final ContractLineRepository contractLineRepository;

    public PerpetualMaintenanceLinkageService(
            ContractHeaderRepository contractHeaderRepository,
            ContractLineRepository contractLineRepository) {
        this.contractHeaderRepository = contractHeaderRepository;
        this.contractLineRepository = contractLineRepository;
    }

    @Transactional(readOnly = true)
    public List<ContractLineDto> listLines(UUID tenantId, UUID contractId) {
        UUID verifiedTenant = requireTenant(tenantId);
        requireContract(verifiedTenant, contractId);
        return contractLineRepository.findByTenantIdAndContractId(verifiedTenant, contractId).stream()
                .sorted(Comparator.comparing((ContractLine contractLine) -> contractLine.getLineNo()))
                .map(PerpetualMaintenanceLinkageService::toDto)
                .toList();
    }

    @Transactional
    public ContractLineDto registerLine(
            UUID tenantId,
            String actorId,
            UUID contractId,
            RegisterLicensedLineRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        String verifiedActor = requireActor(actorId);
        if (request == null) {
            throw new BusinessException("Request body is required", HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        if (request.licenseModel() == null) {
            throw new BusinessException("licenseModel is required", HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        if (request.quantity() == null || request.quantity().compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException("quantity must be non-negative", HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        if (request.effectiveFrom() == null
                || (request.effectiveTo() != null && request.effectiveTo().isBefore(request.effectiveFrom()))) {
            throw new BusinessException("effectiveTo must not be before effectiveFrom",
                    HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }

        ContractHeader contract = requireContract(verifiedTenant, contractId);

        boolean derivedPermanent = request.licenseModel().isPermanentDefault();
        if (request.isPermanent() != null && request.isPermanent().booleanValue() != derivedPermanent) {
            throw new BusinessException(
                    "isPermanent must be " + derivedPermanent + " for licenseModel " + request.licenseModel(),
                    HttpStatus.BAD_REQUEST,
                    PERMANENT_FLAG_MISMATCH);
        }

        if (request.licenseModel() == LicenseModel.MAINTENANCE) {
            if (request.relatedPerpetualLineId() == null) {
                throw new BusinessException(
                        "relatedPerpetualLineId is required when licenseModel is MAINTENANCE",
                        HttpStatus.BAD_REQUEST,
                        MAINTENANCE_LINK_REQUIRED);
            }
            validateActivePerpetualParent(
                    verifiedTenant, contract.getId(), request.relatedPerpetualLineId(), request.quantity());
        } else if (request.relatedPerpetualLineId() != null) {
            throw new BusinessException(
                    "relatedPerpetualLineId is only permitted when licenseModel is MAINTENANCE",
                    HttpStatus.BAD_REQUEST,
                    UNEXPECTED_PERPETUAL_LINK);
        }

        ContractLine entity = ContractLine.builder()
                .id(UUID.randomUUID())
                .tenantId(contract.getTenantId())
                .contractId(contract.getId())
                .lineNo(request.lineNo())
                .acceptedLineUuid(request.acceptedLineUuid().trim())
                .quoteId(trimToNull(request.quoteId()))
                .productExternalId(request.productExternalId().trim())
                .productName(trimToNull(request.productName()))
                .quantity(request.quantity())
                .status(request.status() == null ? ContractLineStatus.ACTIVE : request.status())
                .effectiveFrom(request.effectiveFrom())
                .effectiveTo(request.effectiveTo())
                .chargeType(request.chargeType())
                .licenseModel(request.licenseModel())
                .permanent(derivedPermanent)
                .relatedPerpetualLineId(request.relatedPerpetualLineId())
                .createdBy(verifiedActor)
                .build();

        return toDto(contractLineRepository.saveAndFlush(entity));
    }

    @Transactional(readOnly = true)
    public RenewalEligibilityResponse evaluateRenewalEligibility(
            UUID tenantId,
            UUID contractId,
            RenewalEligibilityRequest request) {
        UUID verifiedTenant = requireTenant(tenantId);
        if (request == null || request.contractLineId() == null || request.action() == null) {
            throw new BusinessException("contractLineId and action are required",
                    HttpStatus.BAD_REQUEST, VALIDATION_ERROR);
        }
        requireContract(verifiedTenant, contractId);

        ContractLine line = contractLineRepository.findByTenantIdAndId(verifiedTenant, request.contractLineId())
                .filter(row -> contractId.equals(row.getContractId()))
                .orElseThrow(() -> new BusinessException(
                        "Contract line not found: " + request.contractLineId(),
                        HttpStatus.NOT_FOUND,
                        CONTRACT_LINE_NOT_FOUND));

        RenewalLineAction action = request.action();
        if (action == RenewalLineAction.VERSION_DATE_REFRESH) {
            return new RenewalEligibilityResponse(
                    contractId,
                    line.getId(),
                    line.getLicenseModel(),
                    line.isPermanent(),
                    action,
                    null,
                    false,
                    VERSION_DATE_NOT_COMMERCIAL_RENEWAL,
                    "Version-date refresh is excluded from commercial renewal; fulfilment regenerate stays in DRG-558",
                    line.getRelatedPerpetualLineId(),
                    Boolean.FALSE,
                    List.of());
        }

        if (line.isPermanent() || line.getLicenseModel() == LicenseModel.PERPETUAL) {
            if (action == RenewalLineAction.RENEW || action == RenewalLineAction.REMOVE) {
                throw new BusinessException(
                        "Permanent perpetual licence line cannot be commercially renewed or removed (RN5)",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        PERPETUAL_LINE_NOT_RENEWABLE);
            }
            List<UUID> activeMaintenanceIds = contractLineRepository
                    .findByTenantIdAndRelatedPerpetualLineId(verifiedTenant, line.getId()).stream()
                    .filter(m -> contractId.equals(m.getContractId())
                            && m.getLicenseModel() == LicenseModel.MAINTENANCE
                            && isActiveOrPending(m.getStatus()))
                    .sorted(Comparator.comparing((ContractLine contractLine) -> contractLine.getLineNo()))
                    .map(contractLine -> contractLine.getId())
                    .toList();
            return new RenewalEligibilityResponse(
                    contractId,
                    line.getId(),
                    line.getLicenseModel(),
                    line.isPermanent(),
                    action,
                    RenewalLineAction.NO_CHANGE,
                    true,
                    null,
                    "Perpetual line remains in place as NO_CHANGE; commercial renewal acts on linked maintenance lines",
                    null,
                    Boolean.FALSE,
                    activeMaintenanceIds);
        }

        if (line.getLicenseModel() == LicenseModel.MAINTENANCE) {
            if (action == RenewalLineAction.RENEW) {
                ContractLine parent = validateActivePerpetualParent(
                        verifiedTenant, contractId, line.getRelatedPerpetualLineId(), line.getQuantity());
                return new RenewalEligibilityResponse(
                        contractId,
                        line.getId(),
                        line.getLicenseModel(),
                        false,
                        action,
                        RenewalLineAction.RENEW,
                        true,
                        null,
                        "Linked maintenance line is eligible for commercial renewal; parent perpetual licence is not renewed",
                        parent.getId(),
                        Boolean.FALSE,
                        List.of());
            }
            return new RenewalEligibilityResponse(
                    contractId,
                    line.getId(),
                    line.getLicenseModel(),
                    false,
                    action,
                    action,
                    true,
                    null,
                    "Maintenance line action permitted",
                    line.getRelatedPerpetualLineId(),
                    Boolean.FALSE,
                    List.of());
        }

        // TERM_LICENSE or SUBSCRIPTION — OQ-556-6: requires no perpetual parent
        return new RenewalEligibilityResponse(
                contractId,
                line.getId(),
                line.getLicenseModel(),
                false,
                action,
                action,
                true,
                null,
                line.getLicenseModel() + " line is eligible for commercial " + action.name() + " without a perpetual parent",
                null,
                action == RenewalLineAction.RENEW,
                List.of());
    }

    private ContractLine validateActivePerpetualParent(
            UUID tenantId,
            UUID contractId,
            UUID relatedPerpetualLineId,
            BigDecimal maintenanceQuantity) {
        if (relatedPerpetualLineId == null) {
            throw new BusinessException(
                    "Maintenance line is missing relatedPerpetualLineId",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    INVALID_PERPETUAL_LINK);
        }
        ContractLine parent = contractLineRepository.findByTenantIdAndId(tenantId, relatedPerpetualLineId)
                .orElseThrow(() -> new BusinessException(
                        "Related perpetual line not found in tenant: " + relatedPerpetualLineId,
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        INVALID_PERPETUAL_LINK));
        if (!contractId.equals(parent.getContractId())
                || parent.getLicenseModel() != LicenseModel.PERPETUAL
                || !parent.isPermanent()
                || !isActiveOrPending(parent.getStatus())) {
            throw new BusinessException(
                    "Related perpetual line must be an active PERPETUAL line on the same contract",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    INVALID_PERPETUAL_LINK);
        }
        if (maintenanceQuantity == null
                || parent.getQuantity() == null
                || maintenanceQuantity.compareTo(parent.getQuantity()) != 0) {
            throw new BusinessException(
                    "Maintenance quantity must equal linked perpetual line quantity (no subset coverage)",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    MAINTENANCE_QUANTITY_MISMATCH);
        }
        return parent;
    }

    private ContractHeader requireContract(UUID tenantId, UUID contractId) {
        if (contractId == null) {
            throw new BusinessException("Contract not found", HttpStatus.NOT_FOUND, CONTRACT_NOT_FOUND);
        }
        return contractHeaderRepository.findByIdAndTenantId(contractId, tenantId)
                .orElseThrow(() -> new BusinessException(
                        "Contract not found: " + contractId,
                        HttpStatus.NOT_FOUND,
                        CONTRACT_NOT_FOUND));
    }

    private static boolean isActiveOrPending(ContractLineStatus status) {
        return status == ContractLineStatus.ACTIVE || status == ContractLineStatus.PENDING;
    }

    private static UUID requireTenant(UUID tenantId) {
        if (tenantId == null) {
            throw new BusinessException(
                    "Tenant is not on the verified token", HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
        return tenantId;
    }

    private static String requireActor(String actorId) {
        if (actorId == null || actorId.isBlank()) {
            throw new BusinessException("Authentication is required", HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
        }
        return actorId.trim();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static ContractLineDto toDto(ContractLine line) {
        return new ContractLineDto(
                line.getId(),
                line.getTenantId(),
                line.getContractId(),
                line.getLineNo(),
                line.getAcceptedLineUuid(),
                line.getQuoteId(),
                line.getProductExternalId(),
                line.getProductName(),
                line.getQuantity(),
                line.getStatus(),
                line.getEffectiveFrom(),
                line.getEffectiveTo(),
                line.getChargeType(),
                line.getLicenseModel(),
                line.isPermanent(),
                line.getRelatedPerpetualLineId(),
                line.getCreatedAt(),
                line.getCreatedBy());
    }
}
