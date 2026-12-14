package com.opencrm.contract.documents.apply;

import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.ApplicationUnitStatus;
import com.opencrm.contract.domain.documents.DocumentApplyLedgerEntry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpStatus;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;

/**
 * Unit tests for DRG-625 configurable S4 readiness/per-tenant rollout gate and
 * both halves of DEF-582-1 (locked prior-unit check + [BLOCKED, DIGEST_CONFLICT] crash-resume parity).
 */
@Tag("unit")
class S4RolloutEnablementTest {

    private static final LocalDate START = LocalDate.of(2026, 1, 1);
    private static final LocalDate END = LocalDate.of(2026, 12, 31);
    private static final String WRONG_DIGEST = "ab".repeat(32);

    @Test
    void readinessDefaultsFailClosedAndEnforcesPerTenantAllowList() {
        UUID optedIn = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        UUID other = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");

        AssetLifecycleReadiness defaultReadiness = new AssetLifecycleReadiness();
        assertThat(defaultReadiness.isReady()).isFalse();
        assertThat(defaultReadiness.isTenantScoped()).isTrue();
        assertThat(defaultReadiness.isReadyForTenant(optedIn)).isFalse();
        assertThat(defaultReadiness.allowedTenants()).isEmpty();

        // Flag enabled but allow-list empty -> still fail-closed
        AssetLifecycleReadiness enabledEmpty = new AssetLifecycleReadiness(true, "  ");
        assertThat(enabledEmpty.isReady()).isTrue();
        assertThat(enabledEmpty.isTenantScoped()).isTrue();
        assertThat(enabledEmpty.isReadyForTenant(optedIn)).isFalse();
        assertThat(enabledEmpty.isReadyForTenant(null)).isFalse();

        // Flag disabled even with tenant listed -> still fail-closed
        AssetLifecycleReadiness disabledWithTenant = new AssetLifecycleReadiness(false, optedIn.toString());
        assertThat(disabledWithTenant.isReady()).isFalse();
        assertThat(disabledWithTenant.isReadyForTenant(optedIn)).isFalse();

        // Flag enabled + tenant listed (case-insensitive & trimmed) -> opted-in allowed, others blocked
        AssetLifecycleReadiness optedInReadiness = new AssetLifecycleReadiness(
                true, "  " + optedIn.toString().toUpperCase() + " , , ");
        assertThat(optedInReadiness.isReady()).isTrue();
        assertThat(optedInReadiness.isReadyForTenant(optedIn)).isTrue();
        assertThat(optedInReadiness.isReadyForTenant(other)).isFalse();
        assertThat(optedInReadiness.isReadyForTenant(null)).isFalse();
    }

    @Test
    void springPropertyBindingDefaultsOffAndSupportsPerTenantOptIn() {
        UUID tenant = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID other = UUID.fromString("22222222-2222-4222-8222-222222222222");

        new ApplicationContextRunner()
                .withUserConfiguration(AssetLifecycleReadiness.class)
                .run(ctx -> {
                    AssetLifecycleReadiness bean = ctx.getBean(AssetLifecycleReadiness.class);
                    assertThat(bean.isReady()).isFalse();
                    assertThat(bean.isTenantScoped()).isTrue();
                    assertThat(bean.isReadyForTenant(tenant)).isFalse();
                });

        new ApplicationContextRunner()
                .withUserConfiguration(AssetLifecycleReadiness.class)
                .withPropertyValues(
                        AssetLifecycleReadiness.S4_ENABLED_PROPERTY + "=true",
                        AssetLifecycleReadiness.DOCUMENT_PATH_TENANTS_PROPERTY + "=" + tenant)
                .run(ctx -> {
                    AssetLifecycleReadiness bean = ctx.getBean(AssetLifecycleReadiness.class);
                    assertThat(bean.isReady()).isTrue();
                    assertThat(bean.isReadyForTenant(tenant)).isTrue();
                    assertThat(bean.isReadyForTenant(other)).isFalse();
                });
    }

    @Test
    void orchestratorAllowsOptedInTenantAndHoldsNonOptedInOrEmptyAllowListTenants() throws Exception {
        ApplyFixture optedInFixture = oneAddUnit();
        replaceReadiness(optedInFixture.orchestrator,
                new AssetLifecycleReadiness(true, optedInFixture.tenantId.toString()));
        ApplyResult applied = optedInFixture.apply();
        assertThat(applied.status()).isEqualTo(AmendmentDocumentStatus.APPLIED);
        assertThat(optedInFixture.ledger).hasSize(1);

        ApplyFixture nonOptedInFixture = oneAddUnit();
        replaceReadiness(nonOptedInFixture.orchestrator,
                new AssetLifecycleReadiness(true, UUID.randomUUID().toString()));
        assertHeld(nonOptedInFixture);
        assertThat(nonOptedInFixture.ledger).isEmpty();
        assertThat(nonOptedInFixture.eventsOfType(DocumentApplyOrchestrator.EVENT_REFUSED)).isEqualTo(1);

        ApplyFixture emptyListFixture = oneAddUnit();
        replaceReadiness(emptyListFixture.orchestrator, new AssetLifecycleReadiness(true, ""));
        assertHeld(emptyListFixture);
        assertThat(emptyListFixture.ledger).isEmpty();
    }

