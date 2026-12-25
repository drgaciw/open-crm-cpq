package com.opencrm.order.saga.observability;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.ChainIntegrityResult;
import com.opencrm.audit.dto.AuditEntryDto;
import com.opencrm.audit.dto.SearchAuditTrailQuery;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.model.Q2rSagaStep;
import com.opencrm.order.saga.model.SagaHoldReason;
import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.model.SagaStepDirection;
import com.opencrm.order.saga.model.SagaStepReply;
import com.opencrm.order.saga.support.MutableClock;
import com.opencrm.order.saga.support.SagaTestFixtures;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-507 ({@code SAGA-03} / {@code DEC-030}) PostgreSQL 16 integration suite verifying the feature-gated
 * {@link SagaObservabilityController} ({@code opencrm.saga.enabled=true}):
 * <ul>
 *   <li>Configurable stuck-saga alert detection ({@code opencrm.saga.stuck-alert-after});</li>
 *   <li>Fail-closed RBAC (anonymous {@code 401}, wrong role {@code 403}, cross-tenant {@code 404});</li>
 *   <li>Atomic manual resume and manual compensate writing both {@code orders.saga_step_log} and hash-chained
 *       BC-20 {@code orders.audit_entries} with verified chain integrity.</li>
 * </ul>
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(properties = {
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.saga.enabled=true",
        "opencrm.saga.stuck-alert-after=PT15M",
        "opencrm.saga.sweeper-interval=PT1H",
        "spring.kafka.listener.auto-startup=false"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, SagaObservabilityIntegrationTest.MutableClockConfig.class})
@DisplayName("DRG-507: Saga observability API, stuck alerting, RBAC, and BC-20 audit chain PG16 integration")
class SagaObservabilityIntegrationTest {

