package com.opencrm.configuration.constraint;

import com.opencrm.configuration.evaluate.ProductRuleEvaluationCore;
import com.opencrm.configuration.product.ProductConfigurationRuleClient;
import com.opencrm.configuration.product.ProductConfigurationRuleDto;
import com.opencrm.configuration.session.ConfigurationSession;
import com.opencrm.configuration.session.ConfigurationStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;

/** DRG-427 / BC-02-04 ApplyDefaults: DEFAULT rules never add a selection that violates a hard constraint. */
@ExtendWith(MockitoExtension.class)
@DisplayName("ConstraintSolver.defaultSelections (DRG-427 ApplyDefaults)")
class ConstraintSolverDefaultsTest {

    @Mock
    private ProductConfigurationRuleClient ruleClient;

    @InjectMocks
    private ConstraintSolver solver;

    private static ProductConfigurationRuleDto rule(long id, String type, Long source, Long target) {
        return ProductConfigurationRuleDto.builder()
                .id(id).ruleType(type).sourceProductId(source).targetProductId(target).status("ACTIVE").build();
    }

    private void rules(long productId, ProductConfigurationRuleDto... rules) {
        lenient().when(ruleClient.getRulesForProduct(productId)).thenReturn(List.of(rules));
    }

    private static ConfigurationSession session(String productId, Map<String, String> selections) {
        return ConfigurationSession.builder()
                .productId(productId).userId("user-1").status(ConfigurationStatus.IN_PROGRESS)
                .selections(new LinkedHashMap<>(selections)).valid(false).build();
    }

    @Test
    @DisplayName("AC1/AC2: a DEFAULT target is offered under a default- key")
    void defaultTargetIsApplied() {
        rules(10L, rule(1, "DEFAULT", 10L, 20L));
        rules(20L);

        Map<String, String> added = solver.defaultSelections(session("10", Map.of())).applied();

        assertThat(added).containsExactly(Map.entry("default-20", "20"));
    }

    @Test
    @DisplayName("AC1: a default that the selection already excludes is not applied")
    void defaultExcludedBySelectedProductIsSkipped() {
        rules(10L, rule(1, "DEFAULT", 10L, 20L), rule(2, "EXCLUDES", 10L, 20L));
        rules(20L);

        assertThat(solver.defaultSelections(session("10", Map.of())).applied()).isEmpty();
    }

    @Test
    @DisplayName("AC1: a default whose own rule excludes a selected product is not applied")
    void defaultThatExcludesSelectedProductIsSkipped() {
        rules(10L, rule(1, "DEFAULT", 10L, 20L));
        rules(20L, rule(2, "EXCLUDES", 20L, 10L));

        assertThat(solver.defaultSelections(session("10", Map.of())).applied()).isEmpty();
    }

    @Test
    @DisplayName("AC1: of two defaults that exclude each other only the first is applied")
    void conflictingDefaultsApplyFirstOnly() {
        rules(10L, rule(1, "DEFAULT", 10L, 20L), rule(2, "DEFAULT", 10L, 30L));
        rules(20L, rule(3, "EXCLUDES", 20L, 30L));
        rules(30L);

        assertThat(solver.defaultSelections(session("10", Map.of())).applied()).containsOnlyKeys("default-20");
    }

    @Test
    @DisplayName("AC1 (DRG-971): an unmet REQUIRES no longer blocks an unrelated default; its target is filled too")
    void unmetRequiresDoesNotBlockUnrelatedDefault() {
        rules(10L, rule(1, "REQUIRES", 10L, 99L), rule(2, "DEFAULT", 10L, 20L));
        rules(20L);
        rules(99L);

        assertThat(solver.defaultSelections(session("10", Map.of())).applied()).containsOnlyKeys("default-20", "required-99");
    }

