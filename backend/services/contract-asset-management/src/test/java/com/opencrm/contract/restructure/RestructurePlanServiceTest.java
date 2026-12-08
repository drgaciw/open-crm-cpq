package com.opencrm.contract.restructure;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.AmendmentIntent;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.QuantitySemantics;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructureLineAction;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructureLineInput;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructureLineRole;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructurePlanRequest;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructurePlanResponse;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructureUnitKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-559 RestructurePlanService unit tests")
class RestructurePlanServiceTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final UUID PRIOR_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final LocalDate EFFECTIVE = LocalDate.of(2026, 7, 1);
    private static final LocalDate ENTITLEMENT_END = LocalDate.of(2026, 9, 30);

    private ContractHeaderRepository contracts;
    private RestructurePlanService service;

    @BeforeEach
    void setUp() {
        contracts = mock(ContractHeaderRepository.class);
        service = new RestructurePlanService(contracts);
        ContractHeader prior = ContractHeader.builder()
                .id(PRIOR_ID).tenantId(TENANT_A).contractNumber("C-ONPREM-001").build();
        when(contracts.findByIdAndTenantId(PRIOR_ID, TENANT_A)).thenReturn(Optional.of(prior));
        when(contracts.findByIdAndTenantId(PRIOR_ID, TENANT_B)).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("produces deterministic 3-unit create-before-terminate plan with s4ExecutionHeld=true")
    void producesDeterministicThreeUnitPlan() {
        RestructurePlanRequest req = new RestructurePlanRequest(
                AmendmentIntent.RESTRUCTURE,
                PRIOR_ID,
                EFFECTIVE,
                "DRG-573:credit-policy:v1",
                false,
                validLines());

        RestructurePlanResponse resp = service.plan(TENANT_A, req);
        assertThat(resp.intent()).isEqualTo(AmendmentIntent.RESTRUCTURE);
        assertThat(resp.priorAgreementId()).isEqualTo(PRIOR_ID);
        assertThat(resp.priorContractNumber()).isEqualTo("C-ONPREM-001");
        assertThat(resp.creditPolicyRef()).isEqualTo("DRG-573:credit-policy:v1");
        assertThat(resp.persisted()).isFalse();
        assertThat(resp.s4ExecutionHeld()).isTrue();
        assertThat(resp.units()).hasSize(3);

        assertThat(resp.units().get(0).dependencyOrder()).isEqualTo(1);
        assertThat(resp.units().get(0).dependsOnOrder()).isNull();
        assertThat(resp.units().get(0).unitKind()).isEqualTo(RestructureUnitKind.CREATE_SAAS_SUBSCRIPTION);
        assertThat(resp.units().get(0).notBefore()).isEqualTo(EFFECTIVE);

        assertThat(resp.units().get(1).dependencyOrder()).isEqualTo(2);
        assertThat(resp.units().get(1).dependsOnOrder()).isEqualTo(1);
        assertThat(resp.units().get(1).unitKind()).isEqualTo(RestructureUnitKind.END_MAINTENANCE);
        assertThat(resp.units().get(1).notBefore()).isEqualTo(EFFECTIVE);

        assertThat(resp.units().get(2).dependencyOrder()).isEqualTo(3);
        assertThat(resp.units().get(2).dependsOnOrder()).isEqualTo(2);
        assertThat(resp.units().get(2).unitKind()).isEqualTo(RestructureUnitKind.REVOKE_PERPETUAL_ENTITLEMENT);
        assertThat(resp.units().get(2).notBefore()).isEqualTo(ENTITLEMENT_END);
    }

    @Test
    @DisplayName("fails closed on non-RESTRUCTURE intent, missing/cross-tenant priorAgreementId, hybrid pair, missing creditPolicyRef, and incomplete lines")
    void enforcesAllFailClosedGuards() {
        // Non-RESTRUCTURE intent -> 422 RESTRUCTURE_INTENT_REQUIRED
        assertError(() -> service.plan(TENANT_A, new RestructurePlanRequest(
                AmendmentIntent.AMEND, PRIOR_ID, EFFECTIVE, "DRG-573:v1", false, validLines())),
                HttpStatus.UNPROCESSABLE_CONTENT, RestructurePlanService.RESTRUCTURE_INTENT_REQUIRED);

        // Missing priorAgreementId -> 422 PRIOR_AGREEMENT_REQUIRED
        assertError(() -> service.plan(TENANT_A, new RestructurePlanRequest(
                AmendmentIntent.RESTRUCTURE, null, EFFECTIVE, "DRG-573:v1", false, validLines())),
                HttpStatus.UNPROCESSABLE_CONTENT, RestructurePlanService.PRIOR_AGREEMENT_REQUIRED);

        // Cross-tenant priorAgreementId -> 403 CROSS_TENANT_PRIOR_AGREEMENT
        assertError(() -> service.plan(TENANT_B, new RestructurePlanRequest(
                AmendmentIntent.RESTRUCTURE, PRIOR_ID, EFFECTIVE, "DRG-573:v1", false, validLines())),
                HttpStatus.FORBIDDEN, RestructurePlanService.CROSS_TENANT_PRIOR_AGREEMENT);

        // DRG-341 hybrid migration pair -> 422 HYBRID_PAIR_NOT_RESTRUCTURE
        assertError(() -> service.plan(TENANT_A, new RestructurePlanRequest(
                AmendmentIntent.RESTRUCTURE, PRIOR_ID, EFFECTIVE, "DRG-573:v1", true, validLines())),
                HttpStatus.UNPROCESSABLE_CONTENT, RestructurePlanService.HYBRID_PAIR_NOT_RESTRUCTURE);

        // Missing creditPolicyRef -> 422 CREDIT_POLICY_REF_REQUIRED
        assertError(() -> service.plan(TENANT_A, new RestructurePlanRequest(
                AmendmentIntent.RESTRUCTURE, PRIOR_ID, EFFECTIVE, " ", false, validLines())),
                HttpStatus.UNPROCESSABLE_CONTENT, RestructurePlanService.CREDIT_POLICY_REF_REQUIRED);

        // Missing entitlementEndDate on perpetual surrender -> 422 INVALID_RESTRUCTURE_LINE_PLAN
        List<RestructureLineInput> missingEndDate = List.of(
                new RestructureLineInput(RestructureLineRole.MAINTENANCE, RestructureLineAction.TERMINATE,
                        "LINE-MAINT-1", null, null, null, null, "ONPREM_SUPPORT", false),
                new RestructureLineInput(RestructureLineRole.PERPETUAL_SURRENDER, RestructureLineAction.TERMINATE,
                        "LINE-PERP-1", null, null, null, null, "ONPREM_PERPETUAL", false),
                new RestructureLineInput(RestructureLineRole.SAAS_TARGET, RestructureLineAction.ADD,
                        null, "SKU-SAAS-CU", QuantitySemantics.ABSOLUTE, new BigDecimal("160"), null, "SAAS", false));
        assertError(() -> service.plan(TENANT_A, new RestructurePlanRequest(
                AmendmentIntent.RESTRUCTURE, PRIOR_ID, EFFECTIVE, "DRG-573:v1", false, missingEndDate)),
                HttpStatus.UNPROCESSABLE_CONTENT, RestructurePlanService.INVALID_RESTRUCTURE_LINE_PLAN);

        // Non-ABSOLUTE semantics on SaaS line -> 422 INVALID_RESTRUCTURE_LINE_PLAN
        List<RestructureLineInput> deltaSaas = List.of(
                new RestructureLineInput(RestructureLineRole.MAINTENANCE, RestructureLineAction.TERMINATE,
                        "LINE-MAINT-1", null, null, null, null, "ONPREM_SUPPORT", false),
                new RestructureLineInput(RestructureLineRole.PERPETUAL_SURRENDER, RestructureLineAction.TERMINATE,
                        "LINE-PERP-1", null, null, null, ENTITLEMENT_END, "ONPREM_PERPETUAL", false),
                new RestructureLineInput(RestructureLineRole.SAAS_TARGET, RestructureLineAction.ADD,
                        null, "SKU-SAAS-CU", QuantitySemantics.DELTA, new BigDecimal("160"), null, "SAAS", false));
        assertError(() -> service.plan(TENANT_A, new RestructurePlanRequest(
                AmendmentIntent.RESTRUCTURE, PRIOR_ID, EFFECTIVE, "DRG-573:v1", false, deltaSaas)),
                HttpStatus.UNPROCESSABLE_CONTENT, RestructurePlanService.INVALID_RESTRUCTURE_LINE_PLAN);
    }

    private static List<RestructureLineInput> validLines() {
        return List.of(
                new RestructureLineInput(RestructureLineRole.MAINTENANCE, RestructureLineAction.TERMINATE,
                        "LINE-MAINT-1", null, null, null, null, "ONPREM_SUPPORT", false),
                new RestructureLineInput(RestructureLineRole.PERPETUAL_SURRENDER, RestructureLineAction.TERMINATE,
                        "LINE-PERP-1", null, null, null, ENTITLEMENT_END, "ONPREM_PERPETUAL", false),
                new RestructureLineInput(RestructureLineRole.SAAS_TARGET, RestructureLineAction.ADD,
                        null, "SKU-SAAS-CU", QuantitySemantics.ABSOLUTE, new BigDecimal("160"), null, "SAAS", false)
        );
    }

    private static void assertError(Runnable call, HttpStatus expectedStatus, String expectedCode) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(expectedStatus);
                    assertThat(be.getErrorCode()).isEqualTo(expectedCode);
                });
    }
}
