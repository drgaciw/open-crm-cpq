package com.opencrm.crm.deal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.buyingrole.DealBuyingRoleRepository;
import com.opencrm.crm.contact.Contact;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ObjectiveOutcomeRequest;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ObjectiveOutcomeType;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.OpportunityReadinessSnapshot;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ReadinessTargetOutcome;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ReadinessTrend;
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
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@Tag("unit")
@DisplayName("DRG-485: OpportunityReadinessLifecycleService unit & boundary tests")
class OpportunityReadinessLifecycleServiceTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

    @Mock
    private DealRepository dealRepository;
    @Mock
    private LeadRepository leadRepository;
    @Mock
    private DealBuyingRoleRepository buyingRoleRepository;

    private OpportunityReadinessLifecycleService service;

    @BeforeEach
    void setUp() {
        service = new OpportunityReadinessLifecycleService(
                dealRepository, leadRepository, buyingRoleRepository, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        TestCallers.clear();
    }

    @Test
    @DisplayName("tracks BASELINE -> STABLE -> DECLINING trend transitions and enforces horizon bounds")
    void tracksTrendTransitionsAndValidatesHorizon() {
        TestCallers.signInUserInTenant("seller-1", TENANT_A, null, "CPQ.User");

        Deal deal = new Deal();
        deal.setId(50L);
        deal.setVersion(1L);
        deal.setName("Trend Deal");
        deal.setOrganization(new Organization());
        deal.setAmount(new BigDecimal("50000.00"));
        deal.setExpectedCloseDate(LocalDate.of(2027, 2, 1));
        deal.setNextStep("Discovery call");
        deal.setProbability(20);
        deal.setCreatedAt(NOW.minusSeconds(3 * 86400L));
        deal.setUpdatedAt(NOW.minusSeconds(86400L));

        when(dealRepository.findById(50L)).thenReturn(Optional.of(deal));
        when(buyingRoleRepository.findActiveByDealId(50L)).thenReturn(List.of());

        OpportunityReadinessSnapshot first = service.evaluateOpportunityReadiness(50L, ReadinessTargetOutcome.QUALIFICATION, 30, null);
        assertThat(first.trend()).isEqualTo(ReadinessTrend.BASELINE);
        assertThat(first.scoreDelta()).isNull();

        OpportunityReadinessSnapshot second = service.evaluateOpportunityReadiness(50L, ReadinessTargetOutcome.QUALIFICATION, 30, null);
        assertThat(second.trend()).isEqualTo(ReadinessTrend.STABLE);
        assertThat(second.scoreDelta()).isZero();

        deal.setNextStep(null);
        OpportunityReadinessSnapshot third = service.evaluateOpportunityReadiness(50L, ReadinessTargetOutcome.QUALIFICATION, 30, null);
        assertThat(third.trend()).isEqualTo(ReadinessTrend.DECLINING);
        assertThat(third.scoreDelta()).isEqualTo(-15);

        assertThatThrownBy(() -> service.evaluateOpportunityReadiness(50L, ReadinessTargetOutcome.QUALIFICATION, 0, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo(OpportunityReadinessLifecycleService.ERR_INVALID_HORIZON);
                });
    }

    @Test
    @DisplayName("evaluates lead readiness with FOLLOW_UP_USEFUL 7-day horizon and READINESS_INDEX label")
    void evaluatesLeadReadinessWithExplicitTargetAndHorizon() {
        TestCallers.signInUserInTenant("seller-1", TENANT_A, null, "CPQ.User");
        Lead lead = new Lead();
        lead.setId(12L);
        lead.setVersion(2L);
        lead.setTitle("Inbound Lead");
        lead.setContact(new Contact());
        lead.setOrganization(new Organization());
        lead.setLastContactedAt(NOW.minusSeconds(86400L));
        lead.setEstimatedValue(new BigDecimal("25000.00"));
        lead.setCreatedAt(NOW.minusSeconds(3 * 86400L));
        lead.setUpdatedAt(NOW.minusSeconds(86400L));

        when(leadRepository.findById(12L)).thenReturn(Optional.of(lead));

        OpportunityReadinessSnapshot snapshot = service.evaluateLeadReadiness(12L, null, null);
        assertThat(snapshot.targetType()).isEqualTo("LEAD");
        assertThat(snapshot.targetOutcome()).isEqualTo("FOLLOW_UP_USEFUL");
        assertThat(snapshot.horizonDays()).isEqualTo(7);
        assertThat(snapshot.readinessScore()).isEqualTo(80);
        assertThat(snapshot.scoreLabel()).isEqualTo("READINESS_INDEX");
        assertThat(snapshot.calibratedOutcomeModelApproved()).isFalse();
        assertThat(snapshot.forecastProbabilityWritten()).isFalse();
        assertThat(snapshot.evidenceAgeDays()).isEqualTo(1L);
    }

    @Test
    @DisplayName("enforces tenant isolation on snapshots/outcomes and rejects generic system actor")
    void enforcesTenantIsolationAndVerifiedActor() {
        // Anonymous fails 401
        assertThatThrownBy(() -> service.evaluateOpportunityReadiness(50L, null, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));

        TestCallers.signInUserInTenant("seller-a", TENANT_A, null, "CPQ.User");
        Deal deal = new Deal();
        deal.setId(50L);
        deal.setVersion(1L);
        deal.setName("Tenant A Deal");
        deal.setProbability(10);
        deal.setCreatedAt(NOW);
        when(dealRepository.findById(50L)).thenReturn(Optional.of(deal));
        when(buyingRoleRepository.findActiveByDealId(50L)).thenReturn(List.of());

        OpportunityReadinessSnapshot snapshotA = service.evaluateOpportunityReadiness(50L, null, null, null);
        assertThat(service.getSnapshot(snapshotA.readinessEvaluationId())).isPresent();

        // Cross-tenant user cannot read Tenant A snapshot or record outcome against it
        TestCallers.signInUserInTenant("seller-b", TENANT_B, null, "CPQ.User");
        assertThat(service.getSnapshot(snapshotA.readinessEvaluationId())).isEmpty();
        assertThatThrownBy(() -> service.recordObjectiveOutcome(
                new ObjectiveOutcomeRequest(snapshotA.readinessEvaluationId(), ObjectiveOutcomeType.LOST, null, "Lost", NOW)))
                .isInstanceOf(ResourceNotFoundException.class);

        // Generic system actor is refused 403 ACTOR_REQUIRED
        Jwt systemJwt = Jwt.withTokenValue("tok-sys")
                .header("alg", "RS256")
                .subject("system")
                .claim("oid", "system")
                .claim("tid", TENANT_A)
                .issuedAt(NOW)
                .expiresAt(NOW.plusSeconds(600))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(systemJwt, List.of(), "system"));
        assertThatThrownBy(() -> service.recordObjectiveOutcome(
                new ObjectiveOutcomeRequest(snapshotA.readinessEvaluationId(), ObjectiveOutcomeType.QUALIFIED, null, null, NOW)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo(OpportunityReadinessLifecycleService.ERR_ACTOR_REQUIRED);
                });
    }
}
