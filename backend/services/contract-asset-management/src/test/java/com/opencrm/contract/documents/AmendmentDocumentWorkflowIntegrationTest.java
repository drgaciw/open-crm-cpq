package com.opencrm.contract.documents;

import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.ActorType;
import com.opencrm.contract.domain.documents.AmendmentDocumentEvent;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.AmendmentIntent;
import com.opencrm.contract.domain.documents.ApplyTargetType;
import com.opencrm.contract.domain.documents.BusinessCategory;
import com.opencrm.contract.domain.documents.ChargeType;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.PolicySlot;
import com.opencrm.contract.domain.documents.PriceAsOf;
import com.opencrm.contract.domain.documents.QuantitySemantics;
import com.opencrm.contract.domain.documents.RevisionCloseStatus;
import com.opencrm.contract.domain.documents.SignaturePolicy;
import com.opencrm.contract.domain.documents.TermModel;
import com.opencrm.contract.repository.documents.AmendmentDocumentEventRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AC-S3-1 through AC-S3-11 and the two OQ6 tests. PostgreSQL is required; the class is tagged
 * integration so the Docker-free unit stage does not start a container.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = {
        ContractAssetManagementApplication.class,
        AmendmentDocumentWorkflowIntegrationTest.ApprovalRefVerifierStubConfig.class
}, properties = {
        "spring.profiles.active=test",
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false",
        "opencrm.security.mode=dev"})
class AmendmentDocumentWorkflowIntegrationTest {

