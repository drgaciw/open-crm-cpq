package com.opencrm.pricing.continuation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.ruleset.RuleSetStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DRG-974 AC2, provider half. The route's request and response shapes are pinned to the shared fixture
 * {@code docs/contracts/pricing-continuation-evaluate.v1.json}, which quote-service's consumer test
 * ({@code LifecycleContinuationContractTest}) pins its real request and its view to. A rename on either side fails
 * one of the two tests. The response is serialised with the same Jackson 2 mapper quote-service's client uses.
 */
@Tag("unit")
@DisplayName("pricing continuation evaluate: provider contract")
class ContinuationEvaluateContractTest {

    private static final Path FIXTURE = Path.of("../../../docs/contracts/pricing-continuation-evaluate.v1.json");
    /** Present on a PRICED line only; the consumer reads them as optional. */
    private static final Set<String> PRICED_ONLY = Set.of("pricebookVersion", "configurationHash", "unitRate", "amount");
    /** Provider extras the consumer view ignores. */
    private static final Set<String> PROVIDER_EXTRAS = Set.of("inputsDigest", "explanationCodes");

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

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

    private ContinuationEvaluationService service() {
        RuleSetRepository repository = mock(RuleSetRepository.class);
        RuleSet active = RuleSet.builder().name("default").status(RuleSetStatus.ACTIVE).ruleSetVersion(1)
                .effectiveDate(LocalDate.now().minusDays(1)).uuid("rs-default-001").build();
        when(repository.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any()))
                .thenReturn(List.of(active));
        return new ContinuationEvaluationService(repository, java.time.Clock.systemUTC());
    }

    private JsonNode respond() throws IOException {
        ContinuationEvaluateRequest request = json.treeToValue(fixture().get("request"), ContinuationEvaluateRequest.class);
        ApiResponse<ContinuationEvaluateResponse> response =
                new ContinuationEvaluateController(service()).evaluate(request);
        return json.readTree(json.writeValueAsString(response));
    }

    @Test
    @DisplayName("the request keys the consumer sends are exactly the keys the provider binds")
    void requestKeysMatchTheBoundRecord() throws IOException {
        JsonNode request = fixture().get("request");
        assertThat(names(request)).isEqualTo(Set.of("currency", "lines"));
        Set<String> bound = new TreeSet<>();
        Arrays.stream(ContinuationEvaluateRequest.Line.class.getRecordComponents()).forEach(c -> bound.add(c.getName()));
        for (JsonNode line : request.get("lines")) {
            assertThat(names(line)).as("line keys sent by the consumer").isEqualTo(bound);
        }
        Set<String> top = new HashSet<>();
        Arrays.stream(ContinuationEvaluateRequest.class.getRecordComponents()).forEach(c -> top.add(c.getName()));
        assertThat(top).containsAll(names(request));
    }

    @Test
    @DisplayName("the fixture request is accepted and every lineRef comes back once")
    void fixtureRequestIsAccepted() throws IOException {
        JsonNode body = respond();
        assertThat(body.get("success").asBoolean()).isTrue();
        Set<String> sent = new TreeSet<>();
        fixture().get("request").get("lines").forEach(l -> sent.add(l.get("lineRef").asText()));
        List<String> returned = new java.util.ArrayList<>();
        body.get("data").get("lines").forEach(l -> returned.add(l.get("lineRef").asText()));
        assertThat(returned).containsExactlyInAnyOrderElementsOf(sent).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("the response keys equal the fixture, and the fixture satisfies the consumer view")
    void responseKeysMatchFixtureAndView() throws IOException {
        JsonNode fixture = fixture();
        JsonNode body = respond();
        JsonNode data = body.get("data");
        JsonNode expected = fixture.get("response").get("data");
        assertThat(names(data)).isEqualTo(names(expected));
        Set<String> lineKeys = names(expected.get("lines").get(0));
        for (JsonNode line : data.get("lines")) {
            assertThat(names(line)).as("line keys").isEqualTo(lineKeys);
        }
        Set<String> viewLine = texts(fixture.get("consumerView").get("lineFields"));
        Set<String> required = new TreeSet<>(viewLine);
        required.removeAll(PRICED_ONLY);
        assertThat(lineKeys).containsAll(required);
        Set<String> unknownToConsumer = new TreeSet<>(lineKeys);
        unknownToConsumer.removeAll(viewLine);
        assertThat(unknownToConsumer).isEqualTo(new TreeSet<>(PROVIDER_EXTRAS));
        assertThat(names(data)).isEqualTo(texts(fixture.get("consumerView").get("fields")));
    }

    @Test
    @DisplayName("envelope traceId equals data.traceId and every line carries it; decisions are distinct")
    void traceAndDecisionIdentity() throws IOException {
        JsonNode body = respond();
        String trace = body.get("data").get("traceId").asText();
        assertThat(body.get("traceId").asText()).isEqualTo(trace);
        Set<String> decisions = new HashSet<>();
        for (JsonNode line : body.get("data").get("lines")) {
            assertThat(line.get("traceId").asText()).isEqualTo(trace);
            assertThat(decisions.add(line.get("policyDecisionId").asText())).isTrue();
            assertThat(line.get("policyId").asText()).isEqualTo(body.get("data").get("policyId").asText());
            assertThat(line.get("procedureStatus").asText()).isEqualTo("UNBOUND");
            assertThat(line.has("unitRate")).isFalse();
            assertThat(line.has("amount")).isFalse();
        }
    }
}
