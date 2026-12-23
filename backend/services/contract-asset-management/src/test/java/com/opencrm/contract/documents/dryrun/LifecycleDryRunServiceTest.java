package com.opencrm.contract.documents.dryrun;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunApplyOutcome;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunMode;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunPreviewRequest;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunPreviewResponse;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.ReversibilityCheckResponse;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.ReversibilityRemedy;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.TrueUpSnapshotInput;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-551 LifecycleDryRunService and LifecycleReversibleCheckService unit tests")
class LifecycleDryRunServiceTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final UUID CONTRACT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private ContractHeaderRepository contracts;
    private SubscriptionRepository subscriptions;
    private AmendmentDocumentRepository documents;
    private LifecycleDryRunService dryRunService;
    private LifecycleReversibleCheckService reversibleCheckService;

    @BeforeEach
    void setUp() {
        contracts = mock(ContractHeaderRepository.class);
        subscriptions = mock(SubscriptionRepository.class);
        documents = mock(AmendmentDocumentRepository.class);
        dryRunService = new LifecycleDryRunService(contracts, subscriptions);
        reversibleCheckService = new LifecycleReversibleCheckService(documents);
    }

    @Test
    @DisplayName("returns exact #667 D1-A shape with WOULD_APPLY, projectedRevision=observed+1, and NO_DOCUMENT_CHAIN_ROW")
    void previewLifecycleChangeWouldApply() {
        ContractHeader contract = ContractHeader.builder().id(CONTRACT_ID).tenantId(TENANT_A).build();
        Subscription sub = subscription(42L, TENANT_A, CONTRACT_ID, SubscriptionStatus.ACTIVE, 3L);

        when(contracts.findByIdAndTenantId(CONTRACT_ID, TENANT_A)).thenReturn(Optional.of(contract));
        when(subscriptions.findByIdAndTenantId(42L, TENANT_A)).thenReturn(Optional.of(sub));

        DryRunPreviewRequest req = new DryRunPreviewRequest(
                DryRunMode.LIFECYCLE_CHANGE_PREVIEW,
                CONTRACT_ID,
                42L,
                3L,
                "pb-10-v4",
                "pol-v2",
                "cfg-hash-1",
                null);

        DryRunPreviewResponse resp = dryRunService.preview(TENANT_A, req);
        assertThat(resp.dryRun()).isTrue();
        assertThat(resp.persisted()).isFalse();
        assertThat(resp.confirmedPrice()).isFalse();
        assertThat(resp.mode()).isEqualTo(DryRunMode.LIFECYCLE_CHANGE_PREVIEW);
        assertThat(resp.pins().contractId()).isEqualTo(CONTRACT_ID);
        assertThat(resp.pins().subscriptionId()).isEqualTo(42L);
        assertThat(resp.pins().pricebookVersion()).isEqualTo("pb-10-v4");
        assertThat(resp.pins().policyVersion()).isEqualTo("pol-v2");
        assertThat(resp.pins().configurationHash()).isEqualTo("cfg-hash-1");
        assertThat(resp.trueUp()).isNull();
        assertThat(resp.observedCommercialRevision()).isEqualTo(3L);
        assertThat(resp.projectedCommercialRevision()).isEqualTo(4L);
        assertThat(resp.applyOutcome()).isEqualTo(DryRunApplyOutcome.WOULD_APPLY);
        assertThat(resp.blockingCodes()).isEmpty();
        assertThat(resp.audit().chainAppended()).isFalse();
        assertThat(resp.audit().outboxStaged()).isFalse();
        assertThat(resp.audit().reason()).isEqualTo("NO_DOCUMENT_CHAIN_ROW");
    }

    @Test
    @DisplayName("TRUE_UP_SNAPSHOT populates F9 trueUp summary and WOULD_BLOCK flags stale revision or inactive subscription")
    void previewTrueUpSnapshotAndWouldBlock() {
        ContractHeader contract = ContractHeader.builder().id(CONTRACT_ID).tenantId(TENANT_A).build();
        Subscription sub = subscription(42L, TENANT_A, CONTRACT_ID, SubscriptionStatus.SUSPENDED, 5L);

        when(contracts.findByIdAndTenantId(CONTRACT_ID, TENANT_A)).thenReturn(Optional.of(contract));
        when(subscriptions.findByIdAndTenantId(42L, TENANT_A)).thenReturn(Optional.of(sub));

        DryRunPreviewRequest req = new DryRunPreviewRequest(
                DryRunMode.TRUE_UP_SNAPSHOT,
                CONTRACT_ID,
                42L,
                4L,
                "pb-10-v4",
                "trueup-v1",
                null,
                new TrueUpSnapshotInput("CORES", new BigDecimal("64"), new BigDecimal("80"),
                        new BigDecimal("2500.00"), "USD"));

        DryRunPreviewResponse resp = dryRunService.preview(TENANT_A, req);
        assertThat(resp.mode()).isEqualTo(DryRunMode.TRUE_UP_SNAPSHOT);
        assertThat(resp.trueUp()).isNotNull();
        assertThat(resp.trueUp().overageQuantity()).isEqualByComparingTo("16");
        assertThat(resp.trueUp().estimatedCharge()).isEqualByComparingTo("40000.00");
        assertThat(resp.observedCommercialRevision()).isEqualTo(5L);
        assertThat(resp.projectedCommercialRevision()).isEqualTo(6L);
        assertThat(resp.applyOutcome()).isEqualTo(DryRunApplyOutcome.WOULD_BLOCK);
        assertThat(resp.blockingCodes()).containsExactlyInAnyOrder(
                LifecycleDryRunService.BLOCK_SUBSCRIPTION_NOT_ACTIVE,
                LifecycleDryRunService.BLOCK_STALE_COMMERCIAL_REVISION);
    }

    @Test
    @DisplayName("TRUE_UP_SNAPSHOT without trueUp input is refused, never WOULD_APPLY without the F9 block")
    void previewTrueUpSnapshotRequiresTrueUpInput() {
        ContractHeader contract = ContractHeader.builder().id(CONTRACT_ID).tenantId(TENANT_A).build();
        Subscription sub = subscription(42L, TENANT_A, CONTRACT_ID, SubscriptionStatus.ACTIVE, 3L);
        when(contracts.findByIdAndTenantId(CONTRACT_ID, TENANT_A)).thenReturn(Optional.of(contract));
        when(subscriptions.findByIdAndTenantId(42L, TENANT_A)).thenReturn(Optional.of(sub));

        DryRunPreviewRequest req = new DryRunPreviewRequest(
                DryRunMode.TRUE_UP_SNAPSHOT, CONTRACT_ID, 42L, 3L, null, "trueup-v1", null, null);

        assertThatThrownBy(() -> dryRunService.preview(TENANT_A, req))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getErrorCode()).isEqualTo(LifecycleDryRunService.INVALID_DRY_RUN_REQUEST);
                });
    }

    @ParameterizedTest
    @EnumSource(value = AmendmentDocumentStatus.class,
            names = {"DRAFT", "IN_REVIEW", "APPROVED", "OUT_FOR_SIGNATURE", "REJECTED"})
    @DisplayName("pre-EXECUTED statuses classify as REMEDY_NEW_REVISION")
    void preExecutedIsRemedyNewRevision(AmendmentDocumentStatus status) {
        UUID docId = UUID.randomUUID();
        AmendmentDocument doc = AmendmentDocument.builder()
                .id(docId).tenantId(TENANT_A).contractId(CONTRACT_ID)
                .status(status).currentRevisionNo(1).deleted(false).build();
        when(documents.findById(docId)).thenReturn(Optional.of(doc));

        ReversibilityCheckResponse resp = reversibleCheckService.checkReversibility(TENANT_A, docId);
        assertThat(resp.remedy()).isEqualTo(ReversibilityRemedy.REMEDY_NEW_REVISION);
        assertThat(resp.reversibleInPlace()).isTrue();
        assertThat(resp.voidAllowed()).isFalse();
        assertThat(resp.deleteAllowed()).isFalse();
        assertThat(resp.ratePeriodRewriteAllowed()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = AmendmentDocumentStatus.class,
            names = {"EXECUTED", "APPLIED", "PARTIALLY_APPLIED", "APPLY_BLOCKED"})
    @DisplayName("post-EXECUTED / applied statuses classify as REMEDY_CORRECTING_AMENDMENT with zero VOID/delete/rewrite")
    void postExecutedIsRemedyCorrectingAmendment(AmendmentDocumentStatus status) {
        UUID docId = UUID.randomUUID();
        AmendmentDocument doc = AmendmentDocument.builder()
                .id(docId).tenantId(TENANT_A).contractId(CONTRACT_ID)
                .status(status).currentRevisionNo(2).deleted(false).build();
        when(documents.findById(docId)).thenReturn(Optional.of(doc));

        ReversibilityCheckResponse resp = reversibleCheckService.checkReversibility(TENANT_A, docId);
        assertThat(resp.remedy()).isEqualTo(ReversibilityRemedy.REMEDY_CORRECTING_AMENDMENT);
        assertThat(resp.reversibleInPlace()).isFalse();
        assertThat(resp.voidAllowed()).isFalse();
        assertThat(resp.deleteAllowed()).isFalse();
        assertThat(resp.ratePeriodRewriteAllowed()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = AmendmentDocumentStatus.class, names = {"WITHDRAWN", "VOID"})
    @DisplayName("terminal statuses classify as TERMINAL_NOT_REVERSIBLE and cross-tenant returns 404")
    void terminalAndCrossTenant(AmendmentDocumentStatus status) {
        UUID docId = UUID.randomUUID();
        AmendmentDocument doc = AmendmentDocument.builder()
                .id(docId).tenantId(TENANT_A).contractId(CONTRACT_ID)
                .status(status).currentRevisionNo(1).deleted(false).build();
        when(documents.findById(docId)).thenReturn(Optional.of(doc));

        ReversibilityCheckResponse resp = reversibleCheckService.checkReversibility(TENANT_A, docId);
        assertThat(resp.remedy()).isEqualTo(ReversibilityRemedy.TERMINAL_NOT_REVERSIBLE);
        assertThat(resp.reversibleInPlace()).isFalse();

        assertThatThrownBy(() -> reversibleCheckService.checkReversibility(TENANT_B, docId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("hold check: DRG-551 exposes no revert endpoint")
    void holdNoRevertEndpoint() {
        assertThat(Arrays.stream(LifecycleDryRunController.class.getDeclaredMethods())
                .flatMap(method -> Arrays.stream(method.getAnnotations()))
                .map(annotation -> annotation.toString()))
                .noneMatch(mapping -> mapping.toLowerCase(Locale.ROOT).contains("/revert"));
    }

    private static Subscription subscription(Long id, UUID tenantId, UUID contractId,
                                             SubscriptionStatus status, long revision) {
        Subscription sub = Subscription.builder()
                .tenantId(tenantId)
                .status(status)
                .commercialRevision(revision)
                .build();
        sub.setId(id);
        ReflectionTestUtils.setField(sub, "contractId", contractId);
        return sub;
    }
}