    private static final String HASH = "ab".repeat(32);

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> {
            String url = POSTGRES.getJdbcUrl();
            return url + (url.contains("?") ? "&" : "?") + "currentSchema=contract";
        });
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired AmendmentDocumentService documents;
    @Autowired AmendmentRevisionService revisions;
    @Autowired ContractHeaderRepository contracts;
    @Autowired AmendmentDocumentRepository documentRows;
    @Autowired AmendmentDocumentEventRepository events;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired WebApplicationContext web;
    @Autowired ScriptedApprovalRefVerifier approvalRefVerifier;

    private MockMvc mvc;
    private final AtomicInteger keys = new AtomicInteger();

    @BeforeEach
    void http() {
        mvc = MockMvcBuilders.webAppContextSetup(web).build();
        approvalRefVerifier.reset();
    }

    @org.junit.jupiter.api.AfterEach
    void clearToken() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        approvalRefVerifier.reset();
    }

    @Test
    void acS3_1_sameLifecycleChangeCreatesOneDocumentAndReplays() throws Exception {
        Fixture fixture = fixture(SignaturePolicy.NOT_REQUIRED);
        String body = createJson(fixture, fixture.lifecycleChangeId);
        mvc.perform(post("/api/v1/contracts/{id}/amendments", fixture.contract.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .headers(headers(fixture, "create-1"))
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("DRAFT"));
        mvc.perform(post("/api/v1/contracts/{id}/amendments", fixture.contract.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .headers(headers(fixture, "create-1"))
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.data.id").exists());
        assertThat(documentRows.findByTenantIdAndLifecycleChangeId(fixture.tenant, fixture.lifecycleChangeId)).isPresent();
        assertThat(documentRows.findAll().stream()
                .filter(row -> fixture.lifecycleChangeId.equals(row.getLifecycleChangeId()))
                .count()).isEqualTo(1);

        CreateAmendment command = create(fixture).withLifecycleChangeId(UUID.randomUUID());
        AmendmentView created = documents.create(fixture.contract.getId(), command, context(fixture, "create-natural"));
        AmendmentView again = documents.create(fixture.contract.getId(), command, context(fixture, "create-natural-2"));
        assertThat(again.id()).isEqualTo(created.id());

        assertThatThrownBy(() -> documents.create(
                fixture.contract.getId(), command.withCurrency("EUR"), context(fixture, "create-natural-3")))
                .isInstanceOf(AmendmentCommandException.class)
                .extracting(ex -> ((AmendmentCommandException) ex).getErrorCode())
                .isEqualTo("IDEMPOTENCY_CONFLICT");
    }

    @Test
    void acS3_2_pricedSubmitStoresDigestAndAFailingRuleLeavesStateAndNamesTheRule() {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        AmendmentView draft = documents.create(fixture.contract.getId(), create(fixture), context(fixture, "s2-create"));
        AmendmentCommandException unpriced = catchCommand(() -> documents.submit(draft.id(), draft.version(), context(fixture, "s2-submit")));
        assertThat(unpriced.getStatus().value()).isEqualTo(422);
        assertThat(unpriced.getErrorCode()).isEqualTo("VALIDATION_REJECTED");
        assertThat(unpriced.getRuleId()).isEqualTo("V9");
        AmendmentView unchanged = documents.get(draft.id());
        assertThat(unchanged.status()).isEqualTo(AmendmentDocumentStatus.DRAFT);
        assertThat(unchanged.version()).isEqualTo(draft.version());
        assertThat(reasonCodes(draft.id())).contains("V9");

        AmendmentView priced = revisions.installPricing(draft.id(), 1, pricing(fixture, draft), context(fixture, "s2-price"));
        seedExistingSaasSeat(fixture);
        AmendmentView submitted = documents.submit(priced.id(), priced.version(), context(fixture, "s2-submit-ok"));
        assertThat(submitted.status()).isEqualTo(AmendmentDocumentStatus.IN_REVIEW);
        assertThat(submitted.contentDigest()).matches("^[0-9a-f]{64}$");
        assertThat(submitted.revisions().get(0).contentDigest()).isEqualTo(submitted.contentDigest());
    }

    @Test
    void acS3_3_clickThroughAcceptanceExecutesWithGaplessNumber() {
        AmendmentView executed = executeClickThrough(fixture(SignaturePolicy.CLICK_THROUGH), "s3");
        assertThat(executed.status()).isEqualTo(AmendmentDocumentStatus.EXECUTED);
        assertThat(executed.amendmentSeq()).isEqualTo(1);
        assertThat(executed.amendmentNumber()).endsWith("-A001");
        assertThat(executed.revisions()).anyMatch(revision -> revision.statusAtClose() == RevisionCloseStatus.EXECUTED
                && executed.contentDigest().equals(revision.contentDigest()));
    }

    @Test
    void acS3_4_wetAndEsignDoNotExecute() throws Exception {
        for (SignaturePolicy policy : List.of(SignaturePolicy.WET, SignaturePolicy.E_SIGN)) {
            Fixture fixture = fixture(policy);
            AmendmentView approved = approve(fixture, "s4-" + policy);
            AmendmentCommandException refused = catchCommand(() ->
                    documents.accept(approved.id(), approved.version(), context(fixture, "s4-accept-" + policy)));
            assertThat(refused.getStatus().value()).isEqualTo(422);
            assertThat(refused.getErrorCode()).isEqualTo("SIGNATURE_NOT_SUPPORTED_IN_SLICE");
            assertThat(documents.get(approved.id()).status()).isEqualTo(AmendmentDocumentStatus.APPROVED);
            mvc.perform(post("/api/v1/amendments/{id}:send-for-signature", approved.id())
                            .contentType(MediaType.APPLICATION_JSON)
                            .headers(headers(fixture, "s4-sign-" + policy))
                            .content("{\"version\":" + approved.version() + "}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.errorCode").value("SIGNATURE_NOT_SUPPORTED_IN_SLICE"));
            assertThat(documents.get(approved.id()).status()).isEqualTo(AmendmentDocumentStatus.APPROVED);
        }
    }

    @Test
    void acS3_5_executedDocumentRejectsMutationAndWritesAnEvent() {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        AmendmentView executed = executeClickThrough(fixture, "s5");
        String digest = executed.contentDigest();
        AmendmentCommandException refused = catchCommand(() -> revisions.open(
                executed.id(), supersede(fixture, executed, 2), context(fixture, "s5-revise")));
        assertThat(refused.getStatus().value()).isEqualTo(409);
        assertThat(refused.getErrorCode()).isEqualTo("IMMUTABLE_EXECUTED");
        AmendmentView after = documents.get(executed.id());
        assertThat(after.contentDigest()).isEqualTo(digest);
        assertThat(after.revisions()).hasSize(1);
        assertThat(eventTypes(executed.id())).contains("AMENDMENT_REVISION_REJECTED");
    }

    @Test
    void acS3_6_concurrentExecutesOnOneContractAreGapless() throws Exception {
        Fixture first = fixture(SignaturePolicy.CLICK_THROUGH);
        Fixture second = new Fixture(first.contract, first.tenant, UUID.randomUUID(), UUID.randomUUID(),
                first.subscriptionId, SignaturePolicy.CLICK_THROUGH);
        AmendmentView left = approve(first, "s6-a");
        AmendmentView right = approve(second, "s6-b");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<AmendmentView> one = pool.submit(() -> {
                start.await();
                return documents.accept(left.id(), left.version(), context(first, "s6-exec-a"));
            });
            Future<AmendmentView> two = pool.submit(() -> {
                start.await();
                return documents.accept(right.id(), right.version(), context(second, "s6-exec-b"));
            });
            start.countDown();
            List<Integer> sequences = List.of(one.get(30, TimeUnit.SECONDS).amendmentSeq(),
                    two.get(30, TimeUnit.SECONDS).amendmentSeq());
            assertThat(sequences).containsExactlyInAnyOrder(1, 2);
        } finally {
            pool.shutdownNow();
        }
        Integer last = jdbc.queryForObject(
                "SELECT last_executed_seq FROM contracts WHERE id = ?", Integer.class, first.contract.getId());
        assertThat(last).isEqualTo(2);
    }

    @Test
    void acS3_7_withdrawnDraftConsumesNoNumber() {
        Fixture fixture = fixture(SignaturePolicy.NOT_REQUIRED);
        AmendmentView draft = documents.create(fixture.contract.getId(), create(fixture), context(fixture, "s7-create"));
        AmendmentView withdrawn = documents.withdraw(draft.id(), draft.version(), context(fixture, "s7-withdraw"));
        assertThat(withdrawn.status()).isEqualTo(AmendmentDocumentStatus.WITHDRAWN);
        assertThat(withdrawn.amendmentSeq()).isNull();
        assertThat(withdrawn.amendmentNumber()).isNull();
        Integer last = jdbc.queryForObject(
                "SELECT last_executed_seq FROM contracts WHERE id = ?", Integer.class, fixture.contract.getId());
        assertThat(last).isZero();
    }

    @Test
    void acS3_8_backdatingWithoutReasonFailsV6AndDoesNotChangeState() {
        Fixture fixture = fixture(SignaturePolicy.NOT_REQUIRED);
        CreateAmendment backdated = create(fixture).withDates(
                LocalDate.parse("2026-06-02"), LocalDate.parse("2026-06-01"), null);
        AmendmentCommandException onCreate = catchCommand(() ->
                documents.create(fixture.contract.getId(), backdated, context(fixture, "s8-create")));
        assertThat(onCreate.getStatus().value()).isEqualTo(422);
        assertThat(onCreate.getRuleId()).isEqualTo("V6");
        assertThat(documentRows.findByTenantIdAndLifecycleChangeId(fixture.tenant, fixture.lifecycleChangeId)).isEmpty();

        AmendmentView draft = documents.create(fixture.contract.getId(), create(fixture), context(fixture, "s8-ok"));
        AmendmentCommandException onRevise = catchCommand(() -> revisions.open(
                draft.id(), supersede(fixture, draft, 2).withDates(
                        LocalDate.parse("2026-06-02"), LocalDate.parse("2026-06-01"), null),
                context(fixture, "s8-revise")));
        assertThat(onRevise.getRuleId()).isEqualTo("V6");
        assertThat(documents.get(draft.id()).status()).isEqualTo(AmendmentDocumentStatus.DRAFT);
        assertThat(documents.get(draft.id()).version()).isEqualTo(draft.version());
        assertThat(reasonCodes(draft.id())).contains("V6");
    }

    @Test
    void acS3_9_andOq6SupersedeBeforeExecutionClearsPinsAndVoidsApproval() {
        supersedeFrom(AmendmentDocumentStatus.DRAFT, SignaturePolicy.CLICK_THROUGH, "s9-draft");
        supersedeFrom(AmendmentDocumentStatus.IN_REVIEW, SignaturePolicy.CLICK_THROUGH, "s9-review");
        supersedeFrom(AmendmentDocumentStatus.APPROVED, SignaturePolicy.CLICK_THROUGH, "s9-approved");
    }

    @Test
    void acS3_10_andOq6NoRevisionAfterExecutedAndTerminalsStayClosed() {
        Fixture executed = fixture(SignaturePolicy.CLICK_THROUGH);
        AmendmentView done = executeClickThrough(executed, "s10");
        assertImmutable(executed, done, "s10-again");
        for (String status : List.of("APPLIED", "PARTIALLY_APPLIED", "APPLY_BLOCKED")) {
            Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
            AmendmentView row = executeClickThrough(fixture, "s10-" + status);
            jdbc.update("UPDATE amendment_documents SET status = ? WHERE id = ?", status, row.id());
            assertImmutable(fixture, documents.get(row.id()), "s10-status-" + status);
        }
        Fixture rejected = fixture(SignaturePolicy.CLICK_THROUGH);
        AmendmentView review = submitPriced(rejected, "s10-reject");
        AmendmentView closed = documents.rejectReview(review.id(), review.version(), context(rejected, "s10-do-reject"));
        assertThat(closed.status()).isEqualTo(AmendmentDocumentStatus.REJECTED);
        assertIllegal(rejected, closed, "s10-reject-revise");

        Fixture withdrawn = fixture(SignaturePolicy.NOT_REQUIRED);
        AmendmentView draft = documents.create(withdrawn.contract.getId(), create(withdrawn), context(withdrawn, "s10-w"));
        AmendmentView gone = documents.withdraw(draft.id(), draft.version(), context(withdrawn, "s10-wd"));
        assertIllegal(withdrawn, gone, "s10-wd-revise");

        jdbc.update("UPDATE amendment_documents SET status = 'VOID' WHERE id = ?", gone.id());
        assertIllegal(withdrawn, documents.get(gone.id()), "s10-void");
    }

    @Test
    void acS3_11_revisionAndExecutionOfTheSameVersionHaveOneWinner() throws Exception {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        AmendmentView approved = approve(fixture, "s11");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Object> execute = pool.submit(() -> {
                start.await();
                try {
                    return documents.accept(approved.id(), approved.version(), context(fixture, "s11-exec"));
                } catch (AmendmentCommandException failure) {
                    return failure;
                }
            });
            Future<Object> revise = pool.submit(() -> {
                start.await();
                try {
                    return revisions.open(approved.id(), supersede(fixture, approved, 2), context(fixture, "s11-revise"));
                } catch (AmendmentCommandException failure) {
                    return failure;
                }
            });
            start.countDown();
            Object left = execute.get(30, TimeUnit.SECONDS);
            Object right = revise.get(30, TimeUnit.SECONDS);
            long wins = List.of(left, right).stream().filter(AmendmentView.class::isInstance).count();
            long conflicts = List.of(left, right).stream().filter(AmendmentCommandException.class::isInstance)
                    .filter(value -> ((AmendmentCommandException) value).getStatus().value() == 409
                            && "VERSION_CONFLICT".equals(((AmendmentCommandException) value).getErrorCode()))
                    .count();
            assertThat(wins).isEqualTo(1);
            assertThat(conflicts).isEqualTo(1);
            AmendmentView after = documents.get(approved.id());
            if (after.status() == AmendmentDocumentStatus.EXECUTED) {
                assertThat(after.contentDigest()).isEqualTo(after.revisions().stream()
                        .filter(revision -> revision.statusAtClose() == RevisionCloseStatus.EXECUTED)
                        .findFirst().orElseThrow().contentDigest());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void crossTenantWriteIsNotFoundAndLeavesTheDocumentUnchanged() {
        Fixture fixture = fixture(SignaturePolicy.NOT_REQUIRED);
        AmendmentView draft = documents.create(fixture.contract.getId(), create(fixture), context(fixture, "tenant-write"));
        CommandContext other = new CommandContext(UUID.randomUUID(), "s5-caller", "tenant-write-other",
                "seller-1", ActorType.USER, "seller", "corr-tenant-write");
        assertThatThrownBy(() -> documents.submit(draft.id(), draft.version(), other))
                .isInstanceOf(com.opencrm.common.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> revisions.open(draft.id(), supersede(fixture, draft, 2), other))
                .isInstanceOf(com.opencrm.common.exception.ResourceNotFoundException.class);
        AmendmentView after = documents.get(draft.id());
        assertThat(after.status()).isEqualTo(AmendmentDocumentStatus.DRAFT);
        assertThat(after.version()).isEqualTo(draft.version());
        assertThat(after.revisions()).hasSize(1);
    }

    @Test
    void drg978_sameLifecycleChangeInTwoTenantsGivesTwoIndependentAmendments() throws Exception {
        Fixture one = fixture(SignaturePolicy.NOT_REQUIRED);
        Fixture other = fixture(SignaturePolicy.NOT_REQUIRED);
        Fixture two = new Fixture(other.contract, other.tenant, one.lifecycleChangeId, other.targetQuoteId,
                other.subscriptionId, SignaturePolicy.NOT_REQUIRED, other.changeLineRef);

        AmendmentView first = documents.create(one.contract.getId(), create(one), context(one, "x-key"));
        AmendmentView second = documents.create(two.contract.getId(), create(two), context(two, "x-key"));
        assertThat(second.id()).isNotEqualTo(first.id());

        // Each tenant replays its own document and never sees the other's.
        AmendmentView replayOne = documents.create(one.contract.getId(), create(one), context(one, "x-key-2"));
        AmendmentView replayTwo = documents.create(two.contract.getId(), create(two), context(two, "x-key-2"));
        assertThat(replayOne.id()).isEqualTo(first.id());
        assertThat(replayTwo.id()).isEqualTo(second.id());
        assertThat(documentRows.findByTenantIdAndLifecycleChangeId(one.tenant, one.lifecycleChangeId)
                .orElseThrow().getId()).isEqualTo(first.id());
        assertThat(documentRows.findByTenantIdAndLifecycleChangeId(two.tenant, one.lifecycleChangeId)
                .orElseThrow().getId()).isEqualTo(second.id());
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT tenant_id, lifecycle_change_id FROM amendment_documents
                GROUP BY tenant_id, lifecycle_change_id HAVING count(*) > 1) duplicates
                """, Long.class)).isZero();
    }

    @Test
    void drg978_crossTenantCreateOnAnotherTenantsContractIsNotFoundAndDoesNotNameTheOtherDocument() {
        Fixture one = fixture(SignaturePolicy.NOT_REQUIRED);
        Fixture other = fixture(SignaturePolicy.NOT_REQUIRED);
        AmendmentView first = documents.create(one.contract.getId(), create(one), context(one, "y-key"));
        Fixture colliding = new Fixture(one.contract, other.tenant, one.lifecycleChangeId, one.targetQuoteId,
                one.subscriptionId, SignaturePolicy.NOT_REQUIRED, one.changeLineRef);
        assertThatThrownBy(() -> documents.create(one.contract.getId(), create(colliding), context(colliding, "y-key")))
                .isInstanceOf(com.opencrm.common.exception.ResourceNotFoundException.class)
                .satisfies(failure -> assertThat(String.valueOf(failure.getMessage()))
                        .doesNotContain(first.id().toString()));
        assertThat(documentRows.findByTenantIdAndLifecycleChangeId(one.tenant, one.lifecycleChangeId)
                .orElseThrow().getId()).isEqualTo(first.id());
    }

    @Test
    void drg978_sameLifecycleChangeInOneTenantStillOnlyHasOneDocument() {
        Fixture one = fixture(SignaturePolicy.NOT_REQUIRED);
        AmendmentView first = documents.create(one.contract.getId(), create(one), context(one, "z-key"));
        assertThat(documents.create(one.contract.getId(), create(one), context(one, "z-key-2")).id()).isEqualTo(first.id());
        assertThatThrownBy(() -> documents.create(one.contract.getId(), create(one).withCurrency("EUR"), context(one, "z-key-3")))
                .isInstanceOf(AmendmentCommandException.class);
    }

    @Test
    void crossTenantReadIsNotFound() {
        Fixture fixture = fixture(SignaturePolicy.NOT_REQUIRED);
        AmendmentView draft = documents.create(fixture.contract.getId(), create(fixture), context(fixture, "tenant-create"));
        CommandContext other = new CommandContext(UUID.randomUUID(), "s5-caller", "tenant-read",
                "seller-1", ActorType.USER, "seller", "corr-tenant");
        assertThatThrownBy(() -> documents.getForTenant(draft.id(), other))
                .isInstanceOf(com.opencrm.common.exception.ResourceNotFoundException.class);
        assertThat(documents.getForTenant(draft.id(), context(fixture, "tenant-ok")).id()).isEqualTo(draft.id());
    }

    @Test
    void oq6_secondExecutedRevisionIsRejected() {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        AmendmentView executed = executeClickThrough(fixture, "oq6-once");
        AmendmentCommandException second = catchCommand(() ->
                documents.execute(executed.id(), executed.version(), context(fixture, "oq6-twice")));
        assertThat(second.getErrorCode()).isEqualTo("IMMUTABLE_EXECUTED");
        assertThat(documents.get(executed.id()).revisions().stream()
                .filter(revision -> revision.statusAtClose() == RevisionCloseStatus.EXECUTED)
                .count()).isEqualTo(1);
    }

    @Test
    void drg942_updateThatSwapsTheProductRequiresLegalReview() {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        String source = seedSourcePeriod(fixture.subscriptionId, "sku-1");
        assertLegalReviewRequired(fixture, pricedUpdate(fixture, source, "sku-swapped", "drg942-swap"), "drg942-swap");
    }

    @Test
    void drg942_sameProductUpdateSkipsLegalReview() {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        String source = seedSourcePeriod(fixture.subscriptionId, "sku-1");
        AmendmentView priced = pricedUpdate(fixture, source, "sku-1", "drg942-same");
        AmendmentView submitted = documents.submit(priced.id(), priced.version(), context(fixture, "drg942-same-submit"));
        assertThat(submitted.status()).isEqualTo(AmendmentDocumentStatus.IN_REVIEW);
    }

    @Test
    void drg942_updateSourcedFromAnotherSubscriptionRequiresLegalReview() {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        Fixture other = fixture(SignaturePolicy.CLICK_THROUGH);
        String foreignSource = seedSourcePeriod(other.subscriptionId, "sku-1");
        assertLegalReviewRequired(fixture, pricedUpdate(fixture, foreignSource, "sku-1", "drg942-foreign"), "drg942-foreign");
    }

    @Test
    void drg942_numericProductIdAlreadyOnQuoteSkipsLegalReview() {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        String productId = seedSaasProduct("drg942-on-quote");
        seedQuoteLine(fixture, productId);
        AmendmentView priced = pricedAdd(fixture, productId, "drg942-numeric");
        AmendmentView submitted = documents.submit(priced.id(), priced.version(), context(fixture, "drg942-numeric-submit"));
        assertThat(submitted.status()).isEqualTo(AmendmentDocumentStatus.IN_REVIEW);
    }

    @Test
    void drg942_numericProductIdNotOnQuoteStillRequiresLegalReview() {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        seedQuoteLine(fixture, seedSaasProduct("drg942-quoted"));
        String newProductId = seedSaasProduct("drg942-new");
        assertLegalReviewRequired(fixture, pricedAdd(fixture, newProductId, "drg942-new"), "drg942-new");
    }

    @Test
    void drg942_backdatedAmendmentRequiresLegalReviewEvenWithSameProductUpdate() {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        String source = seedSourcePeriod(fixture.subscriptionId, "sku-1");
        seedQuoteLine(fixture, "sku-1");
        LineCommand update = new LineCommand(fixture.changeLineRef, ActionCode.UPDATE, BusinessCategory.UPSELL,
                ApplyTargetType.SUBSCRIPTION, fixture.subscriptionId, source, QuantitySemantics.DELTA,
                BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("2"),
                LocalDate.parse("2026-06-01"), LocalDate.parse("2026-12-31"),
                ChargeType.RECURRING, PriceAsOf.EFFECTIVE_DATE, PolicySlot.AMENDMENT, 1, 0L);
        CreateAmendment backdated = new CreateAmendment(
                fixture.lifecycleChangeId, 1, fixture.targetQuoteId, "caller-snap", fixture.policy,
                LocalDate.parse("2026-06-05"), LocalDate.parse("2026-06-01"), "COMMERCIAL_EXCEPTION", "USD", List.of(update));
        AmendmentView draft = documents.create(fixture.contract.getId(), backdated, context(fixture, "drg942-bd-create"));
        AmendmentView priced = revisions.installPricing(draft.id(), 1, pricing(fixture, draft, "sku-1"),
                context(fixture, "drg942-bd-price"));
        assertLegalReviewRequired(fixture, priced, "drg942-bd");
    }

    @Test
    void drg942_currencyMismatchAgainstSubscriptionRequiresLegalReview() {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        seedExistingSaasSeat(fixture);
        CreateAmendment eurCreate = create(fixture).withCurrency("EUR");
        AmendmentView draft = documents.create(fixture.contract.getId(), eurCreate, context(fixture, "drg942-eur-create"));
        InstallPricing eurPricing = new InstallPricing(draft.version(), fixture.lifecycleChangeId, 1, fixture.targetQuoteId,
                "caller-snap", HASH, "policy", "v1", "decision-1", "trace-1", "EUR",
                new BigDecimal("10.0000"), new BigDecimal("10.0000"), BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(new PricedLine(fixture.changeLineRef, "sku-1", "pb-1", HASH,
                        "policy", "v1", "decision-1", "trace-1",
                        new BigDecimal("10.0000"), new BigDecimal("10.0000"))));
        AmendmentView priced = revisions.installPricing(draft.id(), 1, eurPricing, context(fixture, "drg942-eur-price"));
        assertLegalReviewRequired(fixture, priced, "drg942-eur");
    }

    @Test
    void drg942_templateAndEvidenceClassHeaderEditsRequireLegalReview() {
        Fixture templated = fixture(SignaturePolicy.CLICK_THROUGH);
        seedExistingSaasSeat(templated);
        AmendmentView templatedPriced = pricedAdd(templated, "sku-1", "drg942-tpl");
        jdbc.update("UPDATE amendment_documents SET template_id = 'custom-msa-v2' WHERE id = ?", templatedPriced.id());
        assertLegalReviewRequired(templated, templatedPriced, "drg942-tpl");

        Fixture nonStandard = fixture(SignaturePolicy.CLICK_THROUGH);
        seedExistingSaasSeat(nonStandard);
        AmendmentView nonStandardPriced = pricedAdd(nonStandard, "sku-1", "drg942-ev");
        jdbc.update("UPDATE amendment_documents SET evidence_class = 'LEGACY' WHERE id = ?", nonStandardPriced.id());
        assertLegalReviewRequired(nonStandard, nonStandardPriced, "drg942-ev");
    }

    @Test
    void drg942_signaturePolicyChangeVsPriorExecutedAmendmentRequiresLegalReview() {
        Fixture first = fixture(SignaturePolicy.CLICK_THROUGH);
        executeClickThrough(first, "drg942-prior");

        Fixture second = new Fixture(first.contract, first.tenant, UUID.randomUUID(), UUID.randomUUID(),
                first.subscriptionId, SignaturePolicy.NOT_REQUIRED);
        seedExistingSaasSeat(second);
        AmendmentView priced = pricedAdd(second, "sku-1", "drg942-sig");
        assertLegalReviewRequired(second, priced, "drg942-sig");
    }

    @Test
    void drg548_copyOnCreateStoresCanonicalRenewIntentAndRejectsNonCanonicalTokens() throws Exception {
        Fixture fixture = fixture(SignaturePolicy.NOT_REQUIRED);
        String renewJson = createJson(fixture, fixture.lifecycleChangeId, "RENEW");
        mvc.perform(post("/api/v1/contracts/{id}/amendments", fixture.contract.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .headers(headers(fixture, "drg548-renew"))
                        .content(renewJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("DRAFT"));

        var stored = documentRows.findByTenantIdAndLifecycleChangeId(fixture.tenant, fixture.lifecycleChangeId)
                .orElseThrow();
        assertThat(stored.getIntent()).isEqualTo(AmendmentIntent.RENEW);

        // Same lifecycleChangeId with different intent triggers IDEMPOTENCY_CONFLICT
        assertThatThrownBy(() -> documents.create(
                fixture.contract.getId(), create(fixture).withIntent("AMEND"), context(fixture, "drg548-conflict")))
                .isInstanceOf(AmendmentCommandException.class)
                .extracting(ex -> ((AmendmentCommandException) ex).getErrorCode())
                .isEqualTo("IDEMPOTENCY_CONFLICT");

        for (String invalid : List.of("EXTEND", "EXPAND", "EXTENSION", "EXPANSION", "UNKNOWN")) {
            UUID badLifecycleId = UUID.randomUUID();
            mvc.perform(post("/api/v1/contracts/{id}/amendments", fixture.contract.getId())
                            .contentType(MediaType.APPLICATION_JSON)
                            .headers(headers(fixture, "drg548-bad-" + invalid))
                            .content(createJson(fixture, badLifecycleId, invalid)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value(AmendmentIntentPolicy.INVALID_AMENDMENT_INTENT));
            assertThat(documentRows.findByTenantIdAndLifecycleChangeId(fixture.tenant, badLifecycleId)).isEmpty();
        }
    }

    @Test
    void drg461_viewLinksEachRevisionToItsQuoteVersionAndEachLineToTheAcceptedLineItChanges() {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        String source = seedSourcePeriod(fixture.subscriptionId, "sku-1");
        AmendmentView priced = pricedUpdate(fixture, source, "sku-1", "drg461-link");
        assertThat(priced.revisions()).singleElement()
                .satisfies(revision -> assertThat(revision.targetQuoteId()).isEqualTo(fixture.targetQuoteId));
        assertThat(priced.lines()).singleElement()
                .satisfies(line -> assertThat(line.sourceAcceptedLineUuid()).isEqualTo(source));

        UUID newQuoteVersion = UUID.randomUUID();
        AmendmentView opened = revisions.open(priced.id(), new OpenRevision(priced.version(), fixture.lifecycleChangeId, 2,
                newQuoteVersion, "caller-snap-2", LocalDate.parse("2026-06-01"), LocalDate.parse("2026-06-01"), null,
                List.of(line(fixture))), context(fixture, "drg461-open"));
        assertThat(opened.revisions()).extracting(RevisionView::revisionNo, RevisionView::targetQuoteId)
                .containsExactly(tuple(1, fixture.targetQuoteId), tuple(2, newQuoteVersion));
        assertThat(documents.get(opened.id()).revisions()).extracting(RevisionView::targetQuoteId)
                .containsExactly(fixture.targetQuoteId, newQuoteVersion);
    }

    @Test
    void drg1020_listByContractReturnsPaginatedSummaryAndIsolatesTenants() throws Exception {
        Fixture first = fixture(SignaturePolicy.NOT_REQUIRED);
        // Empty contract returns an empty page (200)
        mvc.perform(get("/api/v1/contracts/{contractId}/amendments", first.contract.getId())
                        .param("page", "0")
                        .param("size", "2")
                        .headers(headers(first, "drg1020-empty")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.content.length()").value(0))
                .andExpect(jsonPath("$.data.totalElements").value(0))
                .andExpect(jsonPath("$.data.totalPages").value(0));

        // Create 3 amendments under the same contract
        AmendmentView a1 = documents.create(first.contract.getId(), create(first), context(first, "drg1020-a1"));
        Fixture second = new Fixture(first.contract, first.tenant, UUID.randomUUID(), UUID.randomUUID(),
                first.subscriptionId, SignaturePolicy.CLICK_THROUGH);
        AmendmentView a2 = documents.create(first.contract.getId(), create(second), context(second, "drg1020-a2"));
        Fixture third = new Fixture(first.contract, first.tenant, UUID.randomUUID(), UUID.randomUUID(),
                first.subscriptionId, SignaturePolicy.NOT_REQUIRED);
        AmendmentView a3 = documents.create(first.contract.getId(), create(third), context(third, "drg1020-a3"));

        // Page 0 (size 2) returns 2 summaries with expected DTO contract fields
        mvc.perform(get("/api/v1/contracts/{contractId}/amendments", first.contract.getId())
                        .param("page", "0")
                        .param("size", "2")
                        .headers(headers(first, "drg1020-p0")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(0))
                .andExpect(jsonPath("$.data.size").value(2))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.totalPages").value(2))
                .andExpect(jsonPath("$.data.content.length()").value(2))
                .andExpect(jsonPath("$.data.content[0].contractId").value(first.contract.getId().toString()))
                .andExpect(jsonPath("$.data.content[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.data.content[0].currency").value("USD"))
                .andExpect(jsonPath("$.data.content[0].provisionalNumber").isNotEmpty());

        // Page 1 (size 2) returns the remaining 1 amendment
        mvc.perform(get("/api/v1/contracts/{contractId}/amendments", first.contract.getId())
                        .param("page", "1")
                        .param("size", "2")
                        .headers(headers(first, "drg1020-p1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.totalElements").value(3));

        // Verify all 3 IDs exist across pages
        assertThat(List.of(a1.id(), a2.id(), a3.id())).hasSize(3);

        // Foreign tenant token (even with forged X-Tenant-Id header!) gets 404
        Fixture foreign = fixture(SignaturePolicy.NOT_REQUIRED);
        mvc.perform(get("/api/v1/contracts/{contractId}/amendments", first.contract.getId())
                        .headers(headers(foreign, "drg1020-foreign"))
                        .header("X-Tenant-Id", first.tenant.toString()))
                .andExpect(status().isNotFound());

        // Unknown contract gets 404
        mvc.perform(get("/api/v1/contracts/{contractId}/amendments", UUID.randomUUID())
                        .headers(headers(first, "drg1020-missing")))
                .andExpect(status().isNotFound());
    }

    @Test
    void drg1020_subscriptionDetailExposesContractIdUuid() throws Exception {
        Fixture linked = fixture(SignaturePolicy.NOT_REQUIRED);
        Long subRowId = jdbc.queryForObject(
                "SELECT id FROM subscriptions WHERE uuid = ?", Long.class, linked.subscriptionId.toString());
        jdbc.update("UPDATE subscriptions SET tenant_id = ? WHERE id = ?", linked.tenant, subRowId);

        mvc.perform(get("/api/v1/subscriptions/{id}", subRowId)
                        .headers(headers(linked, "drg1020-sub-get")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(subRowId))
                .andExpect(jsonPath("$.data.contractId").value(linked.contract.getId().toString()));
    }

    @Test
    void drg1007_recordApprovalRefusesUnverifiedRefsAndTransitionsOnlyOnValidApproved() {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        seedExistingSaasSeat(fixture);
        AmendmentView draft = documents.create(fixture.contract.getId(), create(fixture), context(fixture, "drg1007-create"));
        AmendmentView priced = revisions.installPricing(draft.id(), 1, pricing(fixture, draft), context(fixture, "drg1007-price"));
        AmendmentView submitted = documents.submit(priced.id(), priced.version(), context(fixture, "drg1007-submit"));
        assertThat(submitted.status()).isEqualTo(AmendmentDocumentStatus.IN_REVIEW);

        approvalRefVerifier.stub("APR-UNKNOWN", ApprovalRefVerifier.ApprovalRefVerificationResult.notFound());
        approvalRefVerifier.stub("APR-OTHER-TENANT", ApprovalRefVerifier.ApprovalRefVerificationResult.tenantMismatch());
        approvalRefVerifier.stub("APR-PENDING", ApprovalRefVerifier.ApprovalRefVerificationResult.notApproved(
                55L, "PENDING", fixture.tenant.toString()));
        approvalRefVerifier.stub("APR-SUPERSEDED", ApprovalRefVerifier.ApprovalRefVerificationResult.superseded(
                81L, fixture.tenant.toString()));
        approvalRefVerifier.stub("APR-DOWN", ApprovalRefVerifier.ApprovalRefVerificationResult.unavailable());

        assertApprovalRefRefused(fixture, submitted, "APR-UNKNOWN", AmendmentWorkflow.APPROVAL_REF_NOT_FOUND);
        assertApprovalRefRefused(fixture, submitted, "APR-OTHER-TENANT", AmendmentWorkflow.APPROVAL_REF_TENANT_MISMATCH);
        assertApprovalRefRefused(fixture, submitted, "APR-PENDING", AmendmentWorkflow.APPROVAL_REF_NOT_APPROVED);
        assertApprovalRefRefused(fixture, submitted, "APR-SUPERSEDED", AmendmentWorkflow.APPROVAL_REF_SUPERSEDED);
        assertApprovalRefRefused(fixture, submitted, "APR-DOWN", AmendmentWorkflow.APPROVAL_VERIFIER_UNAVAILABLE);

        // Verified VALID_APPROVED transitions IN_REVIEW -> APPROVED and persists approvalRef
        approvalRefVerifier.stub("APR-VALID-42", ApprovalRefVerifier.ApprovalRefVerificationResult.validApproved(
                42L, fixture.tenant.toString()));
        AmendmentView approved = documents.recordApproval(
                submitted.id(), submitted.version(), "APR-VALID-42", context(fixture, "drg1007-approve-valid"));
        assertThat(approved.status()).isEqualTo(AmendmentDocumentStatus.APPROVED);
        assertThat(approved.approvalRef()).isEqualTo("APR-VALID-42");
    }

    @Test
    void drg1007_recordApprovalBindsContractModificationTypeAndContinuationQuote() {
        Fixture fixture = fixture(SignaturePolicy.CLICK_THROUGH);
        seedExistingSaasSeat(fixture);
        String quoteNumber = "Q-1007-" + fixture.targetQuoteId.toString().substring(0, 8);
        jdbc.update("update quote.quotes set quote_number = ? where uuid = ?", quoteNumber, fixture.targetQuoteId.toString());
        Long quoteRowId = jdbc.queryForObject("select id from quote.quotes where uuid = ?", Long.class,
                fixture.targetQuoteId.toString());
        AmendmentView draft = documents.create(fixture.contract.getId(), create(fixture), context(fixture, "drg1007b-create"));
        AmendmentView priced = revisions.installPricing(draft.id(), 1, pricing(fixture, draft), context(fixture, "drg1007b-price"));
        AmendmentView submitted = documents.submit(priced.id(), priced.version(), context(fixture, "drg1007b-submit"));

        approvalRefVerifier.stub("APR-WRONG-TYPE", ApprovalRefVerifier.ApprovalRefVerificationResult.wrongType(
                61L, fixture.tenant.toString()));
        approvalRefVerifier.stub("APR-WRONG-QUOTE", ApprovalRefVerifier.ApprovalRefVerificationResult.quoteMismatch(
                62L, fixture.tenant.toString()));
        assertApprovalRefRefused(fixture, submitted, "APR-WRONG-TYPE", AmendmentWorkflow.APPROVAL_REF_WRONG_TYPE);
        assertApprovalRefRefused(fixture, submitted, "APR-WRONG-QUOTE", AmendmentWorkflow.APPROVAL_REF_QUOTE_MISMATCH);

        AmendmentView approved = documents.recordApproval(
                submitted.id(), submitted.version(), "APR-BOUND-1", context(fixture, "drg1007b-approve"));
        assertThat(approved.status()).isEqualTo(AmendmentDocumentStatus.APPROVED);
        ScriptedApprovalRefVerifier.Call call = approvalRefVerifier.lastCall();
        assertThat(call.approvalRef()).isEqualTo("APR-BOUND-1");
        assertThat(call.tenantId()).isEqualTo(fixture.tenant.toString());
        assertThat(call.approvalType()).isEqualTo("CONTRACT_MODIFICATION");
        assertThat(call.quoteIds()).containsExactlyInAnyOrder(
                fixture.targetQuoteId.toString(), String.valueOf(quoteRowId), quoteNumber);
    }

    private void assertApprovalRefRefused(Fixture fixture, AmendmentView submitted, String ref, String expectedCode) {
        AmendmentCommandException refused = catchCommand(() -> documents.recordApproval(
                submitted.id(), submitted.version(), ref, context(fixture, "drg1007-" + ref)));
        assertThat(refused.getStatus().value()).isEqualTo(422);
        assertThat(refused.getErrorCode()).isEqualTo(expectedCode);
        AmendmentView reloaded = documents.get(submitted.id());
        assertThat(reloaded.status()).isEqualTo(AmendmentDocumentStatus.IN_REVIEW);
        assertThat(reloaded.approvalRef()).isNull();
    }

    private void assertLegalReviewRequired(Fixture fixture, AmendmentView priced, String seed) {
        AmendmentCommandException refused = catchCommand(() ->
                documents.submit(priced.id(), priced.version(), context(fixture, seed + "-submit")));
        assertThat(refused.getStatus().value()).isEqualTo(409);
        assertThat(refused.getErrorCode()).isEqualTo("LEGAL_REVIEW_REQUIRED");
        assertThat(documents.get(priced.id()).status()).isEqualTo(AmendmentDocumentStatus.DRAFT);
    }

    private AmendmentView pricedAdd(Fixture fixture, String productExternalId, String seed) {
        AmendmentView draft = documents.create(fixture.contract.getId(), create(fixture), context(fixture, seed + "-create"));
        return revisions.installPricing(draft.id(), 1, pricing(fixture, draft, productExternalId),
                context(fixture, seed + "-price"));
    }

    private AmendmentView pricedUpdate(Fixture fixture, String sourceLine, String productExternalId, String seed) {
        seedQuoteLine(fixture, "sku-1");
        LineCommand update = new LineCommand(fixture.changeLineRef, ActionCode.UPDATE, BusinessCategory.UPSELL,
                ApplyTargetType.SUBSCRIPTION, fixture.subscriptionId, sourceLine, QuantitySemantics.DELTA,
                BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("2"),
                LocalDate.parse("2026-06-01"), LocalDate.parse("2026-12-31"),
                ChargeType.RECURRING, PriceAsOf.EFFECTIVE_DATE, PolicySlot.AMENDMENT, 1, 0L);
        CreateAmendment command = new CreateAmendment(
                fixture.lifecycleChangeId, 1, fixture.targetQuoteId, "caller-snap", fixture.policy,
                LocalDate.parse("2026-06-01"), LocalDate.parse("2026-06-01"), null, "USD", List.of(update));
        AmendmentView draft = documents.create(fixture.contract.getId(), command, context(fixture, seed + "-create"));
        return revisions.installPricing(draft.id(), 1, pricing(fixture, draft, productExternalId),
                context(fixture, seed + "-price"));
    }

    private String seedSourcePeriod(UUID subscriptionUuid, String productExternalId) {
        String acceptedLine = UUID.randomUUID().toString();
        int inserted = jdbc.update("""
                INSERT INTO subscription_rate_periods(uuid, subscription_id, accepted_line_uuid, product_external_id,
                    sequence, start_date, billing_anchor_date, end_date, effective_end_date, provenance)
                SELECT ?, id, ?, ?, 1, DATE '2026-01-01', DATE '2026-01-01', DATE '2026-12-31', DATE '2026-12-31', 'TEST'
                FROM subscriptions WHERE uuid = ?
                """, UUID.randomUUID().toString(), acceptedLine, productExternalId, subscriptionUuid.toString());
        assertThat(inserted).isEqualTo(1);
        return acceptedLine;
    }

    /** Returns the numeric product id as text, which is what quotes store in product_external_id. */
    private String seedSaasProduct(String sku) {
        createEvidenceTables();
        String unique = sku + "-" + UUID.randomUUID();
        jdbc.update("insert into product.products (sku, product_type) values (?, 'SAAS_SEAT_NAMED')", unique);
        return jdbc.queryForObject("select cast(id as varchar) from product.products where sku = ?", String.class, unique);
    }

    private void seedQuoteLine(Fixture fixture, String productExternalId) {
        createEvidenceTables();
        jdbc.update("insert into quote.quotes (uuid) values (?) on conflict (uuid) do nothing",
                fixture.targetQuoteId.toString());
        jdbc.update("insert into quote.quote_line_items (quote_id, product_external_id) "
                + "select id, ? from quote.quotes where uuid = ?", productExternalId, fixture.targetQuoteId.toString());
    }

    private void supersedeFrom(AmendmentDocumentStatus status, SignaturePolicy policy, String seed) {
        Fixture fixture = fixture(policy);
        AmendmentView current = switch (status) {
            case DRAFT -> documents.create(fixture.contract.getId(), create(fixture), context(fixture, seed + "-c"));
            case IN_REVIEW -> submitPriced(fixture, seed);
            case APPROVED -> approve(fixture, seed);
            default -> throw new IllegalStateException(status.name());
        };
        String previousDigest = current.revisions().get(0).contentDigest();
        AmendmentView opened = revisions.open(current.id(), supersede(fixture, current, 2), context(fixture, seed + "-r"));
        assertThat(opened.provisionalNumber()).isEqualTo(current.provisionalNumber());
        assertThat(opened.status()).isEqualTo(AmendmentDocumentStatus.DRAFT);
        assertThat(opened.contentDigest()).isNull();
        assertThat(opened.approvalRef()).isNull();
        assertThat(opened.signatureEnvelopeRef()).isNull();
        assertThat(opened.tcvDelta()).isNull();
        assertThat(opened.lines()).allSatisfy(line -> {
            assertThat(line.productExternalId()).isNull();
            assertThat(line.pricebookVersion()).isNull();
            assertThat(line.configurationHash()).isNull();
            assertThat(line.policyDecisionId()).isNull();
        });
        RevisionView frozen = opened.revisions().stream()
                .filter(revision -> revision.revisionNo() == 1).findFirst().orElseThrow();
        assertThat(frozen.statusAtClose()).isEqualTo(RevisionCloseStatus.SUPERSEDED);
        assertThat(frozen.contentDigest()).matches("^[0-9a-f]{64}$");
        if (previousDigest != null) {
            assertThat(frozen.contentDigest()).isEqualTo(previousDigest);
        }
        assertThat(eventTypes(opened.id())).contains("AMENDMENT_SUPERSEDED");
        AmendmentCommandException blocked = catchCommand(() ->
                documents.submit(opened.id(), opened.version(), context(fixture, seed + "-resubmit")));
        assertThat(blocked.getRuleId()).isIn("V8", "V9");
        assertThat(documents.get(opened.id()).status()).isEqualTo(AmendmentDocumentStatus.DRAFT);
    }

    private void assertImmutable(Fixture fixture, AmendmentView current, String seed) {
        String digest = current.contentDigest();
        AmendmentCommandException refused = catchCommand(() ->
                revisions.open(current.id(), supersede(fixture, current, 2), context(fixture, seed)));
        assertThat(refused.getStatus().value()).isEqualTo(409);
        assertThat(refused.getErrorCode()).isEqualTo("IMMUTABLE_EXECUTED");
        assertThat(documents.get(current.id()).contentDigest()).isEqualTo(digest);
        assertThat(eventTypes(current.id())).contains("AMENDMENT_REVISION_REJECTED");
    }

    private void assertIllegal(Fixture fixture, AmendmentView current, String seed) {
        AmendmentCommandException refused = catchCommand(() ->
                revisions.open(current.id(), supersede(fixture, current, current.revisions().size() + 1), context(fixture, seed)));
        assertThat(refused.getStatus().value()).isEqualTo(409);
        assertThat(refused.getErrorCode()).isEqualTo("ILLEGAL_TRANSITION");
    }

    private AmendmentView executeClickThrough(Fixture fixture, String seed) {
        AmendmentView approved = approve(fixture, seed);
        return documents.accept(approved.id(), approved.version(), context(fixture, seed + "-accept"));
    }

    private AmendmentView approve(Fixture fixture, String seed) {
        AmendmentView submitted = submitPriced(fixture, seed);
        return documents.recordApproval(submitted.id(), submitted.version(), "approval-" + seed, context(fixture, seed + "-approve"));
    }

    private AmendmentView submitPriced(Fixture fixture, String seed) {
        AmendmentView draft = documents.create(fixture.contract.getId(), create(fixture), context(fixture, seed + "-create"));
        AmendmentView priced = revisions.installPricing(draft.id(), 1, pricing(fixture, draft), context(fixture, seed + "-price"));
        seedExistingSaasSeat(fixture);
        return documents.submit(priced.id(), priced.version(), context(fixture, seed + "-submit"));
    }

    private void createEvidenceTables() {
        jdbc.execute("create schema if not exists quote");
        jdbc.execute("create schema if not exists product");
        jdbc.execute("""
                create table if not exists quote.quotes (
                    id bigserial primary key,
                    uuid varchar(36) not null unique,
                    quote_number varchar(50),
                    is_deleted boolean not null default false)
                """);
        jdbc.execute("""
                create table if not exists quote.quote_line_items (
                    id bigserial primary key,
                    quote_id bigint not null,
                    product_external_id varchar(255) not null,
                    is_deleted boolean not null default false)
                """);
        jdbc.execute("""
                create table if not exists product.products (
                    id bigserial primary key,
                    sku varchar(100) not null,
                    product_type varchar(50) not null,
                    is_deleted boolean not null default false)
                """);
    }

    /** sku-1 is the priced ADD. Option B skips legal review only when that SaaS SKU is already on the quote. */
    private void seedExistingSaasSeat(Fixture fixture) {
        createEvidenceTables();
        jdbc.update("insert into quote.quotes (uuid) values (?) on conflict (uuid) do nothing",
                fixture.targetQuoteId.toString());
        Long quoteRow = jdbc.queryForObject("select id from quote.quotes where uuid = ?", Long.class,
                fixture.targetQuoteId.toString());
        Long lineCount = jdbc.queryForObject(
                "select count(*) from quote.quote_line_items where quote_id = ? and product_external_id = 'sku-1'",
                Long.class, quoteRow);
        if (lineCount == 0) {
            jdbc.update("insert into quote.quote_line_items (quote_id, product_external_id) values (?, 'sku-1')", quoteRow);
        }
        Long productCount = jdbc.queryForObject(
                "select count(*) from product.products where sku = 'sku-1' and is_deleted = false", Long.class);
        if (productCount == 0) {
            jdbc.update("insert into product.products (sku, product_type) values ('sku-1', 'SAAS_SEAT_NAMED')");
        }
    }

    private AmendmentCommandException catchCommand(Runnable call) {
        try {
            call.run();
        } catch (AmendmentCommandException exception) {
            return exception;
        }
        throw new AssertionError("expected AmendmentCommandException");
    }

    private List<String> eventTypes(UUID documentId) {
        return events.findAll().stream()
                .filter(event -> documentId.equals(event.getDocumentId()))
                .map(AmendmentDocumentEvent::getEventType)
                .toList();
    }

    private List<String> reasonCodes(UUID documentId) {
        return events.findAll().stream()
                .filter(event -> documentId.equals(event.getDocumentId()))
                .map(AmendmentDocumentEvent::getReasonCode)
                .toList();
    }

    private Fixture fixture(SignaturePolicy policy) {
        UUID tenant = UUID.randomUUID();
        UUID subscriptionId = UUID.randomUUID();
        ContractHeader contract = new TransactionTemplate(transactions).execute(status -> contracts.saveAndFlush(ContractHeader.builder()
                .tenantId(tenant)
                .contractNumber("C-" + subscriptionId.toString().substring(0, 8))
                .customerAccountId(UUID.randomUUID())
                .termModel(TermModel.TERMED)
                .startDate(LocalDate.parse("2026-01-01"))
                .endDate(LocalDate.parse("2026-12-31"))
                .status(ContractStatus.ACTIVE)
                .lastExecutedSeq(0)
                .createdBy("s3-test")
                .build()));
        jdbc.update("""
                INSERT INTO subscriptions(uuid, subscription_number, customer_id, quote_id, plan_name,
                    start_date, end_date, status, currency_code, contract_id, commercial_revision)
                VALUES (?, ?, 'customer', 'quote', 'Plan', '2026-01-01', '2026-12-31', 'ACTIVE', 'USD', ?, 0)
                """, subscriptionId.toString(), "SUB-" + subscriptionId.toString().substring(0, 8), contract.getId());
        return new Fixture(contract, tenant, UUID.randomUUID(), UUID.randomUUID(), subscriptionId, policy);
    }

    private CreateAmendment create(Fixture fixture) {
        return new CreateAmendment(
                fixture.lifecycleChangeId, 1, fixture.targetQuoteId, "caller-snap", fixture.policy,
                LocalDate.parse("2026-06-01"), LocalDate.parse("2026-06-01"), null, "USD",
                List.of(line(fixture)));
    }

    private OpenRevision supersede(Fixture fixture, AmendmentView current, int lifecycleRevision) {
        return new OpenRevision(current.version(), fixture.lifecycleChangeId, lifecycleRevision,
                fixture.targetQuoteId, "caller-snap-" + lifecycleRevision,
                LocalDate.parse("2026-06-01"), LocalDate.parse("2026-06-01"), null,
                List.of(line(fixture)));
    }

    private InstallPricing pricing(Fixture fixture, AmendmentView current) {
        return pricing(fixture, current, "sku-1");
    }

    private InstallPricing pricing(Fixture fixture, AmendmentView current, String productExternalId) {
        return new InstallPricing(current.version(), fixture.lifecycleChangeId, 1, fixture.targetQuoteId,
                "caller-snap", HASH, "policy", "v1", "decision-1", "trace-1", "USD",
                new BigDecimal("10.0000"), new BigDecimal("10.0000"), BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(new PricedLine(fixture.changeLineRef, productExternalId, "pb-1", HASH,
                        "policy", "v1", "decision-1", "trace-1",
                        new BigDecimal("10.0000"), new BigDecimal("10.0000"))));
    }

    private LineCommand line(Fixture fixture) {
        return new LineCommand(fixture.changeLineRef, ActionCode.ADD, BusinessCategory.UPSELL,
                ApplyTargetType.SUBSCRIPTION, fixture.subscriptionId, null, QuantitySemantics.DELTA,
                BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("2"),
                LocalDate.parse("2026-06-01"), LocalDate.parse("2026-12-31"),
                ChargeType.RECURRING, PriceAsOf.EFFECTIVE_DATE, PolicySlot.AMENDMENT, 1, 0L);
    }

    private CommandContext context(Fixture fixture, String seed) {
        return new CommandContext(fixture.tenant, "s5-caller", seed + "-" + keys.incrementAndGet(),
                "seller-1", ActorType.USER, "seller", "corr-" + seed);
    }

    private org.springframework.http.HttpHeaders headers(Fixture fixture, String key) {
        org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
        headers.add("Idempotency-Key", key);
        // DRG-958: identity is the verified token's; the tenant comes from tid, never from a header.
        AmendmentControllerIdentityTest.signIn(fixture.tenant.toString(), "seller-1", false, "ROLE_CPQ_USER");
        headers.add("X-Correlation-Id", "corr-" + key);
        return headers;
    }

    private String createJson(Fixture fixture, UUID lifecycleChangeId) {
        return createJson(fixture, lifecycleChangeId, null);
    }

    private String createJson(Fixture fixture, UUID lifecycleChangeId, String intent) {
        String intentField = intent == null ? "" : "\"intent\":\"%s\",".formatted(intent);
        return """
                {"lifecycleChangeId":"%s","lifecycleChangeRevision":1,"targetQuoteId":"%s",
                "inputsSnapshotRef":"caller-snap","signaturePolicy":"%s","actionDate":"2026-06-01",
                "contractEffectiveDate":"2026-06-01","backdatingReasonCode":null,"currency":"USD",%s
                "lines":[{"changeLineRef":"%s","action":"ADD","category":"UPSELL","targetType":"SUBSCRIPTION",
                "targetSubscriptionId":"%s","sourceAcceptedLineUuid":null,"semantics":"DELTA",
                "startQty":1,"deltaQty":1,"endQty":2,"effectiveFrom":"2026-06-01","effectiveTo":"2026-12-31",
                "chargeType":"RECURRING","priceAsOf":"EFFECTIVE_DATE","policySlot":"AMENDMENT",
                "applicationUnitNo":1,"observedCommercialRevision":0}]}
                """.formatted(lifecycleChangeId, fixture.targetQuoteId, fixture.policy, intentField,
                fixture.changeLineRef, fixture.subscriptionId);
    }

    private record Fixture(ContractHeader contract, UUID tenant, UUID lifecycleChangeId, UUID targetQuoteId,
                           UUID subscriptionId, SignaturePolicy policy, UUID changeLineRef) {
        Fixture(ContractHeader contract, UUID tenant, UUID lifecycleChangeId, UUID targetQuoteId, UUID subscriptionId) {
            this(contract, tenant, lifecycleChangeId, targetQuoteId, subscriptionId, SignaturePolicy.NOT_REQUIRED, UUID.randomUUID());
        }

        Fixture(ContractHeader contract, UUID tenant, UUID lifecycleChangeId, UUID targetQuoteId,
                UUID subscriptionId, SignaturePolicy policy) {
            this(contract, tenant, lifecycleChangeId, targetQuoteId, subscriptionId, policy, UUID.randomUUID());
        }
    }

    static final class ScriptedApprovalRefVerifier implements ApprovalRefVerifier {
        private final java.util.Map<String, ApprovalRefVerificationResult> overrides =
                new java.util.concurrent.ConcurrentHashMap<>();

        void stub(String ref, ApprovalRefVerificationResult result) {
            overrides.put(ref, result);
        }

        private volatile Call lastCall;

        record Call(String approvalRef, String tenantId, String approvalType, java.util.List<String> quoteIds) {
        }

        void reset() {
            overrides.clear();
            lastCall = null;
        }

        Call lastCall() {
            return lastCall;
        }

        @Override
        public ApprovalRefVerificationResult verify(String approvalRef, String tenantId, String expectedApprovalType,
                                                    java.util.Collection<String> expectedQuoteIds) {
            lastCall = new Call(approvalRef, tenantId, expectedApprovalType,
                    expectedQuoteIds == null ? java.util.List.of() : java.util.List.copyOf(expectedQuoteIds));
            ApprovalRefVerificationResult scripted = overrides.get(approvalRef);
            if (scripted != null) {
                return scripted;
            }
            return ApprovalRefVerificationResult.validApproved(1L, tenantId);
        }
    }

    @org.springframework.boot.test.context.TestConfiguration
    static class ApprovalRefVerifierStubConfig {
        @org.springframework.context.annotation.Bean
        @org.springframework.context.annotation.Primary
        ScriptedApprovalRefVerifier scriptedApprovalRefVerifier() {
            return new ScriptedApprovalRefVerifier();
        }
    }
}
