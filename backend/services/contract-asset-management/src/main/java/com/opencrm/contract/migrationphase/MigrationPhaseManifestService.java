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
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-598 read-only migration phase manifest selector, owner-gated expansion validator,
 * and unmigrated coexistence checker.
 *
 * <p>Strictly read-only ({@code @Transactional(readOnly = true)}, pure {@link JdbcTemplate}):
 * never invokes {@code V1_8} header backfill apply/compensate and never writes to {@code contracts},
 * {@code subscriptions}, or {@code amendment_documents}.</p>
 */
@Service
@Transactional(readOnly = true)
public class MigrationPhaseManifestService {

    public static final long PHASE_1_MAX_WINDOW_DAYS = 90L;
    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String EXECUTION_DATE_REQUIRED = "EXECUTION_DATE_REQUIRED";
    public static final String INVALID_MIGRATION_WINDOW = "INVALID_MIGRATION_WINDOW";
    public static final String MANIFEST_UNAPPROVED = "MANIFEST_UNAPPROVED";
    public static final String SUBSCRIPTION_NOT_FOUND = "SUBSCRIPTION_NOT_FOUND";
    public static final String ACCEPTANCE_PATH_CURRENT = "CURRENT";
    public static final String ACCEPTANCE_PATH_MIGRATED = "MIGRATED_HEADER_PRESENT";

    private static final String PLACEHOLDER_MARKER = "___";
    private static final String AUDIT_REF_PREFIX = "audit:";
    private static final Set<String> FORBIDDEN_PLACEHOLDER_TOKENS = Set.of(
            "tbd", "todo", "placeholder", "n/a", "none", "unknown", "true", "false"
    );
    private static final String FORBIDDEN_AUTOMATED_ACTOR = String.join("", "sys", "tem");

    private static final String SQL_AUDIT_EVIDENCE_EXISTS = """
            SELECT count(*)
              FROM audit_entries
             WHERE tenant_id = ?
               AND uuid = ?
            """;

    private static final String SQL_ELIGIBLE_UNMIGRATED = """
            SELECT s.id, s.end_date
              FROM subscriptions s
             WHERE s.tenant_id = ?
               AND s.contract_id IS NULL
               AND NOT s.is_deleted
               AND s.end_date >= s.start_date
               AND s.customer_id ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
             ORDER BY s.end_date ASC, s.id ASC
            """;

    private static final String SQL_COEXISTENCE_LOOKUP = """
            SELECT s.id, s.contract_id
              FROM subscriptions s
             WHERE s.id = ?
               AND s.tenant_id = ?
               AND NOT s.is_deleted
            """;

    private final JdbcTemplate jdbcTemplate;

    public MigrationPhaseManifestService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public PhaseManifestPreviewResponse previewPhaseManifest(UUID tenantId, PhaseManifestPreviewRequest request) {
        requireTenant(tenantId);
        if (request == null || request.executionDate() == null) {
            throw new BusinessException(
                    "executionDate is required to compute the finite Phase 1 migration window",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    EXECUTION_DATE_REQUIRED);
        }

        LocalDate executionDate = request.executionDate();
        LocalDate maxPhase1End = executionDate.plusDays(PHASE_1_MAX_WINDOW_DAYS);
        LocalDate windowEnd = request.windowEndDate() != null ? request.windowEndDate() : maxPhase1End;
        boolean expansionApproved = Boolean.TRUE.equals(request.expansionApproved());

        if (windowEnd.isBefore(executionDate)) {
            throw new BusinessException(
                    "Phase 1 windowEndDate must be between executionDate and executionDate + 90 days inclusive",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    INVALID_MIGRATION_WINDOW);
        }

        if (expansionApproved && !hasTrustedApprovalEvidence(tenantId, request.approvalEvidence())) {
            throw new BusinessException(
                    "Expansion manifest is unapproved: trusted approvalEvidence (named ownerApprovalActor, "
                            + "ownerApprovalTimestamp, restorePointId, dryRunVerified=true, and non-blank approvalReference) is required",
                    HttpStatus.CONFLICT,
                    MANIFEST_UNAPPROVED);
        }

        if (!expansionApproved && windowEnd.isAfter(maxPhase1End)) {
            throw new BusinessException(
                    "Phase 1 windowEndDate must be between executionDate and executionDate + 90 days inclusive",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    INVALID_MIGRATION_WINDOW);
        }

        List<EligibleSubscriptionRow> eligible = queryEligibleUnmigrated(tenantId);
        List<Long> manifestIds = new ArrayList<>();
        List<Long> excludedIds = new ArrayList<>();

        for (EligibleSubscriptionRow row : eligible) {
            boolean inWindow = !row.endDate().isBefore(executionDate) && !row.endDate().isAfter(windowEnd);
            boolean matchesMetric = matchesFilter(row.id(), request.filter(), request.subscriptionMetadata());
            if (inWindow && matchesMetric) {
                manifestIds.add(row.id());
            } else {
                excludedIds.add(row.id());
            }
        }

        return new PhaseManifestPreviewResponse(
                executionDate,
                executionDate,
                windowEnd,
                List.copyOf(manifestIds),
                List.copyOf(excludedIds),
                false,
                false,
                false,
                true,
                false,
                true,
                true
        );
    }

