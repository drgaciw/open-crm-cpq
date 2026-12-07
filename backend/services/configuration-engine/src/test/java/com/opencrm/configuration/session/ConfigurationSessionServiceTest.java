package com.opencrm.configuration.session;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventCorrelation;
import com.opencrm.common.dto.ConfigurationValidationResult;
import com.opencrm.common.dto.ConfigurationViolation;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ConfigurationCommittedEvent;
import com.opencrm.common.event.dto.ConfigurationFrozenEvent;
import com.opencrm.common.event.dto.ConfigurationSessionStartedEvent;
import com.opencrm.common.event.dto.OptionSelectedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.configuration.constraint.ConstraintSolver;
import com.opencrm.configuration.dto.ConfigurationSessionDto;
import com.opencrm.configuration.hash.ConfigurationHasher;
import com.opencrm.configuration.mapper.ConfigurationSessionMapper;
import com.opencrm.configuration.model.ConfigurationModel;
import com.opencrm.configuration.model.ConfigurationModelCache;
import com.opencrm.configuration.model.ConfigurationModelCompiler;
import com.opencrm.security.test.TestCallers;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * JUnit 5 tests for Configuration Engine session management.
 * Validates constraint solving and session state transitions; service returns DTOs.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Configuration Engine - Session Service")
class ConfigurationSessionServiceTest {

    @Mock
    private ConfigurationSessionRepository sessionRepository;

    @Mock
    private ConstraintSolver constraintSolver;

    @Mock
    private OutboxEventPublisher outboxEventPublisher;

    @Mock
    private ConfigurationModelCache configurationModelCache;

    @Mock
    private ConfigurationModelCompiler configurationModelCompiler;

    @Mock
    private ConfigurationSessionMapper sessionMapper;

    @Mock
    private com.opencrm.configuration.product.ProductOwnershipClient productOwnership;

    @InjectMocks
    private ConfigurationSessionService sessionService;

    private ConfigurationSession session;

    /** DRG-950: the {id} routes are tenant- and owner-scoped, so the owner signs in, in the session's tenant. */
    private static final String TENANT = "tenant-a";
    private static final String OWNER = TestTokens.oidOf("user-1");

    @AfterEach
    void signOut() {
        TestCallers.clear();
    }

