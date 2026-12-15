package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.AssetReadClient;
import com.opencrm.quote.client.InstalledAssetView;
import com.opencrm.quote.client.RenewalPolicyClient;
import com.opencrm.quote.client.RenewalPolicyView;
import com.opencrm.quote.client.SubscriptionScheduleClient;
import com.opencrm.quote.client.SubscriptionScheduleView;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.ramp.RampEscalatorExpander;
import com.opencrm.quote.ramp.RampPricingProperties;
import com.opencrm.quote.ramp.RampScheduleAttacher;
import com.opencrm.quote.ramp.RampScheduleValidator;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-1033 (A2 Quote Half, T04..T06): proves 5-rung per-field precedence
 * (CLAUSE > LINE > AGREEMENT > ACCOUNT > RULES), field provenance sources, fail-closed
 * UNRESOLVED_RENEWAL_MODE / UNRESOLVED_UPLIFT, and distinct START_FROM_SCRATCH renewals (DRG-593 / DRG-1016).
 */
@Tag("unit")
@DisplayName("DRG-1033 A2: 5-rung per-field renewal precedence (T04..T06) and START_FROM_SCRATCH distinctness")
class RenewalFiveRungPrecedenceTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CLAUSE_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID LINE_ID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final UUID AGREEMENT_ID = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc");
    private static final UUID ACCOUNT_POLICY_ID = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd");
    private static final UUID RULES_ID = UUID.fromString("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee");
    private static final LocalDate TERM_END = LocalDate.of(2029, 12, 31);
    private static final LocalDate RENEWAL_START = TERM_END.plusDays(1);

    private SubscriptionScheduleClient schedules;
    private QuoteRepository quotes;
    private QuoteLineItemRepository lines;
    private JdbcTemplate jdbc;
    private AssetReadClient assets;
    private RenewalPolicyClient policies;
    private QuoteContinuationService continuations;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        schedules = mock(SubscriptionScheduleClient.class);
        quotes = mock(QuoteRepository.class);
        lines = mock(QuoteLineItemRepository.class);
        jdbc = mock(JdbcTemplate.class);
        assets = mock(AssetReadClient.class);
        policies = mock(RenewalPolicyClient.class);
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);
        RampPricingProperties properties = new RampPricingProperties();
        properties.setEnabled(true);
        QuoteNumberGenerator numbers = mock(QuoteNumberGenerator.class);
        when(numbers.generate()).thenReturn("Q-REN-1033");
        ObjectMapper json = new ObjectMapper().findAndRegisterModules();
        continuations = new QuoteContinuationService(
                schedules, quotes, lines, numbers, Mappers.getMapper(QuoteMapper.class),
                properties, new RampScheduleAttacher(properties, new RampScheduleValidator(), new RampEscalatorExpander()),
                json, jdbc, new CurrentActor("service:quote-service", false),
                mock(org.springframework.web.client.RestClient.class));
        continuations.setAssetRenewalClients(assets, policies);

        when(schedules.byNumber("SUB-1033")).thenReturn(schedule());
        when(quotes.save(any())).thenAnswer(inv -> {
            Quote q = inv.getArgument(0);
            q.setId(1033L);
            q.setUuid("uuid-1033");
            return q;
        });
        when(lines.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(assets.installedBase("cust-1033", TERM_END)).thenReturn(List.of(
                new InstalledAssetView("asset-1", "cust-1033", "src-line-1", 10L, "prod-1",
                        BigDecimal.valueOf(10), LocalDate.of(2027, 1, 1), TERM_END, "ACTIVE")));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("T04: 5-rung per-field precedence (CLAUSE > LINE > AGREEMENT > ACCOUNT > RULES) merges fields independently and records fieldSources")
    void t04FiveRungPerFieldPrecedenceAndFieldSources() {
        // CLAUSE specifies uplift=3 only; LINE specifies basis=CONTRACTED_NET only;
        // AGREEMENT specifies mode=UPLIFT_PCT and uplift=9; ACCOUNT specifies priceAsOf=EFFECTIVE_DATE;
        // RULES specifies mode=SAME and uplift=15.
        RenewalPolicyView clause = new RenewalPolicyView(
                CLAUSE_ID, "CLAUSE", null, 1, null, null, new BigDecimal("3"), null, null);
        RenewalPolicyView line = new RenewalPolicyView(
                LINE_ID, "LINE", null, 1, null, "CONTRACTED_NET", null, null, null);
        RenewalPolicyView agreement = new RenewalPolicyView(
                AGREEMENT_ID, "AGREEMENT", null, 2, "UPLIFT_PCT", "CURRENT_LIST", new BigDecimal("9"), null, null);
        RenewalPolicyView account = new RenewalPolicyView(
                ACCOUNT_POLICY_ID, "ACCOUNT", ACCOUNT, 1, "UPLIFT_PCT", "CONTRACTED_NET", new BigDecimal("12"),
                null, null, null, null, null, null, false, "EFFECTIVE_DATE");
        RenewalPolicyView rules = new RenewalPolicyView(
                RULES_ID, "RULES", null, 1, "SAME", "CONTRACTED_NET", new BigDecimal("15"), null, null);

        RenewalPolicyFiveRungResolver.ResolvedRenewalPolicy resolved =
                RenewalPolicyFiveRungResolver.resolve(List.of(rules, account, agreement, line, clause));

        // Per-field winners:
        assertThat(resolved.mode()).isEqualTo("UPLIFT_PCT");
        assertThat(resolved.sourceFor("mode").scopeKind()).isEqualTo("AGREEMENT");
        assertThat(resolved.sourceFor("mode").policyId()).isEqualTo(AGREEMENT_ID);

        assertThat(resolved.upliftPercentPoints()).isEqualByComparingTo("3");
        assertThat(resolved.sourceFor("upliftPercentPoints").scopeKind()).isEqualTo("CLAUSE");
        assertThat(resolved.sourceFor("upliftPercentPoints").policyId()).isEqualTo(CLAUSE_ID);

        assertThat(resolved.basis()).isEqualTo("CONTRACTED_NET");
        assertThat(resolved.sourceFor("basis").scopeKind()).isEqualTo("LINE");
        assertThat(resolved.sourceFor("basis").policyId()).isEqualTo(LINE_ID);

        assertThat(resolved.priceAsOf()).isEqualTo("EFFECTIVE_DATE");
        assertThat(resolved.sourceFor("priceAsOf").scopeKind()).isEqualTo("ACCOUNT");
        assertThat(resolved.sourceFor("notAboveList").scopeKind()).isEqualTo("ACCOUNT");

        // End-to-end AssetRenewalDrafts authoring uses 3% uplift from CLAUSE on $100 exit price -> $103.00
        // and records fieldSources in commercial_decision_audit inputs_json!
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START)))
                .thenReturn(List.of(rules, account, agreement, line, clause));

        QuoteDto draft = continuations.author(assetRenewalRequest());
        assertThat(draft.getLineItems()).singleElement()
                .satisfies(item -> assertThat(item.getUnitPrice()).isEqualByComparingTo("103.00"));

        ArgumentCaptor<String> inputsCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(anyString(), eq(1033L), eq("Q-REN-1033"), eq(AssetRenewalDrafts.DECISION_KIND),
                eq("service:quote-service"), eq("MULTIPLE"), eq("RENEWAL"), eq(AssetRenewalDrafts.SOURCE_MODE),
                eq("SUB-1033"), isNull(), inputsCaptor.capture(), anyString());
        assertThat(inputsCaptor.getValue())
                .contains("\"fieldSources\"")
                .contains("\"scopeKind\":\"CLAUSE\"")
                .contains("\"scopeKind\":\"LINE\"")
                .contains("\"scopeKind\":\"AGREEMENT\"")
                .contains("\"scopeKind\":\"ACCOUNT\"");
    }

    @Test
    @DisplayName("T04b: RULES-only rungs cannot supply mode and fail closed with 422 UNRESOLVED_RENEWAL_MODE")
    void t04bRulesOnlyFailsClosedWithUnresolvedRenewalMode() {
        RenewalPolicyView rulesV1 = new RenewalPolicyView(
                RULES_ID, "RULES", null, 1, "UPLIFT_PCT", "CONTRACTED_NET", new BigDecimal("5"), null, null);
        RenewalPolicyView rulesV2 = new RenewalPolicyView(
                UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff"),
                "RULES", null, 2, "UPLIFT_PCT", "CONTRACTED_NET", new BigDecimal("7"), null, null);
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START)))
                .thenReturn(List.of(rulesV1, rulesV2));

        assertThatThrownBy(() -> continuations.author(assetRenewalRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_RENEWAL_MODE");
                });
        verifyNoInteractions(quotes, lines, jdbc);
    }

    @Test
    @DisplayName("T04c: RULES supplies upliftPercentPoints when a higher rung supplies valid mode, and higher policyVersion wins within RULES")
    void t04cRulesUpliftAndVersionTieBreakOnValidMode() {
        RenewalPolicyView agreement = new RenewalPolicyView(
                AGREEMENT_ID, "AGREEMENT", null, 1, "UPLIFT_PCT", "CONTRACTED_NET", null, null, null);
        RenewalPolicyView rulesV1 = new RenewalPolicyView(
                RULES_ID, "RULES", null, 1, null, null, new BigDecimal("5"), null, null);
        RenewalPolicyView rulesV2 = new RenewalPolicyView(
                UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff"),
                "RULES", null, 2, null, null, new BigDecimal("7"), null, null);
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START)))
                .thenReturn(List.of(agreement, rulesV1, rulesV2));

        QuoteDto draft = continuations.author(assetRenewalRequest());
        assertThat(draft.getLineItems()).singleElement()
                .satisfies(item -> assertThat(item.getUnitPrice()).isEqualByComparingTo("107.00"));
    }

    @Test
    @DisplayName("T05: missing mode fails closed with 422 UNRESOLVED_RENEWAL_MODE and UPLIFT_PCT missing uplift fails closed with 422 UNRESOLVED_UPLIFT")
    void t05MissingModeOrMissingUpliftFailsClosedWithoutSilentFallback() {
        // 1. Empty rungs -> 422 UNRESOLVED_RENEWAL_MODE
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START))).thenReturn(List.of());
        assertThatThrownBy(() -> continuations.preview(assetRenewalRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_RENEWAL_MODE");
                });

        // 2. Rungs with uplift only, no mode anywhere -> 422 UNRESOLVED_RENEWAL_MODE
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START))).thenReturn(List.of(
                new RenewalPolicyView(CLAUSE_ID, "CLAUSE", null, 1, null, "CONTRACTED_NET", new BigDecimal("4"), null, null)));
        assertThatThrownBy(() -> continuations.author(assetRenewalRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_RENEWAL_MODE");
                });

        // 3. Mode = UPLIFT_PCT resolved from AGREEMENT, upliftPercentPoints null across all 5 rungs -> 422 UNRESOLVED_UPLIFT
        when(policies.fetchRungs(eq(ACCOUNT), isNull(), isNull(), eq(RENEWAL_START))).thenReturn(List.of(
                new RenewalPolicyView(AGREEMENT_ID, "AGREEMENT", null, 1, "UPLIFT_PCT", "CONTRACTED_NET", null, null, null),
                new RenewalPolicyView(RULES_ID, "RULES", null, 1, "SAME", "CONTRACTED_NET", null, null, null)));
        assertThatThrownBy(() -> continuations.author(assetRenewalRequest()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("UNRESOLVED_UPLIFT");
                });
        verifyNoInteractions(quotes, lines, jdbc);
    }

    @Test
    @DisplayName("T06: START_FROM_SCRATCH renewal stays cleanly distinct from 5-rung asset renewal and refuses combining both modes")
    void t06StartFromScratchStaysDistinctFromAssetRenewal() {
        Jwt jwt = new Jwt(
                "tok",
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Map.of("alg", "RS256"),
                Map.of("oid", "rep-1033", "tid", "tenant-1033", "sub", "rep-1033"));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));

        // 1. Clean START_FROM_SCRATCH renewal -> empty RENEWAL draft, zero AssetReadClient/RenewalPolicyClient calls
        QuoteContinuationRequest scratch = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.RENEWAL)
                .renewalCreationMode(RenewalCreationMode.START_FROM_SCRATCH)
                .targetSubscriptionNumber("SUB-1033")
                .observedRevision(3L)
                .customerExternalId("cust-1033")
                .currency("USD")
                .build();
        QuoteDto draft = continuations.author(scratch);
        assertThat(draft.getDealType()).isEqualTo(DealType.RENEWAL);
        assertThat(draft.getLineItems()).isEmpty();
        verifyNoInteractions(assets, policies);

        // 2. Combining START_FROM_SCRATCH + FROM_ACTIVE_ASSETS is refused fail-closed (422)
        QuoteContinuationRequest conflicting = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.RENEWAL)
                .renewalCreationMode(RenewalCreationMode.START_FROM_SCRATCH)
                .renewalSourceMode(QuoteContinuationRequest.RenewalSourceMode.FROM_ACTIVE_ASSETS)
                .targetSubscriptionNumber("SUB-1033")
                .observedRevision(3L)
                .customerExternalId("cust-1033")
                .currency("USD")
                .renewalPolicyAccountId(ACCOUNT)
                .build();
        assertThatThrownBy(() -> continuations.author(conflicting))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo("START_FROM_SCRATCH_CONFLICTS_WITH_ASSET_RENEWAL");
                });
        verifyNoInteractions(assets, policies);
    }

    private static QuoteContinuationRequest assetRenewalRequest() {
        return QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.RENEWAL)
                .renewalSourceMode(QuoteContinuationRequest.RenewalSourceMode.FROM_ACTIVE_ASSETS)
                .targetSubscriptionNumber("SUB-1033")
                .observedRevision(3L)
                .customerExternalId("cust-1033")
                .currency("USD")
                .renewalPolicyAccountId(ACCOUNT)
                .build();
    }

    private static SubscriptionScheduleView schedule() {
        SubscriptionScheduleView.Line source = SubscriptionScheduleView.Line.builder()
                .acceptedLineUuid("src-line-1")
                .productExternalId("prod-1")
                .productName("Core Plan")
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
                        .endDate(TERM_END)
                        .netUnitPrice(new BigDecimal("100.00"))
                        .netMonthly(new BigDecimal("1000.00"))
                        .periodAmount(new BigDecimal("36000.00"))
                        .build())))
                .build();
        return SubscriptionScheduleView.builder()
                .subscriptionNumber("SUB-1033")
                .customerId("cust-1033")
                .currencyCode("USD")
                .status("ACTIVE")
                .startDate(LocalDate.of(2027, 1, 1))
                .endDate(TERM_END)
                .commercialRevision(3L)
                .lines(List.of(source))
                .build();
    }
}
