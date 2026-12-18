package com.opencrm.crm.deal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.buyingrole.BuyingRole;
import com.opencrm.crm.buyingrole.DealBuyingRole;
import com.opencrm.crm.buyingrole.DealBuyingRoleRepository;
import com.opencrm.crm.contact.ContactRepository;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.EvidenceClassification;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.MissingEvidenceItem;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ObjectiveOutcomeRecord;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ObjectiveOutcomeRequest;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ObjectiveOutcomeType;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.OpportunityReadinessSnapshot;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ReadinessTargetOutcome;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ReadinessTrend;
import com.opencrm.crm.deal.WinLossForecastDtos.PipelineForecastResponse;
import com.opencrm.crm.lead.LeadRepository;
import com.opencrm.crm.organization.Organization;
import com.opencrm.crm.organization.OrganizationRepository;
import com.opencrm.crm.outbox.CrmDomainEvents;
import com.opencrm.crm.playbook.Playbook;
import com.opencrm.crm.playbook.PlaybookQuestion;
import com.opencrm.crm.playbook.PlaybookRepository;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.MissingFactInput;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.MissingFactStatus;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.PlaybookQuestionRecommendation;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.PlaybookQuestionRecommendationRequest;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.RecordSellerPlaybookResponseRequest;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.SellerPlaybookResponseRecord;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.SellerResponseOutcome;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceService;
import com.opencrm.crm.playbook.PlaybookStage;
import com.opencrm.crm.playbook.PlaybookStep;
import com.opencrm.crm.playbook.PlaybookStepRepository;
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
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("DRG-485 & DRG-486 (A5.1 / A5.2): Opportunity Lifecycle Readiness & Playbook Guidance Acceptance Tests")
class OpportunityReadinessAndPlaybookA5AcceptanceTest {

    private static final String TENANT = "tenant-a5-1";
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Mock
    private DealRepository dealRepository;
    @Mock
    private LeadRepository leadRepository;
    @Mock
    private DealBuyingRoleRepository buyingRoleRepository;
    @Mock
    private PlaybookRepository playbookRepository;
    @Mock
    private PlaybookStepRepository playbookStepRepository;

    private OpportunityReadinessLifecycleService readinessService;
    private PlaybookSellerGuidanceService playbookGuidanceService;
    private DealService dealService;

    @BeforeEach
    void setUp() {
        readinessService = new OpportunityReadinessLifecycleService(
                dealRepository, leadRepository, buyingRoleRepository, FIXED_CLOCK);
        playbookGuidanceService = new PlaybookSellerGuidanceService(
                playbookRepository, playbookStepRepository, FIXED_CLOCK);

        ContactRepository contactRepository = mock(ContactRepository.class);
        OrganizationRepository organizationRepository = mock(OrganizationRepository.class);
        DealMapper dealMapper = mock(DealMapper.class);
        DealCurrencyConverter currencyConverter = mock(DealCurrencyConverter.class);
        CrmDomainEvents domainEvents = mock(CrmDomainEvents.class);
        dealService = new DealService(
                dealRepository, contactRepository, organizationRepository, dealMapper, currencyConverter, domainEvents);
    }

    @AfterEach
    void tearDown() {
        TestCallers.clear();
    }

