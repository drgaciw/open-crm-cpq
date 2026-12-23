package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.quote.client.SubscriptionScheduleClient;
import com.opencrm.quote.client.SubscriptionScheduleView;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.ramp.RampScheduleViews;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/**
 * DoD C18 for the multi-line continuation write path ({@link QuoteContinuationService#author} -> quote, lines,
 * ramp steps and the {@code commercial_decision_audit} row): repeated call, concurrent call on the same
 * subscription revision, and mid-failure with rollback. Real PostgreSQL, real transactions, synthetic data.
 * No test method is {@code @Transactional}, so nothing here can mask a missing commit or rollback.
 *
 * <p>Continuation authoring has no idempotency key. The repeated and concurrent tests RECORD the current
 * behaviour (two independent drafts, two audit rows). They do not endorse it: whether authoring should
 * dedupe or answer 409 is an open owner decision.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = QuoteMultiLineContinuationIntegrationTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.default_schema=quote",
        "spring.flyway.enabled=true",
        "spring.flyway.schemas=quote",
        "spring.flyway.default-schema=quote",
        "opencrm.pricing.ramp.enabled=true",
        "spring.datasource.hikari.maximum-pool-size=4",
        "spring.datasource.hikari.minimum-idle=1",
        "spring.autoconfigure.exclude=com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
})
@DisplayName("C18 multi-line continuation write path: repeat, concurrency, rollback")
class QuoteMultiLineContinuationWritePathIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=quote");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private QuoteContinuationService continuations;
    @Autowired
    private QuoteRepository quotes;
    @Autowired
    private QuoteLineItemRepository lineItems;
    @Autowired
    private SubscriptionScheduleClient schedules;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionTemplate transactions;

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    void setUp() {
        reset(schedules);
    }

    @Test
    void repeatedIdenticalCallCreatesASecondIndependentDraftAndAuditRow() throws Exception {
        String subscription = "SUB-C18-REPEAT";
        when(schedules.byNumber(subscription)).thenReturn(schedule(subscription));
        QuoteContinuationRequest request = request(subscription, 70, 10);

        QuoteDto first = continuations.author(request);
        List<Map<String, Object>> firstQuoteBefore = rows("quote.quotes", "id", first.getId());
        List<Map<String, Object>> firstLinesBefore = rows("quote.quote_line_items", "quote_id", first.getId());
        List<Map<String, Object>> firstAuditBefore = rows("quote.commercial_decision_audit", "quote_id", first.getId());

        QuoteDto second = continuations.author(request);

        // Current behaviour, recorded and not endorsed: no dedupe, so a second draft is created.
        assertThat(second.getId()).isNotEqualTo(first.getId());
        assertThat(second.getQuoteNumber()).isNotEqualTo(first.getQuoteNumber());
        assertThat(auditCount(subscription)).isEqualTo(2);
        assertThat(rows("quote.quotes", "id", first.getId())).isEqualTo(firstQuoteBefore);
        assertThat(rows("quote.quote_line_items", "quote_id", first.getId())).isEqualTo(firstLinesBefore);
        assertThat(rows("quote.commercial_decision_audit", "quote_id", first.getId())).isEqualTo(firstAuditBefore);

        JsonNode firstOutputs = assertDraftAndAuditAgree(first, 70, 10);
        JsonNode secondOutputs = assertDraftAndAuditAgree(second, 70, 10);
        assertThat(secondOutputs.get("lines")).isEqualTo(firstOutputs.get("lines"));
        assertThat(secondOutputs.get("tcv")).isEqualTo(firstOutputs.get("tcv"));
    }

    @Test
    @Timeout(90)
    void concurrentCallsOnTheSameRevisionEachCommitAnUnmixedDraftAndAuditRow() throws Exception {
        String subscription = "SUB-C18-CONCURRENT";
        SubscriptionScheduleView view = schedule(subscription);
        CyclicBarrier bothInsideTransaction = new CyclicBarrier(2);
        ConcurrentLinkedQueue<Integer> backends = new ConcurrentLinkedQueue<>();
        // The barrier sits before any write: the quote number counter row is locked until commit, so a
        // later barrier could never be reached by both callers.
        when(schedules.byNumber(subscription)).thenAnswer(_ -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            backends.add(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            bothInsideTransaction.await(20, TimeUnit.SECONDS);
            return view;
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        QuoteDto left;
        QuoteDto right;
        try {
            Future<QuoteDto> a = pool.submit(() -> continuations.author(request(subscription, 70, 10)));
            Future<QuoteDto> b = pool.submit(() -> continuations.author(request(subscription, 40, 5)));
            left = a.get(60, TimeUnit.SECONDS);
            right = b.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(backends).hasSize(2).doesNotHaveDuplicates();
        // validate() reads the schedule again, from one thread: drop the barrier answer first.
        reset(schedules);
        when(schedules.byNumber(subscription)).thenReturn(view);
        // Current behaviour, recorded and not endorsed: both succeed; there is no 409 and no dedupe.
        assertThat(left.getId()).isNotEqualTo(right.getId());
        assertThat(left.getQuoteNumber()).isNotEqualTo(right.getQuoteNumber());
        assertThat(auditCount(subscription)).isEqualTo(2);
        JsonNode leftOutputs = assertDraftAndAuditAgree(left, 70, 10);
        JsonNode rightOutputs = assertDraftAndAuditAgree(right, 40, 5);
        assertThat(leftOutputs.get("tcv")).isNotEqualTo(rightOutputs.get("tcv"));
    }

    /** The insert affects no row without a database error, so only the service's own transaction can roll back. */
    @Test
    void auditInsertThatWritesNoRowRollsBackQuoteLinesAndRampStepsAndARetrySucceeds() throws Exception {
        String subscription = "SUB-C18-NOROW";
        assertAuditFailureRollsBackThenRetrySucceeds(subscription, "RETURN NULL;",
                () -> assertThatThrownBy(() -> continuations.author(request(subscription, 70, 10)))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage("Multi-line continuation commercial decision was not recorded"));
    }

    /** The trigger reports what was visible in the failing transaction, proving the failure is mid-write. */
    @Test
    void auditInsertDatabaseErrorAfterQuoteAndLinesAreWrittenRollsBackAllAndARetrySucceeds() throws Exception {
        String subscription = "SUB-C18-RAISE";
        assertAuditFailureRollsBackThenRetrySucceeds(subscription, """
                RAISE EXCEPTION 'c18-forced quotes=% lines=%',
                    (SELECT count(*) FROM quote.quotes WHERE id = NEW.quote_id),
                    (SELECT count(*) FROM quote.quote_line_items WHERE quote_id = NEW.quote_id);
                """,
                () -> assertThatThrownBy(() -> continuations.author(request(subscription, 70, 10)))
                        .isInstanceOf(org.springframework.dao.DataAccessException.class)
                        .hasStackTraceContaining("c18-forced quotes=1 lines=2"));
    }

    private void assertAuditFailureRollsBackThenRetrySucceeds(String subscription, String triggerBody,
                                                              Runnable failingCall) throws Exception {
        when(schedules.byNumber(subscription)).thenReturn(schedule(subscription));
        List<Long> before = tableCounts();
        jdbc.execute("CREATE FUNCTION quote.c18_fail_audit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + triggerBody + " END $$");
        try {
            jdbc.execute("CREATE TRIGGER c18_fail_audit BEFORE INSERT ON quote.commercial_decision_audit "
                    + "FOR EACH ROW WHEN (NEW.subscription_id = '" + subscription + "') "
                    + "EXECUTE FUNCTION quote.c18_fail_audit()");
            failingCall.run();
            assertThat(tableCounts()).as("quotes, lines, ramp steps, audit rows").isEqualTo(before);
        } finally {
            jdbc.execute("DROP FUNCTION quote.c18_fail_audit() CASCADE");
        }

        // Stated recovery: nothing was left behind, so the caller repeats the same request.
        QuoteDto retried = continuations.author(request(subscription, 70, 10));
        assertDraftAndAuditAgree(retried, 70, 10);
        assertThat(auditCount(subscription)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM quote.quotes WHERE target_subscription_number = ?",
                Long.class, subscription)).isEqualTo(1L);
    }

    private JsonNode assertDraftAndAuditAgree(QuoteDto authored, int coreQuantity, int addedQuantity)
            throws Exception {
        Map<String, Object> audit = jdbc.queryForMap(
                "SELECT quote_number, inputs_json, outputs_json FROM quote.commercial_decision_audit WHERE quote_id = ?",
                authored.getId());
        JsonNode inputs = json.readTree(audit.get("inputs_json").toString());
        JsonNode outputs = json.readTree(audit.get("outputs_json").toString());
        assertThat(audit.get("quote_number")).isEqualTo(authored.getQuoteNumber());
        assertThat(outputs.get("quoteId").asLong()).isEqualTo(authored.getId());
        assertThat(outputs.get("quoteNumber").asText()).isEqualTo(authored.getQuoteNumber());
        assertThat(inputs.get("lines").get(0).get("quantity").asInt()).isEqualTo(coreQuantity);
        assertThat(inputs.get("lines").get(1).get("quantity").asInt()).isEqualTo(addedQuantity);
        assertThat(outputs.get("lines")).hasSize(2);
        outputs.get("lines").forEach(line -> {
            assertThat(line.get("periods")).isNotEmpty();
            assertThat(line.get("periods")).hasSize(line.get("periodCount").asInt());
        });

        transactions.executeWithoutResult(_ -> {
            Quote quote = quotes.findByIdAndDeletedFalse(authored.getId()).orElseThrow();
            List<QuoteLineItem> persisted = lineItems.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(quote.getId());
            assertThat(persisted).extracting(line -> line.getQuantity()).containsExactly(coreQuantity, addedQuantity);
            assertThat(outputs.get("lines").get(0).get("quantity").asInt()).isEqualTo(coreQuantity);
            assertThat(outputs.get("lines").get(1).get("quantity").asInt()).isEqualTo(addedQuantity);
            // The audit must carry this quote's own per-line periods and initial proration, as persisted.
            for (int i = 0; i < persisted.size(); i++) {
                assertAuditLineMatches(persisted.get(i), outputs.get("lines").get(i));
            }
            // validate() re-plans from the stored request and rejects lines or ramp steps that differ.
            assertThat(continuations.validate(quote, persisted).tcv())
                    .isEqualByComparingTo(new BigDecimal(outputs.get("tcv").asText()));
        });
        return outputs;
    }

    private void assertAuditLineMatches(QuoteLineItem line, JsonNode audited) {
        var steps = RampScheduleViews.activeSteps(line);
        assertThat(steps).isNotEmpty();
        assertThat(audited.get("periods")).hasSize(steps.size());
        for (int p = 0; p < steps.size(); p++) {
            var step = steps.get(p);
            JsonNode period = audited.get("periods").get(p);
            assertThat(List.of(period.get("sequence").asInt(), period.get("startMonth").asInt(),
                    period.get("months").asInt(), period.get("quantity").asInt()))
                    .as("audit period %s of line %s", p, line.getLineNumber())
                    .containsExactly(step.getSequence(), step.getStartMonth(), step.getMonths(), step.getQuantity());
            assertThat(new BigDecimal(period.get("unitPrice").asText())).isEqualByComparingTo(step.getUnitPrice());
        }
        JsonNode proration = audited.get("initialProration");
        assertThat(proration.isObject()).isTrue();
        JsonNode stored;
        try {
            stored = json.readTree(line.getInitialProrationJson());
        } catch (Exception ex) {
            throw new AssertionError("Unreadable persisted initial proration", ex);
        }
        assertThat(proration.get("quantity").asInt()).isEqualTo(stored.get("quantity").asInt());
        assertThat(new BigDecimal(proration.get("periodAmount").asText()))
                .isEqualByComparingTo(new BigDecimal(stored.get("periodAmount").asText()));
    }

    private List<Map<String, Object>> rows(String table, String column, Long id) {
        return jdbc.queryForList("SELECT * FROM " + table + " WHERE " + column + " = ? ORDER BY id", id);
    }

    private long auditCount(String subscription) {
        return jdbc.queryForObject("SELECT count(*) FROM quote.commercial_decision_audit WHERE subscription_id = ?",
                Long.class, subscription);
    }

    private List<Long> tableCounts() {
        return List.of("quotes", "quote_line_items", "quote_ramp_steps", "commercial_decision_audit").stream()
                .map(table -> jdbc.queryForObject("SELECT count(*) FROM quote." + table, Long.class))
                .toList();
    }

    private static QuoteContinuationRequest request(String subscription, int coreQuantity, int addedQuantity) {
        return QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.AMENDMENT)
                .targetSubscriptionNumber(subscription)
                .observedRevision(7L)
                .customerExternalId("cust-c18")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 15))
                .lines(List.of(
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid(subscription + "-source")
                                .action(ContinuationLineItemRequest.Action.UPDATE)
                                .quantity(coreQuantity)
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .action(ContinuationLineItemRequest.Action.ADD)
                                .productExternalId("addon-c18")
                                .productName("Synthetic Add-on")
                                .lineItemType("SAAS_SEAT_NAMED")
                                .productType("SAAS_SEAT_NAMED")
                                .billingFrequency("MONTHLY")
                                .quantity(addedQuantity)
                                .unitPrice(new BigDecimal("25.00"))
                                .build()))
                .build();
    }

    private static SubscriptionScheduleView schedule(String subscription) {
        var line = SubscriptionScheduleView.Line.builder()
                .acceptedLineUuid(subscription + "-source")
                .productExternalId("product-c18")
                .productName("Synthetic Seats")
                .provenance("ACCEPTED_PRICED")
                .productType("SAAS_SEAT_NAMED")
                .lineItemType("SAAS_SEAT_NAMED")
                .billingFrequency("MONTHLY")
                .periods(new ArrayList<>())
                .build();
        for (int i = 0; i < 3; i++) {
            line.getPeriods().add(SubscriptionScheduleView.Period.builder()
                    .sequence(i + 1).startMonth(i * 12 + 1).months(12).quantity(50)
                    .startDate(LocalDate.of(2027 + i, 1, 1)).endDate(LocalDate.of(2027 + i, 12, 31))
                    .netUnitPrice(BigDecimal.valueOf(40 + i * 5))
                    .netMonthly(BigDecimal.valueOf(2000 + i * 250))
                    .periodAmount(BigDecimal.valueOf(24000 + i * 3000))
                    .build());
        }
        return SubscriptionScheduleView.builder()
                .subscriptionNumber(subscription)
                .customerId("cust-c18")
                .currencyCode("USD")
                .status("ACTIVE")
                .startDate(LocalDate.of(2027, 1, 1))
                .endDate(LocalDate.of(2029, 12, 31))
                .commercialRevision(7L)
                .lines(List.of(line))
                .build();
    }
}
