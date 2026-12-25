package com.opencrm.quote.lifecycle;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.ContinuationEvaluationView;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.client.SubscriptionScheduleClient;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.RestClient;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * DRG-560 H2 (residual of DRG-936): lifecycle submit creates the canonical approval-routing row through the
 * quote-service BFF, reusing the PR #1346 amendment approval path
 * ({@code POST /api/v1/amendment-approvals/evaluate-and-submit}, {@code CONTRACT_MODIFICATION}, OQ17 triggers).
 *
 * <p>OQ-560-5 is Decided G5-A (D3, 2026-12-10): existing columns only. {@code quote_id} is the continuation
 * quote, {@code line_id} is null (whole document), {@code approval_ref} is the request id when a row exists and
 * null otherwise. The tier is derived by approval-routing from the persisted quote; the client never supplies it.</p>
 *
 * <p>Crosses HTTP: the production-wired {@link LifecycleChangeService} (component scan of the lifecycle package,
 * flag on) talks to a mock approval-routing through the real {@link ApprovalRoutingClient}. Docker-free.</p>
 */
@DisplayName("DRG-560 H2: lifecycle submit routes through the approval-routing BFF")
class LifecycleApprovalRoutingBffIntegrationTest {

    private static final String TENANT = "tenant-a";
    private static final String EVALUATE_AND_SUBMIT =
            "http://routing.test/api/v1/amendment-approvals/evaluate-and-submit";
    private static final LocalDate FROM = LocalDate.parse("2026-11-01");
    private static final LocalDate TO = LocalDate.parse("2027-10-31");
    private static final UUID CONTRACT = UUID.fromString("6b1c2a10-0c3a-4b7e-9f11-2a6e0c9d4b21");

    private static final String TRIGGERED = "{\"success\":true,\"data\":{\"approvalRequired\":true,"
            + "\"approvalRef\":\"APR-42\",\"approvalId\":42,\"approvalTier\":\"DEAL_DESK\",\"status\":\"PENDING\","
            + "\"breachTypes\":[\"BACKDATING\"],\"supersededCount\":0}}";
    private static final String NOT_TRIGGERED = "{\"success\":true,\"data\":{\"approvalRequired\":false,"
            + "\"approvalRef\":null,\"approvalId\":null,\"approvalTier\":null,\"status\":null,"
            + "\"breachTypes\":[],\"supersededCount\":0}}";

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final LifecycleChangeRepository changes = mock(LifecycleChangeRepository.class);
    private final PricingServiceClient pricing = mock(PricingServiceClient.class);
    private final Map<UUID, LifecycleChange> stored = new HashMap<>();

    private MockRestServiceServer relayServer;
    private MockRestServiceServer submitServer;
    private ApprovalRoutingClient routingClient;
    private String seller;

    @BeforeEach
    void setUp() {
        RestClient.Builder relay = RestClient.builder().baseUrl("http://routing.test");
        relayServer = MockRestServiceServer.bindTo(relay).build();
        RestClient.Builder submit = RestClient.builder().baseUrl("http://routing.test");
        submitServer = MockRestServiceServer.bindTo(submit).build();
        routingClient = new ApprovalRoutingClient(relay.build(), submit.build(),
                new CurrentActor("service:quote-service", false));

        when(changes.save(any())).thenAnswer(invocation -> {
            LifecycleChange change = invocation.getArgument(0);
            if (change.getVersion() == null) {
                change.setVersion(0L);
            }
            stored.put(change.getId(), change);
            return change;
        });
        when(changes.findByIdAndTid(any(), any())).thenAnswer(invocation -> {
            LifecycleChange change = stored.get(invocation.getArgument(0));
            if (change == null || !change.getTid().equals(invocation.getArgument(1))) {
                return Optional.empty();
            }
            return Optional.of(change);
        });
        when(changes.advanceVersion(any(), any(), any(Long.class))).thenAnswer(invocation -> {
            LifecycleChange change = stored.get(invocation.getArgument(0));
            Long expected = invocation.getArgument(2);
            if (change == null || !change.getTid().equals(invocation.getArgument(1))
                    || !expected.equals(change.getVersion())) {
                return 0;
            }
            change.setVersion(expected + 1);
            return 1;
        });
        when(pricing.evaluateContinuation(any())).thenAnswer(invocation -> priced(invocation.getArgument(0)));
        seller = LifecycleCallers.signIn("seller", TENANT, "CPQ.User");
    }

    @AfterEach
    void tearDown() {
        TestCallers.clear();
        stored.clear();
    }

