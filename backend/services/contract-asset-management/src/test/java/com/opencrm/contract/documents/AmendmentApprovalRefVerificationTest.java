package com.opencrm.contract.documents;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.contract.documents.events.AmendmentEventWriter;
import com.opencrm.contract.domain.documents.ActorType;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentLine;
import com.opencrm.contract.domain.documents.AmendmentDocumentRevision;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.SignaturePolicy;
import com.opencrm.contract.repository.documents.AmendmentCommercialEnvelopeRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.AmendmentOperationReceiptRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-1007 AmendmentWorkflow.approveTx fail-closed ApprovalRefVerifier unit tests")
class AmendmentApprovalRefVerificationTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID CONTRACT_ID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final UUID DOC_ID = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc");
    private static final UUID LIFECYCLE_ID = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd");
    private static final UUID QUOTE_ID = UUID.fromString("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee");
    private static final String CONTRACT_MODIFICATION = "CONTRACT_MODIFICATION";
    /** OQ-560-5 G5-A: the approval row names the continuation quote by uuid, numeric id or quote number. */
    private static final List<String> QUOTE_CANDIDATES = List.of(QUOTE_ID.toString(), "101", "Q-00101");

    private EntityManager entityManager;
    private AmendmentEventWriter events;
    private ApprovalRefVerifier verifier;
    private LegalReviewEvidence evidence;
    private AmendmentWorkflow workflow;
    private AmendmentDocument document;

    @BeforeEach
    void setUp() {
        entityManager = mock(EntityManager.class);
        events = mock(AmendmentEventWriter.class);
        verifier = mock(ApprovalRefVerifier.class);
        evidence = mock(LegalReviewEvidence.class);

        PlatformTransactionManager noOpTx = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };

        workflow = new AmendmentWorkflow(
                entityManager,
                mock(AmendmentDocumentRepository.class),
                mock(AmendmentCommercialEnvelopeRepository.class),
                mock(AmendmentOperationReceiptRepository.class),
                events,
                new ObjectMapper(),
                evidence,
                verifier,
                noOpTx);

        document = AmendmentDocument.builder()
                .id(DOC_ID)
                .tenantId(TENANT)
                .contractId(CONTRACT_ID)
                .lifecycleChangeId(LIFECYCLE_ID)
                .lifecycleChangeRevision(1)
                .provisionalNumber("C-1-P0001")
                .status(AmendmentDocumentStatus.IN_REVIEW)
                .currentRevisionNo(1)
                .signaturePolicy(SignaturePolicy.CLICK_THROUGH)
                .version(1)
                .build();

        Query contractIdQuery = mock(Query.class);
        when(contractIdQuery.setParameter(eq("id"), eq(DOC_ID))).thenReturn(contractIdQuery);
        when(contractIdQuery.getSingleResult()).thenReturn(CONTRACT_ID.toString());

        Query sigPolicyQuery = mock(Query.class);
        when(sigPolicyQuery.setParameter(eq("id"), eq(DOC_ID))).thenReturn(sigPolicyQuery);
        when(sigPolicyQuery.getSingleResult()).thenReturn(SignaturePolicy.CLICK_THROUGH.name());

        when(entityManager.createNativeQuery("select contract_id from amendment_documents where id = :id"))
                .thenReturn(contractIdQuery);
        when(entityManager.createNativeQuery("select signature_policy from amendment_documents where id = :id"))
                .thenReturn(sigPolicyQuery);
        when(entityManager.find(AmendmentDocument.class, DOC_ID, LockModeType.PESSIMISTIC_WRITE))
                .thenReturn(document);

        AmendmentDocumentRevision revision = AmendmentDocumentRevision.builder()
                .documentId(DOC_ID)
                .revisionNo(1)
                .lifecycleChangeRevision(1)
                .targetQuoteId(QUOTE_ID)
                .build();
        when(entityManager.find(eq(AmendmentDocumentRevision.class), any())).thenReturn(revision);
        when(evidence.quoteIdentifiers(QUOTE_ID)).thenReturn(List.of("101", "Q-00101"));
    }

    @Test
    @DisplayName("refuses NOT_FOUND, TENANT_MISMATCH, NOT_APPROVED, SUPERSEDED, and VERIFIER_UNAVAILABLE with HTTP 422 leaving document unchanged")
    void refusesAllUnverifiedOutcomesWith422AndZeroMutation() {
        assertRefused("APR-404", ApprovalRefVerifier.ApprovalRefVerificationResult.notFound(),
                AmendmentWorkflow.APPROVAL_REF_NOT_FOUND);
        assertRefused("APR-403", ApprovalRefVerifier.ApprovalRefVerificationResult.tenantMismatch(),
                AmendmentWorkflow.APPROVAL_REF_TENANT_MISMATCH);
        assertRefused("APR-409", ApprovalRefVerifier.ApprovalRefVerificationResult.notApproved(409L, "PENDING", TENANT.toString()),
                AmendmentWorkflow.APPROVAL_REF_NOT_APPROVED);
        assertRefused("APR-410", ApprovalRefVerifier.ApprovalRefVerificationResult.superseded(410L, TENANT.toString()),
                AmendmentWorkflow.APPROVAL_REF_SUPERSEDED);
        assertRefused("APR-503", ApprovalRefVerifier.ApprovalRefVerificationResult.unavailable(),
                AmendmentWorkflow.APPROVAL_VERIFIER_UNAVAILABLE);
        assertRefused("APR-NULL", null, AmendmentWorkflow.APPROVAL_VERIFIER_UNAVAILABLE);
    }

    @Test
    @DisplayName("refuses an APPROVED ref of the wrong approval type or bound to another quote with HTTP 422")
    void refusesWrongTypeAndWrongQuote() {
        assertRefused("APR-DISCOUNT", ApprovalRefVerifier.ApprovalRefVerificationResult.wrongType(61L, TENANT.toString()),
                AmendmentWorkflow.APPROVAL_REF_WRONG_TYPE);
        assertRefused("APR-OTHER-QUOTE", ApprovalRefVerifier.ApprovalRefVerificationResult.quoteMismatch(62L, TENANT.toString()),
                AmendmentWorkflow.APPROVAL_REF_QUOTE_MISMATCH);
    }

    @Test
    @DisplayName("fails closed with APPROVAL_REF_QUOTE_MISMATCH when the current revision has no target quote to bind")
    void refusesWhenNoTargetQuoteToBind() {
        when(entityManager.find(eq(AmendmentDocumentRevision.class), any())).thenReturn(null);

        assertThatThrownBy(() -> workflow.recordApproval(DOC_ID, 1, "APR-42", context()))
                .isInstanceOf(AmendmentCommandException.class)
                .satisfies(ex -> {
                    AmendmentCommandException ace = (AmendmentCommandException) ex;
                    assertThat(ace.getStatus().value()).isEqualTo(422);
                    assertThat(ace.getErrorCode()).isEqualTo(AmendmentWorkflow.APPROVAL_REF_QUOTE_MISMATCH);
                });
        verify(verifier, never()).verify(any(), any(), any(), any());
        assertThat(document.getStatus()).isEqualTo(AmendmentDocumentStatus.IN_REVIEW);
        assertThat(document.getApprovalRef()).isNull();
    }

    @Test
    @DisplayName("VALID_APPROVED sets approvalRef and transitions IN_REVIEW -> APPROVED")
    @SuppressWarnings("unchecked")
    void validApprovedTransitionsDocumentToApproved() {
        when(verifier.verify(eq("APR-42"), eq(TENANT.toString()), eq(CONTRACT_MODIFICATION), argThat(AmendmentApprovalRefVerificationTest::isQuoteCandidates)))
                .thenReturn(ApprovalRefVerifier.ApprovalRefVerificationResult.validApproved(42L, TENANT.toString()));

        TypedQuery<AmendmentDocumentRevision> revQuery = mock(TypedQuery.class);
        when(revQuery.setParameter(anyString(), any())).thenReturn(revQuery);
        when(revQuery.getResultList()).thenReturn(List.of());
        when(entityManager.createQuery(anyString(), eq(AmendmentDocumentRevision.class))).thenReturn(revQuery);

        TypedQuery<AmendmentDocumentLine> lineQuery = mock(TypedQuery.class);
        when(lineQuery.setParameter(anyString(), any())).thenReturn(lineQuery);
        when(lineQuery.getResultList()).thenReturn(List.of());
        when(entityManager.createQuery(anyString(), eq(AmendmentDocumentLine.class))).thenReturn(lineQuery);

        AmendmentView view = workflow.recordApproval(DOC_ID, 1, "APR-42", context());

        assertThat(view.status()).isEqualTo(AmendmentDocumentStatus.APPROVED);
        assertThat(view.approvalRef()).isEqualTo("APR-42");
        assertThat(document.getStatus()).isEqualTo(AmendmentDocumentStatus.APPROVED);
        assertThat(document.getApprovalRef()).isEqualTo("APR-42");
        verify(verifier).verify(eq("APR-42"), eq(TENANT.toString()), eq(CONTRACT_MODIFICATION),
                argThat(AmendmentApprovalRefVerificationTest::isQuoteCandidates));
    }

    private void assertRefused(
            String ref,
            ApprovalRefVerifier.ApprovalRefVerificationResult result,
            String expectedCode) {
        when(verifier.verify(eq(ref), eq(TENANT.toString()), eq(CONTRACT_MODIFICATION),
                argThat(AmendmentApprovalRefVerificationTest::isQuoteCandidates))).thenReturn(result);

        assertThatThrownBy(() -> workflow.recordApproval(DOC_ID, 1, ref, context()))
                .isInstanceOf(AmendmentCommandException.class)
                .satisfies(ex -> {
                    AmendmentCommandException ace = (AmendmentCommandException) ex;
                    assertThat(ace.getStatus().value()).isEqualTo(422);
                    assertThat(ace.getErrorCode()).isEqualTo(expectedCode);
                });

        assertThat(document.getStatus()).isEqualTo(AmendmentDocumentStatus.IN_REVIEW);
        assertThat(document.getApprovalRef()).isNull();
        verify(entityManager, never()).flush();
    }

    private static boolean isQuoteCandidates(java.util.Collection<String> quoteIds) {
        return quoteIds != null && quoteIds.size() == QUOTE_CANDIDATES.size() && quoteIds.containsAll(QUOTE_CANDIDATES);
    }

    private static CommandContext context() {
        return new CommandContext(TENANT, "user-1", "idem-1", "user-1", ActorType.USER, "ROLE_DEAL_DESK", "corr-1");
    }
}
