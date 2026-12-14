package com.opencrm.quote.evidence;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.approval.ApprovalRequestDto;
import com.opencrm.quote.approval.ApprovalService;
import com.opencrm.quote.approval.ApprovalStatus;
import com.opencrm.quote.approval.ApprovalTier;
import com.opencrm.quote.client.PricingAuditView;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.document.DocumentType;
import com.opencrm.quote.document.QuoteDocument;
import com.opencrm.quote.document.QuoteDocumentRepository;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.thymeleaf.TemplateEngine;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-312 (A3.1..A3.3): Revision-Bound Advisory Evidence Chain, Zero Cross-Subject Reuse & Offline Deterministic Replay")
class RevisionBoundEvidenceChainTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final UUID QUOTE_A_UUID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID QUOTE_B_UUID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final Instant T0 = Instant.parse("2026-12-12T14:00:00Z");

    private QuoteRepository quotes;
    private QuoteLineItemRepository lines;
    private PricingServiceClient pricing;
    private ApprovalService approvals;
    private QuoteDocumentRepository documents;
    private InMemoryAdvisoryEvidenceRepository advisoryRepo;
    private EvidenceChainService service;
    private EvidenceChainController controller;

    @BeforeEach
    void setUp() {
        quotes = mock(QuoteRepository.class);
        lines = mock(QuoteLineItemRepository.class);
        pricing = mock(PricingServiceClient.class);
        approvals = mock(ApprovalService.class);
        documents = mock(QuoteDocumentRepository.class);
        advisoryRepo = new InMemoryAdvisoryEvidenceRepository();
        service = new EvidenceChainService(
                quotes, lines, pricing, approvals, documents, mock(TemplateEngine.class), advisoryRepo);
        controller = new EvidenceChainController(service);

        Quote quoteA = Quote.builder().id(42L).quoteNumber("Q-REV-A").tenantId(TENANT_A)
                .customerExternalId("ACC-1").approvalState(ApprovalState.APPROVED).build();
        quoteA.setUuid(QUOTE_A_UUID.toString());

        when(quotes.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quoteA));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(42L, TENANT_A)).thenReturn(Optional.of(quoteA));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(42L, TENANT_B)).thenReturn(Optional.empty());
        when(quotes.findByUuidAndDeletedFalse(QUOTE_A_UUID.toString())).thenReturn(Optional.of(quoteA));

        QuoteLineItem line = QuoteLineItem.builder().id(1L).lineNumber(1).productName("Enterprise")
                .configurationHash("cfg-hash-1").build();
        line.setCreatedAt(T0);
        when(lines.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(42L)).thenReturn(List.of(line));
        when(pricing.getAuditTrail("Q-REV-A")).thenReturn(List.of(
                new PricingAuditView(1001L, T0.plusSeconds(10), "cfg-hash-1", "PB-2026", "PROC-1", "CAPTURED")));
        when(approvals.getByQuoteId(42L)).thenReturn(List.of(
                ApprovalRequestDto.builder().id(501L).quoteId(42L).tier(ApprovalTier.values()[0])
                        .status(ApprovalStatus.APPROVED).approver("user:approver").requestedAt(T0.plusSeconds(20))
                        .respondedAt(T0.plusSeconds(30)).build()));
        QuoteDocument doc = QuoteDocument.builder().id(901L).quoteId(42L).documentType(DocumentType.PROPOSAL)
                .fileName("Q-REV-A-v2.pdf").build();
        doc.setCreatedAt(T0.plusSeconds(40));
        when(documents.findByQuoteIdAndDeletedFalse(42L)).thenReturn(List.of(doc));
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("A3.1: Zero cross-subject, cross-version, cross-rubric, or cross-tenant reuse even with identical featureHash")
    void a3_1_zeroCrossSubjectCrossVersionCrossRubricOrCrossTenantReuse() {
        QuoteAdvisoryEvidenceRecord quoteARev2 = advisoryRow(
                TENANT_A, QUOTE_A_UUID, 2, "eval-a-v2", AdvisoryEvidenceStatus.CURRENT,
                "rubric-v1", "sha256:rubric-1", "sha256:identical-features", "jev-1.13", "cal-v1",
                "calc-1001", "verdict-2001", "action-3001");
        advisoryRepo.insert(quoteARev2);

        // Exact binding match -> reusable
        assertThat(service.findReusableAdvisoryEvidence(
                TENANT_A, QUOTE_A_UUID, 2, "rubric-v1", "sha256:rubric-1",
                "sha256:identical-features", "jev-1.13", "cal-v1"))
                .isPresent()
                .get()
                .extracting(quoteAdvisoryEvidenceRecord -> quoteAdvisoryEvidenceRecord.advisoryEvaluationId())
                .isEqualTo("eval-a-v2");

        // Different quote (Quote B) with IDENTICAL featureHash -> NEVER reused!
        assertThat(service.findReusableAdvisoryEvidence(
                TENANT_A, QUOTE_B_UUID, 2, "rubric-v1", "sha256:rubric-1",
                "sha256:identical-features", "jev-1.13", "cal-v1")).isEmpty();

        // Different revision (v3 vs v2) -> NEVER reused!
        assertThat(service.findReusableAdvisoryEvidence(
                TENANT_A, QUOTE_A_UUID, 3, "rubric-v1", "sha256:rubric-1",
                "sha256:identical-features", "jev-1.13", "cal-v1")).isEmpty();

        // Different rubric version -> NEVER reused!
        assertThat(service.findReusableAdvisoryEvidence(
                TENANT_A, QUOTE_A_UUID, 2, "rubric-v2", "sha256:rubric-2",
                "sha256:identical-features", "jev-1.13", "cal-v1")).isEmpty();

        // Different tenant -> NEVER reused!
        assertThat(service.findReusableAdvisoryEvidence(
                TENANT_B, QUOTE_A_UUID, 2, "rubric-v1", "sha256:rubric-1",
                "sha256:identical-features", "jev-1.13", "cal-v1")).isEmpty();
    }

    @Test
    @DisplayName("A3.2: Revision query exposes STALE, SUPERSEDED, and QUARANTINED advice read-only without calling any evaluator; cross-tenant denied 404")
    void a3_2_exposesStaleSupersededAndQuarantinedAdviceReadOnlyWithoutEvaluatorAndIsolatesTenants() {
        advisoryRepo.insert(advisoryRow(
                TENANT_A, QUOTE_A_UUID, 2, "eval-stale", AdvisoryEvidenceStatus.STALE,
                "rubric-v1", "sha256:r1", "sha256:f1", "jev-1.13", "cal-1",
                "calc-1001", "verdict-2001", "action-3001"));
        advisoryRepo.insert(advisoryRow(
                TENANT_A, QUOTE_A_UUID, 2, "eval-superseded", AdvisoryEvidenceStatus.SUPERSEDED,
                "rubric-v1", "sha256:r1", "sha256:f2", "jev-1.13", "cal-1",
                "calc-1001", "verdict-2001", "action-3001"));
        advisoryRepo.insert(advisoryRow(
                TENANT_A, QUOTE_A_UUID, 2, "eval-quarantined", AdvisoryEvidenceStatus.QUARANTINED,
                "rubric-v1", "sha256:r1", "sha256:f3", "jev-1.13", "cal-1",
                "calc-1001", "verdict-2001", "action-3001"));

        signIn(TENANT_A, "ACC-1");
        EvidenceChainDto viaUuid = service.getEvidenceChainForRevision(QUOTE_A_UUID, 2);
        assertThat(viaUuid.quoteVersion()).isEqualTo(2);
        assertThat(viaUuid.quoteUuid()).isEqualTo(QUOTE_A_UUID);
        assertThat(viaUuid.evaluatorInvoked()).isFalse();
        assertThat(viaUuid.advisoryEvidence())
                .extracting(quoteAdvisoryEvidenceRecord -> quoteAdvisoryEvidenceRecord.advisoryEvaluationId(), quoteAdvisoryEvidenceRecord -> quoteAdvisoryEvidenceRecord.status())
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("eval-stale", AdvisoryEvidenceStatus.STALE),
                        org.assertj.core.groups.Tuple.tuple("eval-superseded", AdvisoryEvidenceStatus.SUPERSEDED),
                        org.assertj.core.groups.Tuple.tuple("eval-quarantined", AdvisoryEvidenceStatus.QUARANTINED));

        // Controller ?version=2 delegates cleanly to revision-bound query
        EvidenceChainDto viaController = controller.get(42L, 2).getData();
        assertThat(viaController.quoteVersion()).isEqualTo(2);
        assertThat(viaController.advisoryEvidence()).hasSize(3);
        assertThat(viaController.evaluatorInvoked()).isFalse();

        // Cross-tenant query fails closed with 404
        signIn(TENANT_B, null);
        assertThatThrownBy(() -> service.getEvidenceChainForRevision(QUOTE_A_UUID, 2))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> controller.get(42L, 2))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("A3.3: Model-offline replay deterministically traces persisted immutable IDs and reports missing evidence explicitly without fabricating a replacement verdict")
    void a3_3_offlineModelDeterministicTraceAndExplicitMissingEvidenceReporting() {
        // Persist a renewal/quote advisory row that has pricingCalculationId & authorizedActionId,
        // while policyVerdictId was never recorded (missing evidence!) and NO live model/evaluator is online.
        advisoryRepo.insert(advisoryRow(
                TENANT_A, QUOTE_A_UUID, 4, "eval-offline-1", AdvisoryEvidenceStatus.CURRENT,
                "rubric-v2", "sha256:r2", "sha256:f4", "jev-1.13", "cal-2",
                "calc-1001", null, "action-3001"));

        signIn(TENANT_A, "ACC-1");
        EvidenceChainDto replay = service.getEvidenceChainForRevision(QUOTE_A_UUID, 4);

        assertThat(replay.evaluatorInvoked()).isFalse();
        assertThat(replay.advisoryEvidence()).hasSize(1);
        QuoteAdvisoryEvidenceRecord row = replay.advisoryEvidence().getFirst();
        assertThat(row.pricingCalculationId()).isEqualTo("calc-1001");
        assertThat(row.authorizedActionId()).isEqualTo("action-3001");
        assertThat(row.policyVerdictId()).isNull(); // NEVER fabricated!

        // Explicit missing evidence reported and chain marked incomplete
        assertThat(replay.complete()).isFalse();
        assertThat(replay.missingEvidence()).anyMatch(m -> m.contains("policyVerdictId") && m.contains("eval-offline-1"));

        // Revision with NO advisory records at all reports explicit ADVISORY:MISSING (never fabricates verdict)
        EvidenceChainDto noAdvisory = service.getEvidenceChainForRevision(QUOTE_A_UUID, 99);
        assertThat(noAdvisory.evaluatorInvoked()).isFalse();
        assertThat(noAdvisory.advisoryEvidence()).isEmpty();
        assertThat(noAdvisory.complete()).isFalse();
        assertThat(noAdvisory.missingEvidence()).anyMatch(m -> m.contains("ADVISORY:MISSING"));
    }

    private static QuoteAdvisoryEvidenceRecord advisoryRow(
            String tenantId, UUID quoteUuid, int quoteVersion, String evalId, AdvisoryEvidenceStatus status,
            String rubricVersion, String rubricDigest, String featureHash, String evaluatorVersion,
            String calibrationVersion, String pricingCalcId, String policyVerdictId, String authorizedActionId) {
        return new QuoteAdvisoryEvidenceRecord(
                UUID.randomUUID(), tenantId, quoteUuid, quoteVersion, "trace-" + evalId, evalId,
                pricingCalcId, policyVerdictId, authorizedActionId,
                rubricVersion, rubricDigest, featureHash, evaluatorVersion, calibrationVersion,
                "cap-v1", "typesafe/jev", "typesafe/jev", "jev-rel-2026.11", "jev-rel-2026.11",
                "sha256:canonical-" + evalId, status, "{\"score\":82}", T0);
    }

    private static void signIn(String tenantId, String accountId) {
        Jwt.Builder jwt = Jwt.withTokenValue("test-jwt").header("alg", "none").subject("user-1")
                .issuedAt(T0).expiresAt(T0.plusSeconds(3600));
        if (tenantId != null) {
            jwt.claim("tid", tenantId);
        }
        if (accountId != null) {
            jwt.claim("account_id", accountId);
        }
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt.build(), List.of(new SimpleGrantedAuthority("ROLE_DealDesk"))));
    }

    private static final class InMemoryAdvisoryEvidenceRepository extends QuoteAdvisoryEvidenceRepository {
        private final List<QuoteAdvisoryEvidenceRecord> rows = new ArrayList<>();

        InMemoryAdvisoryEvidenceRepository() {
            super(null);
        }

        @Override
        public void insert(QuoteAdvisoryEvidenceRecord record) {
            rows.add(record);
        }

        @Override
        public List<QuoteAdvisoryEvidenceRecord> findByRevision(String tenantId, UUID quoteUuid, int quoteVersion) {
            return rows.stream()
                    .filter(r -> tenantId.equals(r.tenantId())
                            && quoteUuid.equals(r.quoteId())
                            && r.quoteVersion() == quoteVersion)
                    .toList();
        }

        @Override
        public Optional<QuoteAdvisoryEvidenceRecord> findReusableExactMatch(
                String tenantId, UUID quoteUuid, int quoteVersion, String rubricVersion,
                String rubricDigest, String featureHash, String evaluatorVersion, String calibrationVersion) {
            return rows.stream()
                    .filter(r -> r.isReusableFor(tenantId, quoteUuid, quoteVersion,
                            rubricVersion, rubricDigest, featureHash, evaluatorVersion, calibrationVersion))
                    .findFirst();
        }
    }
}
