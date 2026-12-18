package com.opencrm.pricing.ramp.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.conversion.ConversionPricingController;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionBasis;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionCreditType;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionPricingRequest;
import com.opencrm.pricing.conversion.ConversionPricingDtos.CreditEntryInput;
import com.opencrm.pricing.conversion.ConversionPricingDtos.CreditTransferInput;
import com.opencrm.pricing.conversion.ConversionPricingDtos.QuantityRoundingMode;
import com.opencrm.pricing.conversion.ConversionPricingService;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRegion;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.AcvVersion;
import com.opencrm.pricing.execution.AcvVersionProperties;
import com.opencrm.pricing.execution.MetricsCalculator;
import com.opencrm.pricing.execution.PricingAuditLog;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.execution.PricingContextValidator;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.execution.trace.CalculationTrace;
import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.managed.PolicyCompiler;
import com.opencrm.pricing.managed.PolicyDefinition;
import com.opencrm.pricing.managed.PolicyRegistry;
import com.opencrm.pricing.managed.PolicyRevision;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Production-path regression tests for W65.1 rework (DRG-573 / DRG-1026):
 * verifies {@link PricingExecutionService} and {@link ConversionPricingController} enforce the shared
 * {@link MigrationCreditConsumptionLedger} across real hybrid and immediate conversion flows:
 * <ul>
 *   <li>Ordinary {@code execute()}, {@code simulate()}, {@code simulateBulk()}, and {@code comparePolicy()}
 *       perform live read-only checks without burning credits during draft repricing or previews.</li>
 *   <li>Only explicit authorized {@code executeAndSettleMigrationCredits()} (Admin) and
 *       {@code ConversionPricingController.consume()} (Admin) atomically consume credits once with real
 *       distinct contract evidence (never fabricating contract IDs from customer/quote IDs).</li>
 *   <li>Historical {@code replay()} remains deterministic after credits are consumed.</li>
 *   <li>Absent ledger, missing/blank tenant, forbidden generic actor, duplicate {@code creditRef}, and
 *       omitted {@code creditRef} ({@code pairId} fallback bypass) all fail closed.</li>
 * </ul>
 */
