package com.opencrm.order.saga;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.KafkaInbox;
import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.order.licence.JdbcLicenceDeterminationRepository;
import com.opencrm.order.saga.config.SagaProperties;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.engine.SagaDeadlineSweeper;
import com.opencrm.order.saga.model.Q2rSagaStep;
import com.opencrm.order.saga.model.SagaCommand;
import com.opencrm.order.saga.model.SagaHoldReason;
import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.model.SagaStepDirection;
import com.opencrm.order.saga.model.SagaStepLogEntry;
import com.opencrm.order.saga.model.SagaStepOutcome;
import com.opencrm.order.saga.model.SagaStepReply;
import com.opencrm.order.saga.model.StepClass;
import com.opencrm.order.saga.persistence.JdbcSagaRepository;
import com.opencrm.order.saga.persistence.SagaOptimisticLockException;
import com.opencrm.order.saga.persistence.SagaTenantMismatchException;
import com.opencrm.order.saga.port.DefaultContractRequirementPolicy;
import com.opencrm.order.saga.support.FaultInjectingSagaCommandPort;
import com.opencrm.order.saga.support.MutableClock;
import com.opencrm.order.saga.support.SagaTestFixtures;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-505 / DRG-506 §8 PostgreSQL Testcontainers integration suite exercising real Flyway {@code V1_1 + V1_2} DDL,
 * real {@link JdbcSagaRepository}, real {@link KafkaInbox} ({@code orders.processed_events}), real
 * {@code FOR UPDATE SKIP LOCKED} deadline sweeping, restart recovery (forward & compensation), parameterized
 * per-step timeouts, optimistic locking, holds, and cross-tenant isolation.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-505: PostgreSQL persistence, restart recovery, timeout & fault-injection integration suite")
class Q2rSagaFaultInjectionIntegrationTest {

