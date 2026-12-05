package com.opencrm.configuration.session;

import com.opencrm.common.dto.ConfigurationValidationResult;
import com.opencrm.common.dto.ConfigurationViolation;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.configuration.constraint.ConstraintSolver;
import com.opencrm.configuration.dto.ConfigurationComparisonDto;
import com.opencrm.configuration.dto.ConfigurationSessionDto;
import com.opencrm.configuration.hash.ConfigurationHasher;
import com.opencrm.configuration.mapper.ConfigurationSessionMapper;
import com.opencrm.configuration.mapper.ConfigurationSessionMapperImpl;
import com.opencrm.configuration.model.ConfigurationModel;
import com.opencrm.configuration.model.ConfigurationModelCache;
import com.opencrm.configuration.model.ConfigurationModelCompiler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * ReconfigureFrom / CompareConfigurations (DRG-429 / BC-02-06).
 * AC1: the new session validates against the current rule set and reports drift.
 * AC2: CompareConfigurations shows the delta between two hashes.
 * AC3: the old hash is retained and linked.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Configuration Engine - ReconfigureFrom / CompareConfigurations (DRG-429)")
class ConfigurationReconfigureServiceTest {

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

    @Spy
    private ConfigurationSessionMapper sessionMapper = new ConfigurationSessionMapperImpl();

    @InjectMocks
    private ConfigurationSessionService sessionService;

    private static ConfigurationSession frozen(long id, Map<String, String> selections, String catalogVersion,
                                               String ruleSetVersion, String tenantId) {
        ConfigurationSession s = ConfigurationSession.builder()
                .productId("PROD-001")
                .userId("user-1")
                .catalogVersion(catalogVersion)
                .ruleSetVersion(ruleSetVersion)
                .tenantId(tenantId)
                .status(ConfigurationStatus.IN_PROGRESS)
                .valid(true)
                .selections(new HashMap<>(selections))
                .build();
        s.setId(id);
        s.freeze(ConfigurationHasher.compute(selections, catalogVersion, ruleSetVersion));
        return s;
    }

    private void currentRuleSet(String ruleSetVersion) {
        when(configurationModelCache.getOrCompile(eq("PROD-001"), any()))
                .thenReturn(new ConfigurationModel("PROD-001", ruleSetVersion, Instant.now()));
    }

    private void saveAssignsId(long id) {
        when(sessionRepository.save(any())).thenAnswer(inv -> {
            ConfigurationSession s = inv.getArgument(0);
            s.setId(id);
            return s;
        });
    }

    @Test
    @DisplayName("AC1+AC3: same rule set — new IN_PROGRESS session pre-loaded, linked to the old hash, no drift")
    void reconfigureWithoutDrift() {
        ConfigurationSession source = frozen(1L, Map.of("color", "red"), "catalog-v1", "rules-v1", null);
        String hash = source.getConfigurationHash();
        when(sessionRepository.findByConfigurationHashAndStatus(hash, ConfigurationStatus.FROZEN))
                .thenReturn(List.of(source));
        currentRuleSet("rules-v1");
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());
        saveAssignsId(2L);

        ConfigurationSessionDto result = sessionService.reconfigureFrom(hash, null, "user-2");

        assertEquals(2L, result.getId());
        assertEquals(ConfigurationStatus.IN_PROGRESS, result.getStatus());
        assertEquals("PROD-001", result.getProductId());
        assertEquals("user-2", result.getUserId());
        assertEquals(Map.of("color", "red"), result.getSelections());
        assertEquals("catalog-v1", result.getCatalogVersion());
        assertEquals("rules-v1", result.getRuleSetVersion());
        assertTrue(result.isValid());
        assertNull(result.getConfigurationHash(), "the new session is not frozen");
        assertEquals(hash, result.getReconfiguredFromHash());
        assertEquals(1L, result.getReconfiguredFromSessionId());

        assertNotNull(result.getDrift());
        assertFalse(result.getDrift().isDrifted());
        assertFalse(result.getDrift().isRuleSetChanged());
        assertFalse(result.getDrift().isCatalogVersionChanged());
        assertTrue(result.getDrift().isValidAgainstCurrentRules());
        assertTrue(result.getDrift().getViolations().isEmpty());