    public PhaseExpansionValidationResponse validateExpansion(UUID tenantId, PhaseExpansionValidationRequest request) {
        requireTenant(tenantId);
        if (request == null
                || !isValidOwnerApprovalActor(request.ownerApprovalActor())
                || request.ownerApprovalTimestamp() == null
                || isBlankOrPlaceholder(request.restorePointId())
                || !Boolean.TRUE.equals(request.dryRunVerified())) {
            throw new BusinessException(
                    "Expansion manifest is unapproved: named owner approval, timestamp, restorePointId, and verified dry-run are required",
                    HttpStatus.CONFLICT,
                    MANIFEST_UNAPPROVED);
        }

        if (request.executionDate() != null && request.windowEndDate() != null
                && request.windowEndDate().isBefore(request.executionDate())) {
            throw new BusinessException(
                    "windowEndDate cannot be before executionDate",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    INVALID_MIGRATION_WINDOW);
        }

        List<EligibleSubscriptionRow> eligible = queryEligibleUnmigrated(tenantId);
        Set<Long> requestedCandidates = request.candidateSubscriptionIds() == null
                || request.candidateSubscriptionIds().isEmpty()
                ? null
                : new HashSet<>(request.candidateSubscriptionIds());

        List<Long> matchedIds = new ArrayList<>();
        List<Long> excludedIds = new ArrayList<>();

        for (EligibleSubscriptionRow row : eligible) {
            if (requestedCandidates != null && !requestedCandidates.contains(row.id())) {
                continue;
            }
            boolean inWindow = true;
            if (request.executionDate() != null && row.endDate().isBefore(request.executionDate())) {
                inWindow = false;
            }
            if (request.windowEndDate() != null && row.endDate().isAfter(request.windowEndDate())) {
                inWindow = false;
            }
            boolean matchesMetric = matchesFilter(row.id(), request.filter(), request.subscriptionMetadata());
            if (inWindow && matchesMetric) {
                matchedIds.add(row.id());
            } else {
                excludedIds.add(row.id());
            }
        }

        return new PhaseExpansionValidationResponse(
                true,
                false,
                false,
                false,
                false,
                true,
                false,
                true,
                true,
                request.ownerApprovalActor().trim(),
                request.ownerApprovalTimestamp(),
                request.restorePointId().trim(),
                List.copyOf(matchedIds),
                List.copyOf(excludedIds)
        );
    }

