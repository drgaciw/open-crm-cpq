package com.opencrm.quote.lifecycle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.quote.client.ContinuationEvaluationView;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-974 AC2, consumer half. The request {@code LifecycleChangeService.price} really sends and the fields
 * {@link ContinuationEvaluationView} binds are pinned to the shared fixture
 * {@code docs/contracts/pricing-continuation-evaluate.v1.json}, which pricing-service's
 * {@code ContinuationEvaluateContractTest} pins its route to. {@code LifecyclePricingClientTest} uses a mock server
 * and cannot see a provider rename; this test fails the build when either side drifts from the fixture.
 */
@DisplayName("Lifecycle pricing: consumer contract with pricing-service")
class LifecycleContinuationContractTest {

    private static final Path FIXTURE = Path.of("../../../docs/contracts/pricing-continuation-evaluate.v1.json");
    private static final LocalDate FROM = LocalDate.parse("2026-11-01");
    private static final LocalDate TO = LocalDate.parse("2027-10-31");
    private static final String SUBSCRIPTION = "9c0e1f22-7a11-4d33-8b44-1e2f3a4b5c6d";

    private final LifecycleChangeRepository changes = mock(LifecycleChangeRepository.class);
    private final PricingServiceClient pricing = mock(PricingServiceClient.class);
    private final Map<UUID, LifecycleChange> stored = new HashMap<>();
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @AfterEach
    void signOut() {
        TestCallers.clear();
    }

    private JsonNode fixture() throws IOException {
        return json.readTree(Files.readString(FIXTURE));
    }

    private static Set<String> names(JsonNode node) {
        Set<String> out = new TreeSet<>();
        node.fieldNames().forEachRemaining(out::add);
        return out;
    }

    private static Set<String> texts(JsonNode array) {
        Set<String> out = new TreeSet<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    private static Set<String> fieldsOf(Class<?> type) {
        Set<String> out = new TreeSet<>();
        Arrays.stream(type.getDeclaredFields())
                .filter(f -> !Modifier.isStatic(f.getModifiers()) && !f.isSynthetic())
                .map(Field::getName).forEach(out::add);
        return out;
    }

    @Test
    @DisplayName("the request price() sends has exactly the fixture's keys, enum spellings and value formats")
    @SuppressWarnings("unchecked")
    void requestMatchesFixture() throws IOException {
        when(changes.save(any())).thenAnswer(inv -> {
            LifecycleChange change = inv.getArgument(0);
            if (change.getVersion() == null) {
                change.setVersion(0L);
            }
            stored.put(change.getId(), change);
            return change;
        });
        when(changes.findByIdAndTid(any(), any())).thenAnswer(inv -> Optional.ofNullable(stored.get(inv.getArgument(0))));
        when(changes.advanceVersion(any(), any(), any(Long.class))).thenReturn(1);
        SubscriptionTargetReader subscriptions = mock(SubscriptionTargetReader.class);
        when(subscriptions.read(any())).thenReturn(new SubscriptionTarget(SUBSCRIPTION, "ACTIVE", 4L));
        when(pricing.evaluateContinuation(any())).thenReturn(ApiResponse.error("stop"));
        LifecycleChangeService service = new LifecycleChangeService(changes, mock(LifecycleChangeAuditWriter.class),
                subscriptions, pricing, json, mock(LifecycleCreateLock.class));

        LifecycleCallers.signIn("seller", "tenant-a", "CPQ.User");
        UUID id = service.create(CreateLifecycleChangeRequest.builder()
                .intent("AMEND").initiationTrigger("MANUAL").actionDate(FROM).contractEffectiveDate(FROM)
                .contractId(UUID.fromString("6b1c2a10-0c3a-4b7e-9f11-2a6e0c9d4b21")).currencyCode("USD")
                .outputMode("QUOTE")
                .lines(new ArrayList<>(List.of(
                        ChangeLineWrite.builder().actionCode("UPDATE").quantitySemantics("DELTA")
                                .targetSubscriptionId(SUBSCRIPTION).sourceAcceptedLineUuid("line-accepted-1")
                                .observedCommercialRevision(4L).startQty("10.0000").deltaQty("5.0000").endQty("15.0000")
                                .effectiveFrom(FROM).effectiveTo(TO).productExternalId("sku-seat").build(),
                        ChangeLineWrite.builder().actionCode("ADD").quantitySemantics("ABSOLUTE").startQty("0.0000")
                                .deltaQty("2.0000").endQty("2.0000").effectiveFrom(FROM).effectiveTo(TO)
                                .productExternalId("sku-seat").build())))
                .build(), null).body().getId();
        try {
            service.price(id, PriceLifecycleChangeRequest.builder().version(0L).build());
        } catch (RuntimeException expectedRejection) {
            // the stubbed provider refuses; only the request it was sent matters here
        }

        ArgumentCaptor<Map<String, Object>> sent = ArgumentCaptor.forClass(Map.class);
        verify(pricing).evaluateContinuation(sent.capture());
        JsonNode actual = json.valueToTree(sent.getValue());
        JsonNode expected = fixture().get("request");
        assertThat(names(actual)).as("request keys").isEqualTo(names(expected));
        assertThat(actual.get("lines")).hasSameSizeAs(expected.get("lines"));
        for (int i = 0; i < expected.get("lines").size(); i++) {
            JsonNode a = actual.get("lines").get(i);
            JsonNode e = expected.get("lines").get(i);
            assertThat(names(a)).as("line %d keys", i).isEqualTo(names(e));
            for (String field : List.of("action", "quantitySemantics", "startQuantity", "deltaQuantity", "endQuantity",
                    "amendMode", "prorationMethod", "effectiveFrom", "effectiveTo", "productExternalId")) {
                assertThat(a.get(field)).as("line %d %s", i, field).isEqualTo(e.get(field));
            }
        }
    }

    @Test
    @DisplayName("the view binds exactly the fields the fixture lists, and the fixture's response binds into it")
    void viewMatchesFixture() throws IOException {
        JsonNode fixture = fixture();
        assertThat(fieldsOf(ContinuationEvaluationView.class)).isEqualTo(texts(fixture.get("consumerView").get("fields")));
        assertThat(fieldsOf(ContinuationEvaluationView.Line.class))
                .isEqualTo(texts(fixture.get("consumerView").get("lineFields")));
        ContinuationEvaluationView bound = json.readValue(
                fixture.get("response").get("data").toString(), ContinuationEvaluationView.class);
        assertThat(bound.getPolicyId()).isEqualTo("rs-default-001");
        assertThat(bound.getLines()).singleElement().satisfies(line -> {
            assertThat(line.getPolicyDecisionId()).isEqualTo("decision-example");
            assertThat(line.getProcedureStatus()).isEqualTo("UNBOUND");
            assertThat(line.getEndQuantity()).isEqualTo("15.0000");
        });
    }
}
