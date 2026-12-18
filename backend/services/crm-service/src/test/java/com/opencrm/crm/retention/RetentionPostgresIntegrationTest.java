package com.opencrm.crm.retention;

import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.BaseIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-313 against the schema installed by CRM Flyway (V25): tenant isolation, purge exclusion for held records,
 * the outbox event, and the table-level refusal to delete or rewrite a hold. Docker is required.
 */
@Tag("integration")
@Tag("docker")
class RetentionPostgresIntegrationTest extends BaseIntegrationTest {

    private static final String TENANT_A = "retention-tenant-a";
    private static final String TENANT_B = "retention-tenant-b";
    private static final String RECORD = "7d0b7a3c-0c55-4b3e-9a51-1c2f1d6c9e10";
    private static final String OTHER = "0b7e6a1c-4f2d-4e7b-8c3a-9d8e7f6a5b4c";

    @Autowired
    private LegalHoldService legalHoldService;
    @Autowired
    private RetentionPolicyService policyService;
    @Autowired
    private RetentionEvaluator evaluator;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        // TRUNCATE does not fire the row-level guard triggers; it is test setup only.
        jdbc.execute("TRUNCATE TABLE crm.legal_hold, crm.retention_policy RESTART IDENTITY");
        signIn("admin-oid");
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void retentionWindowsAreKeptPerTenantAndRecordType() {
        policyService.set(TENANT_A, "CONTACT", new RetentionPolicyRequest(30));
        policyService.set(TENANT_A, "CONTACT", new RetentionPolicyRequest(45));
        policyService.set(TENANT_B, "DEAL", new RetentionPolicyRequest(365));

        assertThat(policyService.effectiveDays(TENANT_A))
                .containsEntry(RetentionRecordType.CONTACT, 45)
                .containsEntry(RetentionRecordType.DEAL, RetentionPolicyService.DEFAULT_RETENTION_DAYS);
        assertThat(policyService.effectiveDays(TENANT_B))
                .containsEntry(RetentionRecordType.CONTACT, RetentionPolicyService.DEFAULT_RETENTION_DAYS)
                .containsEntry(RetentionRecordType.DEAL, 365);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM crm.retention_policy", Long.class)).isEqualTo(2L);
    }

