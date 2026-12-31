package com.opencrm.quote.evidence;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CapabilityEvidenceBinding;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CommercialAuditStatus;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CommercialDecisionAuditRecord;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.MissingLinkType;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.PricingRuleOutcomeLineage;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.RecordCommercialDecisionCommand;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.RevisionReplayView;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * PostgreSQL-backed DRG-612 persistence: tenant isolation, out-of-order/duplicate pricing results,
 * historical revision replay, and explicit missing-evidence reporting.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-612 PostgreSQL commercial-decision audit persistence")
class CommercialDecisionAuditPersistenceIntegrationTest {

    private static final String TENANT_1 = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_2 = "22222222-2222-4222-8222-222222222222";
    private static final Instant EFF_TIME = Instant.parse("2026-12-10T10:00:00Z");
    private static final Instant FIXED_NOW = Instant.parse("2026-12-13T07:20:00Z");

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(256L * 1024 * 1024));

    private CommercialDecisionAuditService service;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure()
                .dataSource(ds)
                .schemas("quote")
                .defaultSchema("quote")
                .locations("classpath:db/migration")
                .load()
                .migrate();
        jdbc = new JdbcTemplate(ds);
        CommercialDecisionAuditRepository repository = new CommercialDecisionAuditRepository(jdbc);
        @SuppressWarnings("unchecked")
        ObjectProvider<CommercialDecisionAuditRepository> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(repository);
        service = new CommercialDecisionAuditService(provider, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("JDBC path isolates tenants, dedupes out-of-order results, replays older revisions, and reports missing evidence")
    void jdbcPathCoversIsolationOrderingReplayAndMissingEvidence() {
        CommercialDecisionAuditRecord v8 = service.recordDecision(TENANT_1, "desk-1", command(
                "Q-PG", 8, "eval-v8", "adv-v8", fullLineage("calc-v8"), "verdict-v8", "auth-v8", "line-v8"));
        CommercialDecisionAuditRecord v7 = service.recordDecision(TENANT_1, "desk-1", command(
                "Q-PG", 7, "eval-v7", "adv-v7", fullLineage("calc-v7"), "verdict-v7", "auth-v7", "line-v7"));
        CommercialDecisionAuditRecord v7Dup = service.recordDecision(TENANT_1, "desk-1", command(
                "Q-PG", 7, "eval-v7", "adv-v7", fullLineage("calc-v7"), "verdict-v7", "auth-v7", "line-v7"));

        assertThat(v8.status()).isEqualTo(CommercialAuditStatus.ACTIVE);
        assertThat(v7.status()).isEqualTo(CommercialAuditStatus.SUPERSEDED);
        assertThat(v7Dup.id()).isEqualTo(v7.id());
        assertThat(v7Dup.idempotentDuplicate()).isTrue();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM quote.commercial_decision_pricing_audits WHERE tenant_id = ? AND subject_id = ?",
                Integer.class, TENANT_1, "Q-PG")).isEqualTo(2);

        assertThatThrownBy(() -> service.traceByImmutableIds(TENANT_2, "Q-PG", 8))
                .isInstanceOf(ResourceNotFoundException.class);
        RevisionReplayView crossTenant = service.replayRevision(TENANT_2, "Q-PG", 7);
        assertThat(crossTenant.records()).isEmpty();
        assertThat(crossTenant.complete()).isFalse();
        assertThat(crossTenant.missingLinks()).isNotEmpty();

        RevisionReplayView replayV7 = service.replayRevision(TENANT_1, "Q-PG", 7);
        assertThat(replayV7.complete()).isTrue();
        assertThat(replayV7.records()).hasSize(1);
        assertThat(replayV7.records().get(0).id()).isEqualTo(v7.id());
        assertThat(replayV7.records().get(0).pricingLineage().pricingCalculationId()).isEqualTo("calc-v7");
        assertThat(replayV7.records().get(0).governanceVerdictId()).isEqualTo("verdict-v7");
        assertThat(replayV7.records().get(0).appliedLineId()).isEqualTo("line-v7");

        service.recordDecision(TENANT_1, "desk-1", command(
                "Q-PG-GAP", 1, "eval-gap", null, fullLineage("calc-gap"), null, "auth-gap", "line-gap"));
        var gapTrace = service.traceByImmutableIds(TENANT_1, "Q-PG-GAP", 1);
        assertThat(gapTrace.complete()).isFalse();
        assertThat(gapTrace.missingLinks()).isNotEmpty();
        assertThat(gapTrace.missingLinks())
                .extracting(link -> link.linkType())
                .contains(MissingLinkType.GOVERNANCE_VERDICT, MissingLinkType.ADVISORY_EVALUATION);
        assertThat(gapTrace.verdictFabricated()).isFalse();

        RevisionReplayView absent = service.replayRevision(TENANT_1, "Q-PG-ABSENT", 4);
        assertThat(absent.records()).isEmpty();
        assertThat(absent.complete()).isFalse();
        assertThat(absent.missingLinks()).isNotEmpty();
    }

    private static PricingRuleOutcomeLineage fullLineage(String calcId) {
        return new PricingRuleOutcomeLineage(
                calcId, "POL-TRUEUP-1", "v3", "EXCESS_ONLY",
                List.of("RULE-VOLUME-TIER-2"), "c".repeat(64), "d".repeat(64));
    }

    private static RecordCommercialDecisionCommand command(
            String subjectId, int rev, String evalId, String advisoryEvalId,
            PricingRuleOutcomeLineage lineage, String verdict, String auth, String line) {
        return new RecordCommercialDecisionCommand(
                "scope-emea", "QUOTE", subjectId, rev, "RENEW", EFF_TIME,
                "trace-" + subjectId + "-v" + rev,
                "f".repeat(64), "rubric-v2", "2".repeat(64),
                "jev-eval-1", "cal-v1", evalId, advisoryEvalId,
                lineage, verdict, auth, line,
                new CapabilityEvidenceBinding(
                        "cap-v2", "REST_TLS", "ENTERPRISE",
                        "typesafe/jev", "typesafe/jev",
                        "jev-1.13", "jev-1.13", true,
                        "e".repeat(64), List.of()));
    }
}
