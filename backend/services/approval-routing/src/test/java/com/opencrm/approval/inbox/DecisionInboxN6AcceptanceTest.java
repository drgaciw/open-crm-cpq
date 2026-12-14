package com.opencrm.approval.inbox;

import com.opencrm.approval.inbox.DecisionInboxModels.DecisionCardStatus;
import com.opencrm.approval.inbox.DecisionInboxModels.DecisionInboxAction;
import com.opencrm.approval.inbox.DecisionInboxModels.DecisionInboxActionResponse;
import com.opencrm.approval.inbox.DecisionInboxModels.DecisionReviewCardView;
import com.opencrm.approval.inbox.DecisionInboxModels.DismissalQualityReason;
import com.opencrm.approval.inbox.DecisionInboxModels.EvidenceCitation;
import com.opencrm.approval.inbox.DecisionInboxModels.PublishDecisionCardRequest;
import com.opencrm.approval.inbox.DecisionInboxModels.RevisionDiffEntry;
import com.opencrm.approval.inbox.DecisionInboxModels.SubmitDecisionInboxActionRequest;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
@DisplayName("DRG-1074 (N6.1..N6.3): Evidence-Based Decision Inbox Service Acceptance Tests")
class DecisionInboxN6AcceptanceTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";
    private static final Instant NOW = Instant.parse("2026-12-12T18:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private InMemoryDecisionInboxRepository repository;
    private DecisionInboxService service;

    @BeforeEach
    void setUp() {
        repository = new InMemoryDecisionInboxRepository();
        service = new DecisionInboxService(repository, FIXED_CLOCK);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("N6.1: seller without approval authority gets strictly PROPOSE_DRAFT/REQUEST_EVIDENCE; APPROVE/DISMISS/ACKNOWLEDGE refused 403; approver gets all 4 advisory actions; zero commercial change")
    void n61SellerWithoutApprovalAuthorityCannotApproveAndCreatesZeroCommercialMutation() {
        DecisionReviewCardView published = publishCard(TENANT_A, "QUOTE", "Q-100", 1, "APPROVE", List.of(), List.of());
        DecisionReviewCardView publishedForEvidence = publishCard(TENANT_A, "QUOTE", "Q-101", 1, "APPROVE", List.of(), List.of());

        authenticateAs("seller-1", TENANT_A, "CPQ.User");
        DecisionReviewCardView view = service.getCard(published.cardId());
        assertThat(view.permittedActions()).containsExactlyInAnyOrder(
                DecisionInboxAction.PROPOSE_DRAFT,
                DecisionInboxAction.REQUEST_EVIDENCE);
        assertThat(view.businessRuleResult().verdict()).isEqualTo("APPROVAL_REQUIRED");
        assertThat(view.modelAdvice().recommendedActionId()).isEqualTo("APPROVE");
        assertThat(view.modelAdvice().autoInvoked()).isFalse();

        // Attempting APPROVE, DISMISS, or ACKNOWLEDGE as a non-approver seller MUST fail closed 403 AUTHORITY_FORBIDDEN
        for (String forbiddenAction : List.of("APPROVE", "DISMISS", "ACKNOWLEDGE")) {
            assertThatThrownBy(() -> service.submitAction(published.cardId(),
                    new SubmitDecisionInboxActionRequest(forbiddenAction, 1, "idem-" + forbiddenAction.toLowerCase(),
                            "DISMISS".equals(forbiddenAction) ? DismissalQualityReason.IRRELEVANT_ADVICE.name() : null,
                            "Non-approver attempt")))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                        assertThat(ex.getErrorCode()).isEqualTo(DecisionInboxService.ERR_AUTHORITY_FORBIDDEN);
                    });
        }
        assertThat(repository.dispositions).isEmpty();

        // Seller CAN submit PROPOSE_DRAFT; routes through owning service with zero approval/commercial change/external comm
        DecisionInboxActionResponse draftResp = service.submitAction(published.cardId(),
                new SubmitDecisionInboxActionRequest("PROPOSE_DRAFT", 1, "idem-draft-1", null, "Prepare draft for DealDesk"));
        assertThat(draftResp.action()).isEqualTo(DecisionInboxAction.PROPOSE_DRAFT);
        assertThat(draftResp.routedOwningService()).isEqualTo("quote-service:draft-proposal");
        assertThat(draftResp.commercialMutationCreated()).isFalse();
        assertThat(draftResp.approvalCreated()).isFalse();
        assertThat(draftResp.externalCommunicationSent()).isFalse();
        assertThat(draftResp.duplicateReplay()).isFalse();

        // Seller CAN also submit REQUEST_EVIDENCE with zero approval/commercial change/external comm
        DecisionInboxActionResponse evidenceResp = service.submitAction(publishedForEvidence.cardId(),
                new SubmitDecisionInboxActionRequest("REQUEST_EVIDENCE", 1, "idem-evidence-1", null, "Need signed commitment"));
        assertThat(evidenceResp.action()).isEqualTo(DecisionInboxAction.REQUEST_EVIDENCE);
        assertThat(evidenceResp.routedOwningService()).isEqualTo("quote-service:evidence-request");
        assertThat(evidenceResp.commercialMutationCreated()).isFalse();
        assertThat(evidenceResp.approvalCreated()).isFalse();
        assertThat(evidenceResp.externalCommunicationSent()).isFalse();

        // Approver (DealDesk) receives all 4 advisory inbox actions (still never binding APPROVE/REJECT)
        authenticateAs("dealdesk-1", TENANT_A, "DealDesk");
        DecisionReviewCardView approverView = service.getCard(published.cardId());
        assertThat(approverView.permittedActions()).containsExactlyInAnyOrder(
                DecisionInboxAction.PROPOSE_DRAFT,
                DecisionInboxAction.REQUEST_EVIDENCE,
                DecisionInboxAction.ACKNOWLEDGE,
                DecisionInboxAction.DISMISS);
    }

    @Test
    @DisplayName("N6.2: newer revision invalidates stale card with revision diff, current revision accepts at most 1 action idempotently, and DISMISS links separate quality telemetry")
    void n62StaleRevisionInvalidationIdempotentSubmitAndSeparateDismissalQualityTelemetry() {
        DecisionReviewCardView v1 = publishCard(TENANT_A, "QUOTE", "Q-200", 1, "PROPOSE_DRAFT", List.of(), List.of());

        // Revision 2 arrives with explicit diff while reviewer still holds v1 card
        DecisionReviewCardView v2 = publishCard(TENANT_A, "QUOTE", "Q-200", 2, "REQUEST_EVIDENCE",
                List.of(),
                List.of(new RevisionDiffEntry("discountPct", "18.0%", "26.5%")));

        authenticateAs("dealdesk-1", TENANT_A, "DealDesk");

        // Acting against stale v1 card fails 409 STALE_CARD_REVISION carrying revisionDiff
        assertThatThrownBy(() -> service.submitAction(v1.cardId(),
                new SubmitDecisionInboxActionRequest("ACKNOWLEDGE", 1, "idem-stale-1", null, "ok")))
                .isInstanceOfSatisfying(StaleDecisionCardException.class, ex -> {
                    assertThat(ex.getConflict().expectedSubjectRevision()).isEqualTo(1);
                    assertThat(ex.getConflict().currentSubjectRevision()).isEqualTo(2);
                    assertThat(ex.getConflict().revisionDiff()).hasSize(1);
                    assertThat(ex.getConflict().revisionDiff().get(0).field()).isEqualTo("discountPct");
                    assertThat(ex.getConflict().revisionDiff().get(0).currentValue()).isEqualTo("26.5%");
                });

        // DISMISS without reason fails 422 DISMISSAL_REASON_REQUIRED
        assertThatThrownBy(() -> service.submitAction(v2.cardId(),
                new SubmitDecisionInboxActionRequest("DISMISS", 2, "idem-dismiss-bad", null, "no reason")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(DecisionInboxService.ERR_DISMISSAL_REASON_REQUIRED);
                });

        // First DISMISS on v2 succeeds and links separate evaluation quality telemetry
        DecisionInboxActionResponse first = service.submitAction(v2.cardId(),
                new SubmitDecisionInboxActionRequest("DISMISS", 2, "idem-dismiss-1",
                        DismissalQualityReason.IRRELEVANT_ADVICE.name(), "Already covered by MSA"));
        assertThat(first.action()).isEqualTo(DecisionInboxAction.DISMISS);
        assertThat(first.duplicateReplay()).isFalse();
        assertThat(first.telemetryId()).isNotNull();
        assertThat(first.dismissalReasonCode()).isEqualTo("IRRELEVANT_ADVICE");
        assertThat(repository.dispositions).hasSize(1);
        assertThat(repository.telemetryRows).hasSize(1);
        assertThat(repository.telemetryRows.get(0).advisoryEvaluationId()).isEqualTo("eval-Q-200-v2");

        // Duplicate click with same idempotencyKey returns idempotent replay with ZERO duplicate rows
        DecisionInboxActionResponse replay = service.submitAction(v2.cardId(),
                new SubmitDecisionInboxActionRequest("DISMISS", 2, "idem-dismiss-1",
                        DismissalQualityReason.IRRELEVANT_ADVICE.name(), "Already covered by MSA"));
        assertThat(replay.duplicateReplay()).isTrue();
        assertThat(replay.dispositionId()).isEqualTo(first.dispositionId());
        assertThat(repository.dispositions).hasSize(1);
        assertThat(repository.telemetryRows).hasSize(1);

        // Second distinct action on the same revision is refused 409 REVISION_ALREADY_ACTIONED
        assertThatThrownBy(() -> service.submitAction(v2.cardId(),
                new SubmitDecisionInboxActionRequest("ACKNOWLEDGE", 2, "idem-second-distinct", null, "dup")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(DecisionInboxService.ERR_REVISION_ALREADY_ACTIONED);
                });
    }

    @Test
    @DisplayName("N6.3: action-ID-only model response maps to approved label with zero synthesized rationale; restricted files are omitted for unauthorized reviewers; tenant isolation enforced")
    void n63ActionIdOnlyLabelMappingAndRestrictedCitationRedaction() {
        List<EvidenceCitation> citations = List.of(
                new EvidenceCitation("cit-public", "Standard Price Book", "doc:pb-2026", null,
                        "List price $100/seat", "https://docs.internal/pricebook"),
                new EvidenceCitation("cit-cfo", "Board Margin Floor Memo", "doc:cfo-secret-99",
                        EntraRoleAuthorities.authorityFor("CFO"),
                        "Confidential 42% floor", "https://vault.internal/cfo-secret-99"));

        DecisionReviewCardView published = publishCard(TENANT_A, "QUOTE", "Q-300", 1, "PROPOSE_DRAFT", citations, List.of());

        // Seller (CPQ.User) lacks ROLE_CFO -> restricted citation MUST be completely omitted (zero metadata/URL/content!)
        authenticateAs("seller-1", TENANT_A, "CPQ.User");
        DecisionReviewCardView sellerView = service.getCard(published.cardId());
        assertThat(sellerView.modelAdvice().recommendedActionId()).isEqualTo("PROPOSE_DRAFT");
        assertThat(sellerView.modelAdvice().approvedActionLabel()).isEqualTo("Propose Draft Revision");
        assertThat(sellerView.modelAdvice().autoInvoked()).isFalse();
        assertThat(sellerView.authorizedEvidence()).hasSize(1);
        assertThat(sellerView.authorizedEvidence().get(0).citationId()).isEqualTo("cit-public");
        assertThat(sellerView.redactedEvidenceCount()).isEqualTo(1);
        assertThat(sellerView.toString()).doesNotContain("Board Margin Floor Memo", "cfo-secret-99", "Confidential 42% floor");

        // CFO sees both citations
        authenticateAs("cfo-1", TENANT_A, "CFO");
        DecisionReviewCardView cfoView = service.getCard(published.cardId());
        assertThat(cfoView.authorizedEvidence()).hasSize(2);
        assertThat(cfoView.redactedEvidenceCount()).isZero();

        // Cross-tenant reviewer cannot read Tenant A card
        authenticateAs("cfo-b", TENANT_B, "CFO");
        assertThat(service.listCards()).isEmpty();
    }

    private DecisionReviewCardView publishCard(
            String tenantId, String subjectType, String subjectId, int revision,
            String modelActionId, List<EvidenceCitation> citations, List<RevisionDiffEntry> diff) {
        return service.publishCard(new PublishDecisionCardRequest(
                tenantId,
                subjectType,
                subjectId,
                revision,
                "Should quote " + subjectId + " proceed with requested discount?",
                "APPROVAL_REQUIRED",
                "DEAL_DESK",
                List.of("DISCOUNT_EXCEEDS_GUARDRAIL"),
                modelActionId,
                new BigDecimal("0.8600"),
                "typesafe/jev-1.13",
                "eval-" + subjectId + "-v" + revision,
                citations,
                List.of("Customer multi-year commitment letter"),
                List.of("Reduce discount to 15%", "Request 24-month term"),
                diff,
                NOW.plusSeconds(86400)));
    }

    private static void authenticateAs(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok-" + oid)
                .header("alg", "RS256")
                .subject(oid)
                .claim("oid", oid)
                .claim("tid", tenantId)
                .issuedAt(NOW)
                .expiresAt(NOW.plusSeconds(3600))
                .build();
        List<SimpleGrantedAuthority> authorities = Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor)
                .map(SimpleGrantedAuthority::new)
                .toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, authorities, oid));
    }

    private static final class InMemoryDecisionInboxRepository extends DecisionInboxRepository {
        private final Map<UUID, StoredCardRow> cards = new LinkedHashMap<>();
        private final List<StoredDispositionRow> dispositions = new ArrayList<>();
        private final List<StoredTelemetryRow> telemetryRows = new ArrayList<>();

        InMemoryDecisionInboxRepository() {
            super(null);
        }

        @Override
        public void markPriorOpenCardsStale(String tenantId, String subjectType, String subjectId, int newRevision, Instant now) {
            cards.replaceAll((id, row) -> row.tenantId().equals(tenantId)
                    && row.subjectType().equals(subjectType)
                    && row.subjectId().equals(subjectId)
                    && row.subjectRevision() < newRevision
                    && row.status() == DecisionCardStatus.OPEN
                    ? row.withStatus(DecisionCardStatus.STALE, now)
                    : row);
        }

        @Override
        public void insertCard(StoredCardRow row) {
            cards.put(row.id(), row);
        }

        @Override
        public Optional<StoredCardRow> findCardById(String tenantId, UUID cardId) {
            StoredCardRow row = cards.get(cardId);
            return row != null && row.tenantId().equals(tenantId) ? Optional.of(row) : Optional.empty();
        }

        @Override
        public Optional<StoredCardRow> findLatestCardForSubject(String tenantId, String subjectType, String subjectId) {
            return cards.values().stream()
                    .filter(r -> r.tenantId().equals(tenantId)
                            && r.subjectType().equals(subjectType)
                            && r.subjectId().equals(subjectId))
                    .max(java.util.Comparator.comparingInt(StoredCardRow::subjectRevision));
        }

        @Override
        public List<StoredCardRow> listTenantCards(String tenantId) {
            return cards.values().stream()
                    .filter(r -> r.tenantId().equals(tenantId))
                    .sorted(java.util.Comparator.comparing(StoredCardRow::createdAt).reversed())
                    .toList();
        }

        @Override
        public void updateCardStatus(String tenantId, UUID cardId, DecisionCardStatus status, Instant now) {
            StoredCardRow existing = cards.get(cardId);
            if (existing != null && existing.tenantId().equals(tenantId)) {
                cards.put(cardId, existing.withStatus(status, now));
            }
        }

        @Override
        public Optional<StoredDispositionRow> findDispositionByIdempotencyKey(String tenantId, UUID cardId, String idempotencyKey) {
            return dispositions.stream()
                    .filter(d -> d.tenantId().equals(tenantId)
                            && d.cardId().equals(cardId)
                            && d.idempotencyKey().equals(idempotencyKey))
                    .findFirst();
        }

        @Override
        public Optional<StoredDispositionRow> findDispositionForRevision(String tenantId, UUID cardId, int subjectRevision) {
            return dispositions.stream()
                    .filter(d -> d.tenantId().equals(tenantId)
                            && d.cardId().equals(cardId)
                            && d.subjectRevision() == subjectRevision)
                    .findFirst();
        }

        @Override
        public void insertDisposition(StoredDispositionRow row) {
            dispositions.add(row);
        }

        @Override
        public void insertDismissalTelemetry(StoredTelemetryRow row) {
            telemetryRows.add(row);
        }

        @Override
        public Optional<StoredTelemetryRow> findTelemetryByDispositionId(String tenantId, UUID dispositionId) {
            return telemetryRows.stream()
                    .filter(t -> t.tenantId().equals(tenantId) && t.dispositionId().equals(dispositionId))
                    .findFirst();
        }
    }
}