    private static final Instant BASE_TIME = Instant.parse("2026-12-07T15:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static HikariDataSource dataSource;
    private static JdbcTemplate jdbcTemplate;
    private static PlatformTransactionManager txManager;
    private static TransactionTemplate tx;
    private static ObjectMapper objectMapper;

    private MutableClock clock;
    private SagaProperties properties;
    private FaultInjectingSagaCommandPort commandPort;
    private JdbcSagaRepository repository;
    private QuoteToRevenueSagaEngine engine;
    private SagaDeadlineSweeper sweeper;

    @BeforeAll
    static void initDatabase() {
        String baseUrl = POSTGRES.getJdbcUrl();
        String jdbcUrl = baseUrl + (baseUrl.contains("?") ? "&" : "?") + "currentSchema=orders";
        Flyway.configure()
                .dataSource(jdbcUrl, POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .schemas("orders")
                .defaultSchema("orders")
                .baselineOnMigrate(false)
                .load()
                .migrate();

        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl);
        config.setUsername(POSTGRES.getUsername());
        config.setPassword(POSTGRES.getPassword());
        config.setSchema("orders");
        config.setMaximumPoolSize(6);
        dataSource = new HikariDataSource(config);
        jdbcTemplate = new JdbcTemplate(dataSource);
        txManager = new DataSourceTransactionManager(dataSource);
        tx = new TransactionTemplate(txManager);
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    }

    @AfterAll
    static void closeDataSource() {
        if (dataSource != null) {
            dataSource.close();
        }
    }

    @BeforeEach
    void resetState() {
        jdbcTemplate.execute("TRUNCATE TABLE orders.saga_held_replies, orders.order_cancellation_fences, orders.saga_step_log, orders.saga_instance, orders.processed_events, orders.outbox_events RESTART IDENTITY CASCADE");
        clock = new MutableClock(BASE_TIME);
        properties = defaultProperties(1);
        commandPort = new FaultInjectingSagaCommandPort();
        bootFreshRuntime();
    }

    /** Instantiates brand-new repository, inbox, engine and sweeper over the same PostgreSQL DB to simulate restart. */
    private void bootFreshRuntime() {
        repository = new JdbcSagaRepository(jdbcTemplate, objectMapper);
        KafkaInbox kafkaInbox = new KafkaInbox(jdbcTemplate);
        engine = new QuoteToRevenueSagaEngine(
                repository,
                kafkaInbox::claimKey,
                commandPort,
                new DefaultContractRequirementPolicy(),
                properties,
                objectMapper,
                clock
        );
        sweeper = new SagaDeadlineSweeper(repository, engine, properties, clock);
    }

    private static SagaProperties defaultProperties(int maxRetries) {
        SagaProperties props = new SagaProperties();
        props.setMaxRetries(maxRetries);
        props.setInitialBackoff(Duration.ofSeconds(10));
        props.setBackoffMultiplier(2.0);
        props.setMaxBackoff(Duration.ofMinutes(2));
        props.setSweeperBatchSize(25);
        props.getStepDeadlines().put(Q2rSagaStep.CREATE_CONTRACT.name(), Duration.ofMinutes(15));
        props.getStepDeadlines().put(Q2rSagaStep.SUBMIT_ORDER.name(), Duration.ofMinutes(30));
        props.getStepDeadlines().put(Q2rSagaStep.CREATE_BILLING_SCHEDULE.name(), Duration.ofMinutes(30));
        props.getStepDeadlines().put(Q2rSagaStep.IDENTIFY_OBLIGATIONS.name(), Duration.ofMinutes(30));
        return props;
    }

    @Test
    @DisplayName("end-to-end happy path persists all transitions and step logs in PostgreSQL")
    void endToEndHappyPath() {
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-pg-happy", "tenant-a", true);
        SagaInstance started = tx.execute(_ -> engine.startFromQuoteAccepted(event, "evt-happy-1", "evt-happy-1"));
        assertThat(started).isNotNull();
        assertThat(started.state()).isEqualTo(SagaState.RUNNING);

        SagaInstance state = started;
        for (Q2rSagaStep step : Q2rSagaStep.values()) {
            SagaCommand cmd = commandPort.latestCommand(started.id());
            assertThat(cmd.step()).isEqualTo(step);
            assertThat(cmd.commandName()).isEqualTo(step.forwardCommand());
            commandPort.applyForwardEffect(cmd);
            state = tx.execute(_ -> engine.handleReply(SagaStepReply.succeeded(
                    started.id(), "tenant-a", step, SagaStepDirection.FORWARD,
                    cmd.attempt(), cmd.commandId(), "reply-" + step.name())));
        }

        assertThat(state.state()).isEqualTo(SagaState.COMPLETED);
        assertThat(state.completedSteps()).containsExactly(Q2rSagaStep.values());

        SagaInstance fromDb = repository.findByQuoteIdAndTenantId("quote-pg-happy", "tenant-a").orElseThrow();
        assertThat(fromDb.state()).isEqualTo(SagaState.COMPLETED);
        assertThat(fromDb.version()).isEqualTo(4L);

        List<SagaStepLogEntry> logs = repository.findStepLogsBySagaIdAndTenantId(started.id(), "tenant-a");
        assertThat(logs).hasSize(8); // 4 DISPATCHED + 4 SUCCEEDED
        assertThat(logs).allSatisfy(l -> assertThat(l.correlationId()).isEqualTo("quote-pg-happy"));
    }

    @Test
    @DisplayName("duplicate QuoteAccepted & duplicate/stale replies against real KafkaInbox produce zero duplicate commands")
    void duplicateQuoteAcceptedAndDuplicateRepliesProduceZeroDuplicates() {
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-pg-dup", "tenant-a", true);
        SagaInstance first = tx.execute(_ -> engine.startFromQuoteAccepted(event, "evt-dup-pg-1", "evt-dup-pg-1"));

        // 1. Exact same eventId (KafkaInbox ON CONFLICT DO NOTHING catches it)
        SagaInstance dupInbox = tx.execute(_ -> engine.startFromQuoteAccepted(event, "evt-dup-pg-1", "evt-dup-pg-1"));
        // 2. Different eventId for same quoteId (DB unique constraint / findByTypeAndCorrelationId catches it)
        SagaInstance dupQuote = tx.execute(_ -> engine.startFromQuoteAccepted(event, "evt-dup-pg-2", "evt-dup-pg-2"));

        assertThat(dupInbox.id()).isEqualTo(first.id());
        assertThat(dupQuote.id()).isEqualTo(first.id());
        assertThat(commandPort.commandsForSaga(first.id())).hasSize(1);

        SagaCommand firstCmd = commandPort.latestCommand(first.id());
        SagaStepReply reply1 = SagaStepReply.succeeded(
                first.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, firstCmd.commandId(), "reply-1");
        SagaInstance advanced = tx.execute(_ -> engine.handleReply(reply1));
        assertThat(advanced.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);

        // Redeliver exact same reply -> claimed in orders.processed_events -> ignored
        SagaInstance dupReply = tx.execute(_ -> engine.handleReply(reply1));
        assertThat(dupReply.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(commandPort.commandsForSaga(first.id())).hasSize(2);

        // Stale reply for CREATE_CONTRACT attempt 2 -> ignored because currentStep is SUBMIT_ORDER
        SagaStepReply stale = SagaStepReply.succeeded(
                first.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                2, UUID.randomUUID(), "reply-stale");
        SagaInstance afterStale = tx.execute(_ -> engine.handleReply(stale));
        assertThat(afterStale.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(commandPort.commandsForSaga(first.id())).hasSize(2);
    }

    @Test
    @DisplayName("restart during execution resumes from persisted current_step without repeating completed steps")
    void restartDuringExecutionResumesWithoutRepeatingSteps() {
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-pg-restart-fwd", "tenant-a", true);
        SagaInstance started = tx.execute(_ -> engine.startFromQuoteAccepted(event, "evt-rf-1", "evt-rf-1"));

        // Complete step 1 (CREATE_CONTRACT) -> engine dispatches SUBMIT_ORDER and commits
        SagaCommand contractCmd = commandPort.latestCommand(started.id());
        tx.execute(_ -> engine.handleReply(SagaStepReply.succeeded(
                started.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, contractCmd.commandId(), "reply-contract")));
        SagaCommand submitCmdBeforeCrash = commandPort.latestCommand(started.id());
        assertThat(submitCmdBeforeCrash.step()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);

        // Simulate process crash & restart with a completely fresh engine + repository over the same PostgreSQL DB
        bootFreshRuntime();

        // Resumed engine reloads persisted state and completes SUBMIT_ORDER -> CREATE_BILLING_SCHEDULE -> IDENTIFY_OBLIGATIONS
        SagaInstance afterSubmit = tx.execute(_ -> engine.handleReply(SagaStepReply.succeeded(
                started.id(), "tenant-a", Q2rSagaStep.SUBMIT_ORDER, SagaStepDirection.FORWARD,
                1, submitCmdBeforeCrash.commandId(), "reply-submit")));
        assertThat(afterSubmit.currentStep()).isEqualTo(Q2rSagaStep.CREATE_BILLING_SCHEDULE);

        SagaCommand billingCmd = commandPort.latestCommand(started.id());
        tx.execute(_ -> engine.handleReply(SagaStepReply.succeeded(
                started.id(), "tenant-a", Q2rSagaStep.CREATE_BILLING_SCHEDULE, SagaStepDirection.FORWARD,
                1, billingCmd.commandId(), "reply-billing")));

        SagaCommand obligationsCmd = commandPort.latestCommand(started.id());
        SagaInstance done = tx.execute(_ -> engine.handleReply(SagaStepReply.succeeded(
                started.id(), "tenant-a", Q2rSagaStep.IDENTIFY_OBLIGATIONS, SagaStepDirection.FORWARD,
                1, obligationsCmd.commandId(), "reply-obligations")));

        assertThat(done.state()).isEqualTo(SagaState.COMPLETED);
        assertThat(commandPort.forwardCommandsForSaga(started.id()))
                .extracting(command -> command.commandName())
                .containsExactly("CREATE_CONTRACT", "SUBMIT_ORDER", "CREATE_BILLING_SCHEDULE", "IDENTIFY_OBLIGATIONS");
    }

    @ParameterizedTest
    @EnumSource(Q2rSagaStep.class)
    @DisplayName("parameterized timeout at EVERY step via real PostgreSQL FOR UPDATE SKIP LOCKED sweeper & EventCorrelation")
    void parameterizedTimeoutAtEveryStep(Q2rSagaStep timeoutStep) {
        properties = defaultProperties(1); // 1 retry before exhausting deadline
        bootFreshRuntime();

        String quoteId = "quote-pg-timeout-" + timeoutStep.name();
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted(quoteId, "tenant-a", true);
        SagaInstance saga = tx.execute(_ -> engine.startFromQuoteAccepted(event, "evt-" + quoteId, "evt-" + quoteId));

        // Succeed every step prior to timeoutStep
        for (Q2rSagaStep step : Q2rSagaStep.values()) {
            if (step == timeoutStep) {
                break;
            }
            SagaCommand cmd = commandPort.latestCommand(saga.id());
            commandPort.applyForwardEffect(cmd);
            final UUID sagaId = saga.id();
            saga = tx.execute(_ -> engine.handleReply(SagaStepReply.succeeded(
                    sagaId, "tenant-a", step, SagaStepDirection.FORWARD,
                    cmd.attempt(), cmd.commandId(), "ok-" + step.name())));
        }
        assertThat(saga.currentStep()).isEqualTo(timeoutStep);

        // Attempt 1 times out -> sweeper schedules attempt 2 with durable retry_ready_at backoff (NOT dispatched yet!)
        int cmdsBeforeTimeout = commandPort.commandsForSaga(saga.id()).size();
        clock.advance(properties.deadlineFor(timeoutStep).plusSeconds(1));
        List<SagaInstance> sweep1 = tx.execute(_ -> sweeper.sweepDueDeadlines());
        assertThat(sweep1).hasSize(1);
        assertThat(sweep1.get(0).state()).isEqualTo(SagaState.RUNNING);
        assertThat(sweep1.get(0).currentAttempt()).isEqualTo(2);
        assertThat(sweep1.get(0).deadlineAt()).isNull();
        assertThat(sweep1.get(0).retryReadyAt()).isEqualTo(clock.instant().plus(properties.backoffForAttempt(2)));
        assertThat(commandPort.commandsForSaga(saga.id())).hasSize(cmdsBeforeTimeout);

        // Sweeping before retry_ready_at expires does NOT dispatch attempt 2
        clock.advance(Duration.ofSeconds(5));
        List<SagaInstance> sweepBeforeBackoff = tx.execute(_ -> sweeper.sweepDueDeadlines());
        assertThat(sweepBeforeBackoff).isEmpty();
        assertThat(commandPort.commandsForSaga(saga.id())).hasSize(cmdsBeforeTimeout);

        // Once retry_ready_at is reached, sweeper dispatches attempt 2 and arms its deadline
        clock.set(sweep1.get(0).retryReadyAt());
        List<SagaInstance> retryDispatched = tx.execute(_ -> sweeper.sweepDueDeadlines());
        assertThat(retryDispatched).hasSize(1);
        assertThat(retryDispatched.get(0).retryReadyAt()).isNull();
        assertThat(retryDispatched.get(0).deadlineAt()).isNotNull();
        assertThat(commandPort.commandsForSaga(saga.id())).hasSize(cmdsBeforeTimeout + 1);

        // Attempt 2 times out -> retries exhausted -> compensate (COMPENSATABLE) or park (PIVOT/RETRIABLE)
        Instant secondDeadline = retryDispatched.get(0).deadlineAt();
        clock.set(secondDeadline.plusSeconds(1));
        List<SagaInstance> sweep2 = tx.execute(_ -> sweeper.sweepDueDeadlines());
        assertThat(sweep2).hasSize(1);
        SagaInstance afterExhaust = sweep2.get(0);

        // Verify every dispatched command (including sweeper-triggered commands) propagated EventCorrelation(quoteId)
        assertThat(commandPort.dispatches())
                .allSatisfy(d -> assertThat(d.activeCorrelation().correlationId()).isEqualTo(quoteId));

        if (timeoutStep.stepClass() == StepClass.COMPENSATABLE) {
            assertThat(afterExhaust.state()).isEqualTo(SagaState.COMPENSATING);
            SagaInstance current = afterExhaust;
            while (current.state() == SagaState.COMPENSATING) {
                SagaCommand compCmd = commandPort.latestCommand(saga.id());
                commandPort.applyCompensationEffect(compCmd);
                final UUID sagaId = saga.id();
                current = tx.execute(_ -> engine.handleReply(SagaStepReply.succeeded(
                        sagaId, "tenant-a", compCmd.step(), SagaStepDirection.COMPENSATION,
                        compCmd.attempt(), compCmd.commandId(), "comp-" + compCmd.step().name())));
            }
            assertThat(current.state()).isEqualTo(SagaState.COMPENSATED);
            assertThat(commandPort.noOpCompensationCount("tenant-a", quoteId, timeoutStep)).isEqualTo(1);
            assertThat(commandPort.hasActiveEffect("tenant-a", quoteId, Q2rSagaStep.CREATE_CONTRACT)).isFalse();
            assertThat(commandPort.hasActiveEffect("tenant-a", quoteId, Q2rSagaStep.SUBMIT_ORDER)).isFalse();

            if (timeoutStep == Q2rSagaStep.SUBMIT_ORDER) {
                assertThat(commandPort.compensationCommandsForSaga(saga.id()))
                        .extracting(sagaCommand -> sagaCommand.commandName())
                        .containsExactly("CANCEL_ORDER", "VOID_CONTRACT");
            } else {
                assertThat(commandPort.compensationCommandsForSaga(saga.id()))
                        .extracting(sagaCommand -> sagaCommand.commandName())
                        .containsExactly("VOID_CONTRACT");
            }
        } else {
            assertThat(afterExhaust.state()).isEqualTo(SagaState.NEEDS_ATTENTION);
            assertThat(afterExhaust.deadlineAt()).isNull();
            assertThat(commandPort.compensationCommandsForSaga(saga.id())).isEmpty();
        }
    }

    @Test
    @DisplayName("restart during compensation resumes remaining reverse compensations without re-compensating completed ones")
    void restartDuringCompensationResumesCleanly() {
        properties = defaultProperties(0);
        bootFreshRuntime();

        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-pg-restart-comp", "tenant-a", true);
        SagaInstance started = tx.execute(_ -> engine.startFromQuoteAccepted(event, "evt-rc-1", "evt-rc-1"));

        // Succeed CREATE_CONTRACT, then fail SUBMIT_ORDER non-retryably -> enters COMPENSATING at SUBMIT_ORDER
        SagaCommand contractCmd = commandPort.latestCommand(started.id());
        commandPort.applyForwardEffect(contractCmd);
        tx.execute(_ -> engine.handleReply(SagaStepReply.succeeded(
                started.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, contractCmd.commandId(), "ok-contract")));

        SagaCommand submitCmd = commandPort.latestCommand(started.id());
        SagaInstance compensating = tx.execute(_ -> engine.handleReply(SagaStepReply.rejected(
                started.id(), "tenant-a", Q2rSagaStep.SUBMIT_ORDER, SagaStepDirection.FORWARD,
                1, submitCmd.commandId(), false, "Inventory unavailable", "rej-submit")));
        assertThat(compensating.state()).isEqualTo(SagaState.COMPENSATING);
        assertThat(compensating.compensationStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);

        // Compensate SUBMIT_ORDER (CANCEL_ORDER) -> succeeds; saga persists compensated_steps=[SUBMIT_ORDER], compensation_step=CREATE_CONTRACT
        SagaCommand cancelOrderCmd = commandPort.latestCommand(started.id());
        assertThat(cancelOrderCmd.commandName()).isEqualTo("CANCEL_ORDER");
        commandPort.applyCompensationEffect(cancelOrderCmd);
        SagaInstance midComp = tx.execute(_ -> engine.handleReply(SagaStepReply.succeeded(
                started.id(), "tenant-a", Q2rSagaStep.SUBMIT_ORDER, SagaStepDirection.COMPENSATION,
                1, cancelOrderCmd.commandId(), "ok-cancel-order")));
        assertThat(midComp.state()).isEqualTo(SagaState.COMPENSATING);
        assertThat(midComp.compensatedSteps()).containsExactly(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(midComp.compensationStep()).isEqualTo(Q2rSagaStep.CREATE_CONTRACT);

        SagaCommand voidContractCmdBeforeCrash = commandPort.latestCommand(started.id());
        assertThat(voidContractCmdBeforeCrash.commandName()).isEqualTo("VOID_CONTRACT");

        // Simulate crash & restart with fresh runtime over the same PostgreSQL DB
        bootFreshRuntime();

        // Resumed engine completes VOID_CONTRACT -> ends in COMPENSATED without ever re-running CANCEL_ORDER
        commandPort.applyCompensationEffect(voidContractCmdBeforeCrash);
        SagaInstance finished = tx.execute(_ -> engine.handleReply(SagaStepReply.succeeded(
                started.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.COMPENSATION,
                1, voidContractCmdBeforeCrash.commandId(), "ok-void-contract")));

        assertThat(finished.state()).isEqualTo(SagaState.COMPENSATED);
        assertThat(finished.compensatedSteps()).containsExactly(Q2rSagaStep.SUBMIT_ORDER, Q2rSagaStep.CREATE_CONTRACT);
        assertThat(commandPort.compensationCommandsForSaga(started.id()))
                .extracting(command -> command.commandName())
                .containsExactly("CANCEL_ORDER", "VOID_CONTRACT");
        assertThat(commandPort.hasActiveEffect("tenant-a", "quote-pg-restart-comp", Q2rSagaStep.CREATE_CONTRACT)).isFalse();
    }

    @Test
    @DisplayName("failed compensation (rejection or timeout) parks saga in NEEDS_ATTENTION (ADR-027 D-05)")
    void failedCompensationParksInNeedsAttention() {
        properties = defaultProperties(0);
        bootFreshRuntime();

        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-pg-comp-park", "tenant-a", true);
        SagaInstance started = tx.execute(_ -> engine.startFromQuoteAccepted(event, "evt-cp-1", "evt-cp-1"));
        SagaCommand contractCmd = commandPort.latestCommand(started.id());
        tx.execute(_ -> engine.handleReply(SagaStepReply.rejected(
                started.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, contractCmd.commandId(), false, "Contract rejected", "rej-c")));

        // Advance clock past compensation deadline -> sweeper parks saga in NEEDS_ATTENTION
        clock.advance(properties.deadlineFor(Q2rSagaStep.CREATE_CONTRACT).plusSeconds(1));
        List<SagaInstance> swept = tx.execute(_ -> sweeper.sweepDueDeadlines());
        assertThat(swept).hasSize(1);
        assertThat(swept.get(0).state()).isEqualTo(SagaState.NEEDS_ATTENTION);
        assertThat(swept.get(0).deadlineAt()).isNull();

        List<SagaStepLogEntry> logs = repository.findStepLogsBySagaId(started.id());
        assertThat(logs).anySatisfy(l -> assertThat(l.outcome()).isEqualTo(SagaStepOutcome.PARKED));
    }

    @Test
    @DisplayName("ON_HOLD pauses without sweeper expiry and resumes with preserved deadline (ADR-027 D-06)")
    void holdPausesAndResumesInPostgres() {
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-pg-hold", "tenant-a", false);
        SagaInstance started = tx.execute(_ -> engine.startFromQuoteAccepted(event, "evt-h-1", "evt-h-1"));

        clock.advance(Duration.ofMinutes(10));
        SagaInstance held = tx.execute(_ -> engine.placeHold(
                started.id(), "tenant-a", SagaHoldReason.CREDIT, "user:credit-ops", "Credit review"));
        assertThat(held.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(held.deadlineAt()).isNull();

        clock.advance(Duration.ofHours(6));
        List<SagaInstance> sweptWhileHeld = tx.execute(_ -> sweeper.sweepDueDeadlines());
        assertThat(sweptWhileHeld).isEmpty();

        SagaInstance resumed = tx.execute(_ -> engine.releaseHold(
                started.id(), "tenant-a", "user:credit-ops", "Credit approved"));
        assertThat(resumed.state()).isEqualTo(SagaState.RUNNING);
        assertThat(resumed.currentAttempt()).isEqualTo(1);
        assertThat(resumed.deadlineAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(20)));
    }

    @Test
    @DisplayName("PostgreSQL optimistic locking and FOR UPDATE SKIP LOCKED prevent concurrent double-sweeps")
    void optimisticLockAndSkipLockedConcurrency() throws Exception {
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-pg-conc", "tenant-a", false);
        SagaInstance started = tx.execute(_ -> engine.startFromQuoteAccepted(event, "evt-conc-1", "evt-conc-1"));

        // Optimistic lock check against real PostgreSQL row version
        tx.executeWithoutResult(_ -> repository.updateWithOptimisticLock(started, 0L));
        assertThatThrownBy(() -> tx.executeWithoutResult(_ -> repository.updateWithOptimisticLock(started, 0L)))
                .isInstanceOf(SagaOptimisticLockException.class);

        // FOR UPDATE SKIP LOCKED check: tx1 holds lock on due saga; concurrent tx2 skips it and gets empty list
        clock.advance(Duration.ofHours(2));
        CountDownLatch tx1Locked = new CountDownLatch(1);
        CountDownLatch releaseTx1 = new CountDownLatch(1);

        var executor = Executors.newSingleThreadExecutor();
        try {
            Future<List<SagaInstance>> tx1Future = executor.submit(() -> tx.execute(_ -> {
                List<SagaInstance> leased = repository.leaseDueSagasForSweep(clock.instant(), 10);
                tx1Locked.countDown();
                try {
                    assertThat(releaseTx1.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return leased;
            }));

            assertThat(tx1Locked.await(5, TimeUnit.SECONDS)).isTrue();
            List<SagaInstance> tx2Leased = tx.execute(_ -> repository.leaseDueSagasForSweep(clock.instant(), 10));
            assertThat(tx2Leased).as("concurrent sweeper must skip locked row").isEmpty();

            releaseTx1.countDown();
            List<SagaInstance> tx1Leased = tx1Future.get(5, TimeUnit.SECONDS);
            assertThat(tx1Leased).hasSize(1);
            assertThat(tx1Leased.get(0).id()).isEqualTo(started.id());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("cross-tenant isolation: tenant B fault/timeout/queries never affect or reveal tenant A saga")
    void crossTenantIsolationInPostgres() {
        properties = defaultProperties(0);
        bootFreshRuntime();

        QuoteAcceptedEvent eventA = SagaTestFixtures.quoteAccepted("quote-tenant-a", "tenant-a", true);
        QuoteAcceptedEvent eventB = SagaTestFixtures.quoteAccepted("quote-tenant-b", "tenant-b", true);

        SagaInstance sagaA = tx.execute(_ -> engine.startFromQuoteAccepted(eventA, "evt-ta", "evt-ta"));
        SagaInstance sagaB = tx.execute(_ -> engine.startFromQuoteAccepted(eventB, "evt-tb", "evt-tb"));

        // Tenant B fails & compensates its saga
        SagaCommand cmdB = commandPort.latestCommand(sagaB.id());
        tx.execute(_ -> engine.handleReply(SagaStepReply.rejected(
                sagaB.id(), "tenant-b", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, cmdB.commandId(), false, "Tenant B error", "rej-b")));
        SagaCommand compB = commandPort.latestCommand(sagaB.id());
        SagaInstance compensatedB = tx.execute(_ -> engine.handleReply(SagaStepReply.succeeded(
                sagaB.id(), "tenant-b", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.COMPENSATION,
                1, compB.commandId(), "comp-b")));
        assertThat(compensatedB.state()).isEqualTo(SagaState.COMPENSATED);

        // Tenant B cannot query or mutate Tenant A's saga or step logs
        assertThat(repository.findByIdAndTenantId(sagaA.id(), "tenant-b")).isEmpty();
        assertThat(repository.findByQuoteIdAndTenantId("quote-tenant-a", "tenant-b")).isEmpty();
        assertThat(repository.findStepLogsBySagaIdAndTenantId(sagaA.id(), "tenant-b")).isEmpty();
        assertThat(repository.findByStateAndTenantId(SagaState.RUNNING, "tenant-b")).isEmpty();

        SagaCommand cmdA = commandPort.latestCommand(sagaA.id());
        assertThatThrownBy(() -> tx.execute(_ -> engine.handleReply(SagaStepReply.rejected(
                sagaA.id(), "tenant-b", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, cmdA.commandId(), false, "Cross-tenant spoof", "spoof"))))
                .isInstanceOf(SagaTenantMismatchException.class);

        // Tenant A's saga still completes cleanly
        SagaInstance currentA = sagaA;
        for (Q2rSagaStep step : Q2rSagaStep.values()) {
            SagaCommand cmd = commandPort.latestCommand(sagaA.id());
            currentA = tx.execute(_ -> engine.handleReply(SagaStepReply.succeeded(
                    sagaA.id(), "tenant-a", step, SagaStepDirection.FORWARD,
                    cmd.attempt(), cmd.commandId(), "ok-a-" + step.name())));
        }
        assertThat(currentA.state()).isEqualTo(SagaState.COMPLETED);
        assertThat(repository.findByStateAndTenantId(SagaState.COMPLETED, "tenant-a")).hasSize(1);
        assertThat(repository.findByStateAndTenantId(SagaState.COMPENSATED, "tenant-b")).hasSize(1);
    }

    @Test
    @DisplayName("cross-tenant QuoteAccepted duplicate and MISSING_SOURCE_DATA repair are rejected in PostgreSQL without mutating tenant A")
    void crossTenantQuoteAcceptedDuplicateAndRepairRejectedInPostgres() {
        // 1. Tenant A saga starts ON_HOLD (MISSING_SOURCE_DATA) with null lineItems
        QuoteAcceptedEvent missingLinesA = SagaTestFixtures.quoteAcceptedWithoutLineItems("quote-pg-hold-a", "tenant-a");
        SagaInstance heldA = tx.execute(_ -> engine.startFromQuoteAccepted(missingLinesA, "evt-pg-hold-a-1", "evt-pg-hold-a-1"));
        assertThat(heldA).isNotNull();
        String originalPayloadA = heldA.payloadJson();
        assertThat(heldA.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(heldA.holdReason()).isEqualTo(SagaHoldReason.MISSING_SOURCE_DATA);
        assertThat(commandPort.commandsForSaga(heldA.id())).isEmpty();

        // Cross-tenant re-emit with lineItems MUST fail with SagaTenantMismatchException and roll back cleanly
        QuoteAcceptedEvent spoofRepairB = SagaTestFixtures.quoteAccepted("quote-pg-hold-a", "tenant-b", false);
        assertThatThrownBy(() -> tx.execute(_ -> engine.startFromQuoteAccepted(
                spoofRepairB, "evt-pg-spoof-repair-b", "evt-pg-spoof-repair-b")))
                .isInstanceOf(SagaTenantMismatchException.class);

        SagaInstance persistedHeldA = repository.findByIdAndTenantId(heldA.id(), "tenant-a").orElseThrow();
        assertThat(persistedHeldA.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(persistedHeldA.holdReason()).isEqualTo(SagaHoldReason.MISSING_SOURCE_DATA);
        assertThat(persistedHeldA.payloadJson()).isEqualTo(originalPayloadA);
        assertThat(commandPort.commandsForSaga(heldA.id())).isEmpty();

        // Same-tenant (tenant-a) repair releases hold and dispatches SUBMIT_ORDER cleanly
        QuoteAcceptedEvent validRepairA = SagaTestFixtures.quoteAccepted("quote-pg-hold-a", "tenant-a", false);
        SagaInstance resumedA = tx.execute(_ -> engine.startFromQuoteAccepted(validRepairA, "evt-pg-repair-a-2", "evt-pg-repair-a-2"));
        assertThat(resumedA).isNotNull();
        assertThat(resumedA.id()).isEqualTo(heldA.id());
        assertThat(resumedA.state()).isEqualTo(SagaState.RUNNING);
        assertThat(resumedA.holdReason()).isNull();
        assertThat(resumedA.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(commandPort.commandsForSaga(heldA.id())).hasSize(1);

        // 2. Cross-tenant duplicate QuoteAccepted for active tenant-a saga MUST fail without affecting tenant-a
        QuoteAcceptedEvent spoofDupB = SagaTestFixtures.quoteAccepted("quote-pg-hold-a", "tenant-b", true);
        assertThatThrownBy(() -> tx.execute(_ -> engine.startFromQuoteAccepted(
                spoofDupB, "evt-pg-spoof-dup-b", "evt-pg-spoof-dup-b")))
                .isInstanceOf(SagaTenantMismatchException.class);
        assertThatThrownBy(() -> tx.execute(_ -> engine.startFromQuoteAccepted(
                spoofDupB, "evt-pg-repair-a-2", "evt-pg-repair-a-2")))
                .isInstanceOf(SagaTenantMismatchException.class);

        SagaInstance stillRunningA = repository.findByIdAndTenantId(heldA.id(), "tenant-a").orElseThrow();
        assertThat(stillRunningA.state()).isEqualTo(SagaState.RUNNING);
        assertThat(stillRunningA.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(commandPort.commandsForSaga(heldA.id())).hasSize(1);
    }

    @Test
    @DisplayName("DRG-1018 #3: durable retry_ready_at backoff survives restart and uses FOR UPDATE SKIP LOCKED")
    void durableRetryBackoffSurvivesRestartAndUsesSkipLockedInPostgres() throws Exception {
        properties = defaultProperties(2);
        bootFreshRuntime();

        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-pg-backoff", "tenant-a", true);
        SagaInstance started = tx.execute(_ -> engine.startFromQuoteAccepted(event, "evt-bo-pg-1", "evt-bo-pg-1"));
        SagaCommand cmd1 = commandPort.latestCommand(started.id());

        // Retryable rejection persists retry_ready_at = now + 10s without dispatching attempt 2
        SagaInstance scheduled = tx.execute(_ -> engine.handleReply(SagaStepReply.rejected(
                started.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, cmd1.commandId(), true, "Downstream busy", "rej-bo-1")));
        assertThat(scheduled.currentAttempt()).isEqualTo(2);
        assertThat(scheduled.deadlineAt()).isNull();
        assertThat(scheduled.retryReadyAt()).isEqualTo(BASE_TIME.plusSeconds(10));
        assertThat(commandPort.commandsForSaga(started.id())).hasSize(1);

        // Simulate process restart before backoff expires
        bootFreshRuntime();
        clock.advance(Duration.ofSeconds(9));
        List<SagaInstance> beforeBackoff = tx.execute(_ -> sweeper.sweepDueRetries());
        assertThat(beforeBackoff).isEmpty();
        assertThat(commandPort.commandsForSaga(started.id())).hasSize(1);

        // At +10s, verify FOR UPDATE SKIP LOCKED prevents concurrent double-dispatch across two transactions
        clock.advance(Duration.ofSeconds(1));
        CountDownLatch tx1Locked = new CountDownLatch(1);
        CountDownLatch releaseTx1 = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try {
            Future<List<SagaInstance>> tx1Future = executor.submit(() -> tx.execute(_ -> {
                List<SagaInstance> leased = repository.leaseDueRetriesForSweep(clock.instant(), 10);
                tx1Locked.countDown();
                try {
                    assertThat(releaseTx1.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return leased;
            }));
            assertThat(tx1Locked.await(5, TimeUnit.SECONDS)).isTrue();
            List<SagaInstance> tx2Retries = tx.execute(_ -> repository.leaseDueRetriesForSweep(clock.instant(), 10));
            assertThat(tx2Retries).isEmpty();
            releaseTx1.countDown();
            assertThat(tx1Future.get(5, TimeUnit.SECONDS)).hasSize(1);
        } finally {
            executor.shutdownNow();
        }

        List<SagaInstance> dispatched = tx.execute(_ -> sweeper.sweepDueRetries());
        assertThat(dispatched).hasSize(1);
        assertThat(dispatched.get(0).retryReadyAt()).isNull();
        assertThat(dispatched.get(0).deadlineAt()).isNotNull();
        assertThat(commandPort.commandsForSaga(started.id())).hasSize(2);
    }

    @Test
    @DisplayName("DRG-1018 #4: manual releaseHold rejected in PostgreSQL while MISSING_SOURCE_DATA lacks lineItems")
    void manualReleaseHoldRejectedInPostgresWhileMissingSourceData() {
        QuoteAcceptedEvent missingLines = SagaTestFixtures.quoteAcceptedWithoutLineItems("quote-pg-no-manual-rel", "tenant-a");
        SagaInstance held = tx.execute(_ -> engine.startFromQuoteAccepted(missingLines, "evt-nmr-1", "evt-nmr-1"));
        assertThat(held.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(held.holdReason()).isEqualTo(SagaHoldReason.MISSING_SOURCE_DATA);

        assertThatThrownBy(() -> tx.execute(_ -> engine.releaseHold(
                held.id(), "tenant-a", "user:ops", "Should be rejected")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MISSING_SOURCE_DATA");

        SagaInstance reloaded = repository.findById(held.id()).orElseThrow();
        assertThat(reloaded.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(reloaded.holdReason()).isEqualTo(SagaHoldReason.MISSING_SOURCE_DATA);
        assertThat(commandPort.commandsForSaga(held.id())).isEmpty();
    }

    @Test
    @DisplayName("DRG-1018 #5: replies arriving while ON_HOLD persist in orders.saga_held_replies, survive restart, and replay on releaseHold")
    void heldRepliesPersistAcrossRestartAndReplayOnReleaseHoldInPostgres() {
        QuoteAcceptedEvent event = SagaTestFixtures.quoteAccepted("quote-pg-held-reply", "tenant-a", true);
        SagaInstance started = tx.execute(_ -> engine.startFromQuoteAccepted(event, "evt-hr-pg-1", "evt-hr-pg-1"));
        SagaCommand contractCmd = commandPort.latestCommand(started.id());

        tx.execute(_ -> engine.placeHold(
                started.id(), "tenant-a", SagaHoldReason.CREDIT, "user:credit-ops", "Hold during contract step"));

        // Participant completes CREATE_CONTRACT while saga is ON_HOLD
        SagaStepReply replyDuringHold = SagaStepReply.succeeded(
                started.id(), "tenant-a", Q2rSagaStep.CREATE_CONTRACT, SagaStepDirection.FORWARD,
                1, contractCmd.commandId(), "reply-during-hold-pg");
        tx.execute(_ -> engine.handleReply(replyDuringHold));
        // Duplicate delivery while still held is idempotent
        tx.execute(_ -> engine.handleReply(replyDuringHold));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM orders.saga_held_replies WHERE saga_id = ?",
                Integer.class, started.id())).isEqualTo(1);

        // Simulate crash & restart before operator releases hold
        bootFreshRuntime();

        SagaInstance resumed = tx.execute(_ -> engine.releaseHold(
                started.id(), "tenant-a", "user:credit-ops", "Credit cleared"));
        assertThat(resumed.state()).isEqualTo(SagaState.RUNNING);
        assertThat(resumed.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(resumed.completedSteps()).containsExactly(Q2rSagaStep.CREATE_CONTRACT);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM orders.saga_held_replies WHERE saga_id = ?",
                Integer.class, started.id())).isZero();
        assertThat(commandPort.forwardCommandsForSaga(started.id()))
                .extracting(command -> command.commandName())
                .containsExactly("CREATE_CONTRACT", "SUBMIT_ORDER");
    }

    @ParameterizedTest
    @MethodSource("com.opencrm.order.saga.HeldReplyRace#postgresScenarios")
    void heldReplyAndReleaseSerialize(Q2rSagaStep step, SagaStepDirection direction,
                                      HeldReplyRace.Release release, HeldReplyRace.First first) throws Exception {
        var race = new HeldReplyRace(repository, new KafkaInbox(jdbcTemplate)::claimKey,
                commandPort, properties, objectMapper, clock,
                work -> tx.executeWithoutResult(_ -> {
                    jdbcTemplate.execute("SET LOCAL lock_timeout = '10s'");
                    work.run();
                }),
                () -> jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Long.class),
                (owner, waiter) -> jdbcTemplate.queryForObject(
                        "SELECT ?::int = ANY(pg_blocking_pids(?::int))", Boolean.class, owner, waiter),
                key -> jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM orders.processed_events WHERE consumer_group = ? AND event_id = ?",
                        Integer.class, properties.getReplyInboxNamespace(), key));
        race.verify(step, direction, release, first, new JdbcLicenceDeterminationRepository(jdbcTemplate));
    }

    @ParameterizedTest
    @EnumSource(value = Q2rSagaStep.class, names = {"CREATE_CONTRACT", "SUBMIT_ORDER"})
    void staleManualSnapshotCannotLoseBufferedReply(Q2rSagaStep step) {
        var event = SagaTestFixtures.quoteAccepted("snapshot", "tenant-a", step == Q2rSagaStep.CREATE_CONTRACT);
        var started = tx.execute(_ -> engine.startFromQuoteAccepted(event, "snapshot", "snapshot"));
        UUID id = started.id();
        var held = tx.execute(_ -> engine.placeHold(id, "tenant-a", SagaHoldReason.MANUAL, "ops", "review"));
        var reply = SagaStepReply.succeeded(id, "tenant-a", step, SagaStepDirection.FORWARD, 1,
                commandPort.latestCommand(id).commandId(), "reply");

        // SagaObservabilityService reads the tenant-scoped row before calling the engine at SERIALIZABLE.
        var manual = new TransactionTemplate(txManager);
        manual.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
        var participant = new TransactionTemplate(txManager);
        participant.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThatThrownBy(() -> manual.executeWithoutResult(_ -> {
            assertThat(repository.findByIdAndTenantId(id, "tenant-a")).contains(held);
            participant.executeWithoutResult(_ -> engine.handleReply(reply));
            engine.manualResume(id, "tenant-a", "ops", "approved");
        })).rootCause().isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("40001"));

        assertThat(repository.findById(id)).contains(held);
        assertThat(repository.findHeldReplies(id)).containsExactly(reply);
        manual.executeWithoutResult(_ -> engine.manualResume(id, "tenant-a", "ops", "retry"));
        assertThat(repository.findHeldReplies(id)).isEmpty();
        assertThat(repository.findById(id).orElseThrow().completedSteps()).containsExactly(step);
        assertThat(commandPort.commandsForSaga(id)).hasSize(2);
        assertThat(commandPort.latestCommand(id).step()).isEqualTo(step == Q2rSagaStep.CREATE_CONTRACT
                ? Q2rSagaStep.SUBMIT_ORDER : Q2rSagaStep.CREATE_BILLING_SCHEDULE);
    }
}
