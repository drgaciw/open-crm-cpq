package com.opencrm.configuration.session;

import com.opencrm.common.dto.ConfigurationValidationResult;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.configuration.constraint.ConstraintSolver;
import com.opencrm.configuration.dto.ConfigurationSessionDto;
import com.opencrm.configuration.mapper.ConfigurationSessionMapper;
import com.opencrm.configuration.model.ConfigurationModelCache;
import com.opencrm.configuration.model.ConfigurationModelCompiler;
import com.opencrm.configuration.product.ProductConfigurationRuleClient;
import com.opencrm.configuration.product.ProductConfigurationRuleDto;
import com.opencrm.security.test.TestCallers;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

/**
 * DRG-971 (DRG-427b) AC1: ApplyDefaults also fills the REQUIRES targets of selected options, through the real
 * solver, then the result is evaluated and must have no hard violation.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ApplyDefaults fills REQUIRES targets (DRG-971)")
class ConfigurationSessionApplyRequiredTest {

    private static final String TENANT = "tenant-a";
    private static final String OWNER = TestTokens.oidOf("user-1");
    private static final int PASS_CAP = 10;

    @Mock private ProductConfigurationRuleClient ruleClient;
    @Mock private ConfigurationSessionRepository sessionRepository;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @Mock private ConfigurationModelCache configurationModelCache;
    @Mock private ConfigurationModelCompiler configurationModelCompiler;
    @Mock private ConfigurationSessionMapper sessionMapper;

    private ConstraintSolver solver;
    private ConfigurationSessionService service;
    private ConfigurationSession session;

    private static ProductConfigurationRuleDto rule(long id, String type, Long source, Long target) {
        return ProductConfigurationRuleDto.builder()
                .id(id).ruleType(type).sourceProductId(source).targetProductId(target).status("ACTIVE").build();
    }

    private void rules(long productId, ProductConfigurationRuleDto... rules) {
        lenient().when(ruleClient.getRulesForProduct(productId)).thenReturn(List.of(rules));
    }

    @AfterEach
    void signOut() {
        TestCallers.clear();
    }

    @BeforeEach
    void setUp() {
        TestCallers.signInUserInTenant("user-1", TENANT, null, "CPQ.User");
        solver = new ConstraintSolver(ruleClient);
        service = new ConfigurationSessionService(sessionRepository, solver, outboxEventPublisher,
                configurationModelCache, configurationModelCompiler, sessionMapper,
                org.mockito.Mockito.mock(com.opencrm.configuration.product.ProductOwnershipClient.class));
        session = ConfigurationSession.builder()
                .productId("10").userId(OWNER).tenantId(TENANT)
                .status(ConfigurationStatus.IN_PROGRESS)
                .selections(new HashMap<>()).build();
        session.setId(1L);
        lenient().when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        lenient().when(sessionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(sessionMapper.toDto(any(ConfigurationSession.class))).thenAnswer(inv -> {
            ConfigurationSession s = inv.getArgument(0);
            return ConfigurationSessionDto.builder().id(s.getId()).selections(Map.copyOf(s.getSelections()))
                    .defaultedOptionKeys(s.getDefaultedOptionKeys()).valid(s.isValid()).build();
        });
    }

    @Test
    @DisplayName("AC1/AC3: a REQUIRES target is added, marked as required-fill, and evaluate then has no violation")
    void requiresTargetIsFilled() {
        rules(10L, rule(1, "REQUIRES", 10L, 20L));
        rules(20L);

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getSelections()).containsEntry("required-20", "20");
        assertThat(dto.getDefaultedOptionKeys()).containsExactly("required-20");
        assertThat(dto.getSkippedDefaults()).isEmpty();
        assertThat(dto.getDefaultsTruncated()).isFalse();
        ConfigurationValidationResult after = solver.evaluate(session);
        assertThat(after.isValid()).isTrue();
        assertThat(after.getViolations()).isEmpty();
    }

    @Test
    @DisplayName("AC1: a chain A requires B requires C is filled to a fixpoint")
    void chainIsFilled() {
        rules(10L, rule(1, "REQUIRES", 10L, 20L));
        rules(20L, rule(2, "REQUIRES", 20L, 30L));
        rules(30L);

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getSelections()).containsEntry("required-20", "20").containsEntry("required-30", "30");
        assertThat(solver.evaluate(session).getViolations()).isEmpty();
    }

    @Test
    @DisplayName("AC1: a REQUIRES cycle (A requires B, B requires A) terminates with B added once")
    void cycleTerminates() {
        rules(10L, rule(1, "REQUIRES", 10L, 20L));
        rules(20L, rule(2, "REQUIRES", 20L, 10L));

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getSelections()).containsOnlyKeys("required-20");
        assertThat(dto.getDefaultsTruncated()).isFalse();
        assertThat(solver.evaluate(session).getViolations()).isEmpty();
    }

    @Test
    @DisplayName("AC1: conflicting REQUIRES (A requires B, selected C excludes B) is skipped and reported, never added")
    void conflictingRequiresIsSkipped() {
        session.getSelections().put("opt", "30");
        rules(10L, rule(1, "REQUIRES", 10L, 20L));
        rules(30L, rule(3, "EXCLUDES", 30L, 20L));
        rules(20L);

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getSelections()).doesNotContainKey("required-20");
        assertThat(dto.getSkippedDefaults()).singleElement().satisfies(s -> {
            assertThat(s.targetProductId()).isEqualTo(20L);
            assertThat(s.sourceProductId()).isEqualTo(10L);
            assertThat(s.reason()).isEqualTo("EXCLUDED");
            assertThat(s.source()).isEqualTo("REQUIRED");
        });
    }

    @Test
    @DisplayName("AC1: a chain longer than the pass cap is bounded, truncation is reported, nothing violating is added")
    void capBoundsAndReportsTruncation() {
        for (long p = 10; p < 40; p++) {
            rules(p, rule(p, "REQUIRES", p, p + 1));
        }
        rules(40L);

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getDefaultsTruncated()).isTrue();
        assertThat(dto.getSelections().size()).isLessThanOrEqualTo(PASS_CAP);
    }

    @Test
    @DisplayName("AC1: result is deterministic across runs and ordered by rule id")
    void deterministic() {
        rules(10L, rule(2, "REQUIRES", 10L, 25L), rule(1, "REQUIRES", 10L, 20L), rule(3, "DEFAULT", 10L, 30L));
        rules(20L);
        rules(25L);
        rules(30L);

        Map<String, String> first = solver.defaultSelections(session).applied();
        Map<String, String> second = solver.defaultSelections(session).applied();

        assertThat(first.keySet()).containsExactly("required-20", "required-25", "default-30");
        assertThat(second).isEqualTo(first);
    }

    @Test
    @DisplayName("AC4: a null-tenant legacy session is not found (404) and nothing is computed")
    void nullTenantSessionIsNotFound() {
        session.setTenantId(null);
        rules(10L, rule(1, "REQUIRES", 10L, 20L));

        assertThatThrownBy(() -> service.applyDefaults(1L)).isInstanceOf(ResourceNotFoundException.class);
        assertThat(session.getSelections()).isEmpty();
    }

    @Test
    @DisplayName("AC4: another tenant's session is not found (404)")
    void crossTenantIsNotFound() {
        session.setTenantId("tenant-b");

        assertThatThrownBy(() -> service.applyDefaults(1L)).isInstanceOf(ResourceNotFoundException.class);
    }

    private void chain(int targets) {
        for (long p = 10; p < 10 + targets; p++) {
            rules(p, rule(p, "REQUIRES", p, p + 1));
        }
        rules(10L + targets);
    }

    @Test
    @DisplayName("F1: a lower-id DEFAULT does not displace a hard REQUIRES that it excludes")
    void requiresOutranksDefault() {
        rules(10L, rule(1, "DEFAULT", 10L, 20L), rule(2, "REQUIRES", 10L, 30L));
        rules(20L, rule(5, "EXCLUDES", 20L, 30L));
        rules(30L);

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getSelections()).containsEntry("required-30", "30").doesNotContainKey("default-20");
        assertThat(dto.getSkippedDefaults()).singleElement().satisfies(k -> {
            assertThat(k.targetProductId()).isEqualTo(20L);
            assertThat(k.reason()).isEqualTo("EXCLUDED");
            assertThat(k.source()).isEqualTo("DEFAULT");
        });
        assertThat(solver.evaluate(session).getViolations()).isEmpty();
    }

    @Test
    @DisplayName("F2: ten required targets fit under the cap")
    void tenDeepChainFits() {
        chain(10);

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getSelections()).hasSize(10);
        assertThat(dto.getSkippedDefaults()).isEmpty();
        assertThat(dto.getDefaultsTruncated()).isFalse();
    }

    @Test
    @DisplayName("F2: eleven required targets are over the cap: skipped with DEPTH_EXCEEDED and flagged truncated")
    void elevenDeepChainIsReported() {
        chain(11);

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getSelections()).isEmpty();
        assertThat(dto.getDefaultsTruncated()).isTrue();
        assertThat(dto.getSkippedDefaults()).singleElement().satisfies(k -> {
            assertThat(k.reason()).isEqualTo("DEPTH_EXCEEDED");
            assertThat(k.source()).isEqualTo("REQUIRED");
            assertThat(k.targetProductId()).isEqualTo(11L);
        });
    }

    @Test
    @DisplayName("F2: a depth skip is cleared when a later pass fills the item by a shorter route")
    void depthSkipClearedByShorterRoute() {
        rules(10L, rule(100, "REQUIRES", 10L, 11L), rule(200, "REQUIRES", 10L, 18L));
        for (long p = 11; p < 22; p++) {
            rules(p, rule(p, "REQUIRES", p, p + 1));
        }
        rules(22L);

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getSelections()).containsKeys("required-11", "required-18", "required-22");
        assertThat(dto.getSkippedDefaults()).isEmpty();
        assertThat(dto.getDefaultsTruncated()).isFalse();
        assertThat(solver.evaluate(session).getViolations()).isEmpty();
    }

    @Test
    @DisplayName("F3: the skip names the deeper product in the chain that the reason applies to")
    void skipNamesBlockingMember() {
        session.getSelections().put("opt", "40");
        rules(10L, rule(1, "REQUIRES", 10L, 20L));
        rules(20L, rule(2, "REQUIRES", 20L, 30L));
        rules(30L);
        rules(40L, rule(3, "EXCLUDES", 40L, 30L));

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getSkippedDefaults()).singleElement().satisfies(k -> {
            assertThat(k.targetProductId()).isEqualTo(20L);
            assertThat(k.blockedByProductId()).isEqualTo(30L);
            assertThat(k.reason()).isEqualTo("EXCLUDED");
        });
    }

    @Test
    @DisplayName("F4: a target both defaulted and required is filled once as required, with no stale default skip")
    void requiredFillLeavesNoStaleDefaultSkip() {
        rules(10L, rule(1, "DEFAULT", 10L, 20L), rule(2, "REQUIRES", 10L, 20L));
        rules(20L, rule(3, "REQUIRES", 20L, 50L));
        rules(50L);

        ConfigurationSessionDto dto = service.applyDefaults(1L);

        assertThat(dto.getSelections()).containsOnlyKeys("required-20", "required-50");
        assertThat(dto.getSkippedDefaults()).isEmpty();
    }
}
