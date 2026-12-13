package com.opencrm.ai.decision;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.ai.decision.OutcomeValidationModels.GuardrailAuditRecord;
import com.opencrm.ai.decision.OutcomeValidationModels.OutcomeObservation;
import com.opencrm.ai.decision.RubricSimulationModels.RubricSimulationReport;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/**
 * JDBC repository for Flyway V8 governance tables:
 * <ul>
 *   <li>{@code ai.decision_rubric_simulations} (append-only, DRG-1072 N4)</li>
 *   <li>{@code ai.decision_outcome_observations} (strictly separated advice/disposition/decision/outcome, DRG-1073 N5)</li>
 *   <li>{@code ai.decision_profile_guardrail_events} (append-only immutable guardrail audit, DRG-1073 N5.3)</li>
 * </ul>
 */
@Repository
public class DecisionGovernanceRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public DecisionGovernanceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    }

    public void appendSimulationReport(RubricSimulationReport report, String actorId) {
        jdbc.update("""
                INSERT INTO ai.decision_rubric_simulations (
                    id, tenant_id, rubric_key, active_rubric_version_id, candidate_rubric_version_id,
                    execution_mode, actor_id, promotion_blocked, block_reason,
                    total_cases, compared_cases, changed_recommendations, rank_reversals, authority_violations,
                    incomplete_replay_count, live_reevaluation_count, excluded_case_count, excluded_fact_count,
                    current_total_cost_units, candidate_total_cost_units,
                    current_total_latency_ms, candidate_total_latency_ms, summary_json, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
                """,
                report.simulationId(),
                report.tenantId(),
                report.rubricKey(),
                report.activeRubricVersionId(),
                report.candidateRubricVersionId(),
                report.executionMode(),
                actorId,
                report.promotionBlocked(),
                report.blockReason(),
                report.totalCases(),
                report.comparedCases(),
                report.changedRecommendationCount(),
                report.rankReversals().size(),
                report.authorityViolations().size(),
                report.incompleteReplayCount(),
                report.liveReevaluationCount(),
                report.excludedCaseCount(),
                report.excludedFactCount(),
                report.currentTotalCostUnits(),
                report.candidateTotalCostUnits(),
                report.currentTotalLatencyMs(),
                report.candidateTotalLatencyMs(),
                toJson(report),
                ts(report.createdAt()));
    }

    public void insertOutcomeObservation(OutcomeObservation observation) {
        UUID id = observation.id() == null ? UUID.randomUUID() : observation.id();
        jdbc.update("""
                INSERT INTO ai.decision_outcome_observations (
                    id, tenant_id, case_id, use_case, route_key, rubric_version, question_id,
                    modality, provider, segment, model_advice_json, advised_positive,
                    advised_probability, abstained, reviewer_disposition, binding_decision,
                    business_outcome, advised_at, observation_window_days, matured_at,
                    cost_units, latency_ms, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id,
                observation.tenantId(),
                observation.caseId(),
                observation.useCase(),
                observation.routeKey(),
                observation.rubricVersion(),
                observation.questionId(),
                observation.modality().name(),
                observation.provider().name(),
                observation.segment(),
                toJson(observation.modelAdvice()),
                observation.modelAdvice().advisedPositive(),
                observation.modelAdvice().advisedProbability(),
                observation.modelAdvice().abstained(),
                observation.reviewerDisposition().name(),
                observation.bindingDecision(),
                observation.businessOutcome().name(),
                ts(observation.advisedAt()),
                observation.observationWindowDays(),
                ts(observation.maturedAt()),
                observation.costUnits(),
                observation.latencyMs(),
                ts(Instant.now()));
    }

    public void appendGuardrailAudit(GuardrailAuditRecord audit) {
        jdbc.update("""
                INSERT INTO ai.decision_profile_guardrail_events (
                    id, tenant_id, profile_key, candidate_version, prior_policy_reference,
                    action, breached_segment, segment_sample_size, responsible_reviewer,
                    reason_code, evidence_json, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
                """,
                audit.id(),
                audit.tenantId(),
                audit.profileKey(),
                audit.candidateVersion(),
                audit.priorPolicyReference(),
                audit.action().name(),
                audit.breachedSegment(),
                audit.segmentSampleSize(),
                audit.responsibleReviewer(),
                audit.reasonCode(),
                toJson(audit.evidence()),
                ts(audit.createdAt()));
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize governance JSON payload", ex);
        }
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}