        // AC3: old frozen session retained untouched.
        assertEquals(ConfigurationStatus.FROZEN, source.getStatus());
        assertEquals(hash, source.getConfigurationHash());
        verify(sessionRepository, never()).save(same(source));
        verify(outboxEventPublisher).publish(eq("ConfigurationSession"), eq("2"),
                eq(EventContractRegistry.CONFIGURATION_SESSION_STARTED_V1), any());
    }

    @Test
    @DisplayName("AC1: rule set changed since freeze — drift reported with previous and current versions")
    void reconfigureReportsRuleSetDrift() {
        ConfigurationSession source = frozen(1L, Map.of("color", "red"), "catalog-v1", "rules-v1", null);
        when(sessionRepository.findByConfigurationHashAndStatus(source.getConfigurationHash(), ConfigurationStatus.FROZEN))
                .thenReturn(List.of(source));
        currentRuleSet("rules-v2");
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());
        saveAssignsId(2L);

        ConfigurationSessionDto result = sessionService.reconfigureFrom(source.getConfigurationHash(), null, "user-1");

        assertEquals("rules-v2", result.getRuleSetVersion());
        assertTrue(result.getDrift().isDrifted());
        assertTrue(result.getDrift().isRuleSetChanged());
        assertEquals("rules-v1", result.getDrift().getPreviousRuleSetVersion());
        assertEquals("rules-v2", result.getDrift().getCurrentRuleSetVersion());
        assertTrue(result.getDrift().isValidAgainstCurrentRules());
    }

    @Test
    @DisplayName("AC1: selections now break current rules — session still opens, invalid, violations reported as drift")
    void reconfigureReportsViolationDrift() {
        ConfigurationSession source = frozen(1L, Map.of("color", "red"), "catalog-v1", "rules-v1", null);
        when(sessionRepository.findByConfigurationHashAndStatus(source.getConfigurationHash(), ConfigurationStatus.FROZEN))
                .thenReturn(List.of(source));
        currentRuleSet("rules-v2");
        ConfigurationViolation violation = ConfigurationViolation.builder()
                .ruleType("EXCLUDES").description("red is no longer offered").build();
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.of(List.of(violation)));
        saveAssignsId(2L);

        ConfigurationSessionDto result = sessionService.reconfigureFrom(source.getConfigurationHash(), null, "user-1");

        assertEquals(ConfigurationStatus.IN_PROGRESS, result.getStatus());
        assertFalse(result.isValid());
        assertTrue(result.getDrift().isDrifted());
        assertFalse(result.getDrift().isValidAgainstCurrentRules());
        assertEquals(List.of(violation), result.getDrift().getViolations());
        assertEquals(List.of(violation), result.getOpenViolations());
    }

    @Test
    @DisplayName("AC1: a soft violation that was already present at freeze is reported but is not drift")
    void reconfigureSoftViolationIsNotDrift() {
        ConfigurationSession source = frozen(1L, Map.of("color", "red"), "catalog-v1", "rules-v1", null);
        when(sessionRepository.findByConfigurationHashAndStatus(source.getConfigurationHash(), ConfigurationStatus.FROZEN))
                .thenReturn(List.of(source));
        currentRuleSet("rules-v1");
        ConfigurationViolation soft = ConfigurationViolation.builder()
                .ruleType("RECOMMENDS").description("consider a warranty").build();
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.builder()
                .valid(true).violations(List.of(soft)).build());
        saveAssignsId(2L);

        ConfigurationSessionDto result = sessionService.reconfigureFrom(source.getConfigurationHash(), null, "user-1");

        assertTrue(result.isValid());
        assertFalse(result.getDrift().isDrifted());
        assertTrue(result.getDrift().isValidAgainstCurrentRules());
        assertEquals(List.of(soft), result.getDrift().getViolations());
    }

    @Test
    @DisplayName("AC1: a new catalog version may be given; the change is reported as drift")
    void reconfigureAgainstNewCatalogVersion() {
        ConfigurationSession source = frozen(1L, Map.of("color", "red"), "catalog-v1", "rules-v1", null);
        when(sessionRepository.findByConfigurationHashAndStatus(source.getConfigurationHash(), ConfigurationStatus.FROZEN))
                .thenReturn(List.of(source));
        currentRuleSet("rules-v1");
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());
        saveAssignsId(2L);

        ConfigurationSessionDto result =
                sessionService.reconfigureFrom(source.getConfigurationHash(), "catalog-v2", "user-1");

        assertEquals("catalog-v2", result.getCatalogVersion());
        assertTrue(result.getDrift().isDrifted());
        assertTrue(result.getDrift().isCatalogVersionChanged());
        assertEquals("catalog-v1", result.getDrift().getPreviousCatalogVersion());
        assertEquals("catalog-v2", result.getDrift().getCurrentCatalogVersion());
    }

    @Test
    @DisplayName("AC3: the new session persists the link to the old hash and session")
    void reconfigurePersistsLink() {
        ConfigurationSession source = frozen(1L, Map.of("color", "red"), null, "rules-v1", null);
        when(sessionRepository.findByConfigurationHashAndStatus(source.getConfigurationHash(), ConfigurationStatus.FROZEN))
                .thenReturn(List.of(source));
        currentRuleSet("rules-v1");
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());
        saveAssignsId(2L);

        sessionService.reconfigureFrom(source.getConfigurationHash(), null, "user-1");

        ArgumentCaptor<ConfigurationSession> saved = ArgumentCaptor.forClass(ConfigurationSession.class);
        verify(sessionRepository).save(saved.capture());
        assertEquals(source.getConfigurationHash(), saved.getValue().getReconfiguredFromHash());
        assertEquals(1L, saved.getValue().getReconfiguredFromSessionId());
        assertNotSame(source.getSelections(), saved.getValue().getSelections(),
                "selections are copied, not shared with the frozen session");
    }

    @Test
    @DisplayName("duplicate frozen sessions with the same hash do not fail the lookup")
    void reconfigureToleratesDuplicateHash() {
        ConfigurationSession first = frozen(1L, Map.of("color", "red"), "catalog-v1", "rules-v1", null);
        ConfigurationSession second = frozen(7L, Map.of("color", "red"), "catalog-v1", "rules-v1", null);
        when(sessionRepository.findByConfigurationHashAndStatus(first.getConfigurationHash(), ConfigurationStatus.FROZEN))
                .thenReturn(List.of(first, second));
        currentRuleSet("rules-v1");
        when(constraintSolver.evaluate(any())).thenReturn(ConfigurationValidationResult.ok());
        saveAssignsId(9L);

        ConfigurationSessionDto result = sessionService.reconfigureFrom(first.getConfigurationHash(), null, "user-1");

        assertEquals(first.getConfigurationHash(), result.getReconfiguredFromHash());
    }

    @Test
    @DisplayName("unknown hash → 404")
    void reconfigureUnknownHash() {
        when(sessionRepository.findByConfigurationHashAndStatus("nope", ConfigurationStatus.FROZEN))
                .thenReturn(List.of());

        assertThrows(ResourceNotFoundException.class, () -> sessionService.reconfigureFrom("nope", null, "user-1"));
        verify(sessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("a frozen configuration from another tenant is not visible (404)")
    void reconfigureOtherTenantHashNotVisible() {
        ConfigurationSession source = frozen(1L, Map.of("color", "red"), null, "rules-v1", "tenant-other");
        when(sessionRepository.findByConfigurationHashAndStatus(source.getConfigurationHash(), ConfigurationStatus.FROZEN))
                .thenReturn(List.of(source));

        assertThrows(ResourceNotFoundException.class,
                () -> sessionService.reconfigureFrom(source.getConfigurationHash(), null, "user-1"));
        verify(sessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("AC2: CompareConfigurations reports added, removed and changed selections and version deltas")
    void compareReportsDelta() {
        ConfigurationSession a = frozen(1L, Map.of("color", "red", "size", "L", "warranty", "1y"),
                "catalog-v1", "rules-v1", null);
        ConfigurationSession b = frozen(2L, Map.of("color", "blue", "size", "L", "support", "gold"),
                "catalog-v2", "rules-v1", null);
        when(sessionRepository.findByConfigurationHashAndStatus(a.getConfigurationHash(), ConfigurationStatus.FROZEN))
                .thenReturn(List.of(a));
        when(sessionRepository.findByConfigurationHashAndStatus(b.getConfigurationHash(), ConfigurationStatus.FROZEN))
                .thenReturn(List.of(b));

        ConfigurationComparisonDto delta = sessionService.compare(a.getConfigurationHash(), b.getConfigurationHash());

        assertEquals(a.getConfigurationHash(), delta.getFromHash());
        assertEquals(b.getConfigurationHash(), delta.getToHash());
        assertFalse(delta.isIdentical());
        assertEquals(Map.of("support", "gold"), delta.getAddedSelections());
        assertEquals(Map.of("warranty", "1y"), delta.getRemovedSelections());
        assertEquals(1, delta.getChangedSelections().size());
        assertEquals("red", delta.getChangedSelections().get("color").getFrom());
        assertEquals("blue", delta.getChangedSelections().get("color").getTo());
        assertTrue(delta.isCatalogVersionChanged());
        assertEquals("catalog-v1", delta.getFromCatalogVersion());
        assertEquals("catalog-v2", delta.getToCatalogVersion());
        assertFalse(delta.isRuleSetChanged());
    }

    @Test
    @DisplayName("AC2: comparing a hash with itself is an empty delta")
    void compareIdentical() {
        ConfigurationSession a = frozen(1L, Map.of("color", "red"), "catalog-v1", "rules-v1", null);
        when(sessionRepository.findByConfigurationHashAndStatus(a.getConfigurationHash(), ConfigurationStatus.FROZEN))
                .thenReturn(List.of(a));

        ConfigurationComparisonDto delta = sessionService.compare(a.getConfigurationHash(), a.getConfigurationHash());

        assertTrue(delta.isIdentical());
        assertTrue(delta.getAddedSelections().isEmpty());
        assertTrue(delta.getRemovedSelections().isEmpty());
        assertTrue(delta.getChangedSelections().isEmpty());
        assertFalse(delta.isCatalogVersionChanged());
        assertFalse(delta.isRuleSetChanged());
    }

    @Test
    @DisplayName("AC2: unknown hash in a comparison → 404")
    void compareUnknownHash() {
        ConfigurationSession a = frozen(1L, Map.of("color", "red"), "catalog-v1", "rules-v1", null);
        when(sessionRepository.findByConfigurationHashAndStatus(a.getConfigurationHash(), ConfigurationStatus.FROZEN))
                .thenReturn(List.of(a));
        when(sessionRepository.findByConfigurationHashAndStatus("nope", ConfigurationStatus.FROZEN))
                .thenReturn(List.of());

        assertThrows(ResourceNotFoundException.class, () -> sessionService.compare(a.getConfigurationHash(), "nope"));
    }
}
