package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.AssetReadClient;
import com.opencrm.quote.client.InstalledAssetView;
import com.opencrm.quote.client.RenewalPolicyClient;
import com.opencrm.quote.client.RenewalPolicyView;
import com.opencrm.quote.client.RenewalResolveClient;
import com.opencrm.quote.client.SubscriptionScheduleClient;
import com.opencrm.quote.client.SubscriptionScheduleView;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.ramp.RampEscalatorExpander;
import com.opencrm.quote.ramp.RampPricingProperties;
import com.opencrm.quote.ramp.RampScheduleAttacher;
import com.opencrm.quote.ramp.RampScheduleValidator;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@Tag("unit")
class AssetRenewalDraftsTest {

    private static final UUID ACCOUNT = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final UUID POLICY = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private static final UUID CANONICAL_LINE = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
    private static final LocalDate TERM_END = LocalDate.of(2029, 12, 31);
    private static final LocalDate RENEWAL_START = TERM_END.plusDays(1);

    private SubscriptionScheduleClient schedules;
    private QuoteRepository repository;
    private QuoteLineItemRepository lines;
    private JdbcTemplate jdbc;
    private AssetReadClient assets;
    private RenewalPolicyClient policies;
    private QuoteNumberGenerator numbers;
    private QuoteMapper mapper;
    private RampScheduleAttacher attacher;
    private ObjectMapper json;
    private QuoteContinuationService continuations;
    private Quote saved;

