package com.opencrm.pricing.managed;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
class ManagedPolicyScopeTest {

    private static final LocalDate JAN = LocalDate.of(2026, 1, 1);
    private static final LocalDate JUL = LocalDate.of(2026, 7, 1);
    private static final LocalDate NEXT = LocalDate.of(2027, 1, 1);

    @Test
    @DisplayName("dates are start-inclusive and end-exclusive, and adjacent windows do not overlap")
    void dateWindowIsHalfOpen() {
        assertThat(ManagedPolicyScope.contains(JAN, JUL, JAN)).isTrue();
        assertThat(ManagedPolicyScope.contains(JAN, JUL, JUL.minusDays(1))).isTrue();
        assertThat(ManagedPolicyScope.contains(JAN, JUL, JUL)).isFalse();
        assertThat(ManagedPolicyScope.overlaps(JAN, JUL, JUL, NEXT)).isFalse();
        assertThat(ManagedPolicyScope.overlaps(JAN, JUL, JAN, NEXT)).isTrue();
        assertThat(ManagedPolicyScope.covers(JAN, null, JAN, JUL)).isTrue();
        assertThat(ManagedPolicyScope.covers(JUL, NEXT, JAN, NEXT)).isFalse();
    }

    @Test
    @DisplayName("equal scope is a replacement, nested scope is unique, and crossed wildcards tie")
    void scopeTieIsOnlyTheUnresolvedCase() {
        assertThat(ManagedPolicyScope.same("US", null, null, "US", null, null)).isTrue();
        assertThat(ManagedPolicyScope.disjoint("US", null, null, "EU", "ENT", null)).isTrue();
        assertThat(ManagedPolicyScope.nested("US", "ENT", null, "US", null, null)).isTrue();
        assertThat(ManagedPolicyScope.tie("US", null, null, null, "ENT", null)).isTrue();
        assertThat(ManagedPolicyScope.tie("US", "ENT", null, "US", null, null)).isFalse();
        assertThat(ManagedPolicyScope.matches("US", null, null, "US", "SMB", "NEW")).isTrue();
        assertThat(ManagedPolicyScope.matches("US", null, null, "EU", "SMB", "NEW")).isFalse();
        assertThat(ManagedPolicyScope.matches("US", null, null, null, null, null)).isFalse();
        assertThat(ManagedPolicyScope.specificity("US", "ENT", "NEW")).isEqualTo(3);
        assertThat(ManagedPolicyScope.normalize("  ")).isNull();
        assertThat(ManagedPolicyScope.normalize(" US ")).isEqualTo("US");
    }
}
