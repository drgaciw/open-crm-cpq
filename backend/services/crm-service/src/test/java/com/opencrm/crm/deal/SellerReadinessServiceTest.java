package com.opencrm.crm.deal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.buyingrole.BuyingRole;
import com.opencrm.crm.buyingrole.DealBuyingRole;
import com.opencrm.crm.buyingrole.DealBuyingRoleRepository;
import com.opencrm.crm.contact.Contact;
import com.opencrm.crm.deal.SellerReadinessDtos.SellerReadinessResponse;
import com.opencrm.crm.deal.WinLossForecastDtos.PipelineForecastResponse;
import com.opencrm.crm.lead.Lead;
import com.opencrm.crm.lead.LeadRepository;
import com.opencrm.crm.organization.Organization;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("DRG-503 (A5.1 / A5.2): SellerReadinessService strictly separate from forecast probability")
class SellerReadinessServiceTest {

    private static final String TENANT = "tenant-readiness-1";
    private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");

    @Mock
    private DealRepository dealRepository;
    @Mock
    private LeadRepository leadRepository;
    @Mock
    private DealBuyingRoleRepository buyingRoleRepository;

    private SellerReadinessService service;

    @BeforeEach
    void setUp() {
        service = new SellerReadinessService(
                dealRepository, leadRepository, buyingRoleRepository, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        TestCallers.clear();
    }

    @Test
    @DisplayName("A5.1: missing tenant claim fails closed with 403 TENANT_REQUIRED; anonymous fails with 401")
    void requiresAuthenticatedUserWithTenantClaim() {
        assertThatThrownBy(() -> service.evaluateReadiness(10L, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(ex.getErrorCode()).isEqualTo(WinLossForecastService.AUTHENTICATION_REQUIRED);
                });

        TestCallers.signInUserInTenant("seller-1", "", null, "CPQ.User");
        assertThatThrownBy(() -> service.evaluateReadiness(10L, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(WinLossForecastService.TENANT_REQUIRED);
                });
        verify(dealRepository, never()).findById(any());
    }

    @Test
    @DisplayName("A5.1: readiness score (80/100) stays strictly separate from Deal.probability and WinLossForecastService weighted totals")
    void readinessScoreDoesNotAlterDealProbabilityOrWeightedPipelineTotals() {
        TestCallers.signInUserInTenant("seller-1", TENANT, null, "CPQ.User");
        Deal deal = openDeal(10L, 25, new BigDecimal("100000.00"), null);
        DealBuyingRole decisionMaker = new DealBuyingRole();
        decisionMaker.setRole(BuyingRole.DECISION_MAKER);
        decisionMaker.setUpdatedAt(NOW.minusSeconds(3 * 86400L));

        when(dealRepository.findById(10L)).thenReturn(Optional.of(deal));
        when(buyingRoleRepository.findActiveByDealId(10L)).thenReturn(List.of(decisionMaker));

        SellerReadinessResponse readiness = service.evaluateReadiness(10L, null, null);

        // 20 (account) + 25 (decision maker) + 20 (value+close date) + 15 (next step) = 80 (no accepted quote yet)
        assertThat(readiness.readinessScore()).isEqualTo(80);
        assertThat(readiness.readinessLabel()).isEqualTo("QUALIFICATION_READINESS");
        assertThat(readiness.horizon()).isEqualTo("QUALIFICATION_30D");
        assertThat(readiness.calibratedOutcomeModelApproved()).isFalse();
        assertThat(readiness.forecastProbabilityUnchanged()).isTrue();
        assertThat(readiness.closeWonGuard()).isEqualTo("OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE");
        assertThat(readiness.evidenceAgeDays()).isEqualTo(3L);
        assertThat(readiness.missingItems()).containsExactly("ACCEPTED_QUOTE");
        assertThat(readiness.nextPlaybookQuestion()).contains("OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE");

        // Deal.probability (25%) and weightedAmount MUST remain 100% untouched (never replaced by 80/100 readiness!)
        assertThat(deal.getProbability()).isEqualTo(25);
        assertThat(deal.getBaseWeightedAmount()).isEqualByComparingTo("25000.00");

        // Cross-check WinLossForecastService weighted forecast stays at 25% ($25,000), NOT 80% ($80,000)
        DealCurrencyConverter converter = mock(DealCurrencyConverter.class);
        when(converter.baseCurrency()).thenReturn("USD");
        when(dealRepository.findAllByDeletedFalse()).thenReturn(List.of(deal));
        WinLossForecastService forecastService = new WinLossForecastService(
                dealRepository, converter, Clock.fixed(NOW, ZoneOffset.UTC));
        PipelineForecastResponse forecast = forecastService.forecastPipeline(null);
        assertThat(forecast.weightedForecastBaseAmount()).isEqualByComparingTo("25000.00");
    }

    @Test
    @DisplayName("A5.2: unknown purchase authority on deal with no accepted quote suggests confirming buyer role without negative facts")
    void unknownBuyingRoleSuggestsConfirmingPurchaseAuthorityWithoutNegativeFacts() {
        TestCallers.signInUserInTenant("seller-1", TENANT, null, "CPQ.User");
        Deal deal = openDeal(20L, 40, new BigDecimal("50000.00"), null);
        // Only a technical evaluator is known — no Decision Maker / Economic Buyer yet
        DealBuyingRole evaluator = new DealBuyingRole();
        evaluator.setRole(BuyingRole.TECHNICAL_EVALUATOR);
        evaluator.setCreatedAt(NOW.minusSeconds(5 * 86400L));

        when(dealRepository.findById(20L)).thenReturn(Optional.of(deal));
        when(buyingRoleRepository.findActiveByDealId(20L)).thenReturn(List.of(evaluator));

        SellerReadinessResponse readiness = service.evaluateReadiness(20L, null, null);

        // 20 (account) + 20 (value+close date) + 15 (next step) = 55; missing role & quote NOT negative facts!
        assertThat(readiness.readinessScore()).isEqualTo(55);
        assertThat(readiness.missingItems())
                .containsExactly("PURCHASE_AUTHORITY_BUYING_ROLE", "ACCEPTED_QUOTE");
        assertThat(readiness.contributingFacts()).allSatisfy(fact -> {
            assertThat(fact.pointsAwarded()).isPositive();
            assertThat(fact.code()).doesNotContain("MISSING").doesNotContain("NEGATIVE");
        });
        assertThat(readiness.nextPlaybookQuestion())
                .containsIgnoringCase("purchase authority")
                .contains("Decision Maker");
        assertThat(readiness.closeWonGuard()).isEqualTo("OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE");
        assertThat(readiness.assessments().getFirst().acceptedQuoteLinked()).isFalse();
    }

    @Test
    @DisplayName("A5.1: evaluates lead readiness on USEFUL_FOLLOW_UP_7D horizon and returns 404 on unknown deal/lead")
    void evaluatesLeadReadinessAndHandlesMissingTargets() {
        TestCallers.signInUserInTenant("seller-1", TENANT, null, "CPQ.User");
        Lead lead = new Lead();
        lead.setId(5L);
        lead.setTitle("Inbound Enterprise");
        lead.setContact(new Contact());
        lead.setOrganization(new Organization());
        lead.setLastContactedAt(NOW.minusSeconds(2 * 86400L));
        lead.setCreatedAt(NOW.minusSeconds(4 * 86400L));
        when(leadRepository.findById(5L)).thenReturn(Optional.of(lead));

        SellerReadinessResponse response = service.evaluateReadiness(null, 5L, null);
        assertThat(response.targetType()).isEqualTo("LEAD");
        assertThat(response.horizon()).isEqualTo("USEFUL_FOLLOW_UP_7D");
        assertThat(response.readinessScore()).isEqualTo(65);
        assertThat(response.evidenceAgeDays()).isEqualTo(2L);
        assertThat(response.missingItems()).containsExactly("ESTIMATED_VALUE", "NEXT_ACTION");

        when(dealRepository.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.evaluateReadiness(999L, null, null))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private static Deal openDeal(Long id, int probability, BigDecimal amount, String acceptedQuoteId) {
        Deal deal = new Deal();
        deal.setId(id);
        deal.setName("Enterprise Expansion");
        deal.setOrganization(new Organization());
        deal.setStage(DealStage.QUALIFICATION);
        deal.setAmount(amount);
        deal.setBaseAmount(amount);
        deal.setBaseCurrency("USD");
        deal.setProbability(probability);
        deal.setBaseWeightedAmount(amount.multiply(BigDecimal.valueOf(probability)).divide(BigDecimal.valueOf(100)));
        deal.setExpectedCloseDate(LocalDate.of(2026, 12, 31));
        deal.setNextStep("Security review call");
        deal.setAcceptedQuoteId(acceptedQuoteId);
        deal.setCreatedAt(NOW.minusSeconds(10 * 86400L));
        deal.setUpdatedAt(NOW.minusSeconds(5 * 86400L));
        return deal;
    }
}