    @BeforeEach
    void setup() {
        schedules = mock(SubscriptionScheduleClient.class);
        repository = mock(QuoteRepository.class);
        lines = mock(QuoteLineItemRepository.class);
        jdbc = mock(JdbcTemplate.class);
        assets = mock(AssetReadClient.class);
        policies = mock(RenewalPolicyClient.class);
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);
        RampPricingProperties properties = new RampPricingProperties();
        properties.setEnabled(true);
        numbers = mock(QuoteNumberGenerator.class);
        when(numbers.generate()).thenReturn("Q-NEXT");
        json = new ObjectMapper().findAndRegisterModules();
        mapper = Mappers.getMapper(QuoteMapper.class);
        attacher = new RampScheduleAttacher(properties, new RampScheduleValidator(), new RampEscalatorExpander());
        continuations = new QuoteContinuationService(schedules, repository, lines, numbers, mapper,
                properties, attacher, json, jdbc, new CurrentActor("service:quote-service", false),
                mock(org.springframework.web.client.RestClient.class));
        continuations.setAssetRenewalClients(assets, policies);
        when(schedules.byNumber("SUB-R3")).thenReturn(schedule());
        when(repository.save(any())).thenAnswer(invocation -> {
            saved = invocation.getArgument(0);
            saved.setId(1L);
            saved.setUuid("synthetic-quote-next");
            return saved;
        });
        when(lines.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(assets.installedBase("synthetic-customer", TERM_END)).thenReturn(installed());
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START))).thenReturn(List.of(policy("UPLIFT_PCT", "10")));
    }

    @Test
    void choosingFromActiveAssetsBuildsThoseLinesAndTheExistingRenewalStaysOneLine() {
        QuoteDto draft = continuations.author(assetRequest());
        assertThat(draft.getDealType()).isEqualTo(DealType.RENEWAL);
        assertThat(draft.getContinuationOperation()).isEqualTo(QuoteContinuationRequest.Operation.RENEWAL);
        assertThat(draft.getLineItems()).extracting(item -> item.getSourceSubscriptionLineUuid())
                .containsExactly("source-line", "source-line-2");
        assertThat(saved.getContinuationRequestJson()).contains("FROM_ACTIVE_ASSETS");

        QuoteContinuationRequest single = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.RENEWAL)
                .targetSubscriptionNumber("SUB-R3")
                .sourceSubscriptionLineUuid("source-line")
                .observedRevision(7L)
                .customerExternalId("synthetic-customer")
                .currency("USD")
                .effectiveDate(LocalDate.of(2030, 1, 1))
                .quantity(20)
                .build();
        QuoteDto unchanged = continuations.author(single);
        assertThat(unchanged.getLineItems()).hasSize(1);
        assertThat(unchanged.getLineItems().getFirst().getQuantity()).isEqualTo(20);
        verify(assets).installedBase("synthetic-customer", TERM_END);
    }

    @Test
    void userAuthoredAssetRenewalStoresTheCallerTid() {
        TestCallers.user("caller-tid");
        continuations.author(assetRequest());
        assertThat(saved.getTenantId()).isEqualTo("caller-tid");
    }

    @Test
    void assetRenewalWithoutAUserInheritsOnlyAnUnambiguousSourceQuoteTenant() {
        soldBy("source-line", "origin-tid");
        continuations.author(assetRequest());
        assertThat(saved.getTenantId()).isNull();

        soldBy("source-line-2", "other-tid");
        continuations.author(assetRequest());
        assertThat(saved.getTenantId()).isNull();

        soldBy("source-line-2", "origin-tid");
        continuations.author(assetRequest());
        assertThat(saved.getTenantId()).isEqualTo("origin-tid");
    }

    @AfterEach
    void clearCaller() {
        TestCallers.clear();
    }

    private void soldBy(String lineUuid, String tenant) {
        when(lines.findByUuid(lineUuid))
                .thenReturn(Optional.of(TestCallers.soldLine("synthetic-customer", tenant)));
    }

    @Test
    void supersededAndTerminatedAssetsAreExcluded() {
        QuoteDto draft = continuations.author(assetRequest());
        assertThat(saved.getLineItems()).extracting(this::assetId)
                .containsExactly("asset-active", "asset-amended");
        assertThat(draft.getLineItems()).extracting(item -> item.getQuantity()).containsExactly(7, 4);
        assertThat(saved.getContinuationRequestJson()).doesNotContain("asset-super").doesNotContain("asset-term")
                .doesNotContain("asset-other");
    }

    @Test
    void quantityComesFromTheCurrentAssetNotTheScheduleExit() {
        QuoteDto draft = continuations.author(assetRequest());
        assertThat(draft.getLineItems().getFirst().getQuantity()).isEqualTo(7);
        assertThat(draft.getLineItems().get(1).getQuantity()).isEqualTo(4);
        assertThat(draft.getLineItems()).allSatisfy(item -> assertThat(item.getQuantity()).isNotEqualTo(50));
    }

    @Test
    void canonicalAssetRenewsThroughVerifiedAcceptedRateSource() throws Exception {
        when(schedules.byNumber("SUB-R3")).thenReturn(linkedSchedule(true));
        when(assets.installedBase("synthetic-customer", TERM_END))
                .thenReturn(List.of(asset("asset-canonical", CANONICAL_LINE.toString(), "7", "ACTIVE")));
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), eq(CANONICAL_LINE), eq(RENEWAL_START)))
                .thenReturn(List.of(policy("UPLIFT_PCT", "10")));
        var request = assetRequest();
        request.setContractLineId(CANONICAL_LINE.toString());

        QuoteDto draft = continuations.author(request);

        assertThat(draft.getLineItems()).singleElement().satisfies(item -> {
            assertThat(item.getSourceSubscriptionLineUuid()).isEqualTo("source-line");
            assertThat(item.getQuantity()).isEqualTo(7);
            assertThat(item.getUnitPrice()).isEqualByComparingTo("55.00");
        });
        assertThat(saved.getContinuationRequestJson()).contains("asset-canonical");
    }

    @Test
    void verifiedAccountPricesRenewalWhenCallerOmitsPolicyAccount() throws Exception {
        when(schedules.byNumber("SUB-R3")).thenReturn(linkedSchedule(true));
        when(assets.installedBase("synthetic-customer", TERM_END))
                .thenReturn(List.of(asset("asset-canonical", CANONICAL_LINE.toString(), "7", "ACTIVE")));
        when(policies.fetchRungs(ACCOUNT, null, CANONICAL_LINE, RENEWAL_START))
                .thenReturn(List.of(policy("UPLIFT_PCT", "10")));
        var request = assetRequest();
        request.setRenewalPolicyAccountId(null);

        assertThat(continuations.author(request).getLineItems()).singleElement()
                .satisfies(line -> assertThat(line.getUnitPrice()).isEqualByComparingTo("55.00"));
        assertThat(saved.getContinuationRequestJson()).contains(ACCOUNT.toString());
    }

    @Test
    void verifiedAccountRejectsAnUnrelatedPolicyAccountBeforeReadingAssets() throws Exception {
        when(schedules.byNumber("SUB-R3")).thenReturn(linkedSchedule(true));
        var request = assetRequest();
        request.setRenewalPolicyAccountId(UUID.randomUUID());

        assertThatThrownBy(() -> continuations.author(request)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("verified customer account");
        verifyNoInteractions(assets, policies);
        verify(repository, never()).save(any());
    }

    @Test
    void verifiedTargetRejectsAnUnlinkedAgreementBeforeReadingAssets() throws Exception {
        when(schedules.byNumber("SUB-R3")).thenReturn(linkedSchedule(true));
        var request = assetRequest();
        request.setRenewalPolicyAgreementId(UUID.randomUUID());

        assertThatThrownBy(() -> continuations.author(request)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("verified renewal-policy agreement");
        verifyNoInteractions(assets, policies);
        verify(repository, never()).save(any());
    }

    @Test
    void acceptedLineAliasUsesTheVerifiedCanonicalLinePolicy() throws Exception {
        when(schedules.byNumber("SUB-R3")).thenReturn(linkedSchedule(true));
        when(assets.installedBase("synthetic-customer", TERM_END))
                .thenReturn(List.of(asset("asset-accepted-key", "source-line", "7", "ACTIVE")));
        when(policies.fetchRungs(ACCOUNT, null, CANONICAL_LINE, RENEWAL_START)).thenReturn(List.of(
                new RenewalPolicyView(POLICY, "LINE", CANONICAL_LINE, 1, "SAME", "CONTRACTED_NET", null, null, null)));

        assertThat(continuations.author(assetRequest()).getLineItems()).singleElement()
                .satisfies(line -> assertThat(line.getUnitPrice()).isEqualByComparingTo("50.00"));
    }

    @Test
    void acceptedLineAliasCannotBypassTheVerifiedProductCheck() throws Exception {
        when(schedules.byNumber("SUB-R3")).thenReturn(linkedSchedule(true));
        when(assets.installedBase("synthetic-customer", TERM_END)).thenReturn(List.of(
                new InstalledAssetView("asset-accepted-key", "synthetic-customer", "source-line", 42L,
                        "other-product", BigDecimal.valueOf(7), LocalDate.of(2027, 1, 1), TERM_END, "ACTIVE")));

        assertThatThrownBy(() -> continuations.author(assetRequest())).isInstanceOf(BusinessException.class)
                .hasMessageContaining("product does not match the canonical contract line");
        verifyNoInteractions(policies);
        verify(repository, never()).save(any());
    }

    @Test
    void inconsistentCanonicalLinkageCannotUseAnExistingLegacyAssetKey() throws Exception {
        when(schedules.byNumber("SUB-R3")).thenReturn(linkedSchedule(false));

        assertThatThrownBy(() -> continuations.author(assetRequest()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("canonical contract line");
        verifyNoInteractions(assets, policies);
        verify(repository, never()).save(any());
    }

    @Test
    void staleAssetRenewalPinIsRejectedBeforeReadingAssetsOrWriting() {
        var request = assetRequest();
        request.setObservedRevision(6L);

        assertThatThrownBy(() -> continuations.preview(request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("observed revision");
        assertThatThrownBy(() -> continuations.author(request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("observed revision");
        verifyNoInteractions(assets, policies);
        verify(repository, never()).save(any());
    }

    private SubscriptionScheduleView linkedSchedule(boolean verified) throws Exception {
        var json = new ObjectMapper().findAndRegisterModules();
        com.fasterxml.jackson.databind.node.ObjectNode body = json.valueToTree(schedule());
        body.put("subscriptionId", 42);
        body.put("canonicalLinkageVerified", verified);
        if (verified) {
            body.put("canonicalCustomerAccountId", ACCOUNT.toString());
            ((com.fasterxml.jackson.databind.node.ObjectNode) body.path("lines").get(0))
                    .put("canonicalContractLineId", CANONICAL_LINE.toString());
        }
        return json.treeToValue(body, SubscriptionScheduleView.class);
    }

    @Test
    void pricingIsDelegatedToTheRenewalPolicyClient() {
        QuoteDto draft = continuations.author(assetRequest());
        verify(assets).installedBase("synthetic-customer", TERM_END);
        verify(policies).fetchRungs(ACCOUNT, null, null, RENEWAL_START);
        assertThat(draft.getLineItems().getFirst().getUnitPrice()).isEqualByComparingTo("55.00");
        assertThat(draft.getLineItems().get(1).getUnitPrice()).isEqualByComparingTo("88.00");

        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START))).thenReturn(List.of(policy("SAME", null)));
        QuoteDto same = continuations.author(assetRequest());
        assertThat(same.getLineItems().getFirst().getUnitPrice()).isEqualByComparingTo("50.00");

        QuoteContinuationRequest callerUplift = assetRequest();
        callerUplift.setUpliftPercent(new BigDecimal("99"));
        assertThatThrownBy(() -> continuations.author(callerUplift))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("renewal policy");
    }

    @Test
    void auditStoresTheSourceModeAndAssetIds() {
        continuations.author(assetRequest());
        ArgumentCaptor<String> inputs = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> outputs = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(anyString(), eq(1L), eq("Q-NEXT"), eq(AssetRenewalDrafts.DECISION_KIND),
                eq("service:quote-service"), eq(POLICY.toString()), eq("RENEWAL"), eq(AssetRenewalDrafts.SOURCE_MODE),
                eq("SUB-R3"), isNull(), inputs.capture(), outputs.capture());
        assertThat(inputs.getValue()).contains("\"sourceMode\":\"FROM_ACTIVE_ASSETS\"")
                .contains("asset-active").contains("asset-amended");
        assertThat(outputs.getValue()).contains("\"sourceMode\":\"FROM_ACTIVE_ASSETS\"")
                .contains("asset-active").contains("asset-amended");
    }

    @Test
    void previewDoesNotOpenAQuoteAndValidateFollowsTheSameAssets() {
        QuoteContinuationPolicy.Plan preview = continuations.preview(assetRequest());
        assertThat(preview.periods()).extracting(period -> period.quantity()).containsExactly(7, 4);
        verify(repository, never()).save(any());
        verifyNoInteractions(jdbc);

        QuoteDto draft = continuations.author(assetRequest());
        assertThat(continuations.validate(saved, saved.getLineItems()).periods())
                .extracting(period -> period.unitPrice())
                .containsExactly(draft.getLineItems().getFirst().getUnitPrice(), draft.getLineItems().get(1).getUnitPrice());

        when(assets.installedBase("synthetic-customer", TERM_END)).thenReturn(List.of(installed().get(4)));
        assertThatThrownBy(() -> continuations.validate(saved, saved.getLineItems()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Active assets changed");
    }

    @Test
    void theModeIsRejectedOnANonRenewal() {
        QuoteContinuationRequest expansion = assetRequest();
        expansion.setOperation(QuoteContinuationRequest.Operation.EXPANSION);
        assertThatThrownBy(() -> continuations.author(expansion))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("renewal source mode");
        verifyNoInteractions(assets);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"maxIncreasePct\":5", "\"minIncreasePct\":15", "\"minUnitAmount\":60",
            "\"notAboveList\":true", "\"maxDecreasePct\":5", "\"priceAsOf\":\"ACTION_DATE\""
    })
    void controlledRenewalWithoutAuthoritativePricingFactsRefusesPreviewAndAuthoring(String control) throws Exception {
        var controlled = decodedPolicy("ACCOUNT", ACCOUNT, "CONTRACTED_NET", control);
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START))).thenReturn(List.of(controlled));

        assertThatThrownBy(() -> continuations.preview(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_BASIS"));
        assertThatThrownBy(() -> continuations.author(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_BASIS"));
        verifyNoInteractions(repository, lines, jdbc);
    }

    @Test
    void lessSpecificCapCannotBeSilentlyDiscardedWhenTheLineSuppliesTheMode() throws Exception {
        when(schedules.byNumber("SUB-R3")).thenReturn(linkedSchedule(true));
        when(assets.installedBase("synthetic-customer", TERM_END))
                .thenReturn(List.of(asset("asset-canonical", CANONICAL_LINE.toString(), "7", "ACTIVE")));
        var linePolicy = decodedPolicy("LINE", CANONICAL_LINE, "CONTRACTED_NET", "\"status\":\"ACTIVE\"");
        var accountCap = decodedPolicy("ACCOUNT", ACCOUNT, "CONTRACTED_NET", "\"maxIncreasePct\":5");
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), eq(CANONICAL_LINE), eq(RENEWAL_START)))
                .thenReturn(List.of(linePolicy, accountCap));
        var request = assetRequest();
        request.setContractLineId(CANONICAL_LINE.toString());

        assertThatThrownBy(() -> continuations.author(request))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_BASIS"));
        verifyNoInteractions(repository, lines, jdbc);
    }

    @Test
    void listBasedUpliftWithoutPinnedListFactsDoesNotBecomeAnExitRateUplift() throws Exception {
        var listBasis = decodedPolicy("ACCOUNT", ACCOUNT, "CURRENT_LIST", "\"status\":\"ACTIVE\"");
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START))).thenReturn(List.of(listBasis));

        assertThatThrownBy(() -> continuations.preview(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_BASIS"));
        verifyNoInteractions(repository, lines, jdbc);
    }

    @Test
    void inactiveControlsAndAdditiveMetadataPreserveTheExistingExitRateUplift() throws Exception {
        var ordinary = decodedPolicy("ACCOUNT", ACCOUNT, "CONTRACTED_NET", """
                "status":"ACTIVE","notAboveList":false,"notBelowExitNet":false,
                "priceAsOf":"EFFECTIVE_DATE","retentionMarker":"REVIEW_LATER"
                """);
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START))).thenReturn(List.of(ordinary));

        var preview = continuations.preview(assetRequest());

        assertThat(preview.periods()).hasSize(2);
        assertThat(preview.periods().getFirst().unitPrice()).isEqualByComparingTo("55.00");
        verifyNoInteractions(repository, lines, jdbc);
    }

    @Test
    void pricingResolveEndpointPricesCanonicalFiveRungCapTo105Scale4AndAuditsThreeWinningFieldSources() {
        UUID clauseId = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID lineId = UUID.fromString("22222222-2222-4222-8222-222222222222");
        UUID agreementId = UUID.fromString("33333333-3333-4333-8333-333333333333");
        UUID accountPolicyId = UUID.fromString("44444444-4444-4444-8444-444444444444");

        when(schedules.byNumber("SUB-R3")).thenReturn(singleLineSchedule(TERM_END, new BigDecimal("100.00")));
        when(assets.installedBase("synthetic-customer", TERM_END))
                .thenReturn(List.of(asset("asset-active", "source-line", "10", "ACTIVE")));
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START))).thenReturn(List.of(
                new RenewalPolicyView(clauseId, "CLAUSE", null, 1, "UPLIFT_PCT", "EXIT_NET", null,
                        LocalDate.of(2029, 1, 1), LocalDate.of(2030, 12, 31)),
                new RenewalPolicyView(lineId, "LINE", null, 1, null, null, new BigDecimal("7"), null, null),
                new RenewalPolicyView(agreementId, "AGREEMENT", null, 1, null, null, null, null, null,
                        new BigDecimal("5"), null, null, null, null, null),
                new RenewalPolicyView(accountPolicyId, "ACCOUNT", ACCOUNT, 1, "SAME", null, null, null, null)));

        RestClient.Builder builder = pricingRestClientBuilder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer quote-service-token"))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.exitNet").value(100.00))
                .andExpect(jsonPath("$.quantity").value(10))
                .andExpect(jsonPath("$.termMonths").value(12))
                .andExpect(jsonPath("$.productExternalId").value("synthetic-product"))
                .andExpect(jsonPath("$.effectiveOn").value("2030-01-01"))
                .andExpect(jsonPath("$.pins.effectiveDate").value("2030-01-01"))
                .andExpect(jsonPath("$.pins.effectivePriceBookVersionId").value("CONTRACTED_NET_PIN"))
                .andExpect(jsonPath("$.pins.actionDate").value("2029-12-31"))
                .andExpect(jsonPath("$.pins.lineStart").value("2030-01-01"))
                .andExpect(jsonPath("$.tenantId").doesNotExist())
                .andExpect(jsonPath("$.rungs.length()").value(4))
                .andExpect(jsonPath("$.rungs[0].kind").value("CLAUSE"))
                .andExpect(jsonPath("$.rungs[0].mode").value("UPLIFT_PCT"))
                .andExpect(jsonPath("$.rungs[0].basis").value("CONTRACTED_NET"))
                .andExpect(jsonPath("$.rungs[0].effectiveFrom").value("2029-01-01"))
                .andExpect(jsonPath("$.rungs[0].effectiveTo").value("2030-12-31"))
                .andExpect(jsonPath("$.rungs[1].kind").value("LINE"))
                .andExpect(jsonPath("$.rungs[1].upliftPercentPoints").value(7))
                .andExpect(jsonPath("$.rungs[2].kind").value("AGREEMENT"))
                .andExpect(jsonPath("$.rungs[2].maxIncreasePct").value(5))
                .andExpect(jsonPath("$.rungs[3].kind").value("ACCOUNT"))
                .andExpect(jsonPath("$.rungs[3].mode").value("SAME"))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"PRICED",
                          "unitPrice":105.0000,
                          "extendedAmount":12600.00,
                          "mode":{"value":"UPLIFT_PCT","rung":"CLAUSE","sourceId":"%s"},
                          "percentPoints":{"value":7,"rung":"LINE","sourceId":"%s"},
                          "maxIncreasePct":{"value":5,"rung":"AGREEMENT","sourceId":"%s"},
                          "capApplied":{"exact":105.00,"normalized":105.0000},
                          "appliedRuleOrPolicyId":"%s",
                          "clauseId":"%s",
                          "explanationCode":"CAP_APPLIED"
                        }}}
                        """.formatted(clauseId, lineId, agreementId, clauseId, clauseId), MediaType.APPLICATION_JSON));

        RenewalResolveClient resolveClient = RenewalResolveClient.forRestClient(builder.build());
        // Wire through real Spring @Autowired QuoteContinuationService setter path
        org.springframework.beans.factory.ObjectProvider<RenewalResolveClient> provider =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(resolveClient);
        continuations.setAssetRenewalClients(assets, policies, provider);

        QuoteDto draft = continuations.author(assetRequest());

        assertThat(draft.getLineItems()).singleElement().satisfies(item -> {
            assertThat(item.getUnitPrice()).isEqualByComparingTo("105.0000");
            assertThat(item.getUnitPrice().scale()).isEqualTo(4);
        });
        verify(assets).installedBase("synthetic-customer", TERM_END);
        verify(policies).fetchRungs(ACCOUNT, null, null, RENEWAL_START);
        ArgumentCaptor<String> inputsCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(anyString(), eq(1L), eq("Q-NEXT"), eq(AssetRenewalDrafts.DECISION_KIND),
                eq("service:quote-service"), eq("MULTIPLE"), eq("RENEWAL"), eq(AssetRenewalDrafts.SOURCE_MODE),
                eq("SUB-R3"), isNull(), inputsCaptor.capture(), anyString());
        assertThat(inputsCaptor.getValue())
                .contains("\"unitPrice\":\"105.0000\"")
                .contains("\"capApplied\":\"105.0000\"")
                .contains("\"appliedRuleOrPolicyId\":\"" + clauseId + "\"")
                .contains("\"clauseId\":\"" + clauseId + "\"")
                .contains("\"explanationCode\":\"CAP_APPLIED\"")
                .contains("\"mode\":{\"scopeKind\":\"CLAUSE\",\"policyId\":\"" + clauseId + "\",\"policyVersion\":1}")
                .contains("\"upliftPercentPoints\":{\"scopeKind\":\"LINE\",\"policyId\":\"" + lineId + "\",\"policyVersion\":1}")
                .contains("\"maxIncreasePct\":{\"scopeKind\":\"AGREEMENT\",\"policyId\":\"" + agreementId + "\",\"policyVersion\":1}");
        server.verify();
    }

    @Test
    void pricingResolvePropagatesPriceProtectionConflictUnresolvedModeAndUnresolvedUplift() {
        when(schedules.byNumber("SUB-R3")).thenReturn(singleLineSchedule(TERM_END, new BigDecimal("100.00")));
        when(assets.installedBase("synthetic-customer", TERM_END))
                .thenReturn(List.of(asset("asset-active", "source-line", "10", "ACTIVE")));
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START)))
                .thenReturn(List.of(policy("UPLIFT_PCT", "7")));

        RestClient.Builder builder = pricingRestClientBuilder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"PRICE_PROTECTION_CONFLICT"
                        }}}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"success\":false,\"errorCode\":\"UNRESOLVED_RENEWAL_MODE\",\"message\":\"Renewal price is unresolved\"}"));
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"success\":false,\"errorCode\":\"UNRESOLVED_UPLIFT\",\"message\":\"Renewal uplift is unresolved\"}"));

        AssetRenewalDrafts drafts = draftsWith(RenewalResolveClient.forRestClient(builder.build()));

        assertThatThrownBy(() -> drafts.author(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("PRICE_PROTECTION_CONFLICT");
                });
        assertThatThrownBy(() -> drafts.preview(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_RENEWAL_MODE");
                });
        assertThatThrownBy(() -> drafts.author(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_UPLIFT");
                });
        verifyNoInteractions(repository, lines, jdbc);
        server.verify();
    }

    @Test
    void pricingResolveSupportsExplicitSameMarch31LockApril1ChangeAndKeepsStartFromScratchDistinct() {
        // 1. Explicit SAME -> $100.0000
        when(schedules.byNumber("SUB-R3")).thenReturn(singleLineSchedule(TERM_END, new BigDecimal("100.00")));
        when(assets.installedBase("synthetic-customer", TERM_END))
                .thenReturn(List.of(asset("asset-active", "source-line", "10", "ACTIVE")));
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START)))
                .thenReturn(List.of(policy("SAME", null)));

        RestClient.Builder builder = pricingRestClientBuilder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andExpect(jsonPath("$.rungs[0].mode").value("SAME"))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"PRICED",
                          "unitPrice":100.0000,
                          "extendedAmount":12000.00,
                          "mode":{"value":"SAME","rung":"ACCOUNT","sourceId":"%s"}
                        }}}
                        """.formatted(POLICY), MediaType.APPLICATION_JSON));

        AssetRenewalDrafts drafts = draftsWith(RenewalResolveClient.forRestClient(builder.build()));
        QuoteDto sameDraft = drafts.author(assetRequest());
        assertThat(sameDraft.getLineItems()).singleElement().satisfies(item -> {
            assertThat(item.getUnitPrice()).isEqualByComparingTo("100.0000");
            assertThat(item.getUnitPrice().scale()).isEqualTo(4);
        });
        server.verify();
        server.reset();

        // 2. March 31 lock (termEnd=Mar 30 -> renewalStart=Mar 31) holds $100.0000;
        //    April 1 change (termEnd=Mar 31 -> renewalStart=Apr 1) applies once ($105.0000);
        //    re-evaluation with exit period explanationCode RENEWAL_UPLIFT_APPLIED sends upliftAlreadyApplied=true -> $105.0000
        LocalDate mar30 = LocalDate.of(2030, 3, 30);
        LocalDate mar31 = LocalDate.of(2030, 3, 31);
        LocalDate apr1 = LocalDate.of(2030, 4, 1);
        RenewalPolicyView lockedPolicy = new RenewalPolicyView(
                POLICY, "CLAUSE", null, 1, "UPLIFT_PCT", "EXIT_NET", new BigDecimal("5"),
                LocalDate.of(2030, 1, 1), LocalDate.of(2030, 12, 31),
                null, null, null, null, null, "EFFECTIVE_DATE",
                Boolean.TRUE, null, mar31, "LOCKED_Q1");

        when(schedules.byNumber("SUB-R3")).thenReturn(singleLineSchedule(mar30, new BigDecimal("100.00")));
        when(assets.installedBase("synthetic-customer", mar30))
                .thenReturn(List.of(assetWithEnd("asset-lock", "source-line", "10", "ACTIVE", mar30)));
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(mar31)))
                .thenReturn(List.of(lockedPolicy));
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andExpect(jsonPath("$.effectiveOn").value("2030-03-31"))
                .andExpect(jsonPath("$.upliftAlreadyApplied").value(false))
                .andExpect(jsonPath("$.rungs[0].basis").value("CONTRACTED_NET"))
                .andExpect(jsonPath("$.rungs[0].priceLockUntil").value("2030-03-31"))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"PRICED",
                          "unitPrice":100.0000,
                          "extendedAmount":12000.00,
                          "mode":{"value":"UPLIFT_PCT","rung":"CLAUSE","sourceId":"%s"},
                          "priceLockUntil":{"value":"2030-03-31","rung":"CLAUSE","sourceId":"%s"},
                          "priceLocked":true,
                          "upliftAlreadyApplied":false
                        }}}
                        """.formatted(POLICY, POLICY), MediaType.APPLICATION_JSON));

        QuoteDto lockedDraft = drafts.author(assetRequest());
        assertThat(lockedDraft.getLineItems()).singleElement()
                .satisfies(item -> assertThat(item.getUnitPrice()).isEqualByComparingTo("100.0000"));
        verify(assets).installedBase("synthetic-customer", mar30);
        verify(policies).fetchRungs(ACCOUNT, null, null, mar31);
        server.verify();
        server.reset();

        when(schedules.byNumber("SUB-R3")).thenReturn(singleLineSchedule(mar31, new BigDecimal("100.00")));
        when(assets.installedBase("synthetic-customer", mar31))
                .thenReturn(List.of(assetWithEnd("asset-unlock", "source-line", "10", "ACTIVE", mar31)));
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(apr1)))
                .thenReturn(List.of(lockedPolicy));
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andExpect(jsonPath("$.effectiveOn").value("2030-04-01"))
                .andExpect(jsonPath("$.upliftAlreadyApplied").value(false))
                .andExpect(jsonPath("$.rungs[0].priceLockUntil").value("2030-03-31"))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"PRICED",
                          "unitPrice":105.0000,
                          "extendedAmount":12600.00,
                          "mode":{"value":"UPLIFT_PCT","rung":"CLAUSE","sourceId":"%s"},
                          "percentPoints":{"value":5,"rung":"CLAUSE","sourceId":"%s"},
                          "priceLocked":false,
                          "upliftAlreadyApplied":false
                        }}}
                        """.formatted(POLICY, POLICY), MediaType.APPLICATION_JSON));

        QuoteDto unlockedDraft = drafts.author(assetRequest());
        assertThat(unlockedDraft.getLineItems()).singleElement()
                .satisfies(item -> assertThat(item.getUnitPrice()).isEqualByComparingTo("105.0000"));
        verify(assets).installedBase("synthetic-customer", mar31);
        verify(policies).fetchRungs(ACCOUNT, null, null, apr1);
        server.verify();
        server.reset();

        // Exit period already carries RENEWAL_UPLIFT_APPLIED explanation code -> sends upliftAlreadyApplied=true
        SubscriptionScheduleView alreadyUpliftedSchedule = singleLineSchedule(mar31, new BigDecimal("105.00"));
        alreadyUpliftedSchedule.getLines().getFirst().getPeriods().getFirst()
                .setExplanationCodes(List.of("RENEWAL_UPLIFT_APPLIED"));
        when(schedules.byNumber("SUB-R3")).thenReturn(alreadyUpliftedSchedule);
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andExpect(jsonPath("$.effectiveOn").value("2030-04-01"))
                .andExpect(jsonPath("$.exitNet").value(105.00))
                .andExpect(jsonPath("$.upliftAlreadyApplied").value(true))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"PRICED",
                          "unitPrice":105.0000,
                          "extendedAmount":12600.00,
                          "mode":{"value":"UPLIFT_PCT","rung":"CLAUSE","sourceId":"%s"},
                          "priceLocked":false,
                          "upliftAlreadyApplied":true
                        }}}
                        """.formatted(POLICY), MediaType.APPLICATION_JSON));
        QuoteDto reevalDraft = drafts.author(assetRequest());
        assertThat(reevalDraft.getLineItems()).singleElement()
                .satisfies(item -> assertThat(item.getUnitPrice()).isEqualByComparingTo("105.0000"));
        server.verify();
        server.reset();

        // 3. START_FROM_SCRATCH resolution stays cleanly distinct from FROM_ACTIVE_ASSETS (422)
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"START_FROM_SCRATCH",
                          "startFromScratch":true
                        }}}
                        """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> drafts.author(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(AssetRenewalDrafts.START_FROM_SCRATCH_REQUIRES_SCRATCH_MODE);
                });
        server.verify();
    }

    @Test
    void pricingResolveMapsTransportAndAuthFailuresTo503PricingUnavailableFailClosed() {
        when(schedules.byNumber("SUB-R3")).thenReturn(singleLineSchedule(TERM_END, new BigDecimal("100.00")));
        when(assets.installedBase("synthetic-customer", TERM_END))
                .thenReturn(List.of(asset("asset-active", "source-line", "10", "ACTIVE")));
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START)))
                .thenReturn(List.of(policy("UPLIFT_PCT", "5")));

        RestClient.Builder builder = RestClient.builder()
                .baseUrl("http://pricing.test")
                .requestInterceptor((req, body, exec) -> {
                    throw new IOException("connection refused");
                });
        AssetRenewalDrafts drafts = draftsWith(RenewalResolveClient.forRestClient(builder.build()));

        assertThatThrownBy(() -> drafts.preview(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getErrorCode()).isEqualTo("PRICING_UNAVAILABLE");
                });

        // 401 Unauthorized and 403 Forbidden from pricing-service are upstream service-auth dependency failures -> 503 PRICING_UNAVAILABLE
        RestClient.Builder unauthBuilder = pricingRestClientBuilder();
        MockRestServiceServer unauthServer = MockRestServiceServer.bindTo(unauthBuilder).build();
        unauthServer.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        AssetRenewalDrafts unauthDrafts = draftsWith(RenewalResolveClient.forRestClient(unauthBuilder.build()));
        assertThatThrownBy(() -> unauthDrafts.author(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getErrorCode()).isEqualTo("PRICING_UNAVAILABLE");
                });
        unauthServer.verify();

        RestClient.Builder authBuilder = pricingRestClientBuilder();
        MockRestServiceServer authServer = MockRestServiceServer.bindTo(authBuilder).build();
        authServer.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
        AssetRenewalDrafts authDrafts = draftsWith(RenewalResolveClient.forRestClient(authBuilder.build()));
        assertThatThrownBy(() -> authDrafts.author(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getErrorCode()).isEqualTo("PRICING_UNAVAILABLE");
                });
        authServer.verify();
        verifyNoInteractions(repository, lines, jdbc);
    }

    @Test
    void pricingResolveSendsWireOverrideUnitAmountCapBoundsAndDerivedPriorListUnitWithoutFabrication() {
        UUID lineId = UUID.fromString("22222222-2222-4222-8222-222222222222");
        UUID agreementId = UUID.fromString("33333333-3333-4333-8333-333333333333");

        // 1. Out-of-bounds overrideUnitAmount ($112 > $105 5% cap) sent on wire -> 422 PRICE_PROTECTION_CONFLICT
        SubscriptionScheduleView discounted = singleLineSchedule(TERM_END, new BigDecimal("100.00"));
        discounted.getLines().getFirst().getPeriods().getFirst().setDiscountRate(new BigDecimal("0.20"));
        when(schedules.byNumber("SUB-R3")).thenReturn(discounted);
        when(assets.installedBase("synthetic-customer", TERM_END))
                .thenReturn(List.of(asset("asset-active", "source-line", "10", "ACTIVE")));
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START))).thenReturn(List.of(
                new RenewalPolicyView(lineId, "LINE", null, 1, "UPLIFT_PCT", "EXIT_NET", null,
                        LocalDate.of(2029, 1, 1), LocalDate.of(2030, 12, 31),
                        null, null, null, null, null, "EFFECTIVE_DATE",
                        Boolean.TRUE, new BigDecimal("112.0000"), null, null),
                new RenewalPolicyView(agreementId, "AGREEMENT", null, 1, null, null, null, null, null,
                        new BigDecimal("5"), null, null, null, null, null)));

        RestClient.Builder builder = pricingRestClientBuilder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.priorListUnit").value(125.0))
                .andExpect(jsonPath("$.rungs[0].kind").value("LINE"))
                .andExpect(jsonPath("$.rungs[0].basis").value("CONTRACTED_NET"))
                .andExpect(jsonPath("$.rungs[0].overrideUnitAmount").value(112.0))
                .andExpect(jsonPath("$.rungs[1].kind").value("AGREEMENT"))
                .andExpect(jsonPath("$.rungs[1].maxIncreasePct").value(5))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"PRICE_PROTECTION_CONFLICT",
                          "capBound":{"exact":105.00,"normalized":105.0000}
                        }}}
                        """, MediaType.APPLICATION_JSON));

        AssetRenewalDrafts drafts = draftsWith(RenewalResolveClient.forRestClient(builder.build()));
        assertThatThrownBy(() -> drafts.author(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("PRICE_PROTECTION_CONFLICT");
                });
        server.verify();
        server.reset();

        // 2. When no discount/gross evidence exists, priorListUnit is omitted (never fabricated) and unresolved fails closed
        when(schedules.byNumber("SUB-R3")).thenReturn(singleLineSchedule(TERM_END, new BigDecimal("100.00")));
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.priorListUnit").doesNotExist())
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"success\":false,\"errorCode\":\"UNRESOLVED_BASIS\",\"message\":\"priorListUnit missing\"}"));
        assertThatThrownBy(() -> drafts.preview(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_BASIS");
                });
        server.verify();
        verifyNoInteractions(repository, lines, jdbc);
    }

    @Test
    void selectedCamPeriodRequiresAnExactWholeQuantityBeforePricing() throws Exception {
        var schedule = singleLineSchedule(TERM_END, new BigDecimal("100.00"));
        // A truncated quantity would appear to reconcile with the stored monthly total.
        var period = json.readValue("""
                {"sequence":1,"startMonth":1,"months":36,"quantity":10.5000,"netUnitPrice":100,"netMonthly":1000,
                 "startDate":"2027-01-01","endDate":"2029-12-31","contractedEndDate":"2029-12-31"}
                """, SubscriptionScheduleView.Period.class);
        assertThat(json.valueToTree(period).path("quantity").decimalValue()).isEqualByComparingTo("10.5");
        schedule.getLines().getFirst().setPeriods(List.of(period));
        when(schedules.byNumber("SUB-R3")).thenReturn(schedule);
        when(assets.installedBase("synthetic-customer", TERM_END))
                .thenReturn(List.of(asset("asset-active", "source-line", "10", "ACTIVE")));
        var resolve = mock(RenewalResolveClient.class);
        assertThatThrownBy(() -> draftsWith(resolve).preview(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo("SUBSCRIPTION_CONTINUATION_INVALID"));
        verifyNoInteractions(resolve, repository, lines, jdbc);
    }

    @Test
    void internalCamPeriodEvidenceReachesPricingWithoutAffectingUnselectedLines() throws Exception {
        var schedule = singleLineSchedule(TERM_END, new BigDecimal("100.00"));
        var exit = json.readValue("""
                {"sequence":1,"startMonth":1,"months":36,"quantity":10.0000,"netUnitPrice":100,"netMonthly":1000,
                 "startDate":"2027-01-01","endDate":"2029-12-31","contractedEndDate":"2029-12-31",
                 "discountRate":0.20000000,"explanationCodes":["RENEWAL_UPLIFT_APPLIED"]}
                """, SubscriptionScheduleView.Period.class);
        schedule.getLines().getFirst().setPeriods(List.of(exit));
        var other = line("other", "other-product", 10, 1, 10, 1);
        other.setPeriods(List.of(json.readValue("""
                {"quantity":1.2500}
                """, SubscriptionScheduleView.Period.class)));
        schedule.setLines(List.of(schedule.getLines().getFirst(), other));
        when(schedules.byNumber("SUB-R3")).thenReturn(schedule);
        when(assets.installedBase("synthetic-customer", TERM_END))
                .thenReturn(List.of(asset("asset-active", "source-line", "10", "ACTIVE")));
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START))).thenReturn(List.of(
                new RenewalPolicyView(POLICY, "ACCOUNT", ACCOUNT, 1, "UPLIFT_PCT",
                        "LIST_LESS_CONTRACTED_DISCOUNT", BigDecimal.TEN, null, null)));
        RestClient.Builder builder = pricingRestClientBuilder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andExpect(jsonPath("$.priorListUnit").value(125.0))
                .andExpect(jsonPath("$.upliftAlreadyApplied").value(true))
                .andExpect(jsonPath("$.rungs[0].basis").value("LIST_LESS_CONTRACTED_DISCOUNT"))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"preview":true,"apiVersion":"v1","resolution":{
                          "resolution":"PRICED","unitPrice":100.0000,"extendedAmount":12000.00}}}
                        """, MediaType.APPLICATION_JSON));
        draftsWith(RenewalResolveClient.forRestClient(builder.build())).preview(assetRequest());
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"maxDecreasePct\":1", "\"retentionMarker\":\"priceLockUntil=no-date\"",
            "\"retentionMarker\":\"overrideUnitAmount=bad\"", "\"retentionMarker\":\"overrideUnitAmount=\"",
            "\"retentionMarker\":\"priceLockUntil=\""})
    void pricingWireRejectsMalformedOrUnsupportedProtectionsBeforeCallingPricing(String control) throws Exception {
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START)))
                .thenReturn(List.of(decodedPolicy("ACCOUNT", ACCOUNT, "CONTRACTED_NET", control)));
        var resolve = mock(RenewalResolveClient.class);
        assertThatThrownBy(() -> draftsWith(resolve).preview(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_BASIS");
                });
        verifyNoInteractions(resolve, repository, lines, jdbc);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"OTHER\"", "499"})
    void pricingWireRejectsUnknownResolutionsAndNonstandardErrors(String outcome) {
        var builder = pricingRestClientBuilder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andRespond("499".equals(outcome) ? withStatus(org.springframework.http.HttpStatusCode.valueOf(499))
                        : withSuccess("""
                            {"success":true,"data":{"resolution":{"resolution":%s,"unitPrice":1.00}}}
                            """.formatted(outcome), MediaType.APPLICATION_JSON));
        var drafts = draftsWith(RenewalResolveClient.forRestClient(builder.build()));
        assertThatThrownBy(() -> drafts.preview(assetRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(ex.getErrorCode()).isEqualTo("PRICING_RENEWAL_RESOLVE_FAILED");
                });
        server.verify();
        verifyNoInteractions(repository, lines, jdbc);
    }

    @Test
    void migrationCreditAndPriorRulesDecisionSupplyNeitherListPriceNorSameTermUplift() {
        var schedule = singleLineSchedule(TERM_END, new BigDecimal("100"));
        var exit = schedule.getLines().getFirst().getPeriods().getFirst();
        exit.setGrossPeriodAmount(new BigDecimal("36000"));
        exit.setMigrationCredit(new BigDecimal("1000"));
        exit.setPeriodAmount(new BigDecimal("35000"));
        exit.setExplanationCodes(List.of("RENEWAL_UPLIFT_POLICY"));
        when(schedules.byNumber("SUB-R3")).thenReturn(schedule);
        when(assets.installedBase("synthetic-customer", TERM_END))
                .thenReturn(List.of(asset("asset-active", "source-line", "10", "ACTIVE")));
        var builder = pricingRestClientBuilder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andExpect(jsonPath("$.priorListUnit").doesNotExist())
                .andExpect(jsonPath("$.upliftAlreadyApplied").value(false))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT));
        var drafts = draftsWith(RenewalResolveClient.forRestClient(builder.build()));
        assertThatThrownBy(() -> drafts.preview(assetRequest())).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo("UNRESOLVED_BASIS"));
        server.verify();
    }

    @Test
    void persistedCentUnitCanReplayWithoutLosingOrWeakeningTheExactRampRate() throws Exception {
        when(schedules.byNumber("SUB-R3")).thenReturn(singleLineSchedule(TERM_END, new BigDecimal("100")));
        when(assets.installedBase("synthetic-customer", TERM_END))
                .thenReturn(List.of(asset("asset-active", "source-line", "10", "ACTIVE")));
        var builder = pricingRestClientBuilder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(org.springframework.test.web.client.ExpectedCount.times(3),
                        requestTo("http://pricing.test" + RenewalResolveClient.PATH))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"resolution":{"resolution":"PRICED","unitPrice":105.1260}}}
                        """, MediaType.APPLICATION_JSON));
        var drafts = draftsWith(RenewalResolveClient.forRestClient(builder.build()));
        drafts.author(assetRequest());
        var stored = json.readValue(saved.getContinuationRequestJson(), QuoteContinuationRequest.class);
        var line = saved.getLineItems().getFirst();
        line.setUnitPrice(new BigDecimal("105.13"));
        var step = com.opencrm.quote.ramp.RampScheduleViews.activeSteps(line).getFirst();
        assertThat(step.getUnitPrice()).isEqualByComparingTo("105.1260");
        assertThat(drafts.validate(saved, saved.getLineItems(), stored).periods().getFirst().unitPrice())
                .isEqualByComparingTo("105.1260");
        step.setUnitPrice(new BigDecimal("105.1261"));
        assertThatThrownBy(() -> drafts.validate(saved, saved.getLineItems(), stored))
                .isInstanceOfSatisfying(BusinessException.class, error ->
                        assertThat(error.getErrorCode()).isEqualTo("SUBSCRIPTION_CONTINUATION_INVALID"));
        server.verify();
    }

    private AssetRenewalDrafts draftsWith(RenewalResolveClient resolveClient) {
        return new AssetRenewalDrafts(assets, policies, schedules, repository, lines, numbers, mapper,
                attacher, json, jdbc, new CurrentActor("service:quote-service", false), resolveClient);
    }

    private static RestClient.Builder pricingRestClientBuilder() {
        return RestClient.builder()
                .baseUrl("http://pricing.test")
                .requestInterceptor((request, body, execution) -> {
                    request.getHeaders().setBearerAuth("quote-service-token");
                    return execution.execute(request, body);
                });
    }

    private static InstalledAssetView assetWithEnd(String id, String contractLine, String quantity,
                                                   String status, LocalDate endDate) {
        return new InstalledAssetView(id, "synthetic-customer", contractLine, 42L, "synthetic-product",
                new BigDecimal(quantity), LocalDate.of(2027, 1, 1), endDate, status);
    }

    private static SubscriptionScheduleView singleLineSchedule(LocalDate termEnd, BigDecimal exitNet) {
        SubscriptionScheduleView.Line source = SubscriptionScheduleView.Line.builder()
                .acceptedLineUuid("source-line")
                .productExternalId("synthetic-product")
                .productName("synthetic-product")
                .productType("SAAS_SEAT_NAMED")
                .lineItemType("SAAS_SEAT_NAMED")
                .billingFrequency("MONTHLY")
                .billingAnchorDate(LocalDate.of(2027, 1, 1))
                .provenance("ACCEPTED_PRICED")
                .periods(new ArrayList<>(List.of(SubscriptionScheduleView.Period.builder()
                        .sequence(1)
                        .startMonth(1)
                        .months(36)
                        .quantity(10)
                        .startDate(LocalDate.of(2027, 1, 1))
                        .endDate(termEnd)
                        .netUnitPrice(exitNet)
                        .netMonthly(exitNet.multiply(BigDecimal.TEN))
                        .periodAmount(exitNet.multiply(BigDecimal.valueOf(360)))
                        .build())))
                .build();
        return SubscriptionScheduleView.builder()
                .subscriptionNumber("SUB-R3")
                .customerId("synthetic-customer")
                .currencyCode("USD")
                .status("ACTIVE")
                .startDate(LocalDate.of(2027, 1, 1))
                .endDate(termEnd)
                .commercialRevision(7L)
                .lines(List.of(source))
                .build();
    }

    private static RenewalPolicyView decodedPolicy(String scopeKind, UUID scopeRef, String basis, String control)
            throws Exception {
        return new ObjectMapper().readValue("""
                {"id":"%s","scopeKind":"%s","scopeRef":"%s","policyVersion":1,"mode":"UPLIFT_PCT",
                 "basis":"%s","upliftPercentPoints":10,%s}
                """.formatted(POLICY, scopeKind, scopeRef, basis, control), RenewalPolicyView.class);
    }

    private QuoteContinuationRequest assetRequest() {
        return QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.RENEWAL)
                .renewalSourceMode(QuoteContinuationRequest.RenewalSourceMode.FROM_ACTIVE_ASSETS)
                .targetSubscriptionNumber("SUB-R3")
                .observedRevision(7L)
                .customerExternalId("synthetic-customer")
                .currency("USD")
                .renewalPolicyAccountId(ACCOUNT)
                .build();
    }

    private String assetId(QuoteLineItem line) {
        int start = line.getMetadata().indexOf("asset-");
        int end = line.getMetadata().indexOf('"', start);
        return line.getMetadata().substring(start, end);
    }

    private static RenewalPolicyView policy(String mode, String percent) {
        return new RenewalPolicyView(POLICY, "ACCOUNT", ACCOUNT, 1, mode, "CONTRACTED_NET",
                percent == null ? null : new BigDecimal(percent), null, null);
    }

    private static List<InstalledAssetView> installed() {
        return List.of(
                asset("asset-super", "source-line", "9", "SUPERSEDED"),
                asset("asset-term", "source-line-2", "8", "TERMINATED"),
                asset("asset-other", "other-contract", "3", "ACTIVE"),
                asset("asset-amended", "source-line-2", "4", "AMENDED"),
                asset("asset-active", "source-line", "7", "ACTIVE"));
    }

    private static InstalledAssetView asset(String id, String contractLine, String quantity, String status) {
        return new InstalledAssetView(id, "synthetic-customer", contractLine, 42L, "synthetic-product",
                new BigDecimal(quantity), LocalDate.of(2027, 1, 1), TERM_END, status);
    }

    private static SubscriptionScheduleView schedule() {
        return SubscriptionScheduleView.builder()
                .subscriptionNumber("SUB-R3")
                .customerId("synthetic-customer")
                .currencyCode("USD")
                .status("ACTIVE")
                .startDate(LocalDate.of(2027, 1, 1))
                .endDate(TERM_END)
                .commercialRevision(7L)
                .lines(List.of(line("source-line", "synthetic-product", 40, 5, 2000, 250),
                        line("source-line-2", "synthetic-product-2", 60, 10, 3000, 500)))
                .build();
    }

    private static SubscriptionScheduleView.Line line(String id, String product, int firstUnit, int unitStep,
                                                      int firstMonthly, int monthlyStep) {
        SubscriptionScheduleView.Line source = SubscriptionScheduleView.Line.builder()
                .acceptedLineUuid(id)
                .productExternalId(product)
                .productName(product)
                .productType("SAAS_SEAT_NAMED")
                .lineItemType("SAAS_SEAT_NAMED")
                .billingFrequency("MONTHLY")
                .billingAnchorDate(LocalDate.of(2027, 1, 1))
                .provenance("ACCEPTED_PRICED")
                .periods(new ArrayList<>())
                .build();
        for (int i = 0; i < 3; i++) {
            source.getPeriods().add(SubscriptionScheduleView.Period.builder()
                    .sequence(i + 1)
                    .startMonth(i * 12 + 1)
                    .months(12)
                    .quantity(50)
                    .startDate(LocalDate.of(2027 + i, 1, 1))
                    .endDate(LocalDate.of(2027 + i, 12, 31))
                    .netUnitPrice(BigDecimal.valueOf(firstUnit + (long) i * unitStep))
                    .netMonthly(BigDecimal.valueOf(firstMonthly + (long) i * monthlyStep))
                    .periodAmount(BigDecimal.valueOf((firstMonthly + (long) i * monthlyStep) * 12L))
                    .build());
        }
        return source;
    }
}
