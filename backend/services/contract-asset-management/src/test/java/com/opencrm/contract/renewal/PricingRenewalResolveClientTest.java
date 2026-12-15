package com.opencrm.contract.renewal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionRatePeriod;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.ContractLine;
import com.opencrm.contract.domain.documents.ContractLineStatus;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.domain.documents.DocumentKind;
import com.opencrm.contract.domain.documents.RenewalPolicyRecord;
import com.opencrm.contract.domain.documents.RenewalPolicyScopeKind;
import com.opencrm.contract.domain.documents.TermModel;
import com.opencrm.contract.repository.SubscriptionRatePeriodRepository;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
import com.opencrm.contract.repository.documents.ContractLineRepository;
import com.opencrm.contract.repository.documents.RenewalPolicyRecordRepository;
import com.opencrm.security.client.OutboundAuth;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * DRG-567 / L6-R03 unit tests proving CAM calls {@code POST /internal/v1/pricing/renewals/resolve}
 * via {@link RestPricingRenewalResolveClient} and {@link RenewalUpliftCalculator}, including full
 * 5-rung T04/T05/T06 semantics and {@link RenewalOpportunityService} end-to-end wiring.
 */
@Tag("unit")
@DisplayName("DRG-567 / L6-R03 CAM PricingRenewalResolveClient & caller wiring unit tests")
class PricingRenewalResolveClientTest {

    private static final String BASE = "http://pricing.test";
    private static final String RESOLVE_URL = BASE + "/internal/v1/pricing/renewals/resolve";
    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID ACCOUNT_1 = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final Instant NOW = Instant.parse("2027-03-01T12:00:00Z");

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @Test
    @DisplayName("Spring injection constructors on RestPricingRenewalResolveClient and RenewalUpliftCalculator are unambiguous")
    void springInjectionConstructorsAreUnambiguous() {
        for (Class<?> type : new Class<?>[]{RestPricingRenewalResolveClient.class, RenewalUpliftCalculator.class}) {
            Constructor<?>[] declared = type.getDeclaredConstructors();
            long autowired = Arrays.stream(declared)
                    .filter(c -> c.getAnnotation(Autowired.class) != null)
                    .count();
            assertThat(declared.length == 1 || autowired == 1)
                    .as("%s must have exactly one @Autowired constructor when multiple constructors exist", type.getSimpleName())
                    .isTrue();
        }
    }

    @Test
    @DisplayName("production constructor requires non-blank URL and non-null OutboundAuth (zero silent local fallback)")
    void productionConstructorRequiresConfiguredUrlAndOutboundAuth() {
        OutboundAuth auth = mock(OutboundAuth.class);
        when(auth.serviceToken()).thenReturn((req, body, exec) -> {
            req.getHeaders().setBearerAuth("cam-service-token");
            return exec.execute(req, body);
        });

        assertThatThrownBy(() -> new RestPricingRenewalResolveClient("", auth))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("opencrm.services.pricing.url");
        assertThatThrownBy(() -> new RestPricingRenewalResolveClient("   ", auth))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RestPricingRenewalResolveClient(BASE, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("outboundAuth");
        assertThatThrownBy(() -> new RenewalUpliftCalculator(null))
                .isInstanceOf(NullPointerException.class);

        // Production constructor wires outboundAuth.serviceToken() cleanly
        RestPricingRenewalResolveClient prodClient = new RestPricingRenewalResolveClient(BASE, auth);
        assertThat(prodClient).isNotNull();

        // Missing Authorization / 401 / 403 fail closed with 503 PRICING_UNAVAILABLE (never silent local fallback)
        RestClient.Builder authBuilder = RestClient.builder().baseUrl(BASE)
                .requestInterceptor(auth.serviceToken());
        MockRestServiceServer authServer = MockRestServiceServer.bindTo(authBuilder).build();
        authServer.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> assertThat(req.getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                        .isEqualTo("Bearer cam-service-token"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        RenewalUpliftCalculator authCalc = new RenewalUpliftCalculator(
                RestPricingRenewalResolveClient.forRestClient(authBuilder.build()));
        RenewalPolicyRung accountSame = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_ACCOUNT)
                .mode(RenewalUpliftCalculator.MODE_SAME).build();
        assertThatThrownBy(() -> authCalc.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                null, null, null, accountSame, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getErrorCode()).isEqualTo("PRICING_UNAVAILABLE");
                });
        authServer.verify();
    }

    @Test
    @DisplayName("RenewalPolicyRung.fromRecord maps notAboveList, notBelowExitNet, validity dates, retentionMarker, overrideUnitAmount, and priceLockUntil; EXIT_NET normalizes to CONTRACTED_NET on wire")
    void fromRecordMapsAllControlFieldsAndNormalizesExitNetOnWire() throws Exception {
        UUID recId = UUID.randomUUID();
        RenewalPolicyRecord rec = RenewalPolicyRecord.builder()
                .id(recId).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.LINE).scopeRef(UUID.randomUUID())
                .policyVersion(3).mode("UPLIFT_PCT").basis("EXIT_NET").priceAsOf("EFFECTIVE_DATE")
                .upliftPercentPoints(new BigDecimal("5.0000")).maxIncreasePct(new BigDecimal("6.0000"))
                .minIncreasePct(new BigDecimal("2.0000")).minUnitAmount(new BigDecimal("95.0000"))
                .notAboveList(true).notBelowExitNet(true)
                .effectiveFrom(LocalDate.of(2027, 1, 1)).effectiveTo(LocalDate.of(2027, 12, 31))
                .retentionMarker("overrideUnitAmount=104.2500;priceLockUntil=2027-03-31")
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();