    @BeforeEach
    void setUp() {
        TestCallers.signInUserInTenant("user-1", TENANT, null, "CPQ.User");
        session = ConfigurationSession.builder()
                .productId("PROD-001")
                .userId(OWNER)
                .tenantId(TENANT)
                .status(ConfigurationStatus.IN_PROGRESS)
                .valid(false)
                .selections(new HashMap<>())
                .build();
        session.setId(1L);

        lenient().when(sessionMapper.toDto(any(ConfigurationSession.class)))
                .thenAnswer(inv -> dto(inv.getArgument(0)));
        lenient().when(sessionMapper.toDtoList(anyList()))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    List<ConfigurationSession> sessions = inv.getArgument(0);
                    return sessions.stream().map(ConfigurationSessionServiceTest::dto).toList();
                });
    }

    @Test
    @DisplayName("should create a new configuration session")
    void createSession() {
        when(sessionRepository.save(any())).thenAnswer(inv -> {
            ConfigurationSession s = inv.getArgument(0);
            s.setId(1L);
            return s;
        });
        when(configurationModelCache.getOrCompile(any(), any()))
                .thenReturn(new ConfigurationModel("PROD-001", "product-PROD-001-v1", Instant.now()));

        ConfigurationSessionDto result = sessionService.create("PROD-001", "user-1");

        assertNotNull(result);
        assertEquals("PROD-001", result.getProductId());
        assertEquals(ConfigurationStatus.IN_PROGRESS, result.getStatus());
        assertNotNull(result.getExpiresAt());
        verify(outboxEventPublisher).publish(
                eq("ConfigurationSession"),
                eq("1"),
                eq(EventContractRegistry.CONFIGURATION_SESSION_STARTED_V1),
                any()
        );
    }

    @Test
    @DisplayName("DRG-424 StartSession: records catalog version, rule-set version, and tenant; emits SessionStarted")
    void startSessionRecordsCatalogRuleSetAndTenant() {
        when(sessionRepository.save(any())).thenAnswer(inv -> {
            ConfigurationSession s = inv.getArgument(0);
            s.setId(2L);
            return s;
        });
        when(configurationModelCache.getOrCompile(any(), any()))
                .thenReturn(new ConfigurationModel("PROD-001", "product-PROD-001-v1", Instant.now()));
        AtomicReference<Object> payload = new AtomicReference<>();
        doAnswer(invocation -> {
            payload.set(invocation.getArgument(3));
            return null;
        }).when(outboxEventPublisher).publish(any(), any(), any(), any());

        ConfigurationSessionDto result = sessionService.create("PROD-001", null, "catalog-v9", "user-1");

        assertEquals("catalog-v9", result.getCatalogVersion());
        assertEquals("product-PROD-001-v1", result.getRuleSetVersion());
        assertNull(result.getBundleId());

        ConfigurationSessionStartedEvent event = (ConfigurationSessionStartedEvent) payload.get();
        assertEquals("2", event.getSessionId());
        assertEquals("PROD-001", event.getProductId());
        assertEquals("catalog-v9", event.getCatalogVersion());
        assertEquals("product-PROD-001-v1", event.getRuleSetVersion());
        assertEquals("start-configuration-session", event.getCorrelation().getCausationId());
    }

    @Test
    @DisplayName("DRG-424 StartSession: against a bundle instead of a product")
    void startSessionAgainstBundle() {
        when(sessionRepository.save(any())).thenAnswer(inv -> {
            ConfigurationSession s = inv.getArgument(0);
            s.setId(3L);
            return s;
        });
        when(configurationModelCache.getOrCompile(any(), any()))
                .thenReturn(new ConfigurationModel("BUNDLE-001", "product-BUNDLE-001-v1", Instant.now()));

        ConfigurationSessionDto result = sessionService.create(null, "BUNDLE-001", null, "user-1");

        assertNull(result.getProductId());
        assertEquals("BUNDLE-001", result.getBundleId());
        assertEquals("product-BUNDLE-001-v1", result.getRuleSetVersion());
    }

    @Test
    @DisplayName("DRG-424 StartSession: rejects when neither product nor bundle is given")
    void startSessionRejectsWhenNeitherSubjectGiven() {
        assertThrows(BusinessException.class, () -> sessionService.create(null, null, null, "user-1"));
    }

    @Test
    @DisplayName("DRG-424 StartSession: rejects when both product and bundle are given")
    void startSessionRejectsWhenBothSubjectsGiven() {
        assertThrows(BusinessException.class,
                () -> sessionService.create("PROD-001", "BUNDLE-001", null, "user-1"));
    }

    @Test
    @DisplayName("should add selection and validate")
    void addSelectionAndValidate() {
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());
        when(sessionRepository.save(any())).thenReturn(session);

        ConfigurationSessionDto result = sessionService.addSelection(1L, "color", "red");

        assertTrue(result.getSelections().containsKey("color"));
        assertTrue(result.isValid());
        assertNull(result.getValidationErrors());
        verify(constraintSolver).evaluate(any());
    }

    @Test
    @DisplayName("should mark session invalid when hard constraints fail")
    void markInvalidOnConstraintFailure() {
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.of(List.of(
                ConfigurationViolation.builder()
                        .ruleType("REQUIRES")
                        .description("Color is required")
                        .build()
        )));
        when(sessionRepository.save(any())).thenReturn(session);

        ConfigurationSessionDto result = sessionService.addSelection(1L, "premium_feature", "yes");

        assertFalse(result.isValid());
        assertEquals("Color is required", result.getValidationErrors());
    }

    @Test
    @DisplayName("soft RECOMMENDS surfaces on session without blocking valid")
    void softRecommendSurfacesWithoutBlocking() {
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.of(List.of(
                ConfigurationViolation.builder()
                        .ruleType("RECOMMENDS")
                        .description("Consider warranty")
                        .build()
        )));
        when(sessionRepository.save(any())).thenReturn(session);

        ConfigurationSessionDto result = sessionService.addSelection(1L, "base", "10");

        assertTrue(result.isValid());
        assertEquals("Consider warranty", result.getValidationErrors());
    }

    @Test
    @DisplayName("should complete a valid session")
    void completeValidSession() {
        session.markAsValid();
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);
        when(configurationModelCache.getOrCompile(any(), any()))
                .thenReturn(new ConfigurationModel("PROD-001", "product-PROD-001-v1", Instant.now()));

        ConfigurationSessionDto result = sessionService.complete(1L);

        assertEquals(ConfigurationStatus.COMPLETED, result.getStatus());
        assertNotNull(result.getCompletedAt());
        verify(outboxEventPublisher).publish(
                eq("ConfigurationSession"),
                eq("1"),
                eq(EventContractRegistry.CONFIGURATION_COMMITTED_V1),
                any()
        );
    }

    @Test
    @DisplayName("ADR-018 D4: the committed event is published under the correlation its payload carries")
    void completePublishesUnderThePayloadCorrelation() {
        session.markAsValid();
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);
        when(configurationModelCache.getOrCompile(any(), any()))
                .thenReturn(new ConfigurationModel("PROD-001", "product-PROD-001-v1", Instant.now()));
        AtomicReference<EventCorrelation.Context> seen =
                new AtomicReference<>();
        AtomicReference<Object> payload = new AtomicReference<>();
        doAnswer(invocation -> {
            seen.set(EventCorrelation.current().orElse(null));
            payload.set(invocation.getArgument(3));
            return null;
        }).when(outboxEventPublisher).publish(any(), any(), any(), any());

        sessionService.complete(1L);

        ConfigurationCommittedEvent.CorrelationSnapshot snapshot =
                ((ConfigurationCommittedEvent) payload.get()).getCorrelation();
        assertNotNull(seen.get());
        assertEquals(snapshot.getCorrelationId(), seen.get().correlationId());
        assertEquals(snapshot.getCausationId(), seen.get().causationId());
        assertTrue(EventCorrelation.current().isEmpty(), "the scope is closed after publishing");
    }

    @Test
    @DisplayName("should reject completing an invalid session")
    void rejectCompleteInvalid() {
        session.markAsInvalid("Missing required options");
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));

        assertThrows(IllegalStateException.class, () -> sessionService.complete(1L));
    }

    @Test
    @DisplayName("DRG-424: completing a bundle-started session is rejected (no committed-bundle event shape yet)")
    void rejectCompleteBundleSession() {
        ConfigurationSession bundleSession = ConfigurationSession.builder()
                .bundleId("BUNDLE-001")
                .userId(OWNER)
                .tenantId(TENANT)
                .status(ConfigurationStatus.IN_PROGRESS)
                .selections(new HashMap<>())
                .valid(true) // valid, so only the bundle guard can be what rejects this
                .build();
        bundleSession.setId(4L);
        when(sessionRepository.findById(4L)).thenReturn(Optional.of(bundleSession));

        BusinessException ex = assertThrows(BusinessException.class, () -> sessionService.complete(4L));

        assertEquals("CONFIGURATION_SESSION_BUNDLE_COMPLETE_UNSUPPORTED", ex.getErrorCode());
        verify(sessionRepository, never()).save(any());
        verify(outboxEventPublisher, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("DRG-428 FreezeConfiguration: freezes a valid session, computes ConfigurationHash, emits ConfigurationFrozen")
    void freezeValidSessionComputesHashAndPublishes() {
        session.setCatalogVersion("catalog-v9");
        session.setRuleSetVersion("product-PROD-001-v1");
        session.markAsValid();
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);

        String expectedHash = ConfigurationHasher.compute(
                session.getSelections(), session.getCatalogVersion(), session.getRuleSetVersion());

        ConfigurationSessionDto result = sessionService.freeze(1L);

        assertEquals(ConfigurationStatus.FROZEN, result.getStatus());
        assertEquals(expectedHash, result.getConfigurationHash());
        assertNotNull(result.getFrozenAt());
        verify(outboxEventPublisher).publish(
                eq("ConfigurationSession"),
                eq("1"),
                eq(EventContractRegistry.CONFIGURATION_FROZEN_V1),
                any()
        );
    }

    @Test
    @DisplayName("DRG-428 ComputeHash: freezing the same selections/catalog/rule-set twice (independent sessions) "
            + "produces the identical hash — determinism, not a side effect of session identity")
    void freezeProducesTheSameHashForTheSameInputsAcrossSessions() {
        session.setCatalogVersion("catalog-v9");
        session.setRuleSetVersion("product-PROD-001-v1");
        session.addSelection("color", "red");
        session.markAsValid();
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);
        ConfigurationSessionDto firstFreeze = sessionService.freeze(1L);

        ConfigurationSession secondSession = ConfigurationSession.builder()
                .productId("PROD-001")
                .userId(OWNER)
                .tenantId(TENANT)
                .status(ConfigurationStatus.IN_PROGRESS)
                .catalogVersion("catalog-v9")
                .ruleSetVersion("product-PROD-001-v1")
                .selections(new HashMap<>(Map.of("color", "red")))
                .valid(true)
                .build();
        secondSession.setId(2L);
        when(sessionRepository.findById(2L)).thenReturn(Optional.of(secondSession));
        when(sessionRepository.save(any())).thenReturn(secondSession);
        ConfigurationSessionDto secondFreeze = sessionService.freeze(2L);

        assertEquals(firstFreeze.getConfigurationHash(), secondFreeze.getConfigurationHash());
    }

    @Test
    @DisplayName("DRG-428: freezing an invalid session is rejected, same precondition as complete()")
    void rejectFreezeInvalid() {
        session.markAsInvalid("Missing required options");
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));

        assertThrows(IllegalStateException.class, () -> sessionService.freeze(1L));
        verify(sessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("DRG-428: freezing an already-frozen session is rejected")
    void rejectFreezeAlreadyFrozen() {
        session.markAsValid();
        session.freeze("deadbeef");
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));

        BusinessException ex = assertThrows(BusinessException.class, () -> sessionService.freeze(1L));
        assertEquals("CONFIGURATION_ALREADY_FROZEN", ex.getErrorCode());
    }

    @Test
    @DisplayName("DRG-428: freezing a bundle-started session is rejected, mirroring complete()'s restriction")
    void rejectFreezeBundleSession() {
        ConfigurationSession bundleSession = ConfigurationSession.builder()
                .bundleId("BUNDLE-001")
                .userId(OWNER)
                .tenantId(TENANT)
                .status(ConfigurationStatus.IN_PROGRESS)
                .selections(new HashMap<>())
                .valid(true)
                .build();
        bundleSession.setId(5L);
        when(sessionRepository.findById(5L)).thenReturn(Optional.of(bundleSession));

        BusinessException ex = assertThrows(BusinessException.class, () -> sessionService.freeze(5L));

        assertEquals("CONFIGURATION_SESSION_BUNDLE_FREEZE_UNSUPPORTED", ex.getErrorCode());
        verify(sessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("DRG-428: freezing a non-IN_PROGRESS (e.g. cancelled) session is rejected")
    void rejectFreezeWrongState() {
        session.setStatus(ConfigurationStatus.CANCELLED);
        session.markAsValid();
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));

        BusinessException ex = assertThrows(BusinessException.class, () -> sessionService.freeze(1L));
        assertEquals("CONFIGURATION_FREEZE_INVALID_STATE", ex.getErrorCode());
    }

    @Test
    @DisplayName("DRG-428: ConfigurationFrozen carries the computed hash, selections, catalog and rule-set version")
    void frozenEventCarriesTheHash() {
        session.setCatalogVersion("catalog-v9");
        session.setRuleSetVersion("product-PROD-001-v1");
        session.addSelection("color", "red");
        session.markAsValid();
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);
        AtomicReference<Object> payload = new AtomicReference<>();
        doAnswer(invocation -> {
            payload.set(invocation.getArgument(3));
            return null;
        }).when(outboxEventPublisher).publish(any(), any(), any(), any());

        ConfigurationSessionDto result = sessionService.freeze(1L);

        ConfigurationFrozenEvent event = (ConfigurationFrozenEvent) payload.get();
        assertEquals(result.getConfigurationHash(), event.getConfigurationHash());
        assertEquals("catalog-v9", event.getCatalogVersion());
        assertEquals("product-PROD-001-v1", event.getRuleSetVersion());
        assertEquals(Map.of("color", "red"), event.getSelections());
        assertEquals("freeze-configuration", event.getCorrelation().getCausationId());
    }

    @Test
    @DisplayName("DRG-428: a frozen session rejects addSelection, removeSelection, validate and complete")
    void frozenSessionRejectsMutation() {
        session.markAsValid();
        session.freeze("deadbeef");
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));

        assertFrozenImmutable(() -> sessionService.addSelection(1L, "color", "red"));
        assertFrozenImmutable(() -> sessionService.removeSelection(1L, "color"));
        assertFrozenImmutable(() -> sessionService.validate(1L));
        assertFrozenImmutable(() -> sessionService.complete(1L));
        verify(sessionRepository, never()).save(any());
    }

    // --- DRG-425 / BC-02-02: SelectOption / DeselectOption with real-time validation -------------------------------

    @Test
    @DisplayName("DRG-425 AC1: select returns violations, available options and the newly available/unavailable diff")
    void selectReturnsViolationsAvailableOptionsAndDiff() {
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.of(List.of(
                ConfigurationViolation.builder().ruleType("REQUIRES").description("30 requires 70").build())));
        // before the change: 30, 40, 60 are offered; after selecting 30: 60 stays, 40 is now excluded, 50 unlocked
        when(constraintSolver.availableOptionIds(any())).thenReturn(List.of(30L, 40L, 60L), List.of(60L, 50L));

        ConfigurationSessionDto result = sessionService.addSelection(1L, "addon", "30");

        assertEquals(1, result.getOpenViolations().size());
        assertEquals("30 requires 70", result.getOpenViolations().get(0).getDescription());
        assertEquals(List.of(60L, 50L), result.getAvailableOptionIds());
        assertEquals(List.of(50L), result.getNewlyAvailableOptionIds());
        // 30 left the available list because it is now selected, not because it became unavailable
        assertEquals(List.of(40L), result.getNewlyUnavailableOptionIds());
        assertFalse(result.isValid());
    }

    @Test
    @DisplayName("DRG-425 AC1: deselect returns violations, available options and the diff")
    void deselectReturnsViolationsAvailableOptionsAndDiff() {
        session.addSelection("addon", "30");
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());
        when(constraintSolver.availableOptionIds(any())).thenReturn(List.of(60L, 50L), List.of(30L, 40L, 60L));

        ConfigurationSessionDto result = sessionService.removeSelection(1L, "addon");

        assertEquals(List.of(), result.getOpenViolations());
        assertEquals(List.of(30L, 40L, 60L), result.getAvailableOptionIds());
        assertEquals(List.of(30L, 40L), result.getNewlyAvailableOptionIds());
        assertEquals(List.of(50L), result.getNewlyUnavailableOptionIds());
        assertTrue(result.isValid());
    }

    @Test
    @DisplayName("DRG-425 AC1: availability is computed before the change and after it, on the same session")
    void availabilityIsReadBeforeAndAfterTheChange() {
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());
        List<Map<String, String>> seen = new java.util.ArrayList<>();
        when(constraintSolver.availableOptionIds(any())).thenAnswer(inv -> {
            ConfigurationSession s = inv.getArgument(0);
            seen.add(Map.copyOf(s.getSelections()));
            return List.of();
        });

        sessionService.addSelection(1L, "addon", "30");

        assertEquals(List.of(Map.of(), Map.of("addon", "30")), seen);
    }

    @Test
    @DisplayName("DRG-425 AC3: select emits OptionSelected v1 through the outbox")
    void selectEmitsOptionSelected() {
        session.setCatalogVersion("catalog-v9");
        session.setRuleSetVersion("product-PROD-001-v1");
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());
        AtomicReference<Object> payload = new AtomicReference<>();
        AtomicReference<String> correlationInScope = new AtomicReference<>();
        doAnswer(invocation -> {
            payload.set(invocation.getArgument(3));
            correlationInScope.set(EventCorrelation.current().map(EventCorrelation.Context::correlationId).orElse(null));
            return null;
        }).when(outboxEventPublisher).publish(
                eq("ConfigurationSession"), eq("1"), eq(EventContractRegistry.CONFIGURATION_OPTION_SELECTED_V1), any());

        sessionService.addSelection(1L, "color", "red");

        OptionSelectedEvent event = (OptionSelectedEvent) payload.get();
        assertNotNull(event, "OptionSelected must be published once for the select");
        assertEquals("OptionSelected", event.getEventType());
        assertEquals(1, event.getEventVersion());
        assertEquals(OptionSelectedEvent.ACTION_SELECTED, event.getAction());
        assertEquals("1", event.getSessionId());
        assertEquals("PROD-001", event.getProductId());
        assertEquals("catalog-v9", event.getCatalogVersion());
        assertEquals("product-PROD-001-v1", event.getRuleSetVersion());
        assertEquals(OWNER, event.getUserId());
        assertEquals("color", event.getOptionKey());
        assertEquals("red", event.getOptionValue());
        assertNull(event.getPreviousOptionValue());
        assertTrue(event.isValid());
        assertNotNull(event.getOccurredAt());
        assertEquals("select-option", event.getCorrelation().getCausationId());
        assertEquals("configuration-engine", event.getCorrelation().getSourceService());
        assertEquals(event.getCorrelation().getCorrelationId(), correlationInScope.get(),
                "ADR-018 D4: envelope correlation matches the payload snapshot");
    }

    @Test
    @DisplayName("DRG-425 AC3: replacing an option's value carries the previous value")
    void reselectCarriesPreviousValue() {
        session.addSelection("color", "red");
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());
        AtomicReference<Object> payload = new AtomicReference<>();
        doAnswer(invocation -> {
            payload.set(invocation.getArgument(3));
            return null;
        }).when(outboxEventPublisher).publish(any(), any(), any(), any());

        sessionService.addSelection(1L, "color", "blue");

        OptionSelectedEvent event = (OptionSelectedEvent) payload.get();
        assertEquals(OptionSelectedEvent.ACTION_SELECTED, event.getAction());
        assertEquals("blue", event.getOptionValue());
        assertEquals("red", event.getPreviousOptionValue());
    }

    @Test
    @DisplayName("DRG-425 AC3: deselect emits the same OptionSelected v1 contract with action DESELECTED")
    void deselectEmitsOptionSelectedWithDeselectedAction() {
        session.addSelection("color", "red");
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());
        AtomicReference<Object> payload = new AtomicReference<>();
        doAnswer(invocation -> {
            payload.set(invocation.getArgument(3));
            return null;
        }).when(outboxEventPublisher).publish(
                eq("ConfigurationSession"), eq("1"), eq(EventContractRegistry.CONFIGURATION_OPTION_SELECTED_V1), any());

        sessionService.removeSelection(1L, "color");

        OptionSelectedEvent event = (OptionSelectedEvent) payload.get();
        assertNotNull(event);
        assertEquals(OptionSelectedEvent.ACTION_DESELECTED, event.getAction());
        assertEquals("color", event.getOptionKey());
        assertNull(event.getOptionValue());
        assertEquals("red", event.getPreviousOptionValue());
        assertEquals("deselect-option", event.getCorrelation().getCausationId());
    }

    @Test
    @DisplayName("DRG-425 AC3: no OptionSelected when the selection did not change")
    void noEventWhenSelectionUnchanged() {
        session.addSelection("color", "red");
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());

        sessionService.addSelection(1L, "color", "red");   // same value again
        sessionService.removeSelection(1L, "size");        // never selected

        verify(outboxEventPublisher, never()).publish(any(), any(), any(), any());
    }

    private static void assertFrozenImmutable(Runnable action) {
        BusinessException ex = assertThrows(BusinessException.class, action::run);
        assertEquals("CONFIGURATION_FROZEN_IMMUTABLE", ex.getErrorCode());
    }

    @Test
    @DisplayName("should cancel an in-progress session")
    void cancelSession() {
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenReturn(session);

        ConfigurationSessionDto result = sessionService.cancel(1L);

        assertEquals(ConfigurationStatus.CANCELLED, result.getStatus());
    }

    @Test
    @DisplayName("should throw when session not found")
    void sessionNotFound() {
        when(sessionRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> sessionService.getById(99L));
    }

    @Test
    @DisplayName("DRG-424 GetSessionState: returns selections, open violations, and available options")
    void getByIdReturnsSessionState() {
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.of(List.of(
                ConfigurationViolation.builder()
                        .ruleType("REQUIRES")
                        .description("Color is required")
                        .build()
        )));
        when(constraintSolver.availableOptionIds(any())).thenReturn(List.of(20L, 30L));

        ConfigurationSessionDto result = sessionService.getById(1L);

        assertEquals(1, result.getOpenViolations().size());
        assertEquals("Color is required", result.getOpenViolations().get(0).getDescription());
        assertEquals(List.of(20L, 30L), result.getAvailableOptionIds());
    }

    private static ConfigurationSessionDto dto(ConfigurationSession s) {
        return ConfigurationSessionDto.builder()
                .id(s.getId())
                .uuid(s.getUuid())
                .productId(s.getProductId())
                .bundleId(s.getBundleId())
                .catalogVersion(s.getCatalogVersion())
                .ruleSetVersion(s.getRuleSetVersion())
                .tenantId(s.getTenantId())
                .userId(s.getUserId())
                .status(s.getStatus())
                .selections(s.getSelections() == null ? Map.of() : Map.copyOf(s.getSelections()))
                .valid(s.isValid())
                .validationErrors(s.getValidationErrors())
                .completedAt(s.getCompletedAt())
                .expiresAt(s.getExpiresAt())
                .configurationHash(s.getConfigurationHash())
                .frozenAt(s.getFrozenAt())
                .createdAt(s.getCreatedAt())
                .updatedAt(s.getUpdatedAt())
                .createdBy(s.getCreatedBy())
                .updatedBy(s.getUpdatedBy())
                .version(s.getVersion())
                .build();
    }
}
