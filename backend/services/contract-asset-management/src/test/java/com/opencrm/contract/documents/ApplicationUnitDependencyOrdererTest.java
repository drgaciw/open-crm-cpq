package com.opencrm.contract.documents;

import com.opencrm.contract.documents.ApplicationUnitDependencyOrderer.UnitSpec;
import com.opencrm.contract.documents.ApplicationUnitDependencyOrderer.UnsafeUnitOrderException;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.AmendmentApplicationUnit;
import com.opencrm.contract.domain.documents.AmendmentDocumentLine;
import com.opencrm.contract.domain.documents.ApplyTargetType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for DRG-565 {@link ApplicationUnitDependencyOrderer}.
 */
@Tag("unit")
class ApplicationUnitDependencyOrdererTest {

    @Test
    void ordersCreateBeforeUpdateBeforeRemoveAndOmitsNoneUnits() {
        List<UnitSpec> specs = List.of(
                new UnitSpec(1, ApplyTargetType.SUBSCRIPTION, Set.of(ActionCode.REMOVE)),
                new UnitSpec(2, ApplyTargetType.SUBSCRIPTION, Set.of(ActionCode.UPDATE)),
                new UnitSpec(3, ApplyTargetType.SUBSCRIPTION, Set.of(ActionCode.ADD)),
                new UnitSpec(4, ApplyTargetType.NONE, Set.of(ActionCode.UPDATE)),
                new UnitSpec(5, ApplyTargetType.SUBSCRIPTION, Set.of(ActionCode.TERMINATE))
        );

        Map<Integer, Integer> ordered = ApplicationUnitDependencyOrderer.order(specs);

        assertThat(ordered).doesNotContainKey(4);
        assertThat(ordered).containsOnlyKeys(1, 2, 3, 5);
        assertThat(ordered.get(3)).isEqualTo(1); // ADD first
        assertThat(ordered.get(2)).isEqualTo(2); // UPDATE second
        assertThat(ordered.get(1)).isEqualTo(3); // REMOVE third
        assertThat(ordered.get(5)).isEqualTo(4); // TERMINATE fourth
    }

    @Test
    void refusesCyclesAndUnsafeReversedDependenciesAndMixedCreateTerminateUnit() {
        // Explicit unsafe reversed dependency: ADD (unit 2) depending on REMOVE (unit 1)
        List<UnitSpec> reversed = List.of(
                new UnitSpec(1, ApplyTargetType.SUBSCRIPTION, Set.of(ActionCode.REMOVE)),
                new UnitSpec(2, ApplyTargetType.SUBSCRIPTION, Set.of(ActionCode.ADD), Set.of(1))
        );
        assertThatThrownBy(() -> ApplicationUnitDependencyOrderer.order(reversed))
                .isInstanceOf(UnsafeUnitOrderException.class)
                .satisfies(ex -> assertThat(((UnsafeUnitOrderException) ex).ruleId()).isEqualTo("V12"));

        // Explicit cycle among UPDATE units
        List<UnitSpec> cycle = List.of(
                new UnitSpec(1, ApplyTargetType.SUBSCRIPTION, Set.of(ActionCode.UPDATE), Set.of(2)),
                new UnitSpec(2, ApplyTargetType.SUBSCRIPTION, Set.of(ActionCode.UPDATE), Set.of(1))
        );
        assertThatThrownBy(() -> ApplicationUnitDependencyOrderer.order(cycle))
                .isInstanceOf(UnsafeUnitOrderException.class)
                .satisfies(ex -> assertThat(((UnsafeUnitOrderException) ex).ruleId()).isEqualTo("V12"));

        // Single unit mixing ADD and REMOVE
        List<UnitSpec> mixedUnit = List.of(
                new UnitSpec(1, ApplyTargetType.SUBSCRIPTION, Set.of(ActionCode.ADD, ActionCode.REMOVE))
        );
        assertThatThrownBy(() -> ApplicationUnitDependencyOrderer.order(mixedUnit))
                .isInstanceOf(UnsafeUnitOrderException.class)
                .satisfies(ex -> assertThat(((UnsafeUnitOrderException) ex).ruleId()).isEqualTo("V12"));
    }

    @Test
    void isRemoveAfterAddDetectsSafeAndUnsafePersistedUnitOrders() {
        AmendmentDocumentLine removeLine = AmendmentDocumentLine.builder()
                .actionCode(ActionCode.REMOVE)
                .applyTargetType(ApplyTargetType.SUBSCRIPTION)
                .applicationUnitNo(1)
                .build();
        AmendmentDocumentLine addLine = AmendmentDocumentLine.builder()
                .actionCode(ActionCode.ADD)
                .applyTargetType(ApplyTargetType.SUBSCRIPTION)
                .applicationUnitNo(2)
                .build();

        // Safe: ADD order 1 < REMOVE order 2
        AmendmentApplicationUnit safeAdd = AmendmentApplicationUnit.builder().unitNo(2).dependencyOrder(1).build();
        AmendmentApplicationUnit safeRemove = AmendmentApplicationUnit.builder().unitNo(1).dependencyOrder(2).build();
        assertThat(ApplicationUnitDependencyOrderer.isRemoveAfterAdd(
                List.of(removeLine, addLine), List.of(safeAdd, safeRemove))).isTrue();

        // Unsafe: REMOVE order 1 < ADD order 2
        AmendmentApplicationUnit unsafeRemove = AmendmentApplicationUnit.builder().unitNo(1).dependencyOrder(1).build();
        AmendmentApplicationUnit unsafeAdd = AmendmentApplicationUnit.builder().unitNo(2).dependencyOrder(2).build();
        assertThat(ApplicationUnitDependencyOrderer.isRemoveAfterAdd(
                List.of(removeLine, addLine), List.of(unsafeRemove, unsafeAdd))).isFalse();
    }
}