@Tag("unit")
@DisplayName("W65.1 Production-Path Hybrid Migration Credit Ledger Regression Tests")
class HybridMigrationLedgerExecutionRegressionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";
    private static final String ACTOR_A = "oid-user-alpha";
    private static final String ACTOR_B = "oid-user-beta";

    private InMemoryMigrationCreditConsumptionLedger ledger;
    private ConversionPricingService conversionService;
    private PricingExecutionService service;
    private PricingAuditLogRepository audit;
    private List<PricingProduct> authoritative;

    @BeforeEach
    void setUp() throws Exception {
        SecurityContextHolder.clearContext();
        ledger = new InMemoryMigrationCreditConsumptionLedger();
        conversionService = new ConversionPricingService(new CurrencyRounding(RoundingMode.HALF_UP), ledger);
        authoritative = new ArrayList<>(Arrays.asList(MAPPER.readValue(
                getClass().getResourceAsStream("/fixtures/pricing/ramp/migration/authoritative-products.json"),
                PricingProduct[].class)));
        service = buildService(ledger);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Ordinary execute() repricing keeps live checks without burning credits; explicit Admin settlement claims once with tenant isolation")
    void ordinaryExecuteDoesNotBurnCreditWhileExplicitAuthorizedSettlementClaimsOnce() throws Exception {
        // 1. Ordinary execute() repricing (CPQ.User) can run multiple times without burning the credit
        setJwt(TENANT_A, ACTOR_A, "CPQ.User");
        PricingContext reprice1 = hybridContext("CRED-REPRICE-001", "CONTRACT-ONPREM-1", "CONTRACT-SAAS-1");
        PricingContext reprice2 = hybridContext("CRED-REPRICE-001", "CONTRACT-ONPREM-1", "CONTRACT-SAAS-1");
        PricingResult r1 = service.execute(reprice1);
        PricingResult r2 = service.execute(reprice2);
        assertThat(r1.getLineResults().getFirst().getPricedPeriods().getFirst().getMigrationCredit())
                .isEqualByComparingTo("3000.00");
        assertThat(r2.getFinancialMetrics().getTcv()).isEqualByComparingTo(r1.getFinancialMetrics().getTcv());
        assertThat(ledger.size()).isZero();
        verify(audit, times(2)).save(any());

        // 2. Non-Admin (CPQ.User) attempting explicit settlement fails closed 403 MIGRATION_CREDIT_SETTLEMENT_FORBIDDEN
        assertThatThrownBy(() -> service.executeAndSettleMigrationCredits(
                hybridContext("CRED-REPRICE-001", "CONTRACT-ONPREM-1", "CONTRACT-SAAS-1")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_SETTLEMENT_FORBIDDEN);
                });
        assertThat(ledger.size()).isZero();

        // 3. Explicit Admin settlement atomically claims CRED-REPRICE-001 once via PHASED_MIGRATION
        setJwt(TENANT_A, ACTOR_A, "Admin");
        PricingResult settled = service.executeAndSettleMigrationCredits(
                hybridContext("CRED-REPRICE-001", "CONTRACT-ONPREM-1", "CONTRACT-SAAS-1"));
        assertThat(settled.getLineResults().getFirst().getPricedPeriods().getFirst().getMigrationCredit())
                .isEqualByComparingTo("3000.00");
        assertThat(ledger.size()).isEqualTo(1);
        assertThat(ledger.findConsumption(TENANT_A, "CRED-REPRICE-001"))
                .isPresent()
                .get()
                .satisfies(rec -> {
                    assertThat(rec.consumptionChannel()).isEqualTo(MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION);
                    assertThat(rec.consumedBy()).isEqualTo(ACTOR_A);
                    assertThat(rec.sourceContractId()).isEqualTo("CONTRACT-ONPREM-1");
                    assertThat(rec.targetContractId()).isEqualTo("CONTRACT-SAAS-1");
                    assertThat(rec.consumedAmount()).isEqualByComparingTo("3000.00");
                });

        // 4. Subsequent execute(), simulate(), executeAndSettleMigrationCredits(), and conversion consume in TENANT_A all fail 409
        setJwt(TENANT_A, ACTOR_A, "CPQ.User");
        assertThatThrownBy(() -> service.execute(hybridContext("CRED-REPRICE-001", "CONTRACT-ONPREM-1", "CONTRACT-SAAS-1")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                });
        assertThatThrownBy(() -> service.simulate(hybridContext("CRED-REPRICE-001", "CONTRACT-ONPREM-1", "CONTRACT-SAAS-1")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                });
        setJwt(TENANT_A, ACTOR_A, "Admin");
        assertThatThrownBy(() -> service.executeAndSettleMigrationCredits(
                hybridContext("CRED-REPRICE-001", "CONTRACT-ONPREM-1", "CONTRACT-SAAS-1")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                });
        assertThatThrownBy(() -> conversionService.consumeCredits(TENANT_A, ACTOR_A, conversionRequest("CRED-REPRICE-001")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                });

        // 5. Tenant isolation: TENANT_B remains unaffected and can settle independently
        setJwt(TENANT_B, ACTOR_B, "Admin");
        service.executeAndSettleMigrationCredits(
                hybridContext("CRED-REPRICE-001", "CONTRACT-B-OLD", "CONTRACT-B-NEW"));
        assertThat(ledger.size()).isEqualTo(2);
    }

    @Test
    @DisplayName("Real ConversionPricingController.consume() blocks subsequent live hybrid execute() & settlement in same tenant while isolating other tenants")
    void convertedCreditBlockedInLiveHybridExecutionWithTenantIsolation() throws Exception {
        ConversionPricingController controller = new ConversionPricingController(conversionService);
        setJwt(TENANT_A, ACTOR_A, "Admin");

        // 1. Real controller consumes CRED-TRADEIN-3500 in TENANT_A
        var consumed = controller.consume(conversionRequest("CRED-TRADEIN-3500"));
        assertThat(consumed.isSuccess()).isTrue();
        assertThat(ledger.isConsumed(TENANT_A, "CRED-TRADEIN-3500")).isTrue();
        assertThat(ledger.size()).isEqualTo(1);

        // 2. Real hybrid execute() and executeAndSettleMigrationCredits() in TENANT_A fail closed 409
        setJwt(TENANT_A, ACTOR_A, "CPQ.User");
        assertThatThrownBy(() -> service.execute(hybridContext("CRED-TRADEIN-3500", "CONTRACT-ONPREM-1", "CONTRACT-SAAS-1")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                });
        setJwt(TENANT_A, ACTOR_A, "Admin");
        assertThatThrownBy(() -> service.executeAndSettleMigrationCredits(
                hybridContext("CRED-TRADEIN-3500", "CONTRACT-ONPREM-1", "CONTRACT-SAAS-1")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                });
        verify(audit, never()).save(any());

        // 3. Tenant isolation: TENANT_B succeeds and claims under TENANT_B
        setJwt(TENANT_B, ACTOR_B, "Admin");
        PricingResult tenantB = service.executeAndSettleMigrationCredits(
                hybridContext("CRED-TRADEIN-3500", "CONTRACT-ONPREM-1", "CONTRACT-SAAS-1"));
        assertThat(tenantB.getLineResults().getFirst().getPricedPeriods().getFirst().getMigrationCredit())
                .isEqualByComparingTo("3000.00");
        assertThat(ledger.size()).isEqualTo(2);
    }

    @Test
    @DisplayName("Persistent settlement fails closed without real distinct sourceContractId/targetContractId evidence (never fabricates from customer/quote IDs)")
    void settlementRequiresRealDistinctContractEvidence() throws Exception {
        setJwt(TENANT_A, ACTOR_A, "Admin");

        // Missing both sourceContractId and targetContractId (even though customerExternalId & quoteExternalId are present!)
        PricingContext missingContracts = hybridContext("CRED-NO-CONTRACTS", null, null);
        assertThat(missingContracts.getCustomerExternalId()).isNotBlank();
        assertThat(missingContracts.getQuoteExternalId()).isNotBlank();
        assertThatThrownBy(() -> service.executeAndSettleMigrationCredits(missingContracts))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_INVALID_CREDIT_CLAIM);
                });

        // Missing targetContractId only
        PricingContext missingTarget = hybridContext("CRED-NO-TARGET", "CONTRACT-ONPREM-1", null);
        assertThatThrownBy(() -> service.executeAndSettleMigrationCredits(missingTarget))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_INVALID_CREDIT_CLAIM);
                });

        // Identical sourceContractId and targetContractId
        PricingContext sameContract = hybridContext("CRED-SAME-CTR", "CONTRACT-1", "CONTRACT-1");
        assertThatThrownBy(() -> service.executeAndSettleMigrationCredits(sameContract))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_INVALID_CREDIT_CLAIM);
                });

        assertThat(ledger.size()).isZero();
        verify(audit, never()).save(any());
    }

    @Test
    @DisplayName("Simulations, bulk simulations, and policy previews never consume credits, yet reject already-consumed credits")
    void simulationsAndPolicyPreviewsNeverConsumeCreditsButRejectSpentCredits() throws Exception {
        setJwt(TENANT_A, ACTOR_A, "CPQ.User");
        PricingContext ctx = hybridContext("CRED-SIM-001", "CONTRACT-SRC-1", "CONTRACT-TGT-1");

        // 1. simulate() and simulateBulk() do NOT consume
        PricingResult sim1 = service.simulate(ctx);
        assertThat(sim1.getLineResults().getFirst().getPricedPeriods().getFirst().getMigrationCredit())
                .isEqualByComparingTo("3000.00");
        var bulk = service.simulateBulk(List.of(ctx, ctx));
        assertThat(bulk.getSuccessfulRequests()).isEqualTo(2);
        assertThat(ledger.size()).isZero();

        // 2. Policy preview comparePolicy() does NOT consume (exercises run.candidate != null preview branch)
        PolicyRegistry registry = mock(PolicyRegistry.class);
        when(registry.resolve(any(), any(), any(), any())).thenReturn(Optional.empty());
        service.setManagedPolicy(registry, mock(PolicyCompiler.class));
        PolicyRevision candidate = new PolicyRevision(
                1L, 1, "DRAFT",
                new PolicyDefinition("preview-policy-key", "preview-policy", null, null, null, null, null, List.of()),
                "sha256-test", ACTOR_A, null, List.of());
        Method compareMethod = PricingExecutionService.class.getDeclaredMethod(
                "comparePolicy", PricingContext.class, PolicyRevision.class);
        compareMethod.setAccessible(true);
        assertThat(compareMethod.invoke(service, ctx, candidate)).isNotNull();
        assertThat(ledger.size()).isZero();

        // 3. Explicit Admin settlement claims CRED-SIM-001
        setJwt(TENANT_A, ACTOR_A, "Admin");
        service.executeAndSettleMigrationCredits(ctx);
        assertThat(ledger.isConsumed(TENANT_A, "CRED-SIM-001")).isTrue();
        assertThat(ledger.size()).isEqualTo(1);

        // 4. Post-settlement simulate() in TENANT_A fails closed 409 without writing; TENANT_B succeeds without writing
        setJwt(TENANT_A, ACTOR_A, "CPQ.User");
        assertThatThrownBy(() -> service.simulate(ctx))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                });
        setJwt(TENANT_B, ACTOR_B, "CPQ.User");
        PricingResult tenantBSim = service.simulate(ctx);
        assertThat(tenantBSim.getLineResults().getFirst().getPricedPeriods().getFirst().getMigrationCredit())
                .isEqualByComparingTo("3000.00");
        assertThat(ledger.isConsumed(TENANT_B, "CRED-SIM-001")).isFalse();
        assertThat(ledger.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("Historical replay remains deterministic after credit settlement without writing to or failing on the ledger")
    void historicalReplayRemainsDeterministicAfterCreditSettlement() throws Exception {
        setJwt(TENANT_A, ACTOR_A, "Admin");
        PricingContext ctx = hybridContext("CRED-REPLAY-001", "CONTRACT-SRC-R", "CONTRACT-TGT-R");

        PricingResult live = service.executeAndSettleMigrationCredits(ctx);
        assertThat(ledger.isConsumed(TENANT_A, "CRED-REPLAY-001")).isTrue();
        assertThat(ledger.size()).isEqualTo(1);

        ArgumentCaptor<PricingAuditLog> auditCaptor = ArgumentCaptor.forClass(PricingAuditLog.class);
        verify(audit, times(1)).save(auditCaptor.capture());
        CalculationTrace trace = new CalculationTraceCodec(MAPPER, CalculationTraceCodec.DEFAULT_MAX_COMPRESSED_BYTES)
                .decode(auditCaptor.getValue().getCalculationTrace());

        // Replay twice with cleared SecurityContext AFTER credit is already consumed in ledger
        SecurityContextHolder.clearContext();
        PricingExecutionService.ReplayedCalculation replayed1 = service.replay(trace);
        PricingExecutionService.ReplayedCalculation replayed2 = service.replay(trace);
        assertThat(replayed1.result()).usingRecursiveComparison()
                .ignoringFields("executionTimeMs")
                .isEqualTo(replayed2.result());
        assertThat(replayed1.result().getFinancialMetrics().getTcv())
                .isEqualByComparingTo(live.getFinancialMetrics().getTcv());
        assertThat(replayed1.result().getLineResults().getFirst().getPricedPeriods().getFirst().getMigrationCredit())
                .isEqualByComparingTo("3000.00");
        assertThat(ledger.size()).isEqualTo(1);
        verify(audit, times(1)).save(any());
    }

    @Test
    @DisplayName("Absent ledger fails closed on execute(), simulate(), and settlement for positive hybrid credits while non-hybrid live paths still succeed")
    void absentLedgerFailsClosedForHybridCreditsButDoesNotBreakNonHybridLivePaths() throws Exception {
        PricingExecutionService unwiredService = buildService(null);
        setJwt(TENANT_A, ACTOR_A, "Admin");
        PricingContext hybrid = hybridContext("CRED-ABSENT-LEDGER", "CONTRACT-SRC", "CONTRACT-TGT");

        assertThatThrownBy(() -> unwiredService.execute(hybrid))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_LEDGER_UNAVAILABLE);
                });
        assertThatThrownBy(() -> unwiredService.executeAndSettleMigrationCredits(hybrid))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_LEDGER_UNAVAILABLE);
                });
        assertThatThrownBy(() -> unwiredService.simulate(hybrid))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_LEDGER_UNAVAILABLE);
                });
        verify(audit, never()).save(any());

        // Existing non-hybrid live path works with no ledger & no JWT
        SecurityContextHolder.clearContext();
        PricingContext ordinary = hybridContext("CRED-UNUSED", "CONTRACT-SRC", "CONTRACT-TGT");
        for (PricingLineRequest line : ordinary.getLineItems()) {
            line.setMetadata(Map.of());
        }
        PricingResult ordinaryResult = unwiredService.execute(ordinary);
        assertThat(ordinaryResult.getFinancialMetrics().getTcv()).isEqualByComparingTo("46800");
        verify(audit, times(1)).save(any());
    }

    @Test
    @DisplayName("Blank tid on preview, missing/blank tid, and forbidden generic SYSTEM actor fail closed 403")
    void missingOrBlankTenantAndGenericSystemActorFailClosed() throws Exception {
        PricingContext hybrid = hybridContext("CRED-ID-CHECK", "CONTRACT-SRC", "CONTRACT-TGT");

        // 1. No SecurityContext at all
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> service.execute(hybrid))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_IDENTITY_REQUIRED);
                });
        assertThatThrownBy(() -> service.simulate(hybrid))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_IDENTITY_REQUIRED);
                });

        // 2. Blank tid on simulate() and comparePolicy() preview
        setJwt("   ", ACTOR_A, "CPQ.User");
        assertThatThrownBy(() -> service.simulate(hybrid))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_IDENTITY_REQUIRED);
                });
        PolicyRegistry registry = mock(PolicyRegistry.class);
        when(registry.resolve(any(), any(), any(), any())).thenReturn(Optional.empty());
        service.setManagedPolicy(registry, mock(PolicyCompiler.class));
        PolicyRevision candidate = new PolicyRevision(
                1L, 1, "DRAFT",
                new PolicyDefinition("preview-policy-key", "preview-policy", null, null, null, null, null, List.of()),
                "sha256-test", ACTOR_A, null, List.of());
        Method compareMethod = PricingExecutionService.class.getDeclaredMethod(
                "comparePolicy", PricingContext.class, PolicyRevision.class);
        compareMethod.setAccessible(true);
        assertThatThrownBy(() -> compareMethod.invoke(service, hybrid, candidate))
                .hasCauseInstanceOf(BusinessException.class)
                .cause()
                .satisfies(cause -> {
                    BusinessException ex = (BusinessException) cause;
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_IDENTITY_REQUIRED);
                });

        // 3. Generic SYSTEM actor fails closed 403 on both hybrid settlement and ConversionPricingController.consume()
        setJwt(TENANT_A, MigrationCreditConsumptionLedger.FORBIDDEN_GENERIC_ACTOR, "Admin");
        assertThatThrownBy(() -> service.executeAndSettleMigrationCredits(hybrid))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_IDENTITY_REQUIRED);
                });
        ConversionPricingController controller = new ConversionPricingController(conversionService);
        assertThatThrownBy(() -> controller.consume(conversionRequest("CRED-ID-CHECK")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_IDENTITY_REQUIRED);
                });

        assertThat(ledger.size()).isZero();
        verify(audit, never()).save(any());
    }

    @Test
    @DisplayName("Omitting creditRef cannot bypass the ledger via pairId fallback on execute(), simulate(), or settlement")
    void pairIdFallbackBypassIsClosed() throws Exception {
        setJwt(TENANT_A, ACTOR_A, "Admin");
        PricingContext missingCreditRef = MAPPER.readValue(
                getClass().getResourceAsStream("/fixtures/pricing/ramp/migration/request.json"),
                PricingContext.class);

        assertThatThrownBy(() -> service.execute(missingCreditRef))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_REF_REQUIRED);
                });
        assertThatThrownBy(() -> service.simulate(missingCreditRef))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_REF_REQUIRED);
                });
        assertThatThrownBy(() -> service.executeAndSettleMigrationCredits(missingCreditRef))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_REF_REQUIRED);
                });
        assertThat(ledger.size()).isZero();
        verify(audit, never()).save(any());
    }

    @Test
    @DisplayName("Duplicate creditRef across two pairs in the same quote fails closed before claiming or auditing")
    void duplicateCreditRefWithinSameQuoteRejectedInSimulateAndSettlement() throws Exception {
        setJwt(TENANT_A, ACTOR_A, "Admin");
        PricingContext single = hybridContext("CRED-DUP-PAIR", "CONTRACT-SRC", "CONTRACT-TGT");
        PricingLineRequest secondDecline = MAPPER.readValue(
                MAPPER.writeValueAsString(single.getLineItems().getFirst()), PricingLineRequest.class);
        PricingLineRequest secondRise = MAPPER.readValue(
                MAPPER.writeValueAsString(single.getLineItems().get(1)), PricingLineRequest.class);
        secondDecline.setProductExternalId("R4-SYNTHETIC-ONPREM-SUPPORT-002");
        secondRise.setProductExternalId("R4-SYNTHETIC-HYBRID-RISING-002");
        @SuppressWarnings("unchecked")
        Map<String, Object> secondDeclMeta = (Map<String, Object>) secondDecline.getMetadata().get("hybridMigration");
        @SuppressWarnings("unchecked")
        Map<String, Object> secondRiseMeta = (Map<String, Object>) secondRise.getMetadata().get("hybridMigration");
        secondDeclMeta.put("pairId", "R4-SYNTHETIC-PAIR-002");
        secondRiseMeta.put("pairId", "R4-SYNTHETIC-PAIR-002");
        single.setLineItems(List.of(single.getLineItems().getFirst(), single.getLineItems().get(1), secondDecline, secondRise));

        for (int index = 0; index < 2; index++) {
            PricingProduct clone = MAPPER.readValue(
                    MAPPER.writeValueAsString(authoritative.get(index)), PricingProduct.class);
            clone.setExternalId(single.getLineItems().get(index + 2).getProductExternalId());
            authoritative.add(clone);
        }

        assertThatThrownBy(() -> service.simulate(single))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                });
        assertThatThrownBy(() -> service.executeAndSettleMigrationCredits(single))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                });
        assertThat(ledger.size()).isZero();
        verify(audit, never()).save(any());
    }

    @Test
    @DisplayName("Concurrent authorized settlements on the same (tenantId, creditRef) admit exactly one winner and reject the loser with 409")
    void concurrentAuthorizedHybridSettlementClaimsAtomicallyExactlyOnce() throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<String> task = () -> {
                setJwt(TENANT_A, ACTOR_A, "Admin");
                try {
                    PricingContext ctx = hybridContext("CRED-RACE-001", "CONTRACT-SRC", "CONTRACT-TGT");
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    service.executeAndSettleMigrationCredits(ctx);
                    return "OK";
                } catch (BusinessException ex) {
                    return ex.getErrorCode();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            };
            Future<String> f1 = pool.submit(task);
            Future<String> f2 = pool.submit(task);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<String> outcomes = List.of(f1.get(10, TimeUnit.SECONDS), f2.get(10, TimeUnit.SECONDS));
            assertThat(outcomes).containsExactlyInAnyOrder(
                    "OK", MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
            assertThat(ledger.size()).isEqualTo(1);
            verify(audit, times(1)).save(any());
        } finally {
            pool.shutdownNow();
        }
    }

    private PricingExecutionService buildService(MigrationCreditConsumptionLedger creditLedger) {
        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse(anyString())).thenReturn(Optional.of(Customer.builder()
                .externalId("R4-SYNTHETIC-CUSTOMER-001").region(CustomerRegion.NA).name("Synthetic customer").build()));
        PricingProductRepository products = mock(PricingProductRepository.class);
        when(products.findByExternalIdInAndDeletedFalse(anyCollection())).thenAnswer(_ -> authoritative);
        PriceBookResolutionClient pricebook = mock(PriceBookResolutionClient.class);
        when(pricebook.resolveBatch(anyString(), anyList())).thenAnswer(_ -> {
            Map<String, ProductEntryResolveDto> entries = new HashMap<>();
            for (PricingProduct product : authoritative) {
                entries.put(product.getExternalId(), ProductEntryResolveDto.builder()
                        .entryMatched(true).listPrice(product.getListPrice()).currency(product.getCurrency()).build());
            }
            return ResolveBatchResponse.builder().entries(entries).priceBookCurrency("USD").build();
        });
        RuleSetRepository rulesets = mock(RuleSetRepository.class);
        when(rulesets.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(any(), any())).thenReturn(List.of());
        audit = mock(PricingAuditLogRepository.class);
        when(audit.save(any())).thenAnswer(call -> call.getArgument(0));
        AcvVersionProperties acv = new AcvVersionProperties();
        acv.setAcvVersion(AcvVersion.TERM_YEARS);
        PricingExecutionService exec = new PricingExecutionService(
                customers, products, rulesets, mock(RuleRepository.class), pricebook,
                audit, new PricingContextValidator(), new MetricsCalculator(acv), MAPPER,
                new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));
        exec.setRampEnabled(true);
        if (creditLedger != null) {
            exec.setMigrationCreditConsumptionLedger(creditLedger);
        }
        return exec;
    }

    private PricingContext hybridContext(String creditRef, String sourceContractId, String targetContractId) throws Exception {
        PricingContext ctx = MAPPER.readValue(
                getClass().getResourceAsStream("/fixtures/pricing/ramp/migration/request.json"),
                PricingContext.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> declMeta = new LinkedHashMap<>(
                (Map<String, Object>) ctx.getLineItems().getFirst().getMetadata().get("hybridMigration"));
        if (creditRef != null) {
            declMeta.put("creditRef", creditRef);
        }
        if (sourceContractId != null) {
            declMeta.put("sourceContractId", sourceContractId);
        }
        if (targetContractId != null) {
            declMeta.put("targetContractId", targetContractId);
        }
        Map<String, Object> lineMeta = new LinkedHashMap<>(ctx.getLineItems().getFirst().getMetadata());
        lineMeta.put("hybridMigration", declMeta);
        ctx.getLineItems().getFirst().setMetadata(lineMeta);
        return ctx;
    }

    private static ConversionPricingRequest conversionRequest(String creditRef) {
        return new ConversionPricingRequest(
                "USD",
                LocalDate.of(2026, 12, 15),
                ConversionBasis.SPEND_PARITY,
                new BigDecimal("100"),
                new BigDecimal("1.6"),
                QuantityRoundingMode.HALF_UP,
                1,
                new BigDecimal("20000.00"),
                new BigDecimal("2.5"),
                null,
                null,
                List.of(new CreditEntryInput(
                        ConversionCreditType.TRADE_IN_PCT_OF_BOOK,
                        "Perpetual Trade-In",
                        null,
                        new BigDecimal("10000.00"),
                        new BigDecimal("40"),
                        new BigDecimal("3500.00"),
                        creditRef)),
                true,
                new CreditTransferInput("CONTRACT-ONPREM-1", "CONTRACT-SAAS-1", LocalDate.of(2027, 6, 30)));
    }

    private static void setJwt(String tenantId, String oid, String role) {
        Jwt jwt = Jwt.withTokenValue("tok-" + tenantId + "-" + oid + "-" + role)
                .header("alg", "none")
                .subject(oid)
                .claim("oid", oid)
                .claim("tid", tenantId)
                .claim("scp", "api.access")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(EntraRoleAuthorities.authorityFor(role)))));
    }
}