    private static final Instant BASE_TIME = Instant.parse("2026-12-09T14:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> {
            String url = POSTGRES.getJdbcUrl();
            return url + (url.contains("?") ? "&" : "?") + "currentSchema=orders";
        });
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @TestConfiguration
    static class MutableClockConfig {
        @Bean
        @Primary
        MutableClock testMutableClock() {
            return new MutableClock(BASE_TIME);
        }
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    QuoteToRevenueSagaEngine engine;
    @Autowired
    AuditTrailService auditTrailService;
    @Autowired
    MutableClock clock;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager txManager;

    @BeforeEach
    void resetSagaTablesAndClock() {
        clock.set(BASE_TIME);
        // Never DELETE FROM orders.audit_entries (append-only trigger enforces immutability); clean only saga tables.
        jdbc.execute("DELETE FROM orders.saga_held_replies");
        jdbc.execute("DELETE FROM orders.saga_step_log");
        jdbc.execute("DELETE FROM orders.saga_instance");
        jdbc.execute("DELETE FROM orders.processed_events");
        jdbc.execute("DELETE FROM orders.outbox_events");
    }

    @Test
    @DisplayName("enforces fail-closed RBAC (401 anonymous, 403 CPQ.User & DealDesk mutations, 404 cross-tenant)")
    void enforcesFailClosedRbacAndTenantIsolation() throws Exception {
        SagaInstance saga = engine.startFromQuoteAccepted(
                SagaTestFixtures.quoteAccepted("Q-RBAC-1", TestTokens.TENANT, false), "evt-rbac-1", "cause-rbac-1");

        // Anonymous -> 401
        mvc.perform(get("/api/v1/sagas"))
                .andExpect(status().isUnauthorized());

        // CPQ.User -> 403 on list, detail, resume, compensate
        String cpqUser = TestTokens.user("rep-bob", "CPQ.User").bearer();
        mvc.perform(get("/api/v1/sagas").header(HttpHeaders.AUTHORIZATION, cpqUser))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/sagas/{id}/resume", saga.id())
                        .header(HttpHeaders.AUTHORIZATION, cpqUser)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Not authorized\"}"))
                .andExpect(status().isForbidden());

        // DealDesk -> allowed to read dashboard/detail, forbidden (403) on manual mutations
        String dealDesk = TestTokens.user("desk-dina", "DealDesk").bearer();
        mvc.perform(get("/api/v1/sagas").header(HttpHeaders.AUTHORIZATION, dealDesk))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sagas.length()").value(1));
        mvc.perform(post("/api/v1/sagas/{id}/compensate", saga.id())
                        .header(HttpHeaders.AUTHORIZATION, dealDesk)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"DealDesk cannot compensate\"}"))
                .andExpect(status().isForbidden());

        // Cross-tenant Admin -> 404 on detail, resume, and compensate (no existence leak)
        String otherTenantAdmin = TestTokens.user("ops-other", "Admin").tenantId("tenant-other").bearer();
        mvc.perform(get("/api/v1/sagas/{id}", saga.id()).header(HttpHeaders.AUTHORIZATION, otherTenantAdmin))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/sagas/{id}/resume", saga.id())
                        .header(HttpHeaders.AUTHORIZATION, otherTenantAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Cross-tenant attempt\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/sagas/{id}/compensate", saga.id())
                        .header(HttpHeaders.AUTHORIZATION, otherTenantAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Cross-tenant attempt\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("surfaces stuck-saga alert after stuckAlertAfter and records BC-20 hash-chained audit on resume & compensate")
    void stuckAlertsAndBc20AuditedManualResumeAndCompensate() throws Exception {
        String adminToken = TestTokens.user("ops-alice", "Admin").bearer();
        String expectedActorOid = TestTokens.oidOf("ops-alice");

        // 1. Create a held saga and advance clock past 15m stuckAlertAfter
        SagaInstance heldSaga = engine.startFromQuoteAccepted(
                SagaTestFixtures.quoteAccepted("Q-OBS-RESUME-1", TestTokens.TENANT, false), "evt-obs-1", "cause-obs-1");
        engine.placeHold(heldSaga.id(), TestTokens.TENANT, SagaHoldReason.MANUAL, expectedActorOid, "Awaiting review");

        clock.advance(Duration.ofMinutes(16));

        mvc.perform(get("/api/v1/sagas")
                        .param("stuckOnly", "true")
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.stuckCount").value(1))
                .andExpect(jsonPath("$.data.stuckAlertThresholdSeconds").value(900))
                .andExpect(jsonPath("$.data.sagas[0].id").value(heldSaga.id().toString()))
                .andExpect(jsonPath("$.data.sagas[0].stuck").value(true))
                .andExpect(jsonPath("$.data.sagas[0].stuckDurationSeconds").value(960));

        // 2. Manual resume via REST -> persists saga_step_log + BC-20 audit entry in same SERIALIZABLE tx
        mvc.perform(post("/api/v1/sagas/{id}/resume", heldSaga.id())
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Review approved by legal\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("RUNNING"))
                .andExpect(jsonPath("$.data.stuck").value(false))
                .andExpect(jsonPath("$.data.stepLogs[?(@.outcome=='HOLD_RELEASED')].actor").value(expectedActorOid));

        // 3. Create a second saga with CREATE_CONTRACT completed, then manually compensate via REST
        SagaInstance compSaga = engine.startFromQuoteAccepted(
                SagaTestFixtures.quoteAccepted("Q-OBS-COMP-1", TestTokens.TENANT, true), "evt-obs-2", "cause-obs-2");
        engine.handleReply(SagaStepReply.succeeded(
                compSaga.id(), TestTokens.TENANT, Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, UUID.randomUUID(), "c-comp-1"));

        mvc.perform(post("/api/v1/sagas/{id}/compensate", compSaga.id())
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Manual rollback requested by ops\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("COMPENSATING"))
                .andExpect(jsonPath("$.data.compensationStep").value("SUBMIT_ORDER"))
                .andExpect(jsonPath("$.data.stepLogs[?(@.outcome=='MANUAL_COMPENSATION_TRIGGERED')].actor")
                        .value(expectedActorOid));

        // 4. Verify BOTH BC-20 audit entries exist in orders.audit_entries and the entire hash chain is intact
        Page<AuditEntryDto> resumeAudit = auditTrailService.search(
                new SearchAuditTrailQuery(
                        TestTokens.TENANT,
                        SagaObservabilityService.AUDIT_AGGREGATE_TYPE,
                        heldSaga.id().toString(),
                        expectedActorOid,
                        null,
                        null),
                PageRequest.of(0, 10));
        assertThat(resumeAudit.getContent()).hasSize(1);
        assertThat(resumeAudit.getContent().get(0).getAction()).isEqualTo(SagaObservabilityService.ACTION_MANUAL_RESUME);
        assertThat(resumeAudit.getContent().get(0).getDetails()).contains("Review approved by legal");

        Page<AuditEntryDto> compAudit = auditTrailService.search(
                new SearchAuditTrailQuery(
                        TestTokens.TENANT,
                        SagaObservabilityService.AUDIT_AGGREGATE_TYPE,
                        compSaga.id().toString(),
                        expectedActorOid,
                        null,
                        null),
                PageRequest.of(0, 10));
        assertThat(compAudit.getContent()).hasSize(1);
        assertThat(compAudit.getContent().get(0).getAction()).isEqualTo(SagaObservabilityService.ACTION_MANUAL_COMPENSATE);
        assertThat(compAudit.getContent().get(0).getDetails()).contains("Manual rollback requested by ops");

        ChainIntegrityResult chain = auditTrailService.verifyChainIntegrity();
        assertThat(chain.intact()).isTrue();
        assertThat(chain.entriesChecked()).isGreaterThanOrEqualTo(2L);
    }

    @Test
    @DisplayName("returns 409 when a participant reply commits during a manual resume, and the retry applies that reply")
    void resumeRacingWithParticipantReplyReturnsConflictAndRetrySucceeds() throws Exception {
        String adminToken = TestTokens.user("ops-alice", "Admin").bearer();
        UUID sagaId = engine.startFromQuoteAccepted(
                SagaTestFixtures.quoteAccepted("Q-OBS-RACE-1", TestTokens.TENANT, true), "evt-race-1", "cause-race-1").id();
        engine.placeHold(sagaId, TestTokens.TENANT, SagaHoldReason.MANUAL, "ops", "Awaiting review");

        // The reply transaction holds the saga row lock until the resume request, whose SERIALIZABLE snapshot is
        // already taken, blocks on it. Committing the reply then fails the resume with SQLSTATE 40001.
        CompletableFuture<Integer> resume = new TransactionTemplate(txManager).execute(_ -> {
            engine.handleReply(SagaStepReply.succeeded(
                    sagaId, TestTokens.TENANT, Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                    1, UUID.randomUUID(), "c-race-1"));
            Integer owner = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
            CompletableFuture<Integer> request = CompletableFuture.supplyAsync(() -> {
                try {
                    return mvc.perform(post("/api/v1/sagas/{id}/resume", sagaId)
                                    .header(HttpHeaders.AUTHORIZATION, adminToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"reason\":\"Review approved\"}"))
                            .andExpect(jsonPath("$.errorCode").value("SAGA_CONCURRENT_UPDATE"))
                            .andReturn().getResponse().getStatus();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            awaitBlockedBy(owner);
            return request;
        });

        assertThat(resume.get(30, TimeUnit.SECONDS)).isEqualTo(409);

        mvc.perform(post("/api/v1/sagas/{id}/resume", sagaId)
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Review approved\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("RUNNING"))
                .andExpect(jsonPath("$.data.currentStep").value("SUBMIT_ORDER"));
    }

    private void awaitBlockedBy(Integer owner) {
        long giveUpAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < giveUpAt) {
            Integer blocked = jdbc.queryForObject(
                    "SELECT count(*) FROM pg_locks WHERE NOT granted AND ? = ANY(pg_blocking_pids(pid))",
                    Integer.class, owner);
            if (blocked != null && blocked > 0) {
                return;
            }
            try {
                TimeUnit.MILLISECONDS.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                fail("Interrupted while waiting for the resume request to block");
            }
        }
        fail("The resume request never blocked on the reply transaction");
    }
}
