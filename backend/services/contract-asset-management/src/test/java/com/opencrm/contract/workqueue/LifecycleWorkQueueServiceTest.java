package com.opencrm.contract.workqueue;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.visibility.CallerVisibilityProfile;
import com.opencrm.contract.visibility.ContractVisibilityService;
import com.opencrm.contract.workqueue.LifecycleWorkQueueDtos.QueueAssignmentResponse;
import com.opencrm.contract.workqueue.LifecycleWorkQueueDtos.UpdateQueueAssignmentRequest;
import com.opencrm.contract.workqueue.LifecycleWorkQueueDtos.WorkQueueItemDto;
import com.opencrm.contract.workqueue.LifecycleWorkQueueDtos.WorkQueueListResponse;
import org.mockito.ArgumentMatchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-597 LifecycleWorkQueueService unit tests")
class LifecycleWorkQueueServiceTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final UUID CONTRACT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID DOC_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID LC_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");

    private static final CallerVisibilityProfile OWNER =
            new CallerVisibilityProfile("rep-owner-1", false, false, false);
    private static final CallerVisibilityProfile SALES_OPS =
            new CallerVisibilityProfile("ops-reader-1", false, true, false);
    private static final CallerVisibilityProfile ADMIN =
            new CallerVisibilityProfile("admin-1", true, false, false);

    private JdbcTemplate jdbc;
    private ContractVisibilityService visibilityService;
    private LifecycleWorkQueueService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        visibilityService = mock(ContractVisibilityService.class);
        service = new LifecycleWorkQueueService(jdbc, visibilityService);
    }

    @Test
    @DisplayName("AC-597-1: RENEWALS preset queries shared amendment_documents with intent=RENEW and copiedTable=false")
    void listRenewalsUsesSharedTableWithWorkingStatuses() {
        WorkQueueItemDto row = new WorkQueueItemDto(
                DOC_ID, LC_ID, CONTRACT_ID, "RENEW", "DRAFT", OWNER.actorId(), null, null);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbc.query(sqlCaptor.capture(), ArgumentMatchers.<RowMapper<WorkQueueItemDto>>notNull(), any(Object[].class)))
                .thenReturn(List.of(row));

        WorkQueueListResponse response = service.listQueue(TENANT_A, OWNER, WorkQueuePreset.RENEWALS, false);

        assertThat(response.queue()).isEqualTo(WorkQueuePreset.RENEWALS);
        assertThat(response.copiedTable()).isFalse();
        assertThat(response.includeTerminal()).isFalse();
        assertThat(response.items()).containsExactly(row);
        assertThat(response.items().getFirst().dueOn()).isNull();
        assertThat(sqlCaptor.getValue())
                .contains("FROM amendment_documents d")
                .contains("d.intent = ?")
                .contains("d.status IN")
                .contains("co.owner_actor_id = ?");
    }

    @Test
    @DisplayName("Read-only Sales Ops sees all tenant items in AMENDMENTS queue without owner filter and can include terminal")
    void salesOpsSeesAllTenantItemsIncludingTerminalWhenRequested() {
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbc.query(sqlCaptor.capture(), ArgumentMatchers.<RowMapper<WorkQueueItemDto>>notNull(), any(Object[].class)))
                .thenReturn(List.of());

        WorkQueueListResponse response = service.listQueue(TENANT_A, SALES_OPS, WorkQueuePreset.AMENDMENTS, true);

        assertThat(response.queue()).isEqualTo(WorkQueuePreset.AMENDMENTS);
        assertThat(response.includeTerminal()).isTrue();
        assertThat(response.copiedTable()).isFalse();
        assertThat(sqlCaptor.getValue())
                .doesNotContain("d.status IN")
                .doesNotContain("co.owner_actor_id = ?");
    }

    @Test
    @DisplayName("AC-597-3: owner sets and clears dueOn without touching amendment_documents; Sales Ops refused 403 ASSIGNMENT_FORBIDDEN")
    void ownerUpdatesAndClearsDueOnWhileSalesOpsRefused() throws Exception {
        var docRefCtor = Class.forName(LifecycleWorkQueueService.class.getName() + "$DocumentRef")
                .getDeclaredConstructor(UUID.class, UUID.class, UUID.class, UUID.class);
        docRefCtor.setAccessible(true);
        Object docRef = docRefCtor.newInstance(DOC_ID, TENANT_A, CONTRACT_ID, LC_ID);

        when(jdbc.query(contains("FROM amendment_documents"), ArgumentMatchers.<RowMapper<Object>>notNull(), eq(DOC_ID)))
                .thenReturn(List.of(docRef));
        when(visibilityService.findOwnerActorId(CONTRACT_ID)).thenReturn(OWNER.actorId());

        LocalDate targetDate = LocalDate.of(2026, 7, 15);
        QueueAssignmentResponse setResp = service.updateAssignment(
                TENANT_A, OWNER, DOC_ID, new UpdateQueueAssignmentRequest("rep-owner-1", targetDate, null));
        assertThat(setResp.dueOn()).isEqualTo(targetDate);
        assertThat(setResp.assigneeActorId()).isEqualTo("rep-owner-1");
        assertThat(setResp.copiedTable()).isFalse();

        QueueAssignmentResponse clearResp = service.updateAssignment(
                TENANT_A, OWNER, DOC_ID, new UpdateQueueAssignmentRequest(null, null, null));
        assertThat(clearResp.dueOn()).isNull();
        assertThat(clearResp.assigneeActorId()).isNull();
        verify(jdbc).update(
                contains("INSERT INTO amendment_queue_assignments"),
                eq(DOC_ID), eq(TENANT_A), eq(LC_ID), isNull(), isNull(), eq(OWNER.actorId()));

        assertThatThrownBy(() -> service.updateAssignment(
                TENANT_A, SALES_OPS, DOC_ID, new UpdateQueueAssignmentRequest("ops-reader-1", targetDate, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(LifecycleWorkQueueService.ASSIGNMENT_FORBIDDEN);
                });
    }

    @Test
    @DisplayName("Admin break-glass assignment records ADMIN_BREAK_GLASS audit row; foreign tenant fails 403 TENANT_MISMATCH")
    void adminBreakGlassAndTenantMismatch() throws Exception {
        var docRefCtor = Class.forName(LifecycleWorkQueueService.class.getName() + "$DocumentRef")
                .getDeclaredConstructor(UUID.class, UUID.class, UUID.class, UUID.class);
        docRefCtor.setAccessible(true);
        Object docRef = docRefCtor.newInstance(DOC_ID, TENANT_A, CONTRACT_ID, LC_ID);

        when(jdbc.query(contains("FROM amendment_documents"), ArgumentMatchers.<RowMapper<Object>>notNull(), eq(DOC_ID)))
                .thenReturn(List.of(docRef));
        when(visibilityService.findOwnerActorId(CONTRACT_ID)).thenReturn(OWNER.actorId());

        assertThatThrownBy(() -> service.updateAssignment(
                TENANT_B, ADMIN, DOC_ID, new UpdateQueueAssignmentRequest("rep-2", LocalDate.of(2026, 8, 1), "Cross-tenant")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(ContractVisibilityService.TENANT_MISMATCH);
                });

        LocalDate due = LocalDate.of(2026, 8, 1);
        service.updateAssignment(
                TENANT_A, ADMIN, DOC_ID, new UpdateQueueAssignmentRequest("rep-2", due, "Coverage during leave"));
        verify(visibilityService).lockContractOwnership(TENANT_A, CONTRACT_ID);
        verify(visibilityService).recordAdminBreakGlass(
                TENANT_A, CONTRACT_ID, OWNER.actorId(), ADMIN.actorId(), "Coverage during leave");
        verify(jdbc).update(
                contains("INSERT INTO amendment_queue_assignments"),
                eq(DOC_ID), eq(TENANT_A), eq(LC_ID), eq("rep-2"), eq(Date.valueOf(due)), eq(ADMIN.actorId()));
    }

    @Test
    @DisplayName("DRG-1015: stale owner re-checked under ownership lock is refused 403 ASSIGNMENT_FORBIDDEN with zero write")
    void staleOwnerRefusedUnderOwnershipLock() throws Exception {
        var docRefCtor = Class.forName(LifecycleWorkQueueService.class.getName() + "$DocumentRef")
                .getDeclaredConstructor(UUID.class, UUID.class, UUID.class, UUID.class);
        docRefCtor.setAccessible(true);
        Object docRef = docRefCtor.newInstance(DOC_ID, TENANT_A, CONTRACT_ID, LC_ID);

        when(jdbc.query(contains("FROM amendment_documents"), ArgumentMatchers.<RowMapper<Object>>notNull(), eq(DOC_ID)))
                .thenReturn(List.of(docRef));
        when(visibilityService.findOwnerActorId(CONTRACT_ID)).thenReturn("rep-new-owner-2");

        assertThatThrownBy(() -> service.updateAssignment(
                TENANT_A, OWNER, DOC_ID, new UpdateQueueAssignmentRequest(OWNER.actorId(), LocalDate.of(2026, 9, 1), null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo(LifecycleWorkQueueService.ASSIGNMENT_FORBIDDEN);
                });
        verify(visibilityService).lockContractOwnership(TENANT_A, CONTRACT_ID);
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }
}