    @Test
    @DisplayName("defaults of defaults are applied; an already selected target and an inactive rule are not")
    void chainedAlreadySelectedAndInactive() {
        rules(10L, rule(1, "DEFAULT", 10L, 20L), rule(2, "DEFAULT", 10L, 40L),
                ProductConfigurationRuleDto.builder().id(3L).ruleType("DEFAULT").sourceProductId(10L)
                        .targetProductId(50L).status("INACTIVE").build());
        rules(20L, rule(4, "DEFAULT", 20L, 30L));
        rules(30L);
        rules(40L);

        Map<String, String> added = solver.defaultSelections(session("10", Map.of("addon", "40"))).applied();

        assertThat(added).containsOnlyKeys("default-20", "default-30");
    }

    @Test
    @DisplayName("the session is left unchanged")
    void sessionNotMutated() {
        rules(10L, rule(1, "DEFAULT", 10L, 20L));
        rules(20L);
        ConfigurationSession s = session("10", Map.of());

        solver.defaultSelections(s);

        assertThat(s.getSelections()).isEmpty();
    }

    @Test
    @DisplayName("a default whose own REQUIRES target is not selected is skipped and reported")
    void requiresUnmetIsSkippedAndReported() {
        rules(10L, rule(1, "DEFAULT", 10L, 20L));
        rules(20L, rule(2, "REQUIRES", 20L, 99L));
        rules(99L);

        ConstraintSolver.DefaultsResult result = solver.defaultSelections(session("10", Map.of()));

        assertThat(result.applied()).isEmpty();
        assertThat(result.skipped()).containsExactly(new ConstraintSolver.SkippedDefault(
                1L, 10L, 20L, ProductRuleEvaluationCore.DefaultSkip.REQUIRES_UNMET));
        assertThat(result.truncated()).isFalse();
    }

    @Test
    @DisplayName("an excluded default is reported as EXCLUDED")
    void excludedIsReported() {
        rules(10L, rule(1, "DEFAULT", 10L, 20L), rule(2, "EXCLUDES", 10L, 20L));
        rules(20L);

        assertThat(solver.defaultSelections(session("10", Map.of())).skipped())
                .extracting(skippedDefault -> skippedDefault.reason())
                .containsExactly(ProductRuleEvaluationCore.DefaultSkip.EXCLUDED);
    }

    @Test
    @DisplayName("a default cycle terminates and applies each product once")
    void cycleTerminates() {
        rules(10L, rule(1, "DEFAULT", 10L, 20L));
        rules(20L, rule(2, "DEFAULT", 20L, 30L));
        rules(30L, rule(3, "DEFAULT", 30L, 10L));

        ConstraintSolver.DefaultsResult result = solver.defaultSelections(session("10", Map.of()));

        assertThat(result.applied()).containsOnlyKeys("default-20", "default-30");
        assertThat(result.truncated()).isFalse();
    }

    @Test
    @DisplayName("the pass limit is reported, not silent: a chain longer than the limit is flagged truncated")
    void passLimitIsReported() {
        int length = ConstraintSolver.MAX_DEFAULT_PASSES + 2;
        for (long id = 10; id < 10 + length; id++) {
            rules(id, rule(id, "DEFAULT", id, id + 1));
        }
        rules(10L + length);

        ConstraintSolver.DefaultsResult result = solver.defaultSelections(session("10", Map.of()));

        assertThat(result.applied()).hasSize(ConstraintSolver.MAX_DEFAULT_PASSES);
        assertThat(result.truncated()).isTrue();
    }

    @Test
    @DisplayName("order is fixed by rule id, not by map iteration or rule list order")
    void orderIsDeterministic() {
        rules(10L, rule(5, "DEFAULT", 10L, 50L), rule(2, "DEFAULT", 10L, 20L), rule(9, "DEFAULT", 10L, 30L));
        rules(20L);
        rules(30L);
        rules(50L);

        assertThat(solver.defaultSelections(session("10", Map.of())).applied().keySet())
                .containsExactly("default-20", "default-50", "default-30");
    }
}
