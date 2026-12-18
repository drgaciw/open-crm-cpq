package com.opencrm.contract.documents;

import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.ActorType;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.ApplyTargetType;
import com.opencrm.contract.domain.documents.BusinessCategory;
import com.opencrm.contract.domain.documents.ChargeType;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.PolicySlot;
import com.opencrm.contract.domain.documents.PriceAsOf;
import com.opencrm.contract.domain.documents.QuantitySemantics;
import com.opencrm.contract.domain.documents.SignaturePolicy;
import com.opencrm.contract.domain.documents.TermModel;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Wave 19 DRG-565 PostgreSQL 16 integration test proving:
 * <ul>
 *   <li>Mixed {@code REMOVE + ADD + UPDATE} document persists deterministic create-before-terminate
 *       {@code dependency_order} in {@code amendment_application_units} ({@code ADD < UPDATE < REMOVE})</li>
 *   <li>{@code ApplyTargetType.NONE} lines are omitted from {@code amendment_application_units} (OQ-565-12)</li>
 *   <li>Unsafe reversed {@code dependency_order} ({@code REMOVE} ordered before {@code ADD}) fails closed on
 *       {@code submit} with HTTP 422 {@code VALIDATION_REJECTED} rule {@code V12}</li>
 * </ul>
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test",
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false",
        "opencrm.security.mode=dev"
})
@DisplayName("Wave 19 DRG-565 PostgreSQL 16 mixed-line create-before-terminate ordering, NONE omission, and V12 refusal IT")
class AmendmentMixedLineOrderIntegrationTest {

    private static final String HASH = "cd".repeat(32);

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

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
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    @DisplayName("mixed REMOVE+ADD+UPDATE+NONE persists ADD<UPDATE<REMOVE dependency_order, omits NONE, and refuses unsafe order with V12")
    void mixedLineDependencyOrderNoneOmissionAndUnsafeOrderSubmitRefusal() {
        UUID tenant = UUID.randomUUID();
        UUID subRemove = UUID.randomUUID();
        UUID subAdd = UUID.randomUUID();
        UUID subUpdate = UUID.randomUUID();

        ContractHeader contract = new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(
                ContractHeader.builder()
                        .tenantId(tenant)
                        .contractNumber("C-565-" + tenant.toString().substring(0, 8))
                        .customerAccountId(UUID.randomUUID())
                        .termModel(TermModel.TERMED)
                        .startDate(LocalDate.of(2026, 1, 1))
                        .endDate(LocalDate.of(2026, 12, 31))
                        .status(ContractStatus.ACTIVE)
                        .lastExecutedSeq(0)
                        .createdBy("drg565-it")
                        .build()));

        seedSubscription(subRemove, contract.getId());
        seedSubscription(subAdd, contract.getId());
        seedSubscription(subUpdate, contract.getId());

        UUID refRemove = UUID.randomUUID();
        UUID refAdd = UUID.randomUUID();
        UUID refUpdate = UUID.randomUUID();
        UUID refNone = UUID.randomUUID();

