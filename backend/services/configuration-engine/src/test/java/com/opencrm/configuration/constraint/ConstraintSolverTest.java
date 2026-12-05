package com.opencrm.configuration.constraint;

import com.opencrm.common.dto.ConfigurationValidationResult;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ConstraintSolver (Wave G2)")
class ConstraintSolverTest {

    @Mock
    private ProductConfigurationRuleClient ruleClient;

    @InjectMocks
    private ConstraintSolver solver;

    @Test
    @DisplayName("maps numeric productId and selection values to selected product IDs")
    void mapsNumericSelectionsToProductIds() {
        ConfigurationSession session = session("100", Map.of(
                "addon", "200",
                "color", "red",
                "blank", "  "
        ));

        assertThat(ConstraintSolver.selectedProductIds(session)).containsExactly(100L, 200L);
    }

    @Test
    @DisplayName("non-numeric productId alone yields empty selection and no rule fetch")
    void nonNumericProductIdDoesNotFetch() {
        ConfigurationSession session = session("PROD-001", Map.of("color", "red"));

        ConfigurationValidationResult result = solver.evaluate(session);

        assertThat(result.isValid()).isTrue();
        assertThat(result.getViolations()).isEmpty();
        verify(ruleClient, never()).getRulesForProduct(anyLong());
    }

    @Test
    @DisplayName("placeholder color/option_a rules are gone; empty numeric selection is valid")
    void noColorOptionPlaceholder() {
        ConfigurationSession session = session("10", Map.of());
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of());

        List<String> errors = solver.validate(session);

