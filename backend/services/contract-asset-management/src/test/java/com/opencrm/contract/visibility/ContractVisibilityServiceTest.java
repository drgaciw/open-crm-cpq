package com.opencrm.contract.visibility;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.visibility.ContractVisibilityDtos.AuditVisibilityResponse;
import com.opencrm.contract.visibility.ContractVisibilityDtos.ContractOwnershipDto;
import com.opencrm.contract.visibility.ContractVisibilityDtos.EvaluateVisibilityResponse;
import com.opencrm.contract.visibility.ContractVisibilityDtos.OwnershipAuditEventDto;
import com.opencrm.contract.visibility.ContractVisibilityDtos.TransferOwnerRequest;
import org.mockito.ArgumentMatchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-595 ContractVisibilityService unit tests")
class ContractVisibilityServiceTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final UUID CONTRACT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private static final CallerVisibilityProfile OWNER =
            new CallerVisibilityProfile("rep-owner-1", false, false, false);
    private static final CallerVisibilityProfile OTHER_REP =
            new CallerVisibilityProfile("rep-other-2", false, false, false);
    private static final CallerVisibilityProfile SALES_OPS =
            new CallerVisibilityProfile("ops-reader-1", false, true, false);
    private static final CallerVisibilityProfile FINANCE =
            new CallerVisibilityProfile("fin-reader-1", false, false, true);
    private static final CallerVisibilityProfile ADMIN =
            new CallerVisibilityProfile("admin-1", true, false, false);

    private JdbcTemplate jdbc;
    private ContractVisibilityService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        service = new ContractVisibilityService(jdbc);
    }

    private void stubContractAndOwner(UUID contractTenant, String ownerActorId) {
        when(jdbc.query(contains("FROM contracts WHERE id = ?"), ArgumentMatchers.<RowMapper<UUID>>notNull(), eq(CONTRACT_ID)))
                .thenReturn(contractTenant == null ? List.of() : List.of(contractTenant));
        when(jdbc.query(contains("SELECT owner_actor_id FROM contract_owners"), ArgumentMatchers.<RowMapper<String>>notNull(), eq(CONTRACT_ID)))
                .thenReturn(ownerActorId == null ? List.of() : List.of(ownerActorId));
    }

    @Test
    @DisplayName("AC-595-1: contract owner is allowed to edit draft and execute lifecycle verbs")
    void ownerAllowedForEdit() {
        stubContractAndOwner(TENANT_A, OWNER.actorId());

        EvaluateVisibilityResponse response = service.evaluateAccess(
                TENANT_A, OWNER, CONTRACT_ID, ContractVisibilityAction.EDIT);

        assertThat(response.allowed()).isTrue();
        assertThat(response.ownerActorId()).isEqualTo(OWNER.actorId());
        assertThat(response.breakGlassRequired()).isFalse();
        assertThat(response.writes()).isZero();
    }

    @ParameterizedTest
    @EnumSource(value = ContractVisibilityAction.class, names = {"EDIT", "SUBMIT", "APPROVE", "EXECUTE", "TRANSFER_OWNER"})
    @DisplayName("AC-595-2: Sales Ops and Finance callers are refused 403 READ_ONLY_FORBIDDEN on all mutating verbs")
    void readOnlyCallersRefusedOnMutatingVerbs(ContractVisibilityAction verb) {
        stubContractAndOwner(TENANT_A, OWNER.actorId());

        for (CallerVisibilityProfile reader : List.of(SALES_OPS, FINANCE)) {
            assertThatThrownBy(() -> service.evaluateAccess(TENANT_A, reader, CONTRACT_ID, verb))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> {
                        BusinessException be = (BusinessException) ex;
                        assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                        assertThat(be.getErrorCode()).isEqualTo(ContractVisibilityService.READ_ONLY_FORBIDDEN);
                    });
        }
    }

    @Test
    @DisplayName("AC-595-3: same-tenant read-only caller reads audit with zero writes; cross-tenant refused 403 TENANT_MISMATCH")
    void readAuditSameTenantVsCrossTenant() {
        stubContractAndOwner(TENANT_A, OWNER.actorId());
        UUID ownershipEventId = UUID.randomUUID();
        when(jdbc.query(contains("FROM contract_ownership_audit"), ArgumentMatchers.<RowMapper<OwnershipAuditEventDto>>notNull(), eq(TENANT_A), eq(CONTRACT_ID)))
                .thenReturn(List.of(new OwnershipAuditEventDto(
                        ownershipEventId, CONTRACT_ID, ContractVisibilityService.EVENT_OWNER_ASSIGNED,
                        null, OWNER.actorId(), ADMIN.actorId(), "Initial", Instant.now())));

        AuditVisibilityResponse response = service.readAuditEvents(TENANT_A, SALES_OPS, CONTRACT_ID);

        assertThat(response.allowed()).isTrue();
        assertThat(response.writes()).isZero();
        assertThat(response.auditEventIds()).containsExactly(ownershipEventId);
        verify(jdbc, never()).update(anyString(), any(Object[].class));

        assertThatThrownBy(() -> service.readAuditEvents(TENANT_B, SALES_OPS, CONTRACT_ID))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(ContractVisibilityService.TENANT_MISMATCH);
                });
    }

    @Test
    @DisplayName("Non-owner commercial user without read-only scope is refused 403 OWNER_REQUIRED")
    void nonOwnerRefused() {
        stubContractAndOwner(TENANT_A, OWNER.actorId());

        assertThatThrownBy(() -> service.evaluateAccess(TENANT_A, OTHER_REP, CONTRACT_ID, ContractVisibilityAction.READ))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(ContractVisibilityService.OWNER_REQUIRED);
                });
    }

    @Test
    @DisplayName("Admin break-glass transfer requires non-blank reason and writes OWNER_TRANSFERRED without revising documents")
    void adminBreakGlassRequiresReasonAndTransfersOwner() {
        stubContractAndOwner(TENANT_A, OWNER.actorId());

        assertThatThrownBy(() -> service.assignOrTransferOwner(
                TENANT_A, ADMIN, CONTRACT_ID, new TransferOwnerRequest("rep-new-3", "   ")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(ContractVisibilityService.BREAK_GLASS_REASON_REQUIRED);
                });

        ContractOwnershipDto updated = service.assignOrTransferOwner(
                TENANT_A, ADMIN, CONTRACT_ID, new TransferOwnerRequest("rep-new-3", "Territory realignment"));

        assertThat(updated.ownerActorId()).isEqualTo("rep-new-3");
        assertThat(updated.documentsRevised()).isFalse();
        verify(jdbc).update(contains("INSERT INTO contract_owners"), eq(CONTRACT_ID), eq(TENANT_A), eq("rep-new-3"), eq(ADMIN.actorId()));
        verify(jdbc).update(
                contains("INSERT INTO contract_ownership_audit"),
                any(UUID.class), eq(TENANT_A), eq(CONTRACT_ID),
                eq(ContractVisibilityService.EVENT_ADMIN_BREAK_GLASS),
                eq(OWNER.actorId()), eq("rep-new-3"), eq(ADMIN.actorId()), eq("Territory realignment"));
    }

    @Test
    @DisplayName("Read-only Sales Ops caller cannot transfer contract ownership (403 READ_ONLY_FORBIDDEN)")
    void salesOpsCannotTransferOwnership() {
        stubContractAndOwner(TENANT_A, OWNER.actorId());

        assertThatThrownBy(() -> service.assignOrTransferOwner(
                TENANT_A, SALES_OPS, CONTRACT_ID, new TransferOwnerRequest("rep-new-3", "Attempt")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(ContractVisibilityService.READ_ONLY_FORBIDDEN);
                });
    }

    @Test
    @DisplayName("DRG-1015: assignOrTransferOwner acquires advisory lock and readAuditEvents surfaces amendment_document_events IDs")
    void ownershipTransferAcquiresAdvisoryLockAndAuditIncludesAmendmentEvents() {
        stubContractAndOwner(TENANT_A, OWNER.actorId());
        UUID ownershipEventId = UUID.randomUUID();
        UUID amendmentEventId = UUID.randomUUID();
        when(jdbc.query(contains("FROM contract_ownership_audit"), ArgumentMatchers.<RowMapper<OwnershipAuditEventDto>>notNull(), eq(TENANT_A), eq(CONTRACT_ID)))
                .thenReturn(List.of(new OwnershipAuditEventDto(
                        ownershipEventId, CONTRACT_ID, ContractVisibilityService.EVENT_OWNER_ASSIGNED,
                        null, OWNER.actorId(), ADMIN.actorId(), "Initial", Instant.now())));
        when(jdbc.query(contains("FROM amendment_document_events"), ArgumentMatchers.<RowMapper<UUID>>notNull(), eq(TENANT_A), eq(CONTRACT_ID)))
                .thenReturn(List.of(amendmentEventId));

        AuditVisibilityResponse audit = service.readAuditEvents(TENANT_A, FINANCE, CONTRACT_ID);
        assertThat(audit.allowed()).isTrue();
        assertThat(audit.writes()).isZero();
        assertThat(audit.auditEventIds()).containsExactly(ownershipEventId, amendmentEventId);

        service.assignOrTransferOwner(TENANT_A, OWNER, CONTRACT_ID, new TransferOwnerRequest("rep-next", "Handoff"));
        verify(jdbc).query(contains("pg_advisory_xact_lock"), ArgumentMatchers.<ResultSetExtractor<Object>>notNull(),
                eq("cam:contract-ownership:" + TENANT_A + ":" + CONTRACT_ID));
    }
}