        // Deliberately submit REMOVE as unit 1, UPDATE as unit 2, ADD as unit 3, NONE as unit 4
        LineCommand removeLine = new LineCommand(refRemove, ActionCode.REMOVE, BusinessCategory.CANCELLATION,
                ApplyTargetType.SUBSCRIPTION, subRemove, "src-rem-1", QuantitySemantics.DELTA,
                BigDecimal.ONE, BigDecimal.ONE.negate(), BigDecimal.ZERO,
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 12, 31),
                ChargeType.RECURRING, PriceAsOf.EFFECTIVE_DATE, PolicySlot.AMENDMENT, 1, 0L);
        LineCommand updateLine = new LineCommand(refUpdate, ActionCode.UPDATE, BusinessCategory.UPSELL,
                ApplyTargetType.SUBSCRIPTION, subUpdate, "src-upd-1", QuantitySemantics.DELTA,
                BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("2"),
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 12, 31),
                ChargeType.RECURRING, PriceAsOf.EFFECTIVE_DATE, PolicySlot.AMENDMENT, 2, 0L);
        LineCommand addLine = new LineCommand(refAdd, ActionCode.ADD, BusinessCategory.UPSELL,
                ApplyTargetType.SUBSCRIPTION, subAdd, null, QuantitySemantics.DELTA,
                BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ONE,
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 12, 31),
                ChargeType.RECURRING, PriceAsOf.EFFECTIVE_DATE, PolicySlot.AMENDMENT, 3, 0L);
        LineCommand noneLine = new LineCommand(refNone, ActionCode.UPDATE, BusinessCategory.TERMS_AND_CONDITIONS,
                ApplyTargetType.NONE, null, null, QuantitySemantics.DELTA,
                BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE,
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 12, 31),
                ChargeType.RECURRING, PriceAsOf.EFFECTIVE_DATE, PolicySlot.AMENDMENT, 4, 0L);

        UUID lifecycleChangeId = UUID.randomUUID();
        UUID targetQuoteId = UUID.randomUUID();
        CreateAmendment createCmd = new CreateAmendment(
                lifecycleChangeId, 1, targetQuoteId, "snap-565", SignaturePolicy.NOT_REQUIRED,
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 1), null, "USD",
                List.of(removeLine, updateLine, addLine, noneLine));

        AmendmentView draft = documents.create(contract.getId(), createCmd,
                new CommandContext(tenant, "drg565-caller", "k-create", "seller-1", ActorType.USER, "seller", "corr-1"));

        // 1. Verify persisted amendment_application_units: ADD (unit 3) -> 1, UPDATE (unit 2) -> 2, REMOVE (unit 1) -> 3;
        //    NONE (unit 4) is OMITTED from executable units!
        List<Map<String, Object>> unitRows = jdbc.queryForList(
                "SELECT unit_no, dependency_order, target_type FROM amendment_application_units "
                        + "WHERE document_id = ? ORDER BY dependency_order ASC",
                draft.id());
        assertThat(unitRows).hasSize(3);
        assertThat(unitRows).extracting(r -> ((Number) r.get("unit_no")).intValue())
                .containsExactly(3, 2, 1);
        assertThat(unitRows).extracting(r -> ((Number) r.get("dependency_order")).intValue())
                .containsExactly(1, 2, 3);
        assertThat(unitRows).noneMatch(r -> "NONE".equals(r.get("target_type")));

        // 1b. DRG-1020: Verify ApplyTargetType.NONE line IS preserved in amendment_document_lines (with NULL application_unit_no),
        //     returned AmendmentView, AND bound commercial envelope canonical JSON!
        assertThat(draft.lines()).hasSize(4);
        assertThat(draft.lines()).extracting(lineView -> lineView.changeLineRef())
                .containsExactly(refRemove, refUpdate, refAdd, refNone);

        List<Map<String, Object>> lineRows = jdbc.queryForList(
                "SELECT change_line_ref, apply_target_type, business_category, application_unit_no "
                        + "FROM amendment_document_lines WHERE document_id = ? AND revision_no = 1 ORDER BY line_no ASC",
                draft.id());
        assertThat(lineRows).hasSize(4);
        Map<String, Object> persistedNone = lineRows.get(3);
        assertThat(persistedNone.get("change_line_ref")).isEqualTo(refNone);
        assertThat(persistedNone.get("apply_target_type")).isEqualTo("NONE");
        assertThat(persistedNone.get("business_category")).isEqualTo("TERMS_AND_CONDITIONS");
        assertThat(persistedNone.get("application_unit_no")).isNull();

        byte[] envelopeBytes = jdbc.queryForObject(
                "SELECT canonical_bytes FROM amendment_commercial_envelopes WHERE document_id = ? AND revision_no = 1 ORDER BY created_at DESC LIMIT 1",
                byte[].class, draft.id());
        String envelopeJson = new String(envelopeBytes, java.nio.charset.StandardCharsets.UTF_8);
        assertThat(envelopeJson).contains(refNone.toString()).contains("TERMS_AND_CONDITIONS").contains("\"NONE\"");

        // 2. Pricing a NONE line with non-null unitPrice/netAmount MUST fail cleanly with V8 (V1_7 chk_amendment_line_none_unpriced);
        //    pricing all 3 executable lines (or including refNone with null unitPrice/netAmount) succeeds and preserves all 4 lines!
        InstallPricing illegalNonePricing = new InstallPricing(draft.version(), lifecycleChangeId, 1, targetQuoteId,
                "snap-565", HASH, "policy", "v1", "dec-1", "trace-1", "USD",
                new BigDecimal("10.0000"), new BigDecimal("10.0000"), BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(
                        new PricedLine(refRemove, "sku-1", "pb-1", HASH, "policy", "v1", "dec-1", "trace-1",
                                new BigDecimal("10.0000"), new BigDecimal("-10.0000")),
                        new PricedLine(refUpdate, "sku-2", "pb-1", HASH, "policy", "v1", "dec-1", "trace-1",
                                new BigDecimal("10.0000"), new BigDecimal("10.0000")),
                        new PricedLine(refAdd, "sku-3", "pb-1", HASH, "policy", "v1", "dec-1", "trace-1",
                                new BigDecimal("10.0000"), new BigDecimal("10.0000")),
                        new PricedLine(refNone, "sku-tc", "pb-1", HASH, "policy", "v1", "dec-1", "trace-1",
                                BigDecimal.ONE, BigDecimal.ONE)));
        assertThatThrownBy(() -> revisions.installPricing(draft.id(), 1, illegalNonePricing,
                new CommandContext(tenant, "drg565-caller", "k-price-illegal-none", "seller-1", ActorType.USER, "seller", "corr-2a")))
                .isInstanceOf(AmendmentCommandException.class)
                .satisfies(ex -> assertThat(((AmendmentCommandException) ex).getRuleId()).isEqualTo("V8"));

        InstallPricing pricing = new InstallPricing(draft.version(), lifecycleChangeId, 1, targetQuoteId,
                "snap-565", HASH, "policy", "v1", "dec-1", "trace-1", "USD",
                new BigDecimal("10.0000"), new BigDecimal("10.0000"), BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(
                        new PricedLine(refRemove, "sku-1", "pb-1", HASH, "policy", "v1", "dec-1", "trace-1",
                                new BigDecimal("10.0000"), new BigDecimal("-10.0000")),
                        new PricedLine(refUpdate, "sku-2", "pb-1", HASH, "policy", "v1", "dec-1", "trace-1",
                                new BigDecimal("10.0000"), new BigDecimal("10.0000")),
                        new PricedLine(refAdd, "sku-3", "pb-1", HASH, "policy", "v1", "dec-1", "trace-1",
                                new BigDecimal("10.0000"), new BigDecimal("10.0000"))));
        AmendmentView priced = revisions.installPricing(draft.id(), 1, pricing,
                new CommandContext(tenant, "drg565-caller", "k-price", "seller-1", ActorType.USER, "seller", "corr-2"));
        assertThat(priced.lines()).hasSize(4);
        assertThat(priced.lines()).extracting(lineView -> lineView.changeLineRef())
                .containsExactly(refRemove, refUpdate, refAdd, refNone);

        // 3. Corrupt dependency_order to unsafe REMOVE(1) < ADD(3) -> submit MUST fail closed with 422 V12!
        jdbc.update("UPDATE amendment_application_units SET dependency_order = 1 WHERE document_id = ? AND unit_no = 1",
                draft.id());
        jdbc.update("UPDATE amendment_application_units SET dependency_order = 3 WHERE document_id = ? AND unit_no = 3",
                draft.id());

        assertThatThrownBy(() -> documents.submit(priced.id(), priced.version(),
                new CommandContext(tenant, "drg565-caller", "k-submit-bad", "seller-1", ActorType.USER, "seller", "corr-3")))
                .isInstanceOf(AmendmentCommandException.class)
                .satisfies(ex -> {
                    AmendmentCommandException ace = (AmendmentCommandException) ex;
                    assertThat(ace.getStatus().value()).isEqualTo(422);
                    assertThat(ace.getErrorCode()).isEqualTo("VALIDATION_REJECTED");
                    assertThat(ace.getRuleId()).isEqualTo("V12");
                });

        // 4. Restore safe create-before-terminate order ADD(1) < UPDATE(2) < REMOVE(3) + clean SaaS catalog & source-product evidence:
        //    V12 now passes, and because the TERMS_AND_CONDITIONS NONE line is preserved (no longer silently dropped!),
        //    LegalReviewClassifier flags 409 LEGAL_REVIEW_REQUIRED.
        seedCleanSaasEvidence(targetQuoteId, List.of("sku-1", "sku-2", "sku-3", "sku-tc"));
        seedRatePeriod(subUpdate, "src-upd-1", "sku-2");
        jdbc.update("UPDATE amendment_application_units SET dependency_order = 1 WHERE document_id = ? AND unit_no = 3",
                draft.id());
        jdbc.update("UPDATE amendment_application_units SET dependency_order = 3 WHERE document_id = ? AND unit_no = 1",
                draft.id());

        assertThatThrownBy(() -> documents.submit(priced.id(), priced.version(),
                new CommandContext(tenant, "drg565-caller", "k-submit-legal", "seller-1", ActorType.USER, "seller", "corr-4")))
                .isInstanceOf(AmendmentCommandException.class)
                .satisfies(ex -> {
                    AmendmentCommandException ace = (AmendmentCommandException) ex;
                    assertThat(ace.getStatus().value()).isEqualTo(409);
                    assertThat(ace.getErrorCode()).isEqualTo("LEGAL_REVIEW_REQUIRED");
                });
    }

    @Test
    @DisplayName("mixed REMOVE+UPDATE+ADD pure-SaaS document passes V12 in safe ADD<UPDATE<REMOVE order and transitions DRAFT -> IN_REVIEW")
    void mixedRemoveUpdateAddWithoutNonePassesV12AndTransitionsToInReview() {
        UUID tenant = UUID.randomUUID();
        UUID subRemove = UUID.randomUUID();
        UUID subAdd = UUID.randomUUID();
        UUID subUpdate = UUID.randomUUID();

        ContractHeader contract = new TransactionTemplate(transactions).execute(_ -> contracts.saveAndFlush(
                ContractHeader.builder()
                        .tenantId(tenant)
                        .contractNumber("C-565-OK-" + tenant.toString().substring(0, 6))
                        .customerAccountId(UUID.randomUUID())
                        .termModel(TermModel.TERMED)
                        .startDate(LocalDate.of(2026, 1, 1))
                        .endDate(LocalDate.of(2026, 12, 31))
                        .status(ContractStatus.ACTIVE)
                        .lastExecutedSeq(0)
                        .createdBy("drg565-it")
                        .build()));

        seedSubscription(subRemove, contract.getId());
        seedSubscription(subAdd, contract.getId());
        seedSubscription(subUpdate, contract.getId());

        UUID refRemove = UUID.randomUUID();
        UUID refUpdate = UUID.randomUUID();
        UUID refAdd = UUID.randomUUID();
        UUID lifecycleChangeId = UUID.randomUUID();
        UUID targetQuoteId = UUID.randomUUID();

        CreateAmendment createCmd = new CreateAmendment(
                lifecycleChangeId, 1, targetQuoteId, "snap-565-ok", SignaturePolicy.NOT_REQUIRED,
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 1), null, "USD",
                List.of(
                        new LineCommand(refRemove, ActionCode.REMOVE, BusinessCategory.CANCELLATION,
                                ApplyTargetType.SUBSCRIPTION, subRemove, "src-rem-ok", QuantitySemantics.DELTA,
                                BigDecimal.ONE, BigDecimal.ONE.negate(), BigDecimal.ZERO,
                                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 12, 31),
                                ChargeType.RECURRING, PriceAsOf.EFFECTIVE_DATE, PolicySlot.AMENDMENT, 1, 0L),
                        new LineCommand(refUpdate, ActionCode.UPDATE, BusinessCategory.UPSELL,
                                ApplyTargetType.SUBSCRIPTION, subUpdate, "src-upd-ok", QuantitySemantics.DELTA,
                                BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("2"),
                                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 12, 31),
                                ChargeType.RECURRING, PriceAsOf.EFFECTIVE_DATE, PolicySlot.AMENDMENT, 2, 0L),
                        new LineCommand(refAdd, ActionCode.ADD, BusinessCategory.UPSELL,
                                ApplyTargetType.SUBSCRIPTION, subAdd, null, QuantitySemantics.DELTA,
                                BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ONE,
                                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 12, 31),
                                ChargeType.RECURRING, PriceAsOf.EFFECTIVE_DATE, PolicySlot.AMENDMENT, 3, 0L)));

        AmendmentView draft = documents.create(contract.getId(), createCmd,
                new CommandContext(tenant, "drg565-caller", "k-ok-create", "seller-1", ActorType.USER, "seller", "corr-ok-1"));

        InstallPricing pricing = new InstallPricing(draft.version(), lifecycleChangeId, 1, targetQuoteId,
                "snap-565-ok", HASH, "policy", "v1", "dec-1", "trace-1", "USD",
                new BigDecimal("10.0000"), new BigDecimal("10.0000"), BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(
                        new PricedLine(refRemove, "sku-1", "pb-1", HASH, "policy", "v1", "dec-1", "trace-1",
                                new BigDecimal("10.0000"), new BigDecimal("-10.0000")),
                        new PricedLine(refUpdate, "sku-2", "pb-1", HASH, "policy", "v1", "dec-1", "trace-1",
                                new BigDecimal("10.0000"), new BigDecimal("10.0000")),
                        new PricedLine(refAdd, "sku-3", "pb-1", HASH, "policy", "v1", "dec-1", "trace-1",
                                new BigDecimal("10.0000"), new BigDecimal("10.0000"))));
        AmendmentView priced = revisions.installPricing(draft.id(), 1, pricing,
                new CommandContext(tenant, "drg565-caller", "k-ok-price", "seller-1", ActorType.USER, "seller", "corr-ok-2"));

        seedCleanSaasEvidence(targetQuoteId, List.of("sku-1", "sku-2", "sku-3"));
        seedRatePeriod(subUpdate, "src-upd-ok", "sku-2");

        AmendmentView submitted = documents.submit(priced.id(), priced.version(),
                new CommandContext(tenant, "drg565-caller", "k-ok-submit", "seller-1", ActorType.USER, "seller", "corr-ok-3"));
        assertThat(submitted.status()).isEqualTo(AmendmentDocumentStatus.IN_REVIEW);
    }

    private void seedRatePeriod(UUID subUuid, String acceptedLineUuid, String productExternalId) {
        Long subId = jdbc.queryForObject("SELECT id FROM subscriptions WHERE uuid = ?", Long.class, subUuid.toString());
        jdbc.update("""
                INSERT INTO subscription_rate_periods (uuid, subscription_id, accepted_line_uuid,
                    product_external_id, sequence, start_date, billing_anchor_date, end_date,
                    effective_end_date, quantity, net_unit_price, period_amount, currency_code,
                    billing_frequency, provenance, applied, retired, is_deleted, version, created_at)
                VALUES (?, ?, ?, ?, 1, DATE '2026-01-01', DATE '2026-01-01', DATE '2026-12-31',
                    DATE '2026-12-31', 1, 10.00, 120.00, 'USD', 'MONTHLY', 'QUOTE_ACCEPTED',
                    true, false, false, 0, now())
                """, UUID.randomUUID().toString(), subId, acceptedLineUuid, productExternalId);
    }

    private void seedCleanSaasEvidence(UUID targetQuoteId, List<String> skus) {
        jdbc.execute("create schema if not exists quote");
        jdbc.execute("create schema if not exists product");
        jdbc.execute("""
                create table if not exists quote.quotes (
                    id bigserial primary key,
                    uuid varchar(36) not null unique,
                    terms_and_conditions text,
                    notes text,
                    internal_notes text,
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
        jdbc.update("insert into quote.quotes (uuid) values (?) on conflict (uuid) do nothing",
                targetQuoteId.toString());
        Long quoteRow = jdbc.queryForObject("select id from quote.quotes where uuid = ?", Long.class,
                targetQuoteId.toString());
        for (String sku : skus) {
            Long lineCount = jdbc.queryForObject(
                    "select count(*) from quote.quote_line_items where quote_id = ? and product_external_id = ?",
                    Long.class, quoteRow, sku);
            if (lineCount == 0) {
                jdbc.update("insert into quote.quote_line_items (quote_id, product_external_id) values (?, ?)",
                        quoteRow, sku);
            }
            Long prodCount = jdbc.queryForObject(
                    "select count(*) from product.products where sku = ? and is_deleted = false",
                    Long.class, sku);
            if (prodCount == 0) {
                jdbc.update("insert into product.products (sku, product_type) values (?, 'SAAS_SEAT_NAMED')", sku);
            }
        }
    }

    private void seedSubscription(UUID subId, UUID contractId) {
        jdbc.update("""
                INSERT INTO subscriptions(uuid, subscription_number, customer_id, quote_id, plan_name,
                    start_date, end_date, status, currency_code, contract_id, commercial_revision)
                VALUES (?, ?, 'customer-565', 'quote-565', 'Plan', '2026-01-01', '2026-12-31', 'ACTIVE', 'USD', ?, 0)
                """, subId.toString(), "SUB-" + subId.toString().substring(0, 8), contractId);
    }
}
