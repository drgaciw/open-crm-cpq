package com.opencrm.order.licence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.order.domain.OrderHoldReason;
import com.opencrm.order.saga.config.SagaProperties;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.model.SagaHoldReason;
import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.port.DefaultContractRequirementPolicy;
import com.opencrm.order.saga.support.FaultInjectingSagaCommandPort;
import com.opencrm.order.saga.support.InMemorySagaRepository;
import com.opencrm.order.saga.support.MutableClock;
import com.opencrm.order.saga.support.SagaTestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
@DisplayName("DRG-495: deterministic licence determination, LicenseRequired event, and ADR-027 D-06 EXPORT_LICENCE saga hold")
class LicenseDeterminationServiceTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    private MutableClock clock;
    private InMemoryLicenceRepository licenceRepo;
    private InMemorySagaRepository sagaRepo;
    private QuoteToRevenueSagaEngine sagaEngine;
    private List<Object> publishedEvents;
    private LicenseDeterminationService service;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
        licenceRepo = new InMemoryLicenceRepository();
        sagaRepo = new InMemorySagaRepository();
        sagaEngine = new QuoteToRevenueSagaEngine(
                sagaRepo,
                (ns, key) -> true,
                new FaultInjectingSagaCommandPort(),
                new DefaultContractRequirementPolicy(),
                new SagaProperties(),
                new ObjectMapper().registerModule(new JavaTimeModule()),
                clock
        );
        publishedEvents = new ArrayList<>();
        ApplicationEventPublisher publisher = publishedEvents::add;
        service = new LicenseDeterminationService(licenceRepo, sagaEngine, publisher, null, clock);
    }

    @Test
    @DisplayName("OrderHoldReason exposes EXPORT_LICENCE alongside SagaHoldReason.EXPORT_LICENCE")
    void holdReasonEnumsAlign() {
        assertThat(OrderHoldReason.valueOf("EXPORT_LICENCE")).isEqualTo(OrderHoldReason.EXPORT_LICENCE);
        assertThat(SagaHoldReason.valueOf("EXPORT_LICENCE")).isEqualTo(SagaHoldReason.EXPORT_LICENCE);
    }

    @Test
    @DisplayName("matching rule wins deterministically by priority then ruleCode, emits LicenseRequiredEvent, and pauses saga with zero retry burn or compensation")
    void licenceRequiredPausesSagaAndClearanceResumesIt() {
        // Lower-priority (higher number) rule inserted first to prove priority + ruleCode sorting
        licenceRepo.saveRule(rule(TENANT_A, "R-200-FALLBACK", "5A002*", null, "CN", null,
                "BIS_ENC", "US_BIS", "Fallback encryption rule", 200, true));
        licenceRepo.saveRule(rule(TENANT_A, "R-010-B", "5A002*", "ENCRYPTION", "CN", "GOVERNMENT",
                "BIS_IVL", "US_BIS", "Tie-break B", 10, true));
        licenceRepo.saveRule(rule(TENANT_A, "R-010-A", "5A002*", "ENCRYPTION", "CN", "GOVERNMENT",
                "BIS_IVL", "US_BIS", "High-priority individual validated licence required for gov encryption export to CN", 10, true));
        // Inactive higher-priority rule must be ignored
        licenceRepo.saveRule(rule(TENANT_A, "R-001-INACTIVE", "*", null, "*", null,
                "NEVER", "US_BIS", "Inactive rule", 1, false));
        // Another tenant's rule must never bleed
        licenceRepo.saveRule(rule(TENANT_B, "R-000-OTHER", "*", null, "*", null,
                "OTHER", "EU_EC", "Other tenant rule", 0, true));

        QuoteAcceptedEvent accepted = SagaTestFixtures.quoteAccepted("Q-495-1", TENANT_A, false);
        SagaInstance running = sagaEngine.startFromQuoteAccepted(accepted, "evt-495-1", "cause-495-1");
        int attemptsBeforeHold = running.currentAttempt();
        UUID orderId = UUID.randomUUID();

        OrderLicenceDetermination determined = service.determineLicense(
                TENANT_A,
                orderId,
                running.id(),
                "cn",
                List.of(new LicenceItem("PROD-CRYPTO-1", "5A002.a.1", "ENCRYPTION", "GOVERNMENT"))
        );

        assertThat(determined.status()).isEqualTo(LicenceDeterminationStatus.LICENCE_REQUIRED);
        assertThat(determined.destinationCountry()).isEqualTo("CN");
        assertThat(determined.matchedRuleCode()).isEqualTo("R-010-A");
        assertThat(determined.licenceType()).isEqualTo("BIS_IVL");
        assertThat(determined.authority()).isEqualTo("US_BIS");
        assertThat(determined.explanation()).contains("individual validated licence");

        // LicenseRequiredEvent emitted with full metadata
        assertThat(publishedEvents).singleElement().isInstanceOfSatisfying(LicenseRequiredEvent.class, evt -> {
            assertThat(evt.orderId()).isEqualTo(orderId);
            assertThat(evt.sagaId()).isEqualTo(running.id());
            assertThat(evt.tenantId()).isEqualTo(TENANT_A);
            assertThat(evt.matchedRuleCode()).isEqualTo("R-010-A");
            assertThat(evt.licenceType()).isEqualTo("BIS_IVL");
            assertThat(evt.authority()).isEqualTo("US_BIS");
            assertThat(evt.explanation()).isEqualTo(determined.explanation());
        });

        // ADR-027 D-06: saga paused ON_HOLD with EXPORT_LICENCE, zero retry burn, zero compensation
        SagaInstance held = sagaRepo.findById(running.id()).orElseThrow();
        assertThat(held.state()).isEqualTo(SagaState.ON_HOLD);
        assertThat(held.holdReason()).isEqualTo(SagaHoldReason.EXPORT_LICENCE);
        assertThat(held.currentAttempt()).isEqualTo(attemptsBeforeHold);
        assertThat(held.compensatedSteps()).isEmpty();
        assertThat(held.remainingDeadlineMs()).isNotNull().isPositive();

        // Tenant-scoped read returns explanation; foreign tenant receives 404 exception
        OrderLicenceDetermination fetched = service.getLicenseRequirement(TENANT_A, orderId);
        assertThat(fetched.matchedRuleCode()).isEqualTo("R-010-A");
        assertThatThrownBy(() -> service.getLicenseRequirement(TENANT_B, orderId))
                .isInstanceOf(LicenceDeterminationNotFoundException.class);

        // Recording clearance transitions to CLEARED_BY_LICENCE and resumes the saga cleanly
        clock.advance(Duration.ofHours(1));
        OrderLicenceDetermination cleared = service.recordLicenceClearance(
                TENANT_A, orderId, "BIS-2026-998877", "user:compliance-officer-1");

        assertThat(cleared.status()).isEqualTo(LicenceDeterminationStatus.CLEARED_BY_LICENCE);
        assertThat(cleared.licenceReference()).isEqualTo("BIS-2026-998877");
        assertThat(cleared.clearedBy()).isEqualTo("user:compliance-officer-1");
        assertThat(cleared.clearedAt()).isEqualTo(clock.instant());

        SagaInstance resumed = sagaRepo.findById(running.id()).orElseThrow();
        assertThat(resumed.state()).isEqualTo(SagaState.RUNNING);
        assertThat(resumed.holdReason()).isNull();
        assertThat(resumed.currentAttempt()).isEqualTo(attemptsBeforeHold);
        assertThat(resumed.compensatedSteps()).isEmpty();

        // Idempotent repeat clearance with same reference returns existing cleared record
        OrderLicenceDetermination replay = service.recordLicenceClearance(
                TENANT_A, orderId, "BIS-2026-998877", "user:compliance-officer-1");
        assertThat(replay).isEqualTo(cleared);

        // Conflicting licence reference is refused
        assertThatThrownBy(() -> service.recordLicenceClearance(
                TENANT_A, orderId, "DIFFERENT-REF", "user:compliance-officer-1"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("no matching rule marks order CLEAR without emitting LicenseRequiredEvent or pausing the saga")
    void clearDeterminationLeavesSagaRunning() {
        licenceRepo.saveRule(rule(TENANT_A, "R-CN-ONLY", "5A002*", null, "CN", null,
                "BIS_IVL", "US_BIS", "CN restriction", 10, true));

        QuoteAcceptedEvent accepted = SagaTestFixtures.quoteAccepted("Q-495-2", TENANT_A, false);
        SagaInstance running = sagaEngine.startFromQuoteAccepted(accepted, "evt-495-2", "cause-495-2");
        UUID orderId = UUID.randomUUID();

        OrderLicenceDetermination clear = service.determineLicense(
                TENANT_A,
                orderId,
                running.id(),
                "DE",
                List.of(new LicenceItem("PROD-STD", "EAR99", "COMMERCIAL", "COMMERCIAL"))
        );

        assertThat(clear.status()).isEqualTo(LicenceDeterminationStatus.CLEAR);
        assertThat(clear.matchedRuleCode()).isNull();
        assertThat(publishedEvents).isEmpty();
        assertThat(sagaRepo.findById(running.id()).orElseThrow().state()).isEqualTo(SagaState.RUNNING);

        // Attempting to clear a CLEAR order fails closed
        assertThatThrownBy(() -> service.recordLicenceClearance(
                TENANT_A, orderId, "REF-1", "user:officer"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("clearance rejects forbidden generic actor literal and cross-tenant requests")
    void clearanceRejectsGenericActorAndCrossTenant() {
        UUID orderId = UUID.randomUUID();
        licenceRepo.saveRule(rule(TENANT_A, "R-1", "3A*", null, "RU", null,
                "OFAC_SPECIFIC", "US_OFAC", "Embargo rule", 1, true));
        service.determineLicense(TENANT_A, orderId, null, "RU",
                List.of(new LicenceItem("P1", "3A001", "DUAL_USE", "COMMERCIAL")));

        assertThatThrownBy(() -> service.recordLicenceClearance(TENANT_A, orderId, "REF-1", "sys" + "tem"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recordLicenceClearance(TENANT_B, orderId, "REF-1", "user:officer"))
                .isInstanceOf(LicenceDeterminationNotFoundException.class);
    }

    private LicenceRule rule(
            String tenantId, String code, String eccn, String classification, String country, String endUse,
            String licenceType, String authority, String explanation, int priority, boolean active) {
        return new LicenceRule(UUID.randomUUID(), tenantId, code, eccn, classification, country, endUse,
                licenceType, authority, explanation, priority, active, clock.instant());
    }

    private static final class InMemoryLicenceRepository implements LicenceDeterminationRepository {
        private final List<LicenceRule> rules = new ArrayList<>();
        private final Map<String, OrderLicenceDetermination> determinations = new HashMap<>();

        @Override
        public List<LicenceRule> findActiveRules(String tenantId) {
            return rules.stream()
                    .filter(r -> r.tenantId().equals(tenantId) && r.active())
                    .toList();
        }

        @Override
        public LicenceRule saveRule(LicenceRule rule) {
            rules.removeIf(r -> r.tenantId().equals(rule.tenantId()) && r.ruleCode().equals(rule.ruleCode()));
            rules.add(rule);
            return rule;
        }

        @Override
        public OrderLicenceDetermination upsertDetermination(OrderLicenceDetermination determination) {
            determinations.put(key(determination.tenantId(), determination.orderId()), determination);
            return determination;
        }

        @Override
        public Optional<OrderLicenceDetermination> findByTenantAndOrderId(String tenantId, UUID orderId) {
            return Optional.ofNullable(determinations.get(key(tenantId, orderId)));
        }

        @Override
        public OrderLicenceDetermination markCleared(
                String tenantId, UUID orderId, String licenceReference, String clearedBy, Instant clearedAt) {
            OrderLicenceDetermination existing = findByTenantAndOrderId(tenantId, orderId)
                    .orElseThrow(() -> new LicenceDeterminationNotFoundException(orderId));
            OrderLicenceDetermination updated = new OrderLicenceDetermination(
                    existing.id(),
                    existing.tenantId(),
                    existing.orderId(),
                    existing.sagaId(),
                    existing.destinationCountry(),
                    existing.classificationCode(),
                    existing.eccn(),
                    LicenceDeterminationStatus.CLEARED_BY_LICENCE,
                    existing.matchedRuleCode(),
                    existing.licenceType(),
                    existing.authority(),
                    existing.explanation(),
                    licenceReference,
                    clearedBy,
                    existing.determinedAt(),
                    clearedAt
            );
            determinations.put(key(tenantId, orderId), updated);
            return updated;
        }

        private static String key(String tenantId, UUID orderId) {
            return tenantId + "|" + orderId;
        }
    }
}
