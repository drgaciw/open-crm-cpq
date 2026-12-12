package com.opencrm.crm.retention;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.RecordArchiveResponse;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.RecordPurgeResponse;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DRG-516 RecordArchiveService & RecordPurgeService unit tests")
class RecordArchiveAndPurgeServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-09T12:00:00Z");
    private static final String CONTACT_UUID = "11111111-2222-3333-4444-555555555555";
    private static final String ORG_UUID = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private LegalHoldService legalHoldService;
    @Mock
    private RetentionEvaluator retentionEvaluator;
    @Mock
    private SuppressionListService suppressionListService;
    @Mock
    private CurrentActor currentActor;
    @Mock
    private ObjectProvider<CacheManager> cacheManagerProvider;

    private RecordArchiveService archiveService;
    private RecordPurgeService purgeService;

    @BeforeEach
    void setUp() {
        Clock fixed = Clock.fixed(NOW, ZoneOffset.UTC);
        archiveService = new RecordArchiveService(jdbcTemplate, currentActor, fixed, cacheManagerProvider);
        purgeService = new RecordPurgeService(
                jdbcTemplate, legalHoldService, retentionEvaluator, suppressionListService,
                currentActor, fixed, cacheManagerProvider);
    }

    @Test
    @SuppressWarnings("unchecked")
    void archiveIsIdempotentWhenAlreadyArchived() throws Exception {
        when(currentActor.id()).thenReturn("admin-oid");
        Instant earlier = Instant.parse("2026-10-01T00:00:00Z");
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(CONTACT_UUID))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getLong("id")).thenReturn(10L);
            when(rs.getString("uuid")).thenReturn(CONTACT_UUID);
            when(rs.getTimestamp("archived_at")).thenReturn(Timestamp.from(earlier));
            when(rs.getString("archived_by")).thenReturn("prior-admin");
            when(rs.getBoolean("is_deleted")).thenReturn(true);
            return List.of(mapper.mapRow(rs, 0));
        });

        RecordArchiveResponse response = archiveService.archive("tenant-a", "CONTACT", CONTACT_UUID);

        assertThat(response.state()).isEqualTo("ARCHIVED");
        assertThat(response.archivedAt()).isEqualTo(earlier);
        assertThat(response.archivedBy()).isEqualTo("prior-admin");
        verify(jdbcTemplate, never()).update(anyString(), any(), any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void archiveThrows404WhenRecordMissing() {
        when(currentActor.id()).thenReturn("admin-oid");
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(CONTACT_UUID))).thenReturn(List.of());

        assertThatThrownBy(() -> archiveService.archive("tenant-a", "CONTACT", CONTACT_UUID))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void purgeRefusesBlankReasonWith400() {
        assertThatThrownBy(() -> purgeService.purge("tenant-a", "CONTACT", CONTACT_UUID, true, "   "))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getErrorCode()).isEqualTo("PURGE_REASON_REQUIRED");
                });
        verifyNoInteractions(jdbcTemplate, legalHoldService, suppressionListService);
    }

    @Test
    @SuppressWarnings("unchecked")
    void legalHoldBlocksOnDemandErasureAndDeletesNothing() throws Exception {
        when(currentActor.id()).thenReturn("admin-oid");
        stubPurgeSubject(CONTACT_UUID, null, "alice@acme.example", null, null, null);
        doThrow(new BusinessException("held", HttpStatus.CONFLICT, "LEGAL_HOLD_ACTIVE"))
                .when(legalHoldService).assertPurgeAllowed("tenant-a", RetentionRecordType.CONTACT, CONTACT_UUID);

        assertThatThrownBy(() -> purgeService.purge("tenant-a", "CONTACT", CONTACT_UUID, true, "DSAR erasure"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo("LEGAL_HOLD_ACTIVE");
                });

        verifyNoInteractions(suppressionListService);
        verify(jdbcTemplate, never()).update(contains("DELETE FROM"), any(Object[].class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void parentOrganizationLegalHoldBlocksChildContactPurge() throws Exception {
        when(currentActor.id()).thenReturn("admin-oid");
        stubPurgeSubject(CONTACT_UUID, null, "alice@acme.example", null, null, ORG_UUID);
        doThrow(new BusinessException("org held", HttpStatus.CONFLICT, "LEGAL_HOLD_ACTIVE"))
                .when(legalHoldService).assertPurgeAllowed("tenant-a", RetentionRecordType.ORGANIZATION, ORG_UUID);

        assertThatThrownBy(() -> purgeService.purge("tenant-a", "CONTACT", CONTACT_UUID, true, "DSAR erasure"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("LEGAL_HOLD_ACTIVE");

        verifyNoInteractions(suppressionListService);
    }

    @Test
    @SuppressWarnings("unchecked")
    void retentionDuePurgeRefusesRecordNotYetEligibleWith409RetentionNotDue() throws Exception {
        when(currentActor.id()).thenReturn("admin-oid");
        Instant recentArchive = Instant.parse("2026-12-01T00:00:00Z");
        stubPurgeSubject(CONTACT_UUID, recentArchive, "alice@acme.example", null, null, null);
        when(retentionEvaluator.evaluate(eq("tenant-a"), any(), eq(NOW)))
                .thenReturn(List.of(new RetentionDecision(
                        RetentionRecordType.CONTACT, CONTACT_UUID, RetentionDecision.Outcome.RETAINED,
                        Instant.parse("2027-12-01T00:00:00Z"))));

        assertThatThrownBy(() -> purgeService.purge("tenant-a", "CONTACT", CONTACT_UUID, false, "Retention sweep"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo("RETENTION_NOT_DUE");
                });

        verifyNoInteractions(suppressionListService);
    }

    @Test
    @SuppressWarnings("unchecked")
    void onDemandPurgeRecordsSuppressionDeletesDependentsAndAppendsPiiFreeAudit() throws Exception {
        when(currentActor.id()).thenReturn("admin-oid");
        stubPurgeSubject(CONTACT_UUID, null, "alice@acme.example", null, null, null);
        when(jdbcTemplate.queryForObject(
                contains("contact_consent"), eq(Boolean.class), eq(10L)))
                .thenReturn(false);
        when(jdbcTemplate.update(contains("DELETE FROM contacts"), eq(10L), eq("tenant-a"), eq("CONTACT"), eq(CONTACT_UUID)))
                .thenReturn(1);
        when(jdbcTemplate.queryForObject(
                contains("INSERT INTO crm_purge_audit"), eq(Long.class),
                eq("tenant-a"), eq("CONTACT"), eq(CONTACT_UUID), eq("ON_DEMAND_ERASURE"),
                any(Timestamp.class), eq("admin-oid"), eq("DSAR #99")))
                .thenReturn(501L);

        RecordPurgeResponse response = purgeService.purge(
                "tenant-a", "CONTACT", CONTACT_UUID, true, "DSAR #99");

        assertThat(response.auditId()).isEqualTo(501L);
        assertThat(response.purgeMode()).isEqualTo("ON_DEMAND_ERASURE");
        assertThat(response.suppressionRecorded()).isTrue();
        assertThat(response.toString()).doesNotContain("alice@acme.example");
        verify(suppressionListService).suppressEmail("tenant-a", "alice@acme.example", "DSAR #99", "admin-oid");
        verify(jdbcTemplate).update("DELETE FROM contact_capture_suggestions WHERE created_contact_id = ?", 10L);
        verify(jdbcTemplate).update(
                "DELETE FROM contact_capture_suggestions WHERE tenant_id = ? AND LOWER(email) = LOWER(?)",
                "tenant-a", "alice@acme.example");
    }

    @Test
    @SuppressWarnings("unchecked")
    void organizationPurgeNullsContactCaptureSuggestionsInferredOrgAndCleansPartnerTablesBeforeDelete() throws Exception {
        when(currentActor.id()).thenReturn("admin-oid");
        stubPurgeSubject(ORG_UUID, null, null, "acme.example", "https://acme.example", null);
        when(jdbcTemplate.update(contains("DELETE FROM organizations"), eq(10L), eq("tenant-a"), eq("ORGANIZATION"), eq(ORG_UUID)))
                .thenReturn(1);
        when(jdbcTemplate.queryForObject(
                contains("INSERT INTO crm_purge_audit"), eq(Long.class),
                eq("tenant-a"), eq("ORGANIZATION"), eq(ORG_UUID), eq("ON_DEMAND_ERASURE"),
                any(Timestamp.class), eq("admin-oid"), eq("Org erasure")))
                .thenReturn(502L);

        RecordPurgeResponse response = purgeService.purge(
                "tenant-a", "ORGANIZATION", ORG_UUID, true, "Org erasure");

        assertThat(response.auditId()).isEqualTo(502L);
        assertThat(response.recordType()).isEqualTo("ORGANIZATION");
        var inOrder = org.mockito.Mockito.inOrder(jdbcTemplate);
        inOrder.verify(jdbcTemplate).update(
                "UPDATE contact_capture_suggestions SET inferred_organization_id = NULL WHERE inferred_organization_id = ?",
                10L);
        inOrder.verify(jdbcTemplate).update(
                "DELETE FROM partner_account_scopes WHERE customer_organization_id = ? OR partner_account_id IN (SELECT id FROM partner_accounts WHERE organization_id = ?)",
                10L, 10L);
        inOrder.verify(jdbcTemplate).update(
                "DELETE FROM partner_accounts WHERE organization_id = ?",
                10L);
        inOrder.verify(jdbcTemplate).update(
                contains("DELETE FROM organizations"), eq(10L), eq("tenant-a"), eq("ORGANIZATION"), eq(ORG_UUID));
    }

    @Test
    @SuppressWarnings("unchecked")
    void atomicRaceHoldDetectedByZeroDeleteRowCountThrows409LegalHoldActive() throws Exception {
        when(currentActor.id()).thenReturn("admin-oid");
        stubPurgeSubject(CONTACT_UUID, null, "alice@acme.example", null, null, null);
        when(jdbcTemplate.queryForObject(
                contains("contact_consent"), eq(Boolean.class), eq(10L)))
                .thenReturn(false);
        when(jdbcTemplate.update(contains("DELETE FROM contacts"), eq(10L), eq("tenant-a"), eq("CONTACT"), eq(CONTACT_UUID)))
                .thenReturn(0);

        assertThatThrownBy(() -> purgeService.purge("tenant-a", "CONTACT", CONTACT_UUID, true, "DSAR #100"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo("LEGAL_HOLD_ACTIVE");
                });
    }

    @SuppressWarnings("unchecked")
    private void stubPurgeSubject(
            String uuid,
            Instant archivedAt,
            String email,
            String websiteDomain,
            String website,
            String parentOrgUuid) throws Exception {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(uuid))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getLong("id")).thenReturn(10L);
            when(rs.getString("uuid")).thenReturn(uuid);
            when(rs.getTimestamp("archived_at")).thenReturn(archivedAt == null ? null : Timestamp.from(archivedAt));
            when(rs.getString("email")).thenReturn(email);
            when(rs.getString("website_domain")).thenReturn(websiteDomain);
            when(rs.getString("website")).thenReturn(website);
            when(rs.getString("parent_org_uuid")).thenReturn(parentOrgUuid);
            return List.of(mapper.mapRow(rs, 0));
        });
    }
}