    @Test
    void def5821BlockedUnitFollowedByDigestConflictTransitionsToApplyBlockedUnderLock() {
        ApplyFixture fixture = new ApplyFixture(true);
        Subscription first = fixture.subscription(1L, 4L, START, END);
        Subscription second = fixture.subscription(2L, 7L, START, END);
        var unit1 = fixture.unit(1, first, 4L);
        fixture.unit(2, second, 7L);
        fixture.line(1, ActionCode.ADD, null, BigDecimal.ONE, START, END, "pb-1");
        fixture.line(2, ActionCode.ADD, null, BigDecimal.ONE, START, END, "pb-1");

        // Simulate crash after unit 1 committed BLOCKED with valid attempt evidence, before unit 2 ran
        unit1.setStatus(ApplicationUnitStatus.BLOCKED);
        unit1.setBlockReason("V3");
        unit1.setAttemptRevisionNo(fixture.document.getCurrentRevisionNo());
        unit1.setAttemptPinFingerprint(
                DocumentApplyOrchestrator.pinFingerprint(fixture.document, unit1, fixture.command()));
        unit1.setApplyKeyDigest(DocumentApplyDigest.unitDigest(
                fixture.document.getId(), unit1,
                fixture.lines.stream().filter(l -> l.unitNo() == 1).toList()));

        // Unit 2 now hits DIGEST_CONFLICT against a stale ledger row on retry
        fixture.ledger.put(fixture.document.getId() + ":2", DocumentApplyLedgerEntry.builder()
                .documentId(fixture.document.getId())
                .unitNo(2)
                .tenantId(fixture.tenantId)
                .applyKeyDigest(WRONG_DIGEST)
                .createdBy("earlier")
                .build());

        ApplyResult result = fixture.apply();

        assertThat(result.replayed()).isFalse();
        assertThat(result.status()).isEqualTo(AmendmentDocumentStatus.APPLY_BLOCKED);
        assertThat(result.unitOutcomes()).extracting(
                        unitOutcome -> unitOutcome.unitId(),
                        unitOutcome -> unitOutcome.outcome(),
                        unitOutcome -> unitOutcome.reason())
                .containsExactly(
                        tuple(1, ApplicationUnitStatus.BLOCKED.name(), "V3"),
                        tuple(2, ApplicationUnitStatus.BLOCKED.name(), "DIGEST_CONFLICT"));
        assertThat(fixture.document.getStatus()).isEqualTo(AmendmentDocumentStatus.APPLY_BLOCKED);
        assertThat(fixture.units).extracting(u -> u.getStatus())
                .containsExactly(ApplicationUnitStatus.BLOCKED, ApplicationUnitStatus.BLOCKED);
        assertThat(fixture.eventsOfType(DocumentApplyOrchestrator.EVENT_DOCUMENT_BLOCKED)).isEqualTo(1);
        assertThat(fixture.eventsOfType(DocumentApplyOrchestrator.EVENT_REFUSED)).isZero();

        // Preflight(1) + unit1(2) + unit2(3) + hasPriorUnitProgressUnderLock(4) + blockDigestConflict(5) + finalize(6)
        verify(fixture.gateway, atLeast(6)).lockDocument(fixture.document.getId());
    }

    @Test
    void def5821ZeroPriorCommittedUnitsStillRefuses409DigestConflict() {
        ApplyFixture fixture = new ApplyFixture(true);
        Subscription first = fixture.subscription(1L, 4L, START, END);
        Subscription second = fixture.subscription(2L, 7L, START, END);
        fixture.unit(1, first, 4L);
        fixture.unit(2, second, 7L);
        fixture.line(1, ActionCode.ADD, null, BigDecimal.ONE, START, END, "pb-1");
        fixture.line(2, ActionCode.ADD, null, BigDecimal.ONE, START, END, "pb-1");

        // Only unit 1 has a conflicting ledger row (unit 2 has none, so preflight PROCEEDs into the loop)
        fixture.ledger.put(fixture.document.getId() + ":1", DocumentApplyLedgerEntry.builder()
                .documentId(fixture.document.getId())
                .unitNo(1)
                .tenantId(fixture.tenantId)
                .applyKeyDigest(WRONG_DIGEST)
                .createdBy("earlier")
                .build());

        assertThatThrownBy(fixture::apply)
                .isInstanceOfSatisfying(DocumentApplyException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo("DIGEST_CONFLICT");
                });
        assertThat(fixture.document.getStatus()).isEqualTo(AmendmentDocumentStatus.EXECUTED);
        assertThat(fixture.units).extracting(u -> u.getStatus())
                .containsExactly(ApplicationUnitStatus.PENDING, ApplicationUnitStatus.PENDING);
        assertThat(fixture.eventsOfType(DocumentApplyOrchestrator.EVENT_REFUSED)).isEqualTo(1);
    }

    private static ApplyFixture oneAddUnit() {
        ApplyFixture fixture = new ApplyFixture(false);
        Subscription subscription = fixture.subscription(1L, 3L, START, END);
        fixture.unit(1, subscription, 3L);
        fixture.line(1, ActionCode.ADD, null, BigDecimal.ONE, START, END, "pb-1");
        return fixture;
    }

    private static void assertHeld(ApplyFixture fixture) {
        assertThatThrownBy(fixture::apply)
                .isInstanceOfSatisfying(DocumentApplyException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getErrorCode()).isEqualTo("ASSET_LIFECYCLE_HOLD");
                });
    }

    private static void replaceReadiness(DocumentApplyOrchestrator orchestrator,
                                         AssetLifecycleReadiness readiness) throws Exception {
        Field field = DocumentApplyOrchestrator.class.getDeclaredField("assetLifecycleReadiness");
        field.setAccessible(true);
        field.set(orchestrator, readiness);
    }
}