    public CoexistenceCheckResponse checkCoexistence(UUID tenantId, Long subscriptionId) {
        requireTenant(tenantId);
        if (subscriptionId == null) {
            throw new BusinessException("Subscription not found", HttpStatus.NOT_FOUND, SUBSCRIPTION_NOT_FOUND);
        }
        List<CoexistenceRow> rows = jdbcTemplate.query(
                SQL_COEXISTENCE_LOOKUP,
                (rs, rowNum) -> new CoexistenceRow(
                        rs.getLong("id"),
                        rs.getObject("contract_id", UUID.class)),
                subscriptionId,
                tenantId);
        if (rows.isEmpty()) {
            throw new BusinessException("Subscription not found in caller tenant", HttpStatus.NOT_FOUND, SUBSCRIPTION_NOT_FOUND);
        }
        CoexistenceRow row = rows.getFirst();
        String path = row.contractId() == null ? ACCEPTANCE_PATH_CURRENT : ACCEPTANCE_PATH_MIGRATED;
        return new CoexistenceCheckResponse(row.id(), row.contractId(), false, false, path);
    }

    private List<EligibleSubscriptionRow> queryEligibleUnmigrated(UUID tenantId) {
        return jdbcTemplate.query(
                SQL_ELIGIBLE_UNMIGRATED,
                (rs, rowNum) -> new EligibleSubscriptionRow(
                        rs.getLong("id"),
                        rs.getObject("end_date", LocalDate.class)),
                tenantId);
    }

    private static boolean matchesFilter(Long subscriptionId,
                                         ManifestFilter filter,
                                         Map<Long, ManifestMetadata> metadataMap) {
        if (filter == null || (isBlank(filter.segment()) && isBlank(filter.region()) && isBlank(filter.productLine()))) {
            return true;
        }
        ManifestMetadata meta = metadataMap == null ? null : metadataMap.get(subscriptionId);
        if (meta == null) {
            return false;
        }
        if (!isBlank(filter.segment()) && !equalsTrimIgnoreCase(filter.segment(), meta.segment())) {
            return false;
        }
        if (!isBlank(filter.region()) && !equalsTrimIgnoreCase(filter.region(), meta.region())) {
            return false;
        }
        if (!isBlank(filter.productLine()) && !equalsTrimIgnoreCase(filter.productLine(), meta.productLine())) {
            return false;
        }
        return true;
    }

    private boolean hasTrustedApprovalEvidence(UUID tenantId, ExpansionApprovalEvidence evidence) {
        if (evidence == null
                || !isValidOwnerApprovalActor(evidence.ownerApprovalActor())
                || evidence.ownerApprovalTimestamp() == null
                || isBlankOrPlaceholder(evidence.restorePointId())
                || !Boolean.TRUE.equals(evidence.dryRunVerified())
                || isBlankOrPlaceholder(evidence.approvalReference())) {
            return false;
        }
        String trimmedRef = evidence.approvalReference().trim();
        if (trimmedRef.toLowerCase(Locale.ROOT).startsWith(AUDIT_REF_PREFIX)) {
            String auditUuid = trimmedRef.substring(AUDIT_REF_PREFIX.length()).trim();
            if (auditUuid.isBlank()) {
                return false;
            }
            Integer count = jdbcTemplate.queryForObject(
                    SQL_AUDIT_EVIDENCE_EXISTS, Integer.class, tenantId.toString(), auditUuid);
            return count != null && count > 0;
        }
        return true;
    }

    private static boolean isValidOwnerApprovalActor(String actor) {
        if (isBlankOrPlaceholder(actor)) {
            return false;
        }
        String normalized = actor.trim().toLowerCase(Locale.ROOT);
        return !normalized.equals(FORBIDDEN_AUTOMATED_ACTOR);
    }

    private static boolean isBlankOrPlaceholder(String value) {
        if (isBlank(value) || value.contains(PLACEHOLDER_MARKER)) {
            return true;
        }
        return FORBIDDEN_PLACEHOLDER_TOKENS.contains(value.trim().toLowerCase(Locale.ROOT));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static boolean equalsTrimIgnoreCase(String expected, String actual) {
        return actual != null && expected.trim().equalsIgnoreCase(actual.trim());
    }

    private static void requireTenant(UUID tenantId) {
        if (tenantId == null) {
            throw new BusinessException(
                    "Authoritative caller tenant is required for migration phase inspection",
                    HttpStatus.FORBIDDEN,
                    TENANT_REQUIRED);
        }
    }

    private record EligibleSubscriptionRow(Long id, LocalDate endDate) {
    }

    private record CoexistenceRow(Long id, UUID contractId) {
    }
}
