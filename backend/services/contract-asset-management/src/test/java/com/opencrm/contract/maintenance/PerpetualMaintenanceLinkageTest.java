package com.opencrm.contract.maintenance;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.ChargeType;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractLine;
import com.opencrm.contract.domain.documents.ContractLineStatus;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.LicenseModel;
import com.opencrm.contract.domain.documents.TermModel;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.ContractLineDto;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.RegisterLicensedLineRequest;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.RenewalEligibilityRequest;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.RenewalEligibilityResponse;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.RenewalLineAction;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.opencrm.contract.repository.documents.ContractLineRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for DRG-556 perpetual licence + maintenance linkage invariants (A1-A7 / OQ-556-*) and RN5 guard.
 */
@Tag("unit")
class PerpetualMaintenanceLinkageTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID CONTRACT_A = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CONTRACT_B = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final LocalDate START = LocalDate.of(2026, 1, 1);
    private static final LocalDate END = LocalDate.of(2026, 12, 31);

    private ContractHeaderRepository contractRepo;
    private ContractLineRepository lineRepo;
    private PerpetualMaintenanceLinkageService service;

    @BeforeEach
    void setUp() {
        contractRepo = mock(ContractHeaderRepository.class);
        lineRepo = mock(ContractLineRepository.class);
        service = new PerpetualMaintenanceLinkageService(contractRepo, lineRepo);

        ContractHeader contract = ContractHeader.builder()
                .id(CONTRACT_A)
                .tenantId(TENANT_A)
                .contractNumber("C-556")
                .customerAccountId(UUID.randomUUID())
                .termModel(TermModel.TERMED)
                .startDate(START)
                .endDate(END)
                .status(ContractStatus.ACTIVE)
                .lastExecutedSeq(0)
                .createdBy("ops-admin")
                .build();
        when(contractRepo.findByIdAndTenantId(CONTRACT_A, TENANT_A)).thenReturn(Optional.of(contract));
        when(lineRepo.saveAndFlush(any(ContractLine.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void licenseModelPermanentDefaultMatchesA2() {
        assertThat(LicenseModel.PERPETUAL.isPermanentDefault()).isTrue();
        assertThat(LicenseModel.TERM_LICENSE.isPermanentDefault()).isFalse();
        assertThat(LicenseModel.MAINTENANCE.isPermanentDefault()).isFalse();
        assertThat(LicenseModel.SUBSCRIPTION.isPermanentDefault()).isFalse();
    }

    @Test
    void registerPerpetualTermAndSubscriptionDeriveIsPermanentAndRejectUnexpectedParent() {
        ContractLineDto perpetual = service.registerLine(TENANT_A, "ops-admin", CONTRACT_A,
                request(1, LicenseModel.PERPETUAL, null, null, new BigDecimal("64.0000"), ChargeType.ONE_TIME));
        assertThat(perpetual.licenseModel()).isEqualTo(LicenseModel.PERPETUAL);
        assertThat(perpetual.isPermanent()).isTrue();
        assertThat(perpetual.relatedPerpetualLineId()).isNull();

        ContractLineDto term = service.registerLine(TENANT_A, "ops-admin", CONTRACT_A,
                request(2, LicenseModel.TERM_LICENSE, null, null, new BigDecimal("32.0000"), ChargeType.RECURRING));
        assertThat(term.licenseModel()).isEqualTo(LicenseModel.TERM_LICENSE);
        assertThat(term.isPermanent()).isFalse();

        ContractLineDto sub = service.registerLine(TENANT_A, "ops-admin", CONTRACT_A,
                request(3, LicenseModel.SUBSCRIPTION, false, null, new BigDecimal("10.0000"), ChargeType.RECURRING));
        assertThat(sub.licenseModel()).isEqualTo(LicenseModel.SUBSCRIPTION);
        assertThat(sub.isPermanent()).isFalse();

        for (LicenseModel nonMaint : List.of(LicenseModel.PERPETUAL, LicenseModel.TERM_LICENSE, LicenseModel.SUBSCRIPTION)) {
            BusinessException ex = catchThrowableOfType(
                    () -> service.registerLine(TENANT_A, "ops-admin", CONTRACT_A,
                            request(4, nonMaint, null, UUID.randomUUID(), new BigDecimal("10.0000"), ChargeType.RECURRING)),
                    BusinessException.class);
            assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(ex.getErrorCode()).isEqualTo(PerpetualMaintenanceLinkageService.UNEXPECTED_PERPETUAL_LINK);
        }
    }

    @Test
    void registerRejectsExplicitIsPermanentMismatch() {
        BusinessException perpetualFalse = catchThrowableOfType(
                () -> service.registerLine(TENANT_A, "ops-admin", CONTRACT_A,
                        request(1, LicenseModel.PERPETUAL, false, null, new BigDecimal("10.0000"), ChargeType.ONE_TIME)),
                BusinessException.class);
        assertThat(perpetualFalse.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(perpetualFalse.getErrorCode()).isEqualTo(PerpetualMaintenanceLinkageService.PERMANENT_FLAG_MISMATCH);

        BusinessException subTrue = catchThrowableOfType(
                () -> service.registerLine(TENANT_A, "ops-admin", CONTRACT_A,
                        request(2, LicenseModel.SUBSCRIPTION, true, null, new BigDecimal("10.0000"), ChargeType.RECURRING)),
                BusinessException.class);
        assertThat(subTrue.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(subTrue.getErrorCode()).isEqualTo(PerpetualMaintenanceLinkageService.PERMANENT_FLAG_MISMATCH);
        verify(lineRepo, never()).saveAndFlush(any());
    }

    @Test
    void registerMaintenanceEnforcesRequiredActiveSameContractPerpetualAndEqualQuantity() {
        // Missing relatedPerpetualLineId -> 400 MAINTENANCE_LINK_REQUIRED
        BusinessException missingLink = catchThrowableOfType(
                () -> service.registerLine(TENANT_A, "ops-admin", CONTRACT_A,
                        request(2, LicenseModel.MAINTENANCE, false, null, new BigDecimal("64.0000"), ChargeType.RECURRING)),
                BusinessException.class);
        assertThat(missingLink.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(missingLink.getErrorCode()).isEqualTo(PerpetualMaintenanceLinkageService.MAINTENANCE_LINK_REQUIRED);

        // Cross-contract parent -> 422 INVALID_PERPETUAL_LINK
        UUID otherContractParentId = UUID.randomUUID();
        when(lineRepo.findByTenantIdAndId(TENANT_A, otherContractParentId)).thenReturn(Optional.of(
                line(otherContractParentId, CONTRACT_B, LicenseModel.PERPETUAL, true, ContractLineStatus.ACTIVE, "64.0000", null)));
        BusinessException crossContract = catchThrowableOfType(
                () -> service.registerLine(TENANT_A, "ops-admin", CONTRACT_A,
                        request(2, LicenseModel.MAINTENANCE, false, otherContractParentId, new BigDecimal("64.0000"), ChargeType.RECURRING)),
                BusinessException.class);
        assertThat(crossContract.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(crossContract.getErrorCode()).isEqualTo(PerpetualMaintenanceLinkageService.INVALID_PERPETUAL_LINK);

        // Cross-tenant / missing parent -> 422 INVALID_PERPETUAL_LINK
        UUID foreignParentId = UUID.randomUUID();
        when(lineRepo.findByTenantIdAndId(TENANT_A, foreignParentId)).thenReturn(Optional.empty());
        BusinessException crossTenant = catchThrowableOfType(
                () -> service.registerLine(TENANT_A, "ops-admin", CONTRACT_A,
                        request(2, LicenseModel.MAINTENANCE, false, foreignParentId, new BigDecimal("64.0000"), ChargeType.RECURRING)),
                BusinessException.class);
        assertThat(crossTenant.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(crossTenant.getErrorCode()).isEqualTo(PerpetualMaintenanceLinkageService.INVALID_PERPETUAL_LINK);

        // Non-perpetual target -> 422 INVALID_PERPETUAL_LINK
        UUID subParentId = UUID.randomUUID();
        when(lineRepo.findByTenantIdAndId(TENANT_A, subParentId)).thenReturn(Optional.of(
                line(subParentId, CONTRACT_A, LicenseModel.SUBSCRIPTION, false, ContractLineStatus.ACTIVE, "64.0000", null)));
        BusinessException nonPerpetual = catchThrowableOfType(
                () -> service.registerLine(TENANT_A, "ops-admin", CONTRACT_A,
                        request(2, LicenseModel.MAINTENANCE, false, subParentId, new BigDecimal("64.0000"), ChargeType.RECURRING)),
                BusinessException.class);
        assertThat(nonPerpetual.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(nonPerpetual.getErrorCode()).isEqualTo(PerpetualMaintenanceLinkageService.INVALID_PERPETUAL_LINK);

        // Inactive (TERMINATED) perpetual target -> 422 INVALID_PERPETUAL_LINK
        UUID terminatedParentId = UUID.randomUUID();
        when(lineRepo.findByTenantIdAndId(TENANT_A, terminatedParentId)).thenReturn(Optional.of(
                line(terminatedParentId, CONTRACT_A, LicenseModel.PERPETUAL, true, ContractLineStatus.TERMINATED, "64.0000", null)));
        BusinessException inactive = catchThrowableOfType(
                () -> service.registerLine(TENANT_A, "ops-admin", CONTRACT_A,
                        request(2, LicenseModel.MAINTENANCE, false, terminatedParentId, new BigDecimal("64.0000"), ChargeType.RECURRING)),
                BusinessException.class);
        assertThat(inactive.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(inactive.getErrorCode()).isEqualTo(PerpetualMaintenanceLinkageService.INVALID_PERPETUAL_LINK);

        // Equal-quantity mismatch (subset 32 vs 64) -> 422 MAINTENANCE_QUANTITY_MISMATCH
        UUID activePerpetualId = UUID.randomUUID();
        when(lineRepo.findByTenantIdAndId(TENANT_A, activePerpetualId)).thenReturn(Optional.of(
                line(activePerpetualId, CONTRACT_A, LicenseModel.PERPETUAL, true, ContractLineStatus.ACTIVE, "64.0000", null)));
        BusinessException qtyMismatch = catchThrowableOfType(
                () -> service.registerLine(TENANT_A, "ops-admin", CONTRACT_A,
                        request(2, LicenseModel.MAINTENANCE, false, activePerpetualId, new BigDecimal("32.0000"), ChargeType.RECURRING)),
                BusinessException.class);
        assertThat(qtyMismatch.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(qtyMismatch.getErrorCode()).isEqualTo(PerpetualMaintenanceLinkageService.MAINTENANCE_QUANTITY_MISMATCH);

        // Happy path: active same-contract perpetual with exact equal quantity
        ContractLineDto savedMaint = service.registerLine(TENANT_A, "ops-admin", CONTRACT_A,
                request(2, LicenseModel.MAINTENANCE, false, activePerpetualId, new BigDecimal("64"), ChargeType.RECURRING));
        assertThat(savedMaint.licenseModel()).isEqualTo(LicenseModel.MAINTENANCE);
        assertThat(savedMaint.isPermanent()).isFalse();
        assertThat(savedMaint.relatedPerpetualLineId()).isEqualTo(activePerpetualId);
    }

    @Test
    void rn5RenewalEligibilityRefusesPerpetualRenewAndRemoveAllowsNoChangeMaintenanceTermAndExcludesVersionDate() {
        UUID perpId = UUID.randomUUID();
        UUID maintId = UUID.randomUUID();
        UUID termId = UUID.randomUUID();

        ContractLine perp = line(perpId, CONTRACT_A, LicenseModel.PERPETUAL, true, ContractLineStatus.ACTIVE, "64.0000", null);
        ContractLine maint = line(maintId, CONTRACT_A, LicenseModel.MAINTENANCE, false, ContractLineStatus.ACTIVE, "64.0000", perpId);
        ContractLine term = line(termId, CONTRACT_A, LicenseModel.TERM_LICENSE, false, ContractLineStatus.ACTIVE, "20.0000", null);

        when(lineRepo.findByTenantIdAndId(TENANT_A, perpId)).thenReturn(Optional.of(perp));
        when(lineRepo.findByTenantIdAndId(TENANT_A, maintId)).thenReturn(Optional.of(maint));
        when(lineRepo.findByTenantIdAndId(TENANT_A, termId)).thenReturn(Optional.of(term));
        when(lineRepo.findByTenantIdAndRelatedPerpetualLineId(TENANT_A, perpId)).thenReturn(List.of(maint));

        // RN5: PERPETUAL RENEW & REMOVE refused with 422 PERPETUAL_LINE_NOT_RENEWABLE
        for (RenewalLineAction forbidden : List.of(RenewalLineAction.RENEW, RenewalLineAction.REMOVE)) {
            BusinessException ex = catchThrowableOfType(
                    () -> service.evaluateRenewalEligibility(TENANT_A, CONTRACT_A,
                            new RenewalEligibilityRequest(perpId, forbidden)),
                    BusinessException.class);
            assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(ex.getErrorCode()).isEqualTo(PerpetualMaintenanceLinkageService.PERPETUAL_LINE_NOT_RENEWABLE);
        }

        // PERPETUAL NO_CHANGE allowed and surfaces linked active maintenance lines
        RenewalEligibilityResponse perpNoChange = service.evaluateRenewalEligibility(
                TENANT_A, CONTRACT_A, new RenewalEligibilityRequest(perpId, RenewalLineAction.NO_CHANGE));
        assertThat(perpNoChange.eligible()).isTrue();
        assertThat(perpNoChange.resultingAction()).isEqualTo(RenewalLineAction.NO_CHANGE);
        assertThat(perpNoChange.licenceRenewed()).isFalse();
        assertThat(perpNoChange.linkedActiveMaintenanceLineIds()).containsExactly(maintId);

        // MAINTENANCE RENEW allowed with licenceRenewed = false
        RenewalEligibilityResponse maintRenew = service.evaluateRenewalEligibility(
                TENANT_A, CONTRACT_A, new RenewalEligibilityRequest(maintId, RenewalLineAction.RENEW));
        assertThat(maintRenew.eligible()).isTrue();
        assertThat(maintRenew.resultingAction()).isEqualTo(RenewalLineAction.RENEW);
        assertThat(maintRenew.relatedPerpetualLineId()).isEqualTo(perpId);
        assertThat(maintRenew.licenceRenewed()).isFalse();

        // TERM_LICENSE RENEW allowed without perpetual parent (OQ-556-6)
        RenewalEligibilityResponse termRenew = service.evaluateRenewalEligibility(
                TENANT_A, CONTRACT_A, new RenewalEligibilityRequest(termId, RenewalLineAction.RENEW));
        assertThat(termRenew.eligible()).isTrue();
        assertThat(termRenew.relatedPerpetualLineId()).isNull();
        assertThat(termRenew.licenceRenewed()).isTrue();

        // VERSION_DATE_REFRESH excluded from commercial renewal (A6 / OQ-556-8)
        RenewalEligibilityResponse versionDate = service.evaluateRenewalEligibility(
                TENANT_A, CONTRACT_A, new RenewalEligibilityRequest(perpId, RenewalLineAction.VERSION_DATE_REFRESH));
        assertThat(versionDate.eligible()).isFalse();
        assertThat(versionDate.refusalCode()).isEqualTo(PerpetualMaintenanceLinkageService.VERSION_DATE_NOT_COMMERCIAL_RENEWAL);
    }

    @Test
    void crossTenantContractReturns404() {
        UUID foreignTenant = UUID.randomUUID();
        when(contractRepo.findByIdAndTenantId(CONTRACT_A, foreignTenant)).thenReturn(Optional.empty());
        BusinessException ex = catchThrowableOfType(
                () -> service.listLines(foreignTenant, CONTRACT_A),
                BusinessException.class);
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(ex.getErrorCode()).isEqualTo(PerpetualMaintenanceLinkageService.CONTRACT_NOT_FOUND);
    }

    private static RegisterLicensedLineRequest request(
            int lineNo,
            LicenseModel model,
            Boolean isPermanent,
            UUID relatedPerpetualLineId,
            BigDecimal qty,
            ChargeType chargeType) {
        return new RegisterLicensedLineRequest(
                lineNo,
                "acc-" + lineNo + "-" + UUID.randomUUID(),
                "Q-556",
                "SKU-" + model.name(),
                model.name() + " Product",
                qty,
                ContractLineStatus.ACTIVE,
                START,
                model == LicenseModel.PERPETUAL ? null : END,
                chargeType,
                model,
                isPermanent,
                relatedPerpetualLineId);
    }

    private static ContractLine line(
            UUID id,
            UUID contractId,
            LicenseModel model,
            boolean permanent,
            ContractLineStatus status,
            String qty,
            UUID relatedPerpetualLineId) {
        return ContractLine.builder()
                .id(id)
                .tenantId(TENANT_A)
                .contractId(contractId)
                .lineNo(1)
                .acceptedLineUuid("acc-" + id)
                .productExternalId("SKU-" + model.name())
                .quantity(new BigDecimal(qty))
                .status(status)
                .effectiveFrom(START)
                .effectiveTo(permanent ? null : END)
                .chargeType(permanent ? ChargeType.ONE_TIME : ChargeType.RECURRING)
                .licenseModel(model)
                .permanent(permanent)
                .relatedPerpetualLineId(relatedPerpetualLineId)
                .createdBy("ops-admin")
                .build();
    }
}