        assertThat(errors).isEmpty();
        assertThat(solver.evaluate(session).isValid()).isTrue();
    }

    @Test
    @DisplayName("REQUIRES miss is a hard failure via shared core")
    void requiresMissIsHard() {
        ConfigurationSession session = session("10", Map.of("option", "10"));
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder()
                        .id(1L)
                        .ruleType("REQUIRES")
                        .sourceProductId(10L)
                        .targetProductId(20L)
                        .errorMessage("Base requires addon")
                        .build()
        ));

        ConfigurationValidationResult result = solver.evaluate(session);

        assertThat(result.isValid()).isFalse();
        assertThat(solver.validate(session)).containsExactly("Base requires addon");
    }

    @Test
    @DisplayName("RECOMMENDS miss is soft: evaluate valid=true; validate() omits soft messages")
    void recommendsIsSoft() {
        ConfigurationSession session = session("10", Map.of("base", "10"));
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder()
                        .id(2L)
                        .ruleType("RECOMMENDS")
                        .sourceProductId(10L)
                        .targetProductId(30L)
                        .errorMessage("Consider warranty")
                        .build()
        ));

        ConfigurationValidationResult result = solver.evaluate(session);

        assertThat(result.isValid()).isTrue();
        assertThat(result.getViolations()).hasSize(1);
        assertThat(result.getViolations().get(0).getRuleType()).isEqualTo("RECOMMENDS");
        assertThat(solver.validate(session)).isEmpty();
        assertThat(ConstraintSolver.allViolationMessages(result)).containsExactly("Consider warranty");
    }

    @Test
    @DisplayName("EXCLUDES hit is hard when both products selected")
    void excludesHitIsHard() {
        ConfigurationSession session = session("10", Map.of("a", "10", "b", "30"));
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder()
                        .id(3L)
                        .ruleType("EXCLUDES")
                        .sourceProductId(10L)
                        .targetProductId(30L)
                        .errorMessage("Incompatible pair")
                        .build()
        ));
        when(ruleClient.getRulesForProduct(30L)).thenReturn(List.of());

        assertThat(solver.evaluate(session).isValid()).isFalse();
        assertThat(solver.validate(session)).containsExactly("Incompatible pair");
    }

    @Test
    @DisplayName("isCompatible rejects hard-invalid candidate selection")
    void isCompatibleUsesHardValidity() {
        ConfigurationSession session = session("10", Map.of("base", "10"));
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder()
                        .id(4L)
                        .ruleType("EXCLUDES")
                        .sourceProductId(10L)
                        .targetProductId(99L)
                        .errorMessage("No 99")
                        .build()
        ));
        when(ruleClient.getRulesForProduct(99L)).thenReturn(List.of());

        assertThat(solver.isCompatible(session, "addon", "99")).isFalse();
        assertThat(solver.isCompatible(session, "addon", "blue")).isTrue();
    }

    @Test
    @DisplayName("session selections drive attr:key=value VALIDATES (match → valid)")
    void validatesExpressionMatchViaSelections() {
        ConfigurationSession session = session("10", Map.of("base", "10", "color", "red"));
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder()
                        .id(5L)
                        .ruleType("VALIDATES")
                        .sourceProductId(10L)
                        .conditionExpression("attr:color=red")
                        .build()
        ));

        assertThat(solver.evaluate(session).isValid()).isTrue();
        assertThat(solver.validate(session)).isEmpty();
    }

    @Test
    @DisplayName("session selections drive attr:key=value VALIDATES (mismatch → hard fail)")
    void validatesExpressionMismatchViaSelections() {
        ConfigurationSession session = session("10", Map.of("base", "10", "color", "blue"));
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder()
                        .id(6L)
                        .ruleType("VALIDATES")
                        .sourceProductId(10L)
                        .conditionExpression("attr:color=red")
                        .errorMessage("Color must be red")
                        .build()
        ));

        ConfigurationValidationResult result = solver.evaluate(session);

        assertThat(result.isValid()).isFalse();
        assertThat(solver.validate(session)).containsExactly("Color must be red");
    }

    @Test
    @DisplayName("session selections drive attr:key in:v1,v2 VALIDATES (match → valid)")
    void validatesAttrInMatchViaSelections() {
        ConfigurationSession session = session("10", Map.of("base", "10", "color", "blue"));
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder()
                        .id(7L)
                        .ruleType("VALIDATES")
                        .sourceProductId(10L)
                        .conditionExpression("attr:color in:red,blue")
                        .build()
        ));

        assertThat(solver.evaluate(session).isValid()).isTrue();
        assertThat(solver.validate(session)).isEmpty();
    }

    @Test
    @DisplayName("session selections drive attr:key in:v1,v2 VALIDATES (mismatch → hard fail)")
    void validatesAttrInMismatchViaSelections() {
        ConfigurationSession session = session("10", Map.of("base", "10", "color", "green"));
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder()
                        .id(8L)
                        .ruleType("VALIDATES")
                        .sourceProductId(10L)
                        .conditionExpression("attr:color in:red,blue")
                        .errorMessage("Color must be red or blue")
                        .build()
        ));

        ConfigurationValidationResult result = solver.evaluate(session);

        assertThat(result.isValid()).isFalse();
        assertThat(solver.validate(session)).containsExactly("Color must be red or blue");
    }

    @Test
    @DisplayName("DRG-424 GetSessionState: available options are REQUIRES/RECOMMENDS targets minus EXCLUDES and selected")
    void availableOptionIdsExcludesSelectedAndExcluded() {
        ConfigurationSession session = session("10", Map.of("addon", "20"));
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                // already selected: must not reappear as "available"
                ProductConfigurationRuleDto.builder()
                        .id(1L).ruleType("REQUIRES").sourceProductId(10L).targetProductId(20L).build(),
                // candidate: survives
                ProductConfigurationRuleDto.builder()
                        .id(2L).ruleType("RECOMMENDS").sourceProductId(10L).targetProductId(30L).build(),
                // candidate, but also EXCLUDES'd: must not survive
                ProductConfigurationRuleDto.builder()
                        .id(3L).ruleType("REQUIRES").sourceProductId(10L).targetProductId(40L).build(),
                ProductConfigurationRuleDto.builder()
                        .id(4L).ruleType("EXCLUDES").sourceProductId(10L).targetProductId(40L).build()
        ));
        when(ruleClient.getRulesForProduct(20L)).thenReturn(List.of());
        // DRG-425: the surviving candidate's own rules are read too (candidate-side EXCLUDES); it has none.
        when(ruleClient.getRulesForProduct(30L)).thenReturn(List.of());

        List<Long> available = solver.availableOptionIds(session);

        assertThat(available).containsExactly(30L);
    }

    @Test
    void inactiveRulesDoNotSuggestOrExcludeOptions() {
        ConfigurationSession session = session("10", Map.of());
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder().id(1L).ruleType("RECOMMENDS")
                        .sourceProductId(10L).targetProductId(20L).status("DRAFT").build(),
                ProductConfigurationRuleDto.builder().id(2L).ruleType("REQUIRES")
                        .sourceProductId(10L).targetProductId(30L).status("ACTIVE").build(),
                ProductConfigurationRuleDto.builder().id(3L).ruleType("EXCLUDES")
                        .sourceProductId(10L).targetProductId(30L).status("RETIRED").build()
        ));
        // DRG-425: the surviving candidate's own rules are read too (candidate-side EXCLUDES); it has none.
        when(ruleClient.getRulesForProduct(30L)).thenReturn(List.of());

        assertThat(solver.availableOptionIds(session)).containsExactly(30L);
    }

    @Test
    @DisplayName("available options is empty with no numeric selection to seed rule lookup")
    void availableOptionIdsEmptyWithoutSelection() {
        ConfigurationSession session = session("PROD-001", Map.of("color", "red"));

        assertThat(solver.availableOptionIds(session)).isEmpty();
        verify(ruleClient, never()).getRulesForProduct(anyLong());
    }

    @Test
    @DisplayName("DRG-425 compatibility: a candidate whose own EXCLUDES rule hits a selected product is not available")
    void candidateThatExcludesASelectedProductIsNotAvailable() {
        ConfigurationSession session = session("10", Map.of("addon", "20"));
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder()
                        .id(1L).ruleType("RECOMMENDS").sourceProductId(10L).targetProductId(30L).build(),
                ProductConfigurationRuleDto.builder()
                        .id(2L).ruleType("RECOMMENDS").sourceProductId(10L).targetProductId(40L).build()
        ));
        when(ruleClient.getRulesForProduct(20L)).thenReturn(List.of());
        // 40 declares it cannot sit next to the already-selected 20: selecting it would add a hard EXCLUDES
        // violation, so it must not be offered.
        when(ruleClient.getRulesForProduct(30L)).thenReturn(List.of());
        when(ruleClient.getRulesForProduct(40L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder()
                        .id(3L).ruleType("EXCLUDES").sourceProductId(40L).targetProductId(20L).build()
        ));

        assertThat(solver.availableOptionIds(session)).containsExactly(30L);
    }

    @Test
    @DisplayName("DRG-425 compatibility: an inactive EXCLUDES on the candidate does not hide it")
    void inactiveCandidateExcludesDoesNotHideIt() {
        ConfigurationSession session = session("10", Map.of());
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder()
                        .id(1L).ruleType("RECOMMENDS").sourceProductId(10L).targetProductId(30L).build()
        ));
        when(ruleClient.getRulesForProduct(30L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder().id(2L).ruleType("EXCLUDES")
                        .sourceProductId(30L).targetProductId(10L).status("RETIRED").build()
        ));

        assertThat(solver.availableOptionIds(session)).containsExactly(30L);
    }

    @Test
    @DisplayName("DRG-425 cardinality: a product already selected under any option key is never offered again")
    void productSelectedUnderAnotherKeyIsNotOfferedAgain() {
        ConfigurationSession session = session("10", Map.of("addon", "30"));
        when(ruleClient.getRulesForProduct(10L)).thenReturn(List.of(
                ProductConfigurationRuleDto.builder()
                        .id(1L).ruleType("RECOMMENDS").sourceProductId(10L).targetProductId(30L).build()
        ));
        when(ruleClient.getRulesForProduct(30L)).thenReturn(List.of());

        assertThat(solver.availableOptionIds(session)).isEmpty();
    }

    @Test
    @DisplayName("DRG-425 diff: newly available = after minus before; newly unavailable = before minus after, "
            + "minus what is now selected")
    void availabilityDiffComparesBeforeAndAfter() {
        // 30 was just selected (so it left "available" because it is chosen, not because it became unavailable);
        // 40 was excluded by the change; 50 was unlocked by it.
        ConfigurationSession after = session("10", Map.of("addon", "30"));

        ConstraintSolver.AvailabilityDiff diff = ConstraintSolver.availabilityDiff(
                List.of(30L, 40L, 60L), List.of(60L, 50L), after);

        assertThat(diff.newlyAvailableOptionIds()).containsExactly(50L);
        assertThat(diff.newlyUnavailableOptionIds()).containsExactly(40L);
    }

    @Test
    @DisplayName("DRG-425 diff: nothing changed yields two empty lists, never null")
    void availabilityDiffEmptyWhenUnchanged() {
        ConstraintSolver.AvailabilityDiff diff = ConstraintSolver.availabilityDiff(
                List.of(30L), List.of(30L), session("10", Map.of()));

        assertThat(diff.newlyAvailableOptionIds()).isEmpty();
        assertThat(diff.newlyUnavailableOptionIds()).isEmpty();
    }

    @Test
    @DisplayName("sessionAttributes copies selection map for expression evaluation")
    void sessionAttributesFromSelections() {
        ConfigurationSession session = session("10", Map.of("color", "red", "size", "L"));
        assertThat(ConstraintSolver.sessionAttributes(session))
                .containsEntry("color", "red")
                .containsEntry("size", "L");
        assertThat(ConstraintSolver.sessionAttributes(session("10", Map.of()))).isEmpty();
    }

    private static ConfigurationSession session(String productId, Map<String, String> selections) {
        return ConfigurationSession.builder()
                .productId(productId)
                .userId("user-1")
                .status(ConfigurationStatus.IN_PROGRESS)
                .selections(new LinkedHashMap<>(selections))
                .valid(false)
                .build();
    }
}
