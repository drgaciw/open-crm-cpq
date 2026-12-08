package com.opencrm.contract.onetime;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.onetime.OneTimeChargeDtos.BillingChargeFieldContractDto;
import com.opencrm.contract.onetime.OneTimeChargeDtos.ValidateOneTimeChargeRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * DRG-572 read-only one-time charge validation and versioned billing-field contract projection service.
 *
 * <p>Strictly zero outbound billing receiver, zero outbox event publishing, zero direct broker dispatch,
 * and zero saga triggers (OQ-572-6).
 */
@Service
public class OneTimeChargeService {

    private final OneTimeChargeLineValidator validator;

    public OneTimeChargeService(OneTimeChargeLineValidator validator) {
        this.validator = validator;
    }

    public BillingChargeFieldContractDto validateAndProject(UUID tenantId, ValidateOneTimeChargeRequest request) {
        if (tenantId == null) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return validator.validateAndProject(request);
    }
}