    @Test
    @DisplayName("a firing trigger creates exactly one row: continuation quote id, no line id, server tier, approvalRef")
    void triggerCreatesExactlyOneRoutingRow() {
        AtomicReference<JsonNode> sent = new AtomicReference<>();
        submitServer.expect(ExpectedCount.once(), requestTo(EVALUATE_AND_SUBMIT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(capture(sent))
                .andRespond(withSuccess(TRIGGERED, MediaType.APPLICATION_JSON));

        run(service -> {
            UUID id = pricedChange(service);

            LifecycleChangeResult submitted = service.submit(id, version(1L));
            LifecycleChangeResult replay = service.submit(id, version(1L));

            assertThat(submitted.replayed()).isFalse();
            assertThat(submitted.body().getStatus()).isEqualTo("IN_APPROVAL");
            JsonNode body = json.valueToTree(submitted.body());
            assertThat(body.path("approvalRef").asText(null)).isEqualTo("APR-42");
            assertThat(body.path("approvalTier").asText(null)).isEqualTo("DEAL_DESK");
            assertThat(replay.replayed()).isTrue();
            assertThat(stored.get(id).getStatus()).isEqualTo(LifecycleChangeStatus.IN_APPROVAL);

            JsonNode request = sent.get();
            assertThat(request).as("one evaluate-and-submit call reached approval-routing").isNotNull();
            assertContinuationQuoteId(request, id);
            assertThat(request.path("quoteTenantId").asText(null)).isEqualTo(TENANT);
            assertThat(request.path("actingUserId").asText(null)).isEqualTo(seller);
            assertNoClientTierOrLine(request);
        });
        submitServer.verify();
        relayServer.verify();
    }

    @Test
    @DisplayName("no trigger: no row, approvalRef null, no 503")
    void noTriggerCreatesNoRow() {
        AtomicReference<JsonNode> sent = new AtomicReference<>();
        submitServer.expect(ExpectedCount.once(), requestTo(EVALUATE_AND_SUBMIT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(capture(sent))
                .andRespond(withSuccess(NOT_TRIGGERED, MediaType.APPLICATION_JSON));

        run(service -> {
            UUID id = pricedChange(service);

            LifecycleChangeResult submitted = service.submit(id, version(1L));

            JsonNode body = json.valueToTree(submitted.body());
            assertThat(body.has("approvalRef")).as("response exposes approvalRef").isTrue();
            assertThat(body.get("approvalRef").isNull()).isTrue();
            assertThat(sent.get()).isNotNull();
            assertContinuationQuoteId(sent.get(), id);
            assertNoClientTierOrLine(sent.get());
        });
        submitServer.verify();
    }

    @Test
    void missingRequiredApprovalEvidenceCannotAdvanceTheChange() {
        submitServer.expect(ExpectedCount.once(), requestTo(EVALUATE_AND_SUBMIT))
                .andRespond(withSuccess(TRIGGERED.replace("APR-42", ""), MediaType.APPLICATION_JSON));
        run(service -> {
            UUID id = pricedChange(service);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.submit(id, version(1L)))
                    .hasMessageContaining("incomplete approval evidence");
            assertThat(stored.get(id).getStatus()).isEqualTo(LifecycleChangeStatus.PRICED);
        });
    }

    @Test
    @DisplayName("routing unavailable: 503 and the change does not enter IN_APPROVAL")
    void routingUnavailableFailsClosed() {
        submitServer.expect(ExpectedCount.once(), requestTo(EVALUATE_AND_SUBMIT))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        run(service -> {
            UUID id = pricedChange(service);

            assertThatThrownBy(() -> service.submit(id, version(1L)))
                    .isInstanceOfSatisfying(BusinessException.class,
                            ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
            assertThat(stored.get(id).getStatus()).isNotEqualTo(LifecycleChangeStatus.IN_APPROVAL);
        });
        // The call must actually be attempted; refusing locally without asking approval-routing is not routing.
        submitServer.verify();
    }

    @Test
    @DisplayName("a client-supplied tier is ignored: only the server-derived tier is used")
    void clientSuppliedTierIsIgnored() throws Exception {
        AtomicReference<JsonNode> sent = new AtomicReference<>();
        submitServer.expect(ExpectedCount.once(), requestTo(EVALUATE_AND_SUBMIT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(capture(sent))
                .andRespond(withSuccess(TRIGGERED, MediaType.APPLICATION_JSON));
        VersionedCommand command = json.readValue(
                "{\"version\":1,\"tier\":\"CFO\",\"approvalTier\":\"CFO\",\"approverRole\":\"CFO\"}",
                VersionedCommand.class);

        run(service -> {
            UUID id = pricedChange(service);

            LifecycleChangeResult submitted = service.submit(id, command);

            assertThat(json.valueToTree(submitted.body()).path("approvalTier").asText(null)).isEqualTo("DEAL_DESK");
            assertThat(sent.get()).isNotNull();
            assertThat(sent.get().toString()).doesNotContain("CFO");
            assertNoClientTierOrLine(sent.get());
        });
        submitServer.verify();
    }

    private void run(Consumer<LifecycleChangeService> body) {
        JdbcTemplate db = mock(JdbcTemplate.class);
        when(db.queryForList(any(String.class), org.mockito.ArgumentMatchers.eq(String.class),
                any(UUID.class), org.mockito.ArgumentMatchers.eq(TENANT), org.mockito.ArgumentMatchers.eq(2L)))
                .thenReturn(List.of("Q-2026-1039"));
        new ApplicationContextRunner()
                .withUserConfiguration(Scan.class)
                .withPropertyValues("opencrm.lifecycle-change.enabled=true")
                .withBean(LifecycleChangeRepository.class, () -> changes)
                .withBean(JdbcTemplate.class, () -> db)
                .withBean(PricingServiceClient.class, () -> pricing)
                .withBean(SubscriptionScheduleClient.class, () -> mock(SubscriptionScheduleClient.class))
                .withBean(ApprovalRoutingClient.class, () -> routingClient)
                .withBean(CurrentActor.class, () -> new CurrentActor("service:quote-service", false))
                .withBean(ObjectMapper.class, () -> json)
                .run(loaded -> {
                    assertThat(loaded).hasNotFailed();
                    body.accept(loaded.getBean(LifecycleChangeService.class));
                });
    }

    /** G5-A: quote_id is the continuation quote, never the lifecycle change id or the contract id. */
    private static void assertContinuationQuoteId(JsonNode request, UUID changeId) {
        String quoteId = request.path("quoteId").asText(null);
        assertThat(quoteId).as("persisted continuation quote number").isEqualTo("Q-2026-1039");
        assertThat(quoteId).isNotEqualTo(changeId.toString()).isNotEqualTo(CONTRACT.toString());
    }

    /** line_id null (whole document); no tier or OQ17 trigger facts chosen by quote-service or the client. */
    private static void assertNoClientTierOrLine(JsonNode request) {
        for (String field : List.of("lineId", "tier", "approvalTier", "approverRole",
                "overrideTriggered", "backdatingTriggered", "arrDelta", "financeThresholdAmount")) {
            assertThat(request.path(field).isMissingNode() || request.path(field).isNull())
                    .as("request field %s must be absent or null", field).isTrue();
        }
    }

    private RequestMatcher capture(AtomicReference<JsonNode> sent) {
        return request -> sent.set(json.readTree(((MockClientHttpRequest) request).getBodyAsString()));
    }

    private static UUID pricedChange(LifecycleChangeService service) {
        UUID id = service.create(oneAddLine(), null).body().getId();
        assertThat(service.price(id, PriceLifecycleChangeRequest.builder().version(0L).build()).body().getStatus())
                .isEqualTo("PRICED");
        return id;
    }

    private static VersionedCommand version(long version) {
        return VersionedCommand.builder().version(version).build();
    }

    private static CreateLifecycleChangeRequest oneAddLine() {
        return CreateLifecycleChangeRequest.builder()
                .intent("AMEND")
                .initiationTrigger("MANUAL")
                .actionDate(FROM)
                .contractEffectiveDate(FROM)
                .contractId(CONTRACT)
                .currencyCode("USD")
                .outputMode("QUOTE")
                .lines(new ArrayList<>(List.of(ChangeLineWrite.builder()
                        .actionCode("ADD")
                        .quantitySemantics("ABSOLUTE")
                        .startQty("0.0000")
                        .deltaQty("2.0000")
                        .endQty("2.0000")
                        .effectiveFrom(FROM)
                        .effectiveTo(TO)
                        .productExternalId("sku-seat")
                        .build())))
                .build();
    }

    @SuppressWarnings("unchecked")
    private static ApiResponse<ContinuationEvaluationView> priced(Map<String, Object> request) {
        List<Map<String, Object>> lines = (List<Map<String, Object>>) request.get("lines");
        ContinuationEvaluationView view = new ContinuationEvaluationView();
        view.setTraceId("trace-1");
        view.setPolicyId("policy-amend");
        view.setPolicyVersion("9");
        view.setLines(lines.stream().map(line -> {
            ContinuationEvaluationView.Line pricedLine = new ContinuationEvaluationView.Line();
            pricedLine.setLineRef(String.valueOf(line.get("lineRef")));
            pricedLine.setPolicyDecisionId("dec-" + line.get("lineRef"));
            pricedLine.setPolicyId("policy-amend");
            pricedLine.setPolicyVersion("9");
            pricedLine.setTraceId("trace-1");
            pricedLine.setProductExternalId("sku-seat");
            pricedLine.setPricebookVersion("pb-2026.10");
            pricedLine.setConfigurationHash(null);
            pricedLine.setProcedureStatus("PRICED");
            pricedLine.setEndQuantity(String.valueOf(line.get("endQuantity")));
            pricedLine.setUnitRate("40.0000");
            pricedLine.setAmount("100.0000");
            return pricedLine;
        }).toList());
        return ApiResponse.success(view);
    }

    @Configuration
    @ComponentScan(basePackageClasses = LifecycleChangeService.class)
    static class Scan {
    }
}
