package com.opencrm.contract.migrationphase;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.CoexistenceCheckResponse;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.ExpansionApprovalEvidence;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.ManifestFilter;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.ManifestMetadata;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.PhaseExpansionValidationRequest;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.PhaseExpansionValidationResponse;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.PhaseManifestPreviewRequest;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.PhaseManifestPreviewResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit proofs for DRG-598 {@link MigrationPhaseManifestService} matching {@code AC-598-1..3}.
 */
@Tag("unit")
@DisplayName("DRG-598 MigrationPhaseManifestService read-only unit tests")
class MigrationPhaseManifestServiceTest {

    private static final UUID TENANT_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");

    @Test
    @DisplayName("AC-598-1: orders nearest end dates first inside finite 90-day window and respects manifest metric filters")
    @SuppressWarnings("unchecked")
    void previewOrdersNearestEndDatesFirstAndAppliesFilter() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(TENANT_ID))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            return List.of(
                    mapEligible(mapper, 101L, LocalDate.of(2026, 11, 1)),
                    mapEligible(mapper, 103L, LocalDate.of(2026, 12, 15)),
                    mapEligible(mapper, 102L, LocalDate.of(2027, 6, 1))
            );
        });

        MigrationPhaseManifestService service = new MigrationPhaseManifestService(jdbc);
        PhaseManifestPreviewResponse res = service.previewPhaseManifest(
                TENANT_ID,
                new PhaseManifestPreviewRequest(
                        LocalDate.of(2026, 10, 2),
                        LocalDate.of(2026, 12, 31),
                        null,
                        null,
                        false));

        assertThat(res.manifestSubscriptionIds()).containsExactly(101L, 103L);
        assertThat(res.excludedSubscriptionIds()).containsExactly(102L);
        assertThat(res.backfillInvoked()).isFalse();
        assertThat(res.headerWritten()).isFalse();
        assertThat(res.oq11FlagChanged()).isFalse();
        assertThat(res.s7HeadersOnly()).isTrue();
        assertThat(res.syntheticHistoryIncluded()).isFalse();
        assertThat(res.drg660TrackSeparate()).isTrue();
        assertThat(res.drg657TrackSeparate()).isTrue();

        // Manifest-carried metric filter (segment=enterprise) excludes non-matching row without DB columns
        PhaseManifestPreviewResponse filtered = service.previewPhaseManifest(
                TENANT_ID,
                new PhaseManifestPreviewRequest(
                        LocalDate.of(2026, 10, 2),
                        null,
                        new ManifestFilter("enterprise", "NA", null),
                        Map.of(
                                101L, new ManifestMetadata("enterprise", "NA", "core"),
                                103L, new ManifestMetadata("smb", "NA", "core")),
                        false));
        assertThat(filtered.windowEndDate()).isEqualTo(LocalDate.of(2026, 10, 2).plusDays(90));
        assertThat(filtered.manifestSubscriptionIds()).containsExactly(101L);
        assertThat(filtered.excludedSubscriptionIds()).containsExactly(103L, 102L);
    }

    @Test
    @DisplayName("Preview rejects missing executionDate (422) and >90-day Phase 1 window without expansionApproved (422)")
    void previewRejectsMissingExecutionDateAndOversizedWindow() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        MigrationPhaseManifestService service = new MigrationPhaseManifestService(jdbc);

        assertThatThrownBy(() -> service.previewPhaseManifest(TENANT_ID,
                new PhaseManifestPreviewRequest(null, null, null, null, false)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(MigrationPhaseManifestService.EXECUTION_DATE_REQUIRED);
                });

        assertThatThrownBy(() -> service.previewPhaseManifest(TENANT_ID,
                new PhaseManifestPreviewRequest(
                        LocalDate.of(2026, 10, 1),
                        LocalDate.of(2027, 2, 1),
                        null, null, false)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(MigrationPhaseManifestService.INVALID_MIGRATION_WINDOW);
                });
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("AC-598-2: unapproved expansion fails closed 409 MANIFEST_UNAPPROVED; approved expansion validates read-only")
    @SuppressWarnings("unchecked")
    void expansionGateRefusesUnapprovedAndValidatesApproved() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(TENANT_ID))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            return List.of(mapEligible(mapper, 202L, LocalDate.of(2027, 6, 1)));
        });

        MigrationPhaseManifestService service = new MigrationPhaseManifestService(jdbc);
        Instant approvedAt = Instant.parse("2026-12-08T20:05:00Z");

        // Placeholder "___ (drg, time)", blank actor, automated actor, null timestamp, missing restorePointId, dryRunVerified=false -> 409
        List<PhaseExpansionValidationRequest> unapproved = List.of(
                new PhaseExpansionValidationRequest(null, null, "___ (drg, time)", approvedAt, "rp-1", true, List.of(202L), null, null),
                new PhaseExpansionValidationRequest(null, null, "   ", approvedAt, "rp-1", true, List.of(202L), null, null),
                new PhaseExpansionValidationRequest(null, null, "system", approvedAt, "rp-1", true, List.of(202L), null, null),
                new PhaseExpansionValidationRequest(null, null, "drg", null, "rp-1", true, List.of(202L), null, null),
                new PhaseExpansionValidationRequest(null, null, "drg", approvedAt, "   ", true, List.of(202L), null, null),
                new PhaseExpansionValidationRequest(null, null, "drg", approvedAt, "rp-1", false, List.of(202L), null, null)
        );
        for (PhaseExpansionValidationRequest req : unapproved) {
            assertThatThrownBy(() -> service.validateExpansion(TENANT_ID, req))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> {
                        BusinessException be = (BusinessException) ex;
                        assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                        assertThat(be.getErrorCode()).isEqualTo(MigrationPhaseManifestService.MANIFEST_UNAPPROVED);
                    });
        }
        verifyNoInteractions(jdbc);

        PhaseExpansionValidationResponse approved = service.validateExpansion(
                TENANT_ID,
                new PhaseExpansionValidationRequest(
                        LocalDate.of(2026, 10, 1),
                        LocalDate.of(2027, 6, 30),
                        "drg",
                        approvedAt,
                        "pg-restore-20261208-01",
                        true,
                        List.of(202L),
                        new ManifestFilter("enterprise", null, null),
                        Map.of(202L, new ManifestMetadata("enterprise", "EMEA", "platform"))));

        assertThat(approved.expansionValidated()).isTrue();
        assertThat(approved.expansionApplied()).isFalse();
        assertThat(approved.backfillInvoked()).isFalse();
        assertThat(approved.headerWritten()).isFalse();
        assertThat(approved.oq11FlagChanged()).isFalse();
        assertThat(approved.s7HeadersOnly()).isTrue();
        assertThat(approved.syntheticHistoryIncluded()).isFalse();
        assertThat(approved.matchedSubscriptionIds()).containsExactly(202L);
    }

    @Test
    @DisplayName("AC-598-3: unmigrated subscription stays on CURRENT acceptance path; missing/foreign returns 404")
    @SuppressWarnings("unchecked")
    void coexistenceReturnsCurrentForUnmigratedAnd404ForMissing() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(301L), eq(TENANT_ID))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getLong("id")).thenReturn(301L);
            when(rs.getObject("contract_id", UUID.class)).thenReturn(null);
            return List.of(mapper.mapRow(rs, 0));
        });
        when(jdbc.query(anyString(), any(RowMapper.class), eq(999L), eq(TENANT_ID))).thenReturn(List.of());

        MigrationPhaseManifestService service = new MigrationPhaseManifestService(jdbc);
        CoexistenceCheckResponse res = service.checkCoexistence(TENANT_ID, 301L);
        assertThat(res.subscriptionId()).isEqualTo(301L);
        assertThat(res.contractId()).isNull();
        assertThat(res.headerWritten()).isFalse();
        assertThat(res.oq11FlagChanged()).isFalse();
        assertThat(res.acceptancePath()).isEqualTo("CURRENT");

        assertThatThrownBy(() -> service.checkCoexistence(TENANT_ID, 999L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(be.getErrorCode()).isEqualTo(MigrationPhaseManifestService.SUBSCRIPTION_NOT_FOUND);
                });
    }

    @Test
    @DisplayName("Null tenant fails closed 403 TENANT_REQUIRED across all operations")
    void nullTenantFailsClosed() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        MigrationPhaseManifestService service = new MigrationPhaseManifestService(jdbc);

        for (Runnable call : new Runnable[]{
                () -> service.previewPhaseManifest(null, new PhaseManifestPreviewRequest(LocalDate.of(2026, 12, 1), null, null, null, false)),
                () -> service.validateExpansion(null, new PhaseExpansionValidationRequest(null, null, "drg", Instant.now(), "rp-1", true, List.of(), null, null)),
                () -> service.checkCoexistence(null, 1L)
        }) {
            assertThatThrownBy(call::run)
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> {
                        BusinessException be = (BusinessException) ex;
                        assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                        assertThat(be.getErrorCode()).isEqualTo(MigrationPhaseManifestService.TENANT_REQUIRED);
                    });
        }
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("DRG-1015: bare expansionApproved=true without trusted approvalEvidence fails closed 409 MANIFEST_UNAPPROVED")
    @SuppressWarnings("unchecked")
    void bareExpansionApprovedBooleanWithoutTrustedEvidenceFailsClosed() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(TENANT_ID))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            return List.of(mapEligible(mapper, 501L, LocalDate.of(2027, 3, 1)));
        });

        MigrationPhaseManifestService service = new MigrationPhaseManifestService(jdbc);
        Instant approvedAt = Instant.parse("2026-12-08T20:05:00Z");

        // 1. Bare caller-supplied expansionApproved=true with null evidence -> 409 MANIFEST_UNAPPROVED
        assertThatThrownBy(() -> service.previewPhaseManifest(
                TENANT_ID,
                new PhaseManifestPreviewRequest(
                        LocalDate.of(2026, 10, 1), LocalDate.of(2027, 4, 1), null, null, true, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(MigrationPhaseManifestService.MANIFEST_UNAPPROVED);
                });

        // 2. Placeholder approvalReference ("TBD") -> 409 MANIFEST_UNAPPROVED
        assertThatThrownBy(() -> service.previewPhaseManifest(
                TENANT_ID,
                new PhaseManifestPreviewRequest(
                        LocalDate.of(2026, 10, 1), LocalDate.of(2027, 4, 1), null, null, true,
                        new ExpansionApprovalEvidence("drg", approvedAt, "rp-1", true, "TBD"))))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(MigrationPhaseManifestService.MANIFEST_UNAPPROVED);
                });

        // 3. Trusted non-placeholder approvalEvidence succeeds read-only
        PhaseManifestPreviewResponse expanded = service.previewPhaseManifest(
                TENANT_ID,
                new PhaseManifestPreviewRequest(
                        LocalDate.of(2026, 10, 1), LocalDate.of(2027, 4, 1), null, null, true,
                        new ExpansionApprovalEvidence("drg", approvedAt, "rp-1", true, "CHG-598-APPROVED-01")));
        assertThat(expanded.manifestSubscriptionIds()).containsExactly(501L);
        assertThat(expanded.headerWritten()).isFalse();
        assertThat(expanded.backfillInvoked()).isFalse();
    }

    private static Object mapEligible(RowMapper<?> mapper, long id, LocalDate endDate) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("id")).thenReturn(id);
        when(rs.getObject("end_date", LocalDate.class)).thenReturn(endDate);
        return mapper.mapRow(rs, 0);
    }
}