    @Test
    @DisplayName("A5.1: 80/100 readiness is labeled READINESS_INDEX (never 80% forecast) and weighted pipeline stays 100% unchanged")
    void a51Readiness80Of100LabeledReadinessIndexAndNeverMutatesWeightedPipeline() {
        String sellerOid = TestCallers.signInUserInTenant("seller-a5", TENANT, null, "CPQ.User");

        Deal deal = openDeal(100L, 2L, DealStage.QUALIFICATION, 20, new BigDecimal("100000.00"), null);
        DealBuyingRole economicBuyer = new DealBuyingRole();
        economicBuyer.setRole(BuyingRole.ECONOMIC_BUYER);
        economicBuyer.setUpdatedAt(NOW.minusSeconds(2 * 86400L));

        when(dealRepository.findById(100L)).thenReturn(Optional.of(deal));
        when(buyingRoleRepository.findActiveByDealId(100L)).thenReturn(List.of(economicBuyer));

        OpportunityReadinessSnapshot snapshot = readinessService.evaluateOpportunityReadiness(
                100L, ReadinessTargetOutcome.QUALIFICATION, 30, null);

        // 20 (account) + 25 (economic buyer) + 20 (value + close date) + 15 (next step) = 80/100
        assertThat(snapshot.readinessScore()).isEqualTo(80);
        assertThat(snapshot.scoreLabel()).isEqualTo("READINESS_INDEX");
        assertThat(snapshot.targetOutcome()).isEqualTo("QUALIFICATION");
        assertThat(snapshot.horizonDays()).isEqualTo(30);
        assertThat(snapshot.calibratedOutcomeModelApproved()).isFalse();
        assertThat(snapshot.forecastProbabilityWritten()).isFalse();
        assertThat(snapshot.weightedPipelineUnchanged()).isTrue();
        assertThat(snapshot.opportunityProbabilityBefore()).isEqualTo(20);
        assertThat(snapshot.opportunityProbabilityAfter()).isEqualTo(20);
        assertThat(snapshot.weightedAmountBefore()).isEqualByComparingTo("20000.00");
        assertThat(snapshot.weightedAmountAfter()).isEqualByComparingTo("20000.00");
        assertThat(snapshot.evidenceDate()).isEqualTo(NOW.minusSeconds(2 * 86400L));
        assertThat(snapshot.evidenceAgeDays()).isEqualTo(2L);
        assertThat(snapshot.trend()).isEqualTo(ReadinessTrend.BASELINE);
        assertThat(snapshot.scoreDelta()).isNull();
        assertThat(snapshot.contributingFacts()).hasSize(4)
                .allSatisfy(fact -> assertThat(fact.classification()).isEqualTo(EvidenceClassification.OBSERVED_POSITIVE));

        // Verify Deal entity & WinLossForecastService weighted pipeline remain at 20% ($20,000), NEVER 80% ($80,000)
        assertThat(deal.getProbability()).isEqualTo(20);
        assertThat(deal.getBaseWeightedAmount()).isEqualByComparingTo("20000.00");
        DealCurrencyConverter forecastConverter = mock(DealCurrencyConverter.class);
        when(forecastConverter.baseCurrency()).thenReturn("USD");
        when(dealRepository.findAllByDeletedFalse()).thenReturn(List.of(deal));
        WinLossForecastService forecastService = new WinLossForecastService(dealRepository, forecastConverter, FIXED_CLOCK);
        PipelineForecastResponse forecast = forecastService.forecastPipeline(null);
        assertThat(forecast.weightedForecastBaseAmount()).isEqualByComparingTo("20000.00");

        // Second evaluation after linking an accepted quote proves score trend = IMPROVING (+20)
        deal.setAcceptedQuoteId("Q-ACC-801");
        OpportunityReadinessSnapshot improved = readinessService.evaluateOpportunityReadiness(
                100L, ReadinessTargetOutcome.QUALIFICATION, 30, null);
        assertThat(improved.readinessScore()).isEqualTo(100);
        assertThat(improved.trend()).isEqualTo(ReadinessTrend.IMPROVING);
        assertThat(improved.scoreDelta()).isEqualTo(20);
        assertThat(deal.getProbability()).isEqualTo(20);
    }

    @Test
    @DisplayName("A5.2: unknown purchase authority -> MISSING_EVIDENCE (never negative), close-won guard preserved without accepted quote, playbook question & seller response leave stage unchanged, objective outcome bound to original revision")
    void a52UnknownPurchaseAuthorityCloseWonGuardPlaybookResponseAndOriginalRevisionOutcome() {
        String sellerOid = TestCallers.signInUserInTenant("seller-a5", TENANT, null, "CPQ.User");

        // Opportunity at revision 3 with advisory "LIKELY_TO_WIN", NO Economic Buyer/Decision Maker, and NO accepted quote
        Deal deal = openDeal(200L, 3L, DealStage.QUALIFICATION, 20, new BigDecimal("100000.00"), null);
        DealBuyingRole evaluator = new DealBuyingRole();
        evaluator.setRole(BuyingRole.TECHNICAL_EVALUATOR);
        evaluator.setCreatedAt(NOW.minusSeconds(4 * 86400L));

        when(dealRepository.findById(200L)).thenReturn(Optional.of(deal));
        when(buyingRoleRepository.findActiveByDealId(200L)).thenReturn(List.of(evaluator));

        OpportunityReadinessSnapshot rev3Snapshot = readinessService.evaluateOpportunityReadiness(
                200L, ReadinessTargetOutcome.QUALIFICATION, 30, "LIKELY_TO_WIN");

        // Missing purchase authority is strictly MISSING_EVIDENCE (never converted into a negative fact/penalty)
        assertThat(rev3Snapshot.opportunityRevision()).isEqualTo(3L);
        assertThat(rev3Snapshot.advisorySignal()).isEqualTo("LIKELY_TO_WIN");
        assertThat(rev3Snapshot.missingItems())
                .extracting(MissingEvidenceItem::factCode)
                .containsExactly("PURCHASE_AUTHORITY_BUYING_ROLE", "ACCEPTED_QUOTE");
        assertThat(rev3Snapshot.missingItems())
                .allSatisfy(item -> assertThat(item.classification()).isEqualTo(EvidenceClassification.MISSING_EVIDENCE));
        assertThat(rev3Snapshot.contributingFacts())
                .allSatisfy(fact -> {
                    assertThat(fact.classification()).isEqualTo(EvidenceClassification.OBSERVED_POSITIVE);
                    assertThat(fact.pointsAwarded()).isPositive();
                });
        assertThat(rev3Snapshot.suggestedNextAction()).containsIgnoringCase("purchase authority");
        assertThat(rev3Snapshot.closeWonGuard()).isEqualTo("OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE");
        assertThat(rev3Snapshot.acceptedQuoteLinked()).isFalse();
        assertThat(rev3Snapshot.closeWonPermitted()).isFalse();

        // Close-won guard MUST still fail closed without an accepted quote despite advisory "LIKELY_TO_WIN"
        assertThatThrownBy(() -> dealService.win(200L))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo("OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE"));
        assertThat(deal.getStage()).isEqualTo(DealStage.QUALIFICATION);