        RenewalPolicyRung rung = RenewalPolicyRung.fromRecord(RenewalUpliftCalculator.PRECEDENCE_LINE, rec);
        assertThat(rung.notAboveList()).isTrue();
        assertThat(rung.notBelowExitNet()).isTrue();
        assertThat(rung.effectiveFrom()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(rung.effectiveTo()).isEqualTo(LocalDate.of(2027, 12, 31));
        assertThat(rung.overrideUnitAmount()).isEqualByComparingTo("104.2500");
        assertThat(rung.priceLockUntil()).isEqualTo(LocalDate.of(2027, 3, 31));
        assertThat(rung.retentionMarker()).contains("priceLockUntil=2027-03-31");

        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        AtomicReference<String> body = new AtomicReference<>();
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> body.set(((MockClientHttpRequest) req).getBodyAsString()))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"PRICED","unitPrice":104.2500,"extendedAmount":104.25,
                          "mode":{"value":"UPLIFT_PCT","rung":"LINE","sourceId":"%s"},
                          "basis":{"value":"CONTRACTED_NET","rung":"LINE","sourceId":"%s"},
                          "priceLocked":false,"upliftAlreadyApplied":false,"startFromScratch":false
                        }}}
                        """.formatted(recId, recId), MediaType.APPLICATION_JSON));

        RestPricingRenewalResolveClient client = RestPricingRenewalResolveClient.forRestClient(builder.build());
        RenewalUpliftDecision decision = client.resolve(
                "USD", new BigDecimal("100.0000"), BigDecimal.ONE, 1, 12,
                LocalDate.of(2027, 4, 1), List.of(rung), false, null, "SKU-PRO");
        server.verify();

        JsonNode sent = json.readTree(body.get());
        assertThat(sent.path("productExternalId").asText()).isEqualTo("SKU-PRO");
        JsonNode sentRung = sent.path("rungs").get(0);
        assertThat(sentRung.path("basis").asText()).isEqualTo("CONTRACTED_NET");
        assertThat(sentRung.path("notAboveList").asBoolean()).isTrue();
        assertThat(sentRung.path("notBelowExitNet").asBoolean()).isTrue();
        assertThat(sentRung.path("overrideUnitAmount").decimalValue()).isEqualByComparingTo("104.2500");
        assertThat(sentRung.path("priceLockUntil").asText()).isEqualTo("2027-03-31");
        assertThat(sentRung.path("effectiveFrom").asText()).isEqualTo("2027-01-01");
        assertThat(sentRung.path("effectiveTo").asText()).isEqualTo("2027-12-31");
        assertThat(decision.resolvedUnitPrice()).isEqualByComparingTo("104.2500");
    }

    @Test
    @DisplayName("T04: calls POST /internal/v1/pricing/renewals/resolve with all 5 rungs and returns $105.0000 with CLAUSE/LINE/AGREEMENT field sources")
    void callsPricingResolveWithAllFiveRungsAndMapsWinningFieldSources() throws Exception {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestPricingRenewalResolveClient client = RestPricingRenewalResolveClient.forRestClient(builder.build());
        RenewalUpliftCalculator calculator = new RenewalUpliftCalculator(client);

        UUID clauseId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        UUID agreementId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();

        AtomicReference<String> capturedBody = new AtomicReference<>();
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> capturedBody.set(((MockClientHttpRequest) req).getBodyAsString()))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "preview": true,
                            "apiVersion": "v1",
                            "resolution": {
                              "resolution": "PRICED",
                              "unitPrice": 105.0000,
                              "extendedAmount": 105.00,
                              "mode": { "value": "UPLIFT_PCT", "rung": "CLAUSE", "sourceId": "%s" },
                              "basis": { "value": "CONTRACTED_NET", "rung": null, "sourceId": null },
                              "percentPoints": { "value": 7.0000, "rung": "LINE", "sourceId": "%s" },
                              "maxIncreasePct": { "value": 5.0000, "rung": "AGREEMENT", "sourceId": "%s" },
                              "priceAsOf": { "value": "EFFECTIVE_DATE", "rung": null, "sourceId": null },
                              "capBound": { "exact": 105.000000, "normalized": 105.0000 },
                              "floorBound": { "exact": 100.000000, "normalized": 100.0000 },
                              "capApplied": { "exact": 105.000000, "normalized": 105.0000 },
                              "floorApplied": null,
                              "priceLocked": false,
                              "upliftAlreadyApplied": false,
                              "startFromScratch": false
                            }
                          }
                        }
                        """.formatted(clauseId, lineId, agreementId), MediaType.APPLICATION_JSON));

        RenewalPolicyRung clause = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_CLAUSE)
                .sourceId(clauseId).policyVersion(4)
                .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT)
                .build();
        RenewalPolicyRung line = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_LINE)
                .sourceId(lineId).policyVersion(2)
                .upliftPercentPoints(new BigDecimal("7.0000"))
                .build();
        RenewalPolicyRung agreement = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_AGREEMENT)
                .sourceId(agreementId).policyVersion(1)
                .maxIncreasePct(new BigDecimal("5.0000"))
                .build();
        RenewalPolicyRung account = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_ACCOUNT)
                .sourceId(accountId).policyVersion(1)
                .mode(RenewalUpliftCalculator.MODE_SAME)
                .build();
        RenewalPolicyRung rules = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_RULES)
                .mode(RenewalUpliftCalculator.MODE_SAME) // MUST be stripped on wire
                .upliftPercentPoints(new BigDecimal("4.0000"))
                .maxIncreasePct(new BigDecimal("2.0000")) // MUST be stripped on wire
                .priceLockUntil(LocalDate.of(2028, 1, 1)) // MUST be stripped on wire
                .build();

        RenewalUpliftDecision decision = calculator.resolveFiveRung(
                new BigDecimal("100.0000"),
                BigDecimal.ONE,
                1,
                LocalDate.of(2027, 4, 1),
                clause, line, agreement, account, rules);

        server.verify();

        // Verify strict request wire contract
        JsonNode sent = json.readTree(capturedBody.get());
        assertThat(sent.has("tenantId")).isFalse();
        assertThat(sent.path("currency").asText()).isEqualTo("USD");
        assertThat(sent.path("exitNet").decimalValue()).isEqualByComparingTo("100.0000");
        assertThat(sent.path("quantity").decimalValue()).isEqualByComparingTo("1");
        assertThat(sent.path("termMonths").asInt()).isEqualTo(12);
        assertThat(sent.path("effectiveOn").asText()).isEqualTo("2027-04-01");
        assertThat(sent.path("upliftAlreadyApplied").asBoolean()).isFalse();
        assertThat(sent.path("pins").path("effectiveDate").asText()).isEqualTo("2027-04-01");
        assertThat(sent.path("pins").path("effectivePriceBookVersionId").asText()).isEqualTo("CONTRACTED_NET_PIN");
        assertThat(sent.path("pins").path("actionDate").asText()).isEqualTo("2027-04-01");
        assertThat(sent.path("pins").path("lineStart").asText()).isEqualTo("2027-04-01");

        JsonNode rungsNode = sent.path("rungs");
        assertThat(rungsNode).hasSize(5);
        assertThat(rungsNode.get(0).path("kind").asText()).isEqualTo("CLAUSE");
        assertThat(rungsNode.get(1).path("kind").asText()).isEqualTo("LINE");
        assertThat(rungsNode.get(2).path("kind").asText()).isEqualTo("AGREEMENT");
        assertThat(rungsNode.get(3).path("kind").asText()).isEqualTo("ACCOUNT");
        JsonNode rulesNode = rungsNode.get(4);
        assertThat(rulesNode.path("kind").asText()).isEqualTo("RULES");
        assertThat(rulesNode.path("sourceId").asText()).isEqualTo("rung-RULES");
        assertThat(rulesNode.path("upliftPercentPoints").decimalValue()).isEqualByComparingTo("4.0000");
        assertThat(rulesNode.has("mode")).isFalse();
        assertThat(rulesNode.has("basis")).isFalse();
        assertThat(rulesNode.has("maxIncreasePct")).isFalse();
        assertThat(rulesNode.has("priceLockUntil")).isFalse();
        assertThat(rulesNode.has("overrideUnitAmount")).isFalse();

        // Verify mapped RenewalUpliftDecision & winning field provenance
        assertThat(decision.resolvedUnitPrice()).isEqualByComparingTo("105.0000");
        assertThat(decision.resolvedUnitPrice().scale()).isEqualTo(4);
        assertThat(decision.upliftedArr()).isEqualByComparingTo("105.00");
        assertThat(decision.priorArr()).isEqualByComparingTo("100.00");
        assertThat(decision.upliftMode()).isEqualTo("UPLIFT_PCT");
        assertThat(decision.upliftPercentPoints()).isEqualByComparingTo("7.0000");
        assertThat(decision.modeSource()).isEqualTo("CLAUSE");
        assertThat(decision.upliftPctSource()).isEqualTo("LINE");
        assertThat(decision.capSource()).isEqualTo("AGREEMENT");
        assertThat(decision.capApplied()).isTrue();
        assertThat(decision.floorApplied()).isFalse();
        assertThat(decision.normalizedCap()).isEqualByComparingTo("105.0000");
        assertThat(decision.renewalPolicyId()).isEqualTo(clauseId);
        assertThat(decision.renewalPolicyVersion()).isEqualTo(4);
        assertThat(decision.startFromScratch()).isFalse();
    }

    @Test
    @DisplayName("T05: propagates 422 UNRESOLVED_RENEWAL_MODE, 422 UNRESOLVED_UPLIFT, HTTP 200 PRICE_PROTECTION_CONFLICT, and 503 PRICING_UNAVAILABLE fail-closed")
    void propagatesUnresolvedConflictAndUnavailableErrorsFailClosed() {
        // 1. HTTP 422 UNRESOLVED_RENEWAL_MODE
        assertThrowsError(
                builder -> MockRestServiceServer.bindTo(builder).build(),
                HttpStatus.UNPROCESSABLE_CONTENT,
                """
                { "success": false, "errorCode": "UNRESOLVED_RENEWAL_MODE", "message": "Renewal mode is unresolved" }
                """,
                HttpStatus.UNPROCESSABLE_CONTENT,
                "UNRESOLVED_RENEWAL_MODE",
                RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_RULES)
                        .upliftPercentPoints(new BigDecimal("5.0000")).build());

        // 2. HTTP 422 UNRESOLVED_UPLIFT
        assertThrowsError(
                builder -> MockRestServiceServer.bindTo(builder).build(),
                HttpStatus.UNPROCESSABLE_CONTENT,
                """
                { "success": false, "errorCode": "UNRESOLVED_UPLIFT", "message": "Renewal uplift percent is missing" }
                """,
                HttpStatus.UNPROCESSABLE_CONTENT,
                "UNRESOLVED_UPLIFT",
                RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_CLAUSE)
                        .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT).build());

        // 3. HTTP 200 with resolution == PRICE_PROTECTION_CONFLICT (out-of-bounds override)
        RestClient.Builder conflictBuilder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer conflictServer = MockRestServiceServer.bindTo(conflictBuilder).build();
        conflictServer.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "preview": true,
                            "apiVersion": "v1",
                            "resolution": {
                              "resolution": "PRICE_PROTECTION_CONFLICT",
                              "unitPrice": null,
                              "mode": { "value": "UPLIFT_PCT", "rung": "LINE", "sourceId": "rung-LINE" },
                              "capBound": { "exact": 105.000000, "normalized": 105.0000 }
                            }
                          }
                        }
                        """, MediaType.APPLICATION_JSON));
        RenewalUpliftCalculator conflictCalc = new RenewalUpliftCalculator(
                RestPricingRenewalResolveClient.forRestClient(conflictBuilder.build()));
        RenewalPolicyRung overrideLine = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_LINE)
                .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT)
                .overrideUnitAmount(new BigDecimal("112.0000"))
                .build();
        RenewalPolicyRung capAgreement = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_AGREEMENT)
                .maxIncreasePct(new BigDecimal("5.0000"))
                .build();
        assertThatThrownBy(() -> conflictCalc.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                null, overrideLine, capAgreement, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("PRICE_PROTECTION_CONFLICT");
                });
        conflictServer.verify();

        // 4. Transport failure (ResourceAccessException) -> 503 PRICING_UNAVAILABLE
        RestClient.Builder downBuilder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer downServer = MockRestServiceServer.bindTo(downBuilder).build();
        downServer.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withException(new IOException("Connection refused")));
        RenewalUpliftCalculator downCalc = new RenewalUpliftCalculator(
                RestPricingRenewalResolveClient.forRestClient(downBuilder.build()));
        assertThatThrownBy(() -> downCalc.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                null, overrideLine, null, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getErrorCode()).isEqualTo("PRICING_UNAVAILABLE");
                });
        downServer.verify();
    }

    @Test
    @DisplayName("T05/T06: handles explicit SAME, March 31 priceLockUntil vs April 1, upliftAlreadyApplied=true, and START_FROM_SCRATCH")
    void handlesExplicitSamePriceLockIdempotencyAndStartFromScratch() throws Exception {
        // 1. Explicit SAME -> $100.0000
        RestClient.Builder sameBuilder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer sameServer = MockRestServiceServer.bindTo(sameBuilder).build();
        sameServer.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "preview": true,
                            "apiVersion": "v1",
                            "resolution": {
                              "resolution": "PRICED",
                              "unitPrice": 100.0000,
                              "extendedAmount": 100.00,
                              "mode": { "value": "SAME", "rung": "ACCOUNT", "sourceId": "rung-ACCOUNT" },
                              "basis": { "value": "CONTRACTED_NET", "rung": null, "sourceId": null },
                              "priceAsOf": { "value": "EFFECTIVE_DATE", "rung": null, "sourceId": null },
                              "priceLocked": false,
                              "upliftAlreadyApplied": false,
                              "startFromScratch": false
                            }
                          }
                        }
                        """, MediaType.APPLICATION_JSON));
        RenewalUpliftCalculator sameCalc = new RenewalUpliftCalculator(
                RestPricingRenewalResolveClient.forRestClient(sameBuilder.build()));
        RenewalPolicyRung accountSame = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_ACCOUNT)
                .mode(RenewalUpliftCalculator.MODE_SAME).build();
        RenewalUpliftDecision sameDecision = sameCalc.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                null, null, null, accountSame, null);
        assertThat(sameDecision.resolvedUnitPrice()).isEqualByComparingTo("100.0000");
        assertThat(sameDecision.upliftMode()).isEqualTo("SAME");
        assertThat(sameDecision.modeSource()).isEqualTo("ACCOUNT");
        assertThat(sameDecision.upliftPercentPoints()).isEqualByComparingTo("0.0000");
        assertThat(sameDecision.startFromScratch()).isFalse();
        sameServer.verify();

        // 2. T06: March 31 priceLockUntil -> $100.0000 vs April 1 -> $105.0000 vs upliftAlreadyApplied=true -> $100.0000
        RestClient.Builder lockBuilder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer lockServer = MockRestServiceServer.bindTo(lockBuilder).build();
        AtomicReference<String> mar31Req = new AtomicReference<>();
        AtomicReference<String> apr1Req = new AtomicReference<>();
        AtomicReference<String> alreadyReq = new AtomicReference<>();

        lockServer.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> mar31Req.set(((MockClientHttpRequest) req).getBodyAsString()))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "preview": true,
                            "apiVersion": "v1",
                            "resolution": {
                              "resolution": "PRICED",
                              "unitPrice": 100.0000,
                              "extendedAmount": 100.00,
                              "mode": { "value": "UPLIFT_PCT", "rung": "CLAUSE", "sourceId": "rung-CLAUSE" },
                              "basis": { "value": "CONTRACTED_NET", "rung": null, "sourceId": null },
                              "priceLocked": true,
                              "upliftAlreadyApplied": false,
                              "startFromScratch": false
                            }
                          }
                        }
                        """, MediaType.APPLICATION_JSON));
        lockServer.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> apr1Req.set(((MockClientHttpRequest) req).getBodyAsString()))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "preview": true,
                            "apiVersion": "v1",
                            "resolution": {
                              "resolution": "PRICED",
                              "unitPrice": 105.0000,
                              "extendedAmount": 105.00,
                              "mode": { "value": "UPLIFT_PCT", "rung": "CLAUSE", "sourceId": "rung-CLAUSE" },
                              "percentPoints": { "value": 5.0000, "rung": "CLAUSE", "sourceId": "rung-CLAUSE" },
                              "basis": { "value": "CONTRACTED_NET", "rung": null, "sourceId": null },
                              "priceLocked": false,
                              "upliftAlreadyApplied": false,
                              "startFromScratch": false
                            }
                          }
                        }
                        """, MediaType.APPLICATION_JSON));
        lockServer.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> alreadyReq.set(((MockClientHttpRequest) req).getBodyAsString()))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "preview": true,
                            "apiVersion": "v1",
                            "resolution": {
                              "resolution": "PRICED",
                              "unitPrice": 100.0000,
                              "extendedAmount": 100.00,
                              "mode": { "value": "UPLIFT_PCT", "rung": "CLAUSE", "sourceId": "rung-CLAUSE" },
                              "basis": { "value": "CONTRACTED_NET", "rung": null, "sourceId": null },
                              "priceLocked": false,
                              "upliftAlreadyApplied": true,
                              "startFromScratch": false
                            }
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        RenewalUpliftCalculator lockCalc = new RenewalUpliftCalculator(
                RestPricingRenewalResolveClient.forRestClient(lockBuilder.build()));
        RenewalPolicyRung clauseLock = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_CLAUSE)
                .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT)
                .upliftPercentPoints(new BigDecimal("5.0000"))
                .priceLockUntil(LocalDate.of(2027, 3, 31))
                .build();

        RenewalUpliftDecision onMarch31 = lockCalc.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 3, 31),
                clauseLock, null, null, null, null, false);
        assertThat(onMarch31.resolvedUnitPrice()).isEqualByComparingTo("100.0000");
        assertThat(onMarch31.upliftPercentPoints()).isEqualByComparingTo("0.0000");
        assertThat(json.readTree(mar31Req.get()).path("effectiveOn").asText()).isEqualTo("2027-03-31");
        assertThat(json.readTree(mar31Req.get()).path("rungs").get(0).path("priceLockUntil").asText()).isEqualTo("2027-03-31");

        RenewalUpliftDecision onApril1 = lockCalc.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                clauseLock, null, null, null, null, false);
        assertThat(onApril1.resolvedUnitPrice()).isEqualByComparingTo("105.0000");
        assertThat(onApril1.upliftPercentPoints()).isEqualByComparingTo("5.0000");
        assertThat(json.readTree(apr1Req.get()).path("effectiveOn").asText()).isEqualTo("2027-04-01");

        RenewalUpliftDecision alreadyApplied = lockCalc.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                clauseLock, null, null, null, null, true);
        assertThat(alreadyApplied.resolvedUnitPrice()).isEqualByComparingTo("100.0000");
        assertThat(alreadyApplied.upliftPercentPoints()).isEqualByComparingTo("0.0000");
        assertThat(json.readTree(alreadyReq.get()).path("upliftAlreadyApplied").asBoolean()).isTrue();
        lockServer.verify();

        // 3. START_FROM_SCRATCH -> startFromScratch=true, resolvedUnitPrice=null
        RestClient.Builder scratchBuilder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer scratchServer = MockRestServiceServer.bindTo(scratchBuilder).build();
        scratchServer.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {
                          "success": true,
                          "data": {
                            "preview": true,
                            "apiVersion": "v1",
                            "resolution": {
                              "resolution": "START_FROM_SCRATCH",
                              "unitPrice": null,
                              "extendedAmount": null,
                              "mode": { "value": "START_FROM_SCRATCH", "rung": "CLAUSE", "sourceId": "rung-CLAUSE" },
                              "basis": { "value": "CURRENT_LIST", "rung": null, "sourceId": null },
                              "priceAsOf": { "value": "EFFECTIVE_DATE", "rung": null, "sourceId": null },
                              "priceLocked": false,
                              "upliftAlreadyApplied": false,
                              "startFromScratch": true
                            }
                          }
                        }
                        """, MediaType.APPLICATION_JSON));
        RenewalUpliftCalculator scratchCalc = new RenewalUpliftCalculator(
                RestPricingRenewalResolveClient.forRestClient(scratchBuilder.build()));
        RenewalPolicyRung scratchClause = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_CLAUSE)
                .mode(RenewalUpliftCalculator.MODE_START_FROM_SCRATCH).build();
        RenewalUpliftDecision scratchDecision = scratchCalc.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                scratchClause, null, null, null, null);
        assertThat(scratchDecision.startFromScratch()).isTrue();
        assertThat(scratchDecision.resolvedUnitPrice()).isNull();
        assertThat(scratchDecision.upliftMode()).isEqualTo("START_FROM_SCRATCH");
        assertThat(scratchDecision.modeSource()).isEqualTo("CLAUSE");
        assertThat(scratchDecision.upliftBasis()).isEqualTo("CURRENT_LIST");
        scratchServer.verify();
    }

    @Test
    @DisplayName("RenewalOpportunityService wired with PricingRenewalResolveClient calls POST /internal/v1/pricing/renewals/resolve during getRenewalCandidates and createRenewalOpportunity")
    void renewalOpportunityServiceCallsPricingResolveDuringCandidatesAndCreate() throws Exception {
        ContractHeaderRepository contractHeaderRepository = mock(ContractHeaderRepository.class);
        ContractLineRepository contractLineRepository = mock(ContractLineRepository.class);
        AmendmentDocumentRepository amendmentDocumentRepository = mock(AmendmentDocumentRepository.class);
        SubscriptionRepository subscriptionRepository = mock(SubscriptionRepository.class);
        SubscriptionRatePeriodRepository ratePeriodRepository = mock(SubscriptionRatePeriodRepository.class);
        RenewalPolicyRecordRepository renewalPolicyRecordRepository = mock(RenewalPolicyRecordRepository.class);
        RenewalOpportunityRepository renewalOpportunityRepository = mock(RenewalOpportunityRepository.class);
        RenewalOpportunityEventPort eventPort = mock(RenewalOpportunityEventPort.class);

        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestPricingRenewalResolveClient httpClient = RestPricingRenewalResolveClient.forRestClient(builder.build());

        AtomicReference<RenewalUpliftDecision> lastDecision = new AtomicReference<>();
        PricingRenewalResolveClient capturingClient = (currency, exitNetUnit, quantity, billingPeriodsPerYear,
                                                       termMonths, effectiveOn, rungs, upliftAlreadyApplied,
                                                       priorListUnit, productExternalId) -> {
            RenewalUpliftDecision decision = httpClient.resolve(
                    currency, exitNetUnit, quantity, billingPeriodsPerYear, termMonths,
                    effectiveOn, rungs, upliftAlreadyApplied, priorListUnit, productExternalId);
            lastDecision.set(decision);
            return decision;
        };

        UUID clausePolicyId = UUID.randomUUID();
        UUID rulesPolicyId = UUID.randomUUID();
        RenewalSupplementalRungProvider supplemental = new RenewalSupplementalRungProvider() {
            @Override
            public Optional<RenewalPolicyRung> findClauseRung(UUID t, ContractHeader c, UUID lId, LocalDate on) {
                return Optional.of(RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_CLAUSE)
                        .sourceId(clausePolicyId).policyVersion(3)
                        .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT)
                        .priceLockUntil(LocalDate.of(2027, 3, 31))
                        .build());
            }

            @Override
            public Optional<RenewalPolicyRung> findRulesRung(UUID t, ContractHeader c, UUID lId, LocalDate on) {
                return Optional.of(RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_RULES)
                        .sourceId(rulesPolicyId).policyVersion(1)
                        .upliftPercentPoints(new BigDecimal("4.0000"))
                        .build());
            }
        };

        AppliedRenewalLookup appliedRenewalLookup = mock(AppliedRenewalLookup.class);
        when(appliedRenewalLookup.hasAppliedRenewalForEffectiveDate(any(), any(), any())).thenReturn(false);

        RenewalOpportunityService service = new RenewalOpportunityService(
                contractHeaderRepository,
                contractLineRepository,
                amendmentDocumentRepository,
                subscriptionRepository,
                ratePeriodRepository,
                renewalPolicyRecordRepository,
                renewalOpportunityRepository,
                new RenewalUpliftCalculator(capturingClient),
                eventPort,
                supplemental,
                appliedRenewalLookup,
                Clock.fixed(NOW, ZoneOffset.UTC));

        UUID contractId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        UUID linePolicyId = UUID.randomUUID();
        UUID agreementPolicyId = UUID.randomUUID();
        UUID accountPolicyId = UUID.randomUUID();

        ContractHeader contract = ContractHeader.builder()
                .id(contractId).tenantId(TENANT_A).contractNumber("C-L6-R03").customerAccountId(ACCOUNT_1)
                .termModel(TermModel.TERMED)
                .startDate(LocalDate.of(2026, 4, 1)).endDate(LocalDate.of(2027, 3, 31))
                .status(ContractStatus.ACTIVE).createdBy("test").build();

        LocalDate windowStart = LocalDate.of(2027, 3, 1);
        LocalDate windowEnd = LocalDate.of(2027, 3, 31);
        when(contractHeaderRepository.findRenewalCandidatesInWindow(
                TENANT_A, ContractStatus.ACTIVE, TermModel.EVERGREEN, windowStart, windowEnd))
                .thenReturn(List.of(contract));
        when(contractHeaderRepository.findByIdAndTenantIdForUpdate(contractId, TENANT_A))
                .thenReturn(Optional.of(contract));
        when(renewalOpportunityRepository.findByTenantIdAndContractIdInAndStatus(
                TENANT_A, List.of(contractId), RenewalOpportunityStatus.OPEN))
                .thenReturn(List.of());
        when(renewalOpportunityRepository.findByTenantIdAndContractIdAndCurrentEndDateAndStatus(
                TENANT_A, contractId, LocalDate.of(2027, 3, 31), RenewalOpportunityStatus.OPEN))
                .thenReturn(Optional.empty());
        when(amendmentDocumentRepository.findContractIdsWithOpenDocuments(
                eq(TENANT_A), eq(List.of(contractId)), eq(DocumentKind.RENEWAL),
                eq(RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES), eq(NOW)))
                .thenReturn(Set.of());
        when(amendmentDocumentRepository.existsOpenDocument(
                eq(TENANT_A), eq(contractId), eq(DocumentKind.RENEWAL),
                eq(RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES), eq(NOW)))
                .thenReturn(false);

        // Real commercial slice: $100.0000 unit * 10 seats * 12 months = $12,000.00 ARR with 20% discount -> priorListUnit=125.0000
        Subscription sub = Subscription.builder()
                .subscriptionNumber("SUB-L6").tenantId(TENANT_A).customerId("CUST-L6")
                .customerAccountId(ACCOUNT_1).quoteId("Q-L6").status(SubscriptionStatus.ACTIVE)
                .planName("Enterprise").startDate(LocalDate.of(2026, 4, 1)).endDate(LocalDate.of(2027, 3, 31))
                .arr(new BigDecimal("12000.00")).currencyCode("USD").build();
        sub.setId(99L);
        Field contractIdField = Subscription.class.getDeclaredField("contractId");
        contractIdField.setAccessible(true);
        contractIdField.set(sub, contractId);

        SubscriptionRatePeriod exitPeriod = SubscriptionRatePeriod.builder()
                .subscriptionId(99L).acceptedLineUuid("acc-l6").productExternalId("SKU-ENT-L6").sequence(1)
                .startDate(LocalDate.of(2026, 4, 1)).endDate(LocalDate.of(2027, 3, 31))
                .netUnitPrice(new BigDecimal("100.0000")).quantity(new BigDecimal("10"))
                .discountRate(new BigDecimal("0.20"))
                .billingFrequency("MONTHLY").annualRunRate(new BigDecimal("12000.00"))
                .retired(false).build();

        when(subscriptionRepository.findByTenantIdAndContractIdInAndStatusAndDeletedFalse(
                TENANT_A, List.of(contractId), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(sub));
        when(subscriptionRepository.findByTenantIdAndContractIdAndStatusAndDeletedFalse(
                TENANT_A, contractId, SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(sub));
        when(ratePeriodRepository.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(99L))
                .thenReturn(List.of(exitPeriod));

        ContractLine line = ContractLine.builder()
                .id(lineId).tenantId(TENANT_A).contractId(contractId).lineNo(1)
                .acceptedLineUuid("acc-l6").status(ContractLineStatus.ACTIVE).build();
        when(contractLineRepository.findByTenantIdAndContractId(TENANT_A, contractId)).thenReturn(List.of(line));

        RenewalPolicyRecord lineUplift = RenewalPolicyRecord.builder()
                .id(linePolicyId).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.LINE).scopeRef(lineId)
                .policyVersion(2).upliftPercentPoints(new BigDecimal("7.0000"))
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();
        RenewalPolicyRecord agreementCap = RenewalPolicyRecord.builder()
                .id(agreementPolicyId).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.AGREEMENT).scopeRef(contractId)
                .policyVersion(1).maxIncreasePct(new BigDecimal("5.0000"))
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();
        RenewalPolicyRecord accountSame = RenewalPolicyRecord.builder()
                .id(accountPolicyId).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.ACCOUNT).scopeRef(ACCOUNT_1)
                .policyVersion(1).mode("SAME")
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();

        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.LINE, lineId)).thenReturn(List.of(lineUplift));
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.AGREEMENT, contractId)).thenReturn(List.of(agreementCap));
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.ACCOUNT, ACCOUNT_1)).thenReturn(List.of(accountSame));
        when(renewalOpportunityRepository.saveAndFlush(any(RenewalOpportunity.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        String pricingResponse = """
                {
                  "success": true,
                  "data": {
                    "preview": true,
                    "apiVersion": "v1",
                    "resolution": {
                      "resolution": "PRICED",
                      "unitPrice": 105.0000,
                      "extendedAmount": 12600.00,
                      "mode": { "value": "UPLIFT_PCT", "rung": "CLAUSE", "sourceId": "%s" },
                      "basis": { "value": "CONTRACTED_NET", "rung": null, "sourceId": null },
                      "percentPoints": { "value": 7.0000, "rung": "LINE", "sourceId": "%s" },
                      "maxIncreasePct": { "value": 5.0000, "rung": "AGREEMENT", "sourceId": "%s" },
                      "priceAsOf": { "value": "EFFECTIVE_DATE", "rung": null, "sourceId": null },
                      "capBound": { "exact": 105.000000, "normalized": 105.0000 },
                      "floorBound": { "exact": 100.000000, "normalized": 100.0000 },
                      "capApplied": { "exact": 105.000000, "normalized": 105.0000 },
                      "floorApplied": null,
                      "priceLocked": false,
                      "upliftAlreadyApplied": false,
                      "startFromScratch": false
                    }
                  }
                }
                """.formatted(clausePolicyId, linePolicyId, agreementPolicyId);

        String linePricingResponse = pricingResponse.replace("\"rung\": \"CLAUSE\", \"sourceId\": \"" + clausePolicyId + "\"",
                "\"rung\": \"LINE\", \"sourceId\": \"" + linePolicyId + "\"");

        AtomicReference<String> candidateBody = new AtomicReference<>();
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> candidateBody.set(((MockClientHttpRequest) req).getBodyAsString()))
                .andRespond(withSuccess(pricingResponse, MediaType.APPLICATION_JSON));

        // 1. getRenewalCandidates sends real unit/qty/sku/priorListUnit + all 5 rungs (CLAUSE/LINE/AGREEMENT/ACCOUNT/RULES)
        List<RenewalCandidateDto> candidates = service.getRenewalCandidates(TENANT_A, windowStart, windowEnd);
        assertThat(candidates).hasSize(1);
        RenewalCandidateDto candidate = candidates.getFirst();
        assertThat(candidate.priorArr()).isEqualByComparingTo("12000.00");
        assertThat(candidate.upliftedArr()).isEqualByComparingTo("12600.00");
        assertThat(candidate.upliftMode()).isEqualTo("UPLIFT_PCT");
        assertThat(candidate.upliftPercentPoints()).isEqualByComparingTo("7.0000");
        assertThat(candidate.upliftPrecedenceLevel()).isEqualTo("CLAUSE");
        assertThat(candidate.capApplied()).isTrue();
        assertThat(candidate.renewalPolicyId()).isEqualTo(clausePolicyId);
        assertThat(candidate.renewalPolicyVersion()).isEqualTo(3);

        JsonNode candJson = json.readTree(candidateBody.get());
        assertThat(candJson.path("exitNet").decimalValue()).isEqualByComparingTo("100.0000");
        assertThat(candJson.path("quantity").decimalValue()).isEqualByComparingTo("10");
        assertThat(candJson.path("productExternalId").asText()).isEqualTo("SKU-ENT-L6");
        assertThat(candJson.path("priorListUnit").decimalValue()).isEqualByComparingTo("125.0000");
        assertThat(candJson.path("effectiveOn").asText()).isEqualTo("2027-04-01");
        assertThat(candJson.path("upliftAlreadyApplied").asBoolean()).isFalse();
        assertThat(candJson.path("rungs")).hasSize(5);
        assertThat(candJson.path("rungs").get(0).path("kind").asText()).isEqualTo("CLAUSE");
        assertThat(candJson.path("rungs").get(0).path("priceLockUntil").asText()).isEqualTo("2027-03-31");
        assertThat(candJson.path("rungs").get(4).path("kind").asText()).isEqualTo("RULES");

        assertThat(lastDecision.get().resolvedUnitPrice()).isEqualByComparingTo("105.0000");
        assertThat(lastDecision.get().modeSource()).isEqualTo("CLAUSE");
        assertThat(lastDecision.get().upliftPctSource()).isEqualTo("LINE");
        assertThat(lastDecision.get().capSource()).isEqualTo("AGREEMENT");
        server.verify();

        // 2. V1_29 CHECK guards on createRenewalOpportunity:
        //    (a) CLAUSE precedence is rejected fail-closed before INSERT (V1_29 allows LINE/AGREEMENT/ACCOUNT/DEFAULT only)
        server.reset();
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(pricingResponse, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> service.createRenewalOpportunity(TENANT_A, "actor-l6", contractId, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNSUPPORTED_RENEWAL_OPPORTUNITY_PRECEDENCE");
                });
        server.verify();

        //    (b) START_FROM_SCRATCH is rejected fail-closed on createRenewalOpportunity
        server.reset();
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"START_FROM_SCRATCH","unitPrice":null,"extendedAmount":null,
                          "mode":{"value":"START_FROM_SCRATCH","rung":"LINE","sourceId":"%s"},
                          "basis":{"value":"CURRENT_LIST","rung":null,"sourceId":null},
                          "startFromScratch":true}}}
                        """.formatted(linePolicyId), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> service.createRenewalOpportunity(TENANT_A, "actor-l6", contractId, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("START_FROM_SCRATCH_REQUIRES_SCRATCH_MODE");
                });
        server.verify();

        //    (c) Non-CONTRACTED_NET basis and negative uplift percent are rejected fail-closed before V1_29 INSERT
        server.reset();
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(linePricingResponse.replace("CONTRACTED_NET", "CURRENT_LIST"), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> service.createRenewalOpportunity(TENANT_A, "actor-l6", contractId, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNSUPPORTED_RENEWAL_OPPORTUNITY_BASIS");
                });
        server.verify();

        server.reset();
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(linePricingResponse.replace("\"value\": 7.0000", "\"value\": -5.0000"), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> service.createRenewalOpportunity(TENANT_A, "actor-l6", contractId, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNSUPPORTED_RENEWAL_OPPORTUNITY_PERCENT");
                });
        server.verify();

        //    (c2) Missing policy version clears both renewalPolicyId & renewalPolicyVersion (V1_29 pair CHECK)
        server.reset();
        UUID unknownVersionPolicyId = UUID.randomUUID();
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(linePricingResponse.replace(linePolicyId.toString(), unknownVersionPolicyId.toString()),
                        MediaType.APPLICATION_JSON));
        RenewalOpportunityDto versionCleared = service.createRenewalOpportunity(TENANT_A, "actor-l6", contractId, null);
        assertThat(versionCleared.renewalPolicyId()).isNull();
        assertThat(versionCleared.renewalPolicyVersion()).isNull();
        server.verify();

        //    (d) LINE precedence + CONTRACTED_NET persists cleanly and sends real commercial evidence
        server.reset();
        AtomicReference<String> createBody = new AtomicReference<>();
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> createBody.set(((MockClientHttpRequest) req).getBodyAsString()))
                .andRespond(withSuccess(linePricingResponse, MediaType.APPLICATION_JSON));
        RenewalOpportunityDto created = service.createRenewalOpportunity(TENANT_A, "actor-l6", contractId, null);
        assertThat(created.created()).isTrue();
        assertThat(created.priorArr()).isEqualByComparingTo("12000.00");
        assertThat(created.upliftedArr()).isEqualByComparingTo("12600.00");
        assertThat(created.upliftPrecedenceLevel()).isEqualTo("LINE");
        assertThat(created.renewalPolicyId()).isEqualTo(linePolicyId);
        assertThat(created.renewalPolicyVersion()).isEqualTo(2);
        assertThat(json.readTree(createBody.get()).path("effectiveOn").asText()).isEqualTo("2027-04-01");
        server.verify();

        // 3. Applied RENEW amendment for same effective date sets upliftAlreadyApplied=true on wire!
        server.reset();
        when(appliedRenewalLookup.hasAppliedRenewalForEffectiveDate(TENANT_A, contractId, LocalDate.of(2027, 4, 1)))
                .thenReturn(true);
        AtomicReference<String> appliedBody = new AtomicReference<>();
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> appliedBody.set(((MockClientHttpRequest) req).getBodyAsString()))
                .andRespond(withSuccess(pricingResponse.replace("\"upliftAlreadyApplied\": false", "\"upliftAlreadyApplied\": true")
                        .replace("105.0000", "100.0000"), MediaType.APPLICATION_JSON));

        List<RenewalCandidateDto> alreadyAppliedCandidates = service.getRenewalCandidates(TENANT_A, windowStart, windowEnd);
        assertThat(alreadyAppliedCandidates.getFirst().upliftedArr()).isEqualByComparingTo("12000.00");
        assertThat(json.readTree(appliedBody.get()).path("upliftAlreadyApplied").asBoolean()).isTrue();
        server.verify();

        // 4. Missing exit rate period fails closed 422 UNRESOLVED_BASIS (never fabricates ARR as unit price!)
        when(ratePeriodRepository.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(99L))
                .thenReturn(List.of());
        assertThatThrownBy(() -> service.getRenewalCandidates(TENANT_A, windowStart, windowEnd))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_BASIS");
                });
    }

    private void assertThrowsError(
            java.util.function.Function<RestClient.Builder, MockRestServiceServer> serverFactory,
            HttpStatus httpStatus,
            String body,
            HttpStatus expectedStatus,
            String expectedErrorCode,
            RenewalPolicyRung singleRung) {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = serverFactory.apply(builder);
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(httpStatus).contentType(MediaType.APPLICATION_JSON).body(body));

        RenewalUpliftCalculator calculator = new RenewalUpliftCalculator(
                RestPricingRenewalResolveClient.forRestClient(builder.build()));

        assertThatThrownBy(() -> calculator.resolveFiveRung(
                new BigDecimal("100.0000"), BigDecimal.ONE, 1, LocalDate.of(2027, 4, 1),
                singleRung, null, null, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(expectedStatus);
                    assertThat(ex.getErrorCode()).isEqualTo(expectedErrorCode);
                });
        server.verify();
    }

    @Test
    @DisplayName("R2: undated request omits pin dates (zero LocalDate.now() injection) so pricing-service enforces UNRESOLVED_BASIS")
    void undatedRequestDoesNotInjectWallClockDateIntoPins() throws Exception {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        AtomicReference<String> captured = new AtomicReference<>();
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> captured.set(((MockClientHttpRequest) req).getBodyAsString()))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"success\":false,\"errorCode\":\"UNRESOLVED_BASIS\",\"message\":\"Effective date required\"}"));

        RestPricingRenewalResolveClient client = RestPricingRenewalResolveClient.forRestClient(builder.build());
        RenewalPolicyRung locked = RenewalPolicyRung.builder(RenewalUpliftCalculator.PRECEDENCE_CLAUSE)
                .mode(RenewalUpliftCalculator.MODE_UPLIFT_PCT)
                .upliftPercentPoints(new BigDecimal("5.0000"))
                .priceLockUntil(LocalDate.of(2027, 3, 31))
                .build();

        assertThatThrownBy(() -> client.resolve(
                "USD", new BigDecimal("100.0000"), BigDecimal.ONE, 1, 12,
                null, List.of(locked), false, null, "SKU-1"))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_BASIS");
                });
        server.verify();

        JsonNode sent = json.readTree(captured.get());
        assertThat(sent.has("effectiveOn")).isFalse();
        assertThat(sent.path("pins").has("effectiveDate")).isFalse();
        assertThat(sent.path("pins").has("actionDate")).isFalse();
        assertThat(sent.path("pins").has("lineStart")).isFalse();
    }

    @Test
    @DisplayName("R3: RenewalPolicyRung.fromRecord fails closed 422 UNRESOLVED_BASIS on malformed priceLockUntil or overrideUnitAmount markers")
    void malformedRetentionMarkersFailClosed() {
        for (String badMarker : List.of(
                "priceLockUntil=not-a-date",
                "priceLockUntil=",
                "overrideUnitAmount=abc",
                "overrideUnitAmount=",
                "overrideUnitAmount=-5.00")) {
            RenewalPolicyRecord bad = RenewalPolicyRecord.builder()
                    .id(UUID.randomUUID()).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.LINE)
                    .scopeRef(UUID.randomUUID()).policyVersion(1).mode("UPLIFT_PCT")
                    .retentionMarker(badMarker)
                    .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();
            assertThatThrownBy(() -> RenewalPolicyRung.fromRecord(RenewalUpliftCalculator.PRECEDENCE_LINE, bad))
                    .as("marker '%s' must fail closed", badMarker)
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                        assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_BASIS");
                    });
        }
    }

    @Test
    @DisplayName("R5: clears unused percentPoints when overrideUnitAmount wins and attributes binding notAboveList and notBelowExitNet sources accurately")
    void clearsUnusedPercentWhenOverrideWinsAndAttributesBindingCapAndFloorSources() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        // 1. overrideUnitAmount won ($104) while lower rung had percentPoints=7%, notAboveList=true on LINE ($103 cap < $105 AGREEMENT maxIncreasePct),
        //    and notBelowExitNet=true on ACCOUNT ($100 floor > $80 AGREEMENT minUnitAmount)
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"PRICED","unitPrice":103.0000,"extendedAmount":103.00,
                          "mode":{"value":"UPLIFT_PCT","rung":"CLAUSE","sourceId":"rung-CLAUSE"},
                          "overrideUnitAmount":{"value":104.0000,"rung":"CLAUSE","sourceId":"rung-CLAUSE"},
                          "percentPoints":{"value":7.0000,"rung":"ACCOUNT","sourceId":"rung-ACCOUNT"},
                          "maxIncreasePct":{"value":5.0000,"rung":"AGREEMENT","sourceId":"rung-AGREEMENT"},
                          "notAboveList":{"value":true,"rung":"LINE","sourceId":"rung-LINE"},
                          "minUnitAmount":{"value":80.0000,"rung":"AGREEMENT","sourceId":"rung-AGREEMENT"},
                          "notBelowExitNet":{"value":true,"rung":"ACCOUNT","sourceId":"rung-ACCOUNT"},
                          "capBound":{"exact":103.000000,"normalized":103.0000},
                          "capApplied":{"exact":103.000000,"normalized":103.0000},
                          "floorBound":{"exact":100.000000,"normalized":100.0000},
                          "floorApplied":null,
                          "priceLocked":false,"upliftAlreadyApplied":false,"startFromScratch":false
                        }}}
                        """, MediaType.APPLICATION_JSON));

        RestPricingRenewalResolveClient client = RestPricingRenewalResolveClient.forRestClient(builder.build());
        RenewalUpliftDecision decision = client.resolve(
                "USD", new BigDecimal("100.0000"), BigDecimal.ONE, 1, 12,
                LocalDate.of(2027, 4, 1), List.of(), false, null, "SKU-1");
        server.verify();

        assertThat(decision.resolvedUnitPrice()).isEqualByComparingTo("103.0000");
        assertThat(decision.upliftPercentPoints()).isNull();
        assertThat(decision.upliftPctSource()).isNull();
        assertThat(decision.capSource()).isEqualTo("LINE");
        assertThat(decision.floorSource()).isEqualTo("ACCOUNT");
    }

    @Test
    @DisplayName("R1 & R5: RENEWAL_UPLIFT_POLICY does not suppress Term N+1 uplift and migration-credit grossPeriodAmount does not fabricate priorListUnit")
    void rulesPolicyExplanationDoesNotSuppressNextTermAndGrossPeriodAmountDoesNotFabricatePriorListUnit() throws Exception {
        ContractHeaderRepository contractHeaderRepository = mock(ContractHeaderRepository.class);
        ContractLineRepository contractLineRepository = mock(ContractLineRepository.class);
        AmendmentDocumentRepository amendmentDocumentRepository = mock(AmendmentDocumentRepository.class);
        SubscriptionRepository subscriptionRepository = mock(SubscriptionRepository.class);
        SubscriptionRatePeriodRepository ratePeriodRepository = mock(SubscriptionRatePeriodRepository.class);
        RenewalPolicyRecordRepository renewalPolicyRecordRepository = mock(RenewalPolicyRecordRepository.class);
        RenewalOpportunityRepository renewalOpportunityRepository = mock(RenewalOpportunityRepository.class);
        RenewalOpportunityEventPort eventPort = mock(RenewalOpportunityEventPort.class);

        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RenewalOpportunityService service = new RenewalOpportunityService(
                contractHeaderRepository, contractLineRepository, amendmentDocumentRepository,
                subscriptionRepository, ratePeriodRepository, renewalPolicyRecordRepository,
                renewalOpportunityRepository,
                new RenewalUpliftCalculator(RestPricingRenewalResolveClient.forRestClient(builder.build())),
                eventPort, Clock.fixed(NOW, ZoneOffset.UTC));

        UUID contractId = UUID.randomUUID();
        ContractHeader contract = ContractHeader.builder()
                .id(contractId).tenantId(TENANT_A).contractNumber("C-R1R5").customerAccountId(ACCOUNT_1)
                .termModel(TermModel.TERMED).startDate(LocalDate.of(2026, 4, 1)).endDate(LocalDate.of(2027, 3, 31))
                .status(ContractStatus.ACTIVE).createdBy("test").build();
        when(contractHeaderRepository.findRenewalCandidatesInWindow(
                TENANT_A, ContractStatus.ACTIVE, TermModel.EVERGREEN, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31)))
                .thenReturn(List.of(contract));
        when(renewalOpportunityRepository.findByTenantIdAndContractIdInAndStatus(
                TENANT_A, List.of(contractId), RenewalOpportunityStatus.OPEN)).thenReturn(List.of());
        when(amendmentDocumentRepository.findContractIdsWithOpenDocuments(
                eq(TENANT_A), eq(List.of(contractId)), eq(DocumentKind.RENEWAL),
                eq(RenewalOpportunityService.TERMINAL_RENEWAL_DOC_STATUSES), eq(NOW))).thenReturn(Set.of());

        Subscription sub = Subscription.builder()
                .subscriptionNumber("SUB-R1R5").tenantId(TENANT_A).customerId("CUST-R1R5")
                .customerAccountId(ACCOUNT_1).quoteId("Q-R1R5").status(SubscriptionStatus.ACTIVE)
                .planName("Ent").startDate(LocalDate.of(2026, 4, 1)).endDate(LocalDate.of(2027, 3, 31))
                .arr(new BigDecimal("1200.00")).currencyCode("USD").build();
        sub.setId(55L);
        Field f = Subscription.class.getDeclaredField("contractId");
        f.setAccessible(true);
        f.set(sub, contractId);
        when(subscriptionRepository.findByTenantIdAndContractIdInAndStatusAndDeletedFalse(
                TENANT_A, List.of(contractId), SubscriptionStatus.ACTIVE)).thenReturn(List.of(sub));
        when(contractLineRepository.findByTenantIdAndContractId(TENANT_A, contractId)).thenReturn(List.of());

        // Migration credit present (grossPeriodAmount 1200 != periodAmount 1000), discountRate NULL,
        // and explanationCodes=["RENEWAL_UPLIFT_POLICY"] (from Term N RULES)
        SubscriptionRatePeriod period = SubscriptionRatePeriod.builder()
                .subscriptionId(55L).acceptedLineUuid("line-r1r5").productExternalId("SKU-R1R5").sequence(1)
                .startDate(LocalDate.of(2026, 4, 1)).endDate(LocalDate.of(2027, 3, 31))
                .netUnitPrice(new BigDecimal("100.0000")).quantity(BigDecimal.ONE)
                .billingFrequency("MONTHLY").annualRunRate(new BigDecimal("1200.00"))
                .grossPeriodAmount(new BigDecimal("1200.00")).periodAmount(new BigDecimal("1000.00"))
                .discountRate(null)
                .explanationCodes(List.of("RENEWAL_UPLIFT_POLICY"))
                .retired(false).build();
        when(ratePeriodRepository.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(55L))
                .thenReturn(List.of(period));

        RenewalPolicyRecord acctPolicy = RenewalPolicyRecord.builder()
                .id(UUID.randomUUID()).tenantId(TENANT_A).scopeKind(RenewalPolicyScopeKind.ACCOUNT)
                .scopeRef(ACCOUNT_1).policyVersion(1).mode("UPLIFT_PCT").upliftPercentPoints(new BigDecimal("5.0000"))
                .status(RenewalPolicyRecord.STATUS_ACTIVE).createdBy("admin").build();
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.AGREEMENT, contractId)).thenReturn(List.of());
        when(renewalPolicyRecordRepository.findByTenantIdAndScopeKindAndScopeRefOrderByPolicyVersionAsc(
                TENANT_A, RenewalPolicyScopeKind.ACCOUNT, ACCOUNT_1)).thenReturn(List.of(acctPolicy));

        AtomicReference<String> body1 = new AtomicReference<>();
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> body1.set(((MockClientHttpRequest) req).getBodyAsString()))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"PRICED","unitPrice":105.0000,"extendedAmount":1260.00,
                          "mode":{"value":"UPLIFT_PCT","rung":"ACCOUNT","sourceId":"%s"},
                          "percentPoints":{"value":5.0000,"rung":"ACCOUNT","sourceId":"%s"},
                          "priceLocked":false,"upliftAlreadyApplied":false,"startFromScratch":false
                        }}}
                        """.formatted(acctPolicy.getId(), acctPolicy.getId()), MediaType.APPLICATION_JSON));

        service.getRenewalCandidates(TENANT_A, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31));
        server.verify();

        JsonNode sent1 = json.readTree(body1.get());
        assertThat(sent1.path("upliftAlreadyApplied").asBoolean()).isFalse();
        assertThat(sent1.has("priorListUnit")).isFalse();

        // Explicit RENEWAL_UPLIFT_APPLIED code DOES set upliftAlreadyApplied=true
        period.setExplanationCodes(List.of("RENEWAL_UPLIFT_APPLIED"));
        server.reset();
        AtomicReference<String> body2 = new AtomicReference<>();
        server.expect(requestTo(RESOLVE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> body2.set(((MockClientHttpRequest) req).getBodyAsString()))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"PRICED","unitPrice":100.0000,"extendedAmount":1200.00,
                          "mode":{"value":"UPLIFT_PCT","rung":"ACCOUNT","sourceId":"%s"},
                          "priceLocked":false,"upliftAlreadyApplied":true,"startFromScratch":false
                        }}}
                        """.formatted(acctPolicy.getId()), MediaType.APPLICATION_JSON));
        service.getRenewalCandidates(TENANT_A, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31));
        server.verify();
        assertThat(json.readTree(body2.get()).path("upliftAlreadyApplied").asBoolean()).isTrue();
    }
}