    @Test
    void placingAHoldEmitsOneEventAndRepeatingItEmitsNone() {
        LegalHoldService.PlaceResult first = legalHoldService.place(TENANT_A,
                new LegalHoldRequest("CONTACT", RECORD, "Litigation hold 7"));
        LegalHoldService.PlaceResult second = legalHoldService.place(TENANT_A,
                new LegalHoldRequest("contact", RECORD, "Asked again"));

        assertThat(first.created()).isTrue();
        assertThat(second.created()).isFalse();
        assertThat(second.hold().holdId()).isEqualTo(first.hold().holdId());
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM crm.outbox_events WHERE aggregate_id = ? AND topic = ?",
                Long.class, first.hold().holdId(), KafkaTopics.LEGAL_HOLD_PLACED)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT payload FROM crm.outbox_events WHERE aggregate_id = ?",
                String.class, first.hold().holdId()))
                .contains(RECORD, TENANT_A, "CONTACT")
                .doesNotContain("Litigation hold 7");
    }

    @Test
    void anotherTenantCannotSeeReleaseOrBeBlockedByTheHold() {
        LegalHoldService.PlaceResult placed = legalHoldService.place(TENANT_A,
                new LegalHoldRequest("ORGANIZATION", RECORD, "Regulator request"));

        assertThat(legalHoldService.list(TENANT_B, true)).isEmpty();
        assertThatThrownBy(() -> legalHoldService.release(TENANT_B, placed.hold().holdId(),
                new LegalHoldReleaseRequest("not mine")))
                .isInstanceOf(ResourceNotFoundException.class);
        legalHoldService.assertPurgeAllowed(TENANT_B, RetentionRecordType.ORGANIZATION, RECORD);
        assertThat(legalHoldService.list(TENANT_A, true)).singleElement()
                .satisfies(hold -> assertThat(hold.active()).isTrue());
    }

    @Test
    void heldRecordsAreExcludedFromPurgeUntilReleased() {
        policyService.set(TENANT_A, "CONTACT", new RetentionPolicyRequest(30));
        LegalHoldService.PlaceResult placed = legalHoldService.place(TENANT_A,
                new LegalHoldRequest("CONTACT", RECORD, "Matter 12"));
        Instant now = Instant.now();
        List<RetentionCandidate> candidates = List.of(
                new RetentionCandidate(RetentionRecordType.CONTACT, RECORD, now.minus(Duration.ofDays(400))),
                new RetentionCandidate(RetentionRecordType.CONTACT, OTHER, now.minus(Duration.ofDays(400))));

        assertThat(evaluator.evaluate(TENANT_A, candidates, now)).extracting(retentionDecision -> retentionDecision.outcome())
                .containsExactly(RetentionDecision.Outcome.LEGAL_HOLD, RetentionDecision.Outcome.PURGE_ELIGIBLE);
        assertThatThrownBy(() -> legalHoldService.assertPurgeAllowed(TENANT_A, RetentionRecordType.CONTACT, RECORD))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("LEGAL_HOLD_ACTIVE");

        LegalHoldResponse released = legalHoldService.release(TENANT_A, placed.hold().holdId(),
                new LegalHoldReleaseRequest("Matter closed"));

        assertThat(released.active()).isFalse();
        assertThat(released.releasedBy()).isNotBlank();
        assertThat(evaluator.evaluate(TENANT_A, candidates, now)).extracting(retentionDecision -> retentionDecision.outcome())
                .containsOnly(RetentionDecision.Outcome.PURGE_ELIGIBLE);
        assertThat(legalHoldService.list(TENANT_A, false)).singleElement()
                .satisfies(hold -> assertThat(hold.releaseReason()).isEqualTo("Matter closed"));
    }

    @Test
    void theDatabaseRefusesToDeleteOrRewriteAHold() {
        LegalHoldService.PlaceResult placed = legalHoldService.place(TENANT_A,
                new LegalHoldRequest("DEAL", RECORD, "Audit"));
        String holdId = placed.hold().holdId();

        assertThatThrownBy(() -> jdbc.update("DELETE FROM crm.legal_hold WHERE uuid = ?", holdId))
                .hasMessageContaining("legal_hold rows cannot be deleted");
        assertThatThrownBy(() -> jdbc.update("UPDATE crm.legal_hold SET record_id = ? WHERE uuid = ?", OTHER, holdId))
                .hasMessageContaining("only the release columns of a legal hold can change");

        legalHoldService.release(TENANT_A, holdId, new LegalHoldReleaseRequest("done"));
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE crm.legal_hold SET released_at = NULL, released_by = NULL, release_reason = NULL "
                        + "WHERE uuid = ?", holdId))
                .hasMessageContaining("a released legal hold cannot be changed");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM crm.legal_hold", Long.class)).isEqualTo(1L);
    }

    @Test
    void aReleaseWithoutAReasonIsRefusedByTheDatabase() {
        String holdId = legalHoldService.place(TENANT_A, new LegalHoldRequest("LEAD", RECORD, "Hold")).hold().holdId();

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE crm.legal_hold SET released_at = NOW(), released_by = 'user:x' WHERE uuid = ?", holdId))
                .hasMessageContaining("ck_legal_hold_release");
        assertThat(legalHoldService.list(TENANT_A, true)).singleElement()
                .satisfies(hold -> assertThat(hold.active()).isTrue());
    }

    @Test
    void theAuditTrailStaysAppendOnly() {
        // DRG-309's append-only triggers are untouched by V25, and retention has no audit record type.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid
                 WHERE c.relname = 'audit_entries'
                   AND t.tgname IN ('trg_audit_entries_no_delete', 'trg_audit_entries_no_update')
                """, Long.class)).isEqualTo(2L);
        assertThatThrownBy(() -> policyService.set(TENANT_A, "AUDIT_ENTRY", new RetentionPolicyRequest(1)))
                .isInstanceOf(BusinessException.class);
    }

    private static void signIn(String oid) {
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(oid)
                .claim("oid", oid)
                .claim("scp", "user")
                .claim("tid", TENANT_A)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }
}