        // Recording a WON objective outcome without an accepted quote MUST also fail closed
        assertThatThrownBy(() -> readinessService.recordObjectiveOutcome(
                new ObjectiveOutcomeRequest(rev3Snapshot.readinessEvaluationId(), ObjectiveOutcomeType.WON, null, null, NOW)))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo("OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE"));

        // DRG-486: Versioned playbook (v4) recommends the permitted buyer-role question for missing purchase authority
        Playbook playbook = Playbook.builder().id(9L).name("Enterprise Qualification").definitionVersion(4).build();
        PlaybookStep budgetStep = stepWithQuestion(91L, PlaybookStage.QUALIFICATION, 0, 910L, "Confirm target budget range and close date");
        PlaybookStep buyerStep = stepWithQuestion(92L, PlaybookStage.QUALIFICATION, 1, 920L, "Confirm who holds purchase authority (Economic Buyer / Decision Maker)");
        when(playbookRepository.findActiveById(9L)).thenReturn(Optional.of(playbook));
        when(playbookStepRepository.findActiveForStage(9L, PlaybookStage.QUALIFICATION))
                .thenReturn(List.of(budgetStep, buyerStep));

        PlaybookQuestionRecommendation recommendation = playbookGuidanceService.recommendNextQuestion(
                new PlaybookQuestionRecommendationRequest(
                        9L,
                        200L,
                        deal.getVersion(),
                        deal.getStage().name(),
                        List.of(
                                new MissingFactInput("PURCHASE_AUTHORITY_BUYING_ROLE", MissingFactStatus.MISSING_EVIDENCE, 1),
                                new MissingFactInput("ACCEPTED_QUOTE", MissingFactStatus.MISSING_EVIDENCE, 2)),
                        Set.of()));

        assertThat(recommendation.playbookVersion()).isEqualTo(4);
        assertThat(recommendation.stage()).isEqualTo("QUALIFICATION");
        assertThat(recommendation.stepId()).isEqualTo(92L);
        assertThat(recommendation.questionId()).isEqualTo(920L);
        assertThat(recommendation.prompt()).contains("purchase authority");
        assertThat(recommendation.targetedMissingFactCode()).isEqualTo("PURCHASE_AUTHORITY_BUYING_ROLE");
        assertThat(recommendation.missingFactStatus()).isEqualTo(MissingFactStatus.MISSING_EVIDENCE);
        assertThat(recommendation.negativeObservationImplied()).isFalse();
        assertThat(recommendation.stageChanged()).isFalse();

        // Seller records STILL_UNKNOWN first -> tracked strictly as UNKNOWN (never negative observation!)
        SellerPlaybookResponseRecord unknownResp = playbookGuidanceService.recordSellerResponse(
                new RecordSellerPlaybookResponseRequest(
                        9L, 200L, deal.getVersion(), deal.getStage().name(), 92L, 920L,
                        "PURCHASE_AUTHORITY_BUYING_ROLE", SellerResponseOutcome.STILL_UNKNOWN,
                        "Waiting on champion intro to VP Finance"));
        assertThat(unknownResp.resultingEvidenceStatus()).isEqualTo(MissingFactStatus.UNKNOWN);
        assertThat(unknownResp.negativeObservationRecorded()).isFalse();
        assertThat(unknownResp.stageChanged()).isFalse();

        // Seller records CONFIRMED_FACT bound to (tenant, opp, rev=3, playbookVersion=4, questionId=920, actor, respondedAt)
        SellerPlaybookResponseRecord confirmedResp = playbookGuidanceService.recordSellerResponse(
                new RecordSellerPlaybookResponseRequest(
                        9L, 200L, deal.getVersion(), deal.getStage().name(), 92L, 920L,
                        "PURCHASE_AUTHORITY_BUYING_ROLE", SellerResponseOutcome.CONFIRMED_FACT,
                        "VP Finance confirmed as Economic Buyer"));
        assertThat(confirmedResp.tenantId()).isEqualTo(TENANT);
        assertThat(confirmedResp.opportunityId()).isEqualTo(200L);
        assertThat(confirmedResp.opportunityRevision()).isEqualTo(3L);
        assertThat(confirmedResp.playbookVersion()).isEqualTo(4);
        assertThat(confirmedResp.questionId()).isEqualTo(920L);
        assertThat(confirmedResp.actorId()).isEqualTo(sellerOid);
        assertThat(confirmedResp.respondedAt()).isEqualTo(NOW);
        assertThat(confirmedResp.resultingEvidenceStatus()).isNull();
        assertThat(confirmedResp.stageChanged()).isFalse();
        assertThat(confirmedResp.probabilityChanged()).isFalse();
        assertThat(confirmedResp.weightedAmountChanged()).isFalse();

        // Opportunity stage, probability, and weighted pipeline MUST remain 100% unchanged after playbook response!
        assertThat(deal.getStage()).isEqualTo(DealStage.QUALIFICATION);
        assertThat(deal.getProbability()).isEqualTo(20);
        assertThat(deal.getBaseWeightedAmount()).isEqualByComparingTo("20000.00");

        // Later: opportunity advances to revision 7, gets accepted quote, and closes WON;
        // objective outcome MUST bind immutably to original revision 3 & rev3Snapshot.readinessEvaluationId!
        deal.setVersion(7L);
        deal.setAcceptedQuoteId("Q-ACC-901");
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));
        dealService.win(200L);
        assertThat(deal.getStage()).isEqualTo(DealStage.WON);

        ObjectiveOutcomeRecord outcome = readinessService.recordObjectiveOutcome(
                new ObjectiveOutcomeRequest(
                        rev3Snapshot.readinessEvaluationId(),
                        ObjectiveOutcomeType.WON,
                        "Q-ACC-901",
                        null,
                        NOW.plusSeconds(10 * 86400L)));

        assertThat(outcome.readinessEvaluationId()).isEqualTo(rev3Snapshot.readinessEvaluationId());
        assertThat(outcome.opportunityId()).isEqualTo(200L);
        assertThat(outcome.originalOpportunityRevision()).isEqualTo(3L);
        assertThat(outcome.recordedAtOpportunityRevision()).isEqualTo(7L);
        assertThat(outcome.originalReadinessScore()).isEqualTo(rev3Snapshot.readinessScore());
        assertThat(outcome.originalScoreLabel()).isEqualTo("READINESS_INDEX");
        assertThat(outcome.outcomeType()).isEqualTo(ObjectiveOutcomeType.WON);
        assertThat(outcome.acceptedQuoteId()).isEqualTo("Q-ACC-901");
        assertThat(outcome.recordedBy()).isEqualTo(sellerOid);

        // Attempting to overwrite the historical revision's objective outcome fails closed 409
        assertThatThrownBy(() -> readinessService.recordObjectiveOutcome(
                new ObjectiveOutcomeRequest(rev3Snapshot.readinessEvaluationId(), ObjectiveOutcomeType.LOST, null, "Duplicate", NOW)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(OpportunityReadinessLifecycleService.ERR_OUTCOME_ALREADY_RECORDED);
                });
    }

    private static Deal openDeal(
            Long id, long version, DealStage stage, int probability, BigDecimal amount, String acceptedQuoteId) {
        Deal deal = new Deal();
        deal.setId(id);
        deal.setVersion(version);
        deal.setName("Enterprise Opportunity " + id);
        deal.setOrganization(new Organization());
        deal.setStage(stage);
        deal.setAmount(amount);
        deal.setBaseAmount(amount);
        deal.setBaseCurrency("USD");
        deal.setProbability(probability);
        deal.setWeightedAmount(amount.multiply(BigDecimal.valueOf(probability)).divide(BigDecimal.valueOf(100)));
        deal.setBaseWeightedAmount(amount.multiply(BigDecimal.valueOf(probability)).divide(BigDecimal.valueOf(100)));
        deal.setExpectedCloseDate(LocalDate.of(2027, 1, 31));
        deal.setNextStep("Executive alignment review");
        deal.setAcceptedQuoteId(acceptedQuoteId);
        deal.setCreatedAt(NOW.minusSeconds(10 * 86400L));
        deal.setUpdatedAt(NOW.minusSeconds(4 * 86400L));
        return deal;
    }

    private static PlaybookStep stepWithQuestion(
            Long stepId, PlaybookStage stage, int sortOrder, Long questionId, String prompt) {
        PlaybookStep step = PlaybookStep.builder()
                .id(stepId)
                .stage(stage)
                .sortOrder(sortOrder)
                .build();
        step.addQuestion(PlaybookQuestion.builder()
                .id(questionId)
                .prompt(prompt)
                .sortOrder(0)
                .build());
        return step;
    }
}
