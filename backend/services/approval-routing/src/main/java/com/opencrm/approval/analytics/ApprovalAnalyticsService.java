package com.opencrm.approval.analytics;

import com.opencrm.approval.analytics.ApprovalAnalyticsDtos.ApproverComplianceSummary;
import com.opencrm.approval.analytics.ApprovalAnalyticsDtos.ComplianceDetailRow;
import com.opencrm.approval.analytics.ApprovalAnalyticsDtos.PolicyComplianceResponse;
import com.opencrm.approval.analytics.ApprovalAnalyticsDtos.PolicyReasonSummary;
import com.opencrm.approval.analytics.ApprovalAnalyticsDtos.SlaMetricsResponse;
import com.opencrm.approval.analytics.ApprovalAnalyticsDtos.TierSlaBreakdown;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.PolicyException;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.repository.PolicyExceptionRepository;
import com.opencrm.approval.service.ApprovalPrincipal;
import com.opencrm.approval.service.ApprovalTenancy;
import com.opencrm.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Strictly tenant-scoped, read-only analytics service for approval SLA &amp; escalation metrics (DRG-501 / BC-17-02)
 * and policy compliance reporting with formula-injection-safe CSV export (DRG-504 / BC-17-05).
 */
@Service
@Transactional(readOnly = true)
public class ApprovalAnalyticsService {

    private static final BigDecimal ZERO_RATE = new BigDecimal("0.0000");
    private static final BigDecimal MILLIS_PER_HOUR = new BigDecimal("3600000");
    private static final String UNASSIGNED = "UNASSIGNED";
    private static final String CSV_HEADER =
            "recordType,recordId,quoteId,policyId,approverId,approvalTier,status,breachTypes,reasonOrJustification,recordedAt,expiresAt";

    private final ApprovalRequestRepository approvalRequestRepository;
    private final PolicyExceptionRepository policyExceptionRepository;
    private final Clock clock;

    @Autowired
    public ApprovalAnalyticsService(ApprovalRequestRepository approvalRequestRepository,
                                    PolicyExceptionRepository policyExceptionRepository) {
        this(approvalRequestRepository, policyExceptionRepository, Clock.systemUTC());
    }

    ApprovalAnalyticsService(ApprovalRequestRepository approvalRequestRepository,
                             PolicyExceptionRepository policyExceptionRepository,
                             Clock clock) {
        this.approvalRequestRepository = approvalRequestRepository;
        this.policyExceptionRepository = policyExceptionRepository;
        this.clock = clock;
    }

    public SlaMetricsResponse getSlaMetrics(String fromRaw, String toRaw, String tierRaw, String statusRaw) {
        String tenantId = requireTenant();
        String accountId = ApprovalPrincipal.current().accountId();
        Instant from = parseBound(fromRaw, false);
        Instant to = parseBound(toRaw, true);
        validateRange(from, to);

        String tierFilter = normalizeUpper(tierRaw);
        ApprovalStatus statusFilter = parseStatus(statusRaw);
        Instant now = clock.instant();

        List<ApprovalRequest> scoped = approvalRequestRepository.findByTenantIdAndDeletedFalse(tenantId).stream()
                .filter(row -> tenantId.equals(row.getTenantId()))
                .filter(row -> accountId == null || accountId.equals(row.getAccountId()))
                .filter(row -> withinRange(effectiveTimestamp(row), from, to))
                .filter(row -> tierFilter == null || tierFilter.equalsIgnoreCase(blankToNull(row.getApprovalTier())))
                .filter(row -> statusFilter == null || row.getStatus() == statusFilter)
                .toList();

        long totalRequests = scoped.size();
        long pendingCount = 0;
        long approvedCount = 0;
        long rejectedCount = 0;
        long decidedCount = 0;
        long slaTrackedCount = 0;
        long slaMetCount = 0;
        long slaBreachedCount = 0;
        long escalatedCount = 0;
        List<Long> turnaroundMillis = new ArrayList<>();

        Map<String, List<ApprovalRequest>> rowsByTier = new TreeMap<>();
        Map<String, Long> escalatedFromCounts = new LinkedHashMap<>();

        for (ApprovalRequest row : scoped) {
            if (row.getStatus() == ApprovalStatus.PENDING) {
                pendingCount++;
            } else if (row.getStatus() == ApprovalStatus.APPROVED) {
                approvedCount++;
            } else if (row.getStatus() == ApprovalStatus.REJECTED) {
                rejectedCount++;
            }

            Instant decidedAt = decidedAt(row);
            if (decidedAt != null) {
                decidedCount++;
                if (row.getSubmittedAt() != null) {
                    long elapsedMs = Math.max(0L, Duration.between(row.getSubmittedAt(), decidedAt).toMillis());
                    turnaroundMillis.add(elapsedMs);
                }
            }

            if (row.getSlaDeadline() != null) {
                slaTrackedCount++;
                if (decidedAt != null) {
                    if (!decidedAt.isAfter(row.getSlaDeadline())) {
                        slaMetCount++;
                    } else {
                        slaBreachedCount++;
                    }
                } else if (row.getStatus() == ApprovalStatus.PENDING && now.isAfter(row.getSlaDeadline())) {
                    slaBreachedCount++;
                }
            }

            if (isEscalated(row)) {
                escalatedCount++;
                String fromTier = normalizeUpper(row.getEscalatedFromTier());
                if (fromTier != null) {
                    escalatedFromCounts.merge(fromTier, 1L, (left, right) -> Long.sum(left, right));
                }
            }

            String tierKey = normalizeUpper(row.getApprovalTier());
            rowsByTier.computeIfAbsent(tierKey == null ? UNASSIGNED : tierKey, _ -> new ArrayList<>()).add(row);
        }

        turnaroundMillis.sort((left, right) -> left.compareTo(right));
        List<TierSlaBreakdown> byTier = new ArrayList<>();
        for (Map.Entry<String, List<ApprovalRequest>> entry : rowsByTier.entrySet()) {
            byTier.add(buildTierBreakdown(entry.getKey(), entry.getValue(),
                    escalatedFromCounts.getOrDefault(entry.getKey(), 0L), now));
        }

        return new SlaMetricsResponse(
                tenantId,
                from,
                to,
                tierFilter,
                statusFilter == null ? null : statusFilter.name(),
                totalRequests,
                decidedCount,
                pendingCount,
                approvedCount,
                rejectedCount,
                averageHours(turnaroundMillis),
                percentileHours(turnaroundMillis, 50),
                percentileHours(turnaroundMillis, 95),
                slaTrackedCount,
                slaMetCount,
                slaBreachedCount,
                rate(slaBreachedCount, slaTrackedCount),
                escalatedCount,
                rate(escalatedCount, totalRequests),
                byTier);
    }

    public PolicyComplianceResponse getPolicyCompliance(String fromRaw, String toRaw, String approverIdRaw, Long policyId) {
        String tenantId = requireTenant();
        String accountId = ApprovalPrincipal.current().accountId();
        Instant from = parseBound(fromRaw, false);
        Instant to = parseBound(toRaw, true);
        validateRange(from, to);

        String approverFilter = blankToNull(approverIdRaw);
        Instant now = clock.instant();

        List<PolicyException> exceptions = policyExceptionRepository.findByTenantIdAndDeletedFalse(tenantId).stream()
                .filter(ex -> tenantId.equals(ex.getTenantId()))
                .filter(ex -> withinRange(exceptionTimestamp(ex), from, to))
                .filter(ex -> approverFilter == null || approverFilter.equals(blankToNull(ex.getRecordedBy())))
                .filter(ex -> policyId == null || policyId.equals(ex.getPolicyId()))
                .toList();

        List<ApprovalRequest> requests = policyId != null
                ? List.of()
                : approvalRequestRepository.findByTenantIdAndDeletedFalse(tenantId).stream()
                        .filter(row -> tenantId.equals(row.getTenantId()))
                        .filter(row -> accountId == null || accountId.equals(row.getAccountId()))
                        .filter(row -> withinRange(effectiveTimestamp(row), from, to))
                        .filter(row -> approverFilter == null || approverFilter.equals(blankToNull(row.getApproverId())))
                        .toList();

        long activeExceptions = exceptions.stream()
                .filter(ex -> ex.getExpiresAt() != null && ex.getExpiresAt().isAfter(now))
                .count();
        long expiredExceptions = exceptions.size() - activeExceptions;

        long approvedCount = 0;
        long rejectedCount = 0;
        long pendingCount = 0;

        Map<String, long[]> approverCounts = new TreeMap<>();
        Map<String, Long> policyCounts = new TreeMap<>();
        Map<String, Long> breachCounts = new TreeMap<>();
        List<ComplianceDetailRow> entries = new ArrayList<>();

        for (PolicyException ex : exceptions) {
            String actor = blankToNull(ex.getRecordedBy());
            String actorKey = actor == null ? UNASSIGNED : actor;
            approverCounts.computeIfAbsent(actorKey, _ -> new long[4])[0]++;

            String policyKey = "POLICY:" + ex.getPolicyId();
            policyCounts.merge(policyKey, 1L, (left, right) -> Long.sum(left, right));

            boolean active = ex.getExpiresAt() != null && ex.getExpiresAt().isAfter(now);
            entries.add(new ComplianceDetailRow(
                    "POLICY_EXCEPTION",
                    ex.getId(),
                    ex.getQuoteId(),
                    ex.getPolicyId(),
                    ex.getRecordedBy(),
                    null,
                    active ? "ACTIVE" : "EXPIRED",
                    null,
                    ex.getJustification(),
                    exceptionTimestamp(ex),
                    ex.getExpiresAt()));
        }

        for (ApprovalRequest row : requests) {
            if (row.getStatus() == ApprovalStatus.APPROVED) {
                approvedCount++;
            } else if (row.getStatus() == ApprovalStatus.REJECTED) {
                rejectedCount++;
            } else if (row.getStatus() == ApprovalStatus.PENDING) {
                pendingCount++;
            }

            String approver = blankToNull(row.getApproverId());
            String approverKey = approver == null ? UNASSIGNED : approver;
            long[] counts = approverCounts.computeIfAbsent(approverKey, _ -> new long[4]);
            counts[1]++;
            if (row.getStatus() == ApprovalStatus.APPROVED) {
                counts[2]++;
            } else if (row.getStatus() == ApprovalStatus.REJECTED) {
                counts[3]++;
            }

            List<String> breachTokens = extractBreachTokens(row);
            for (String token : breachTokens) {
                breachCounts.merge(token, 1L, (left, right) -> Long.sum(left, right));
            }

            entries.add(new ComplianceDetailRow(
                    "APPROVAL_REQUEST",
                    row.getId(),
                    row.getQuoteId(),
                    null,
                    row.getApproverId(),
                    row.getApprovalTier(),
                    row.getStatus() == null ? null : row.getStatus().name(),
                    row.getBreachTypes(),
                    row.getReason(),
                    effectiveTimestamp(row),
                    row.getSlaDeadline()));
        }

        List<ApproverComplianceSummary> byApprover = approverCounts.entrySet().stream()
                .map(entry -> new ApproverComplianceSummary(
                        entry.getKey(),
                        entry.getValue()[0],
                        entry.getValue()[1],
                        entry.getValue()[2],
                        entry.getValue()[3]))
                .toList();

        List<PolicyReasonSummary> byPolicyAndReason = new ArrayList<>();
        policyCounts.forEach((key, count) -> byPolicyAndReason.add(new PolicyReasonSummary("POLICY_EXCEPTION", key, count)));
        breachCounts.forEach((key, count) -> byPolicyAndReason.add(new PolicyReasonSummary("APPROVAL_BREACH", key, count)));

        entries.sort(Comparator.comparing((ComplianceDetailRow complianceDetailRow) -> complianceDetailRow.recordedAt(), Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(complianceDetailRow -> complianceDetailRow.recordType())
                .thenComparing(complianceDetailRow -> complianceDetailRow.recordId(), Comparator.nullsLast(Comparator.naturalOrder())));

        return new PolicyComplianceResponse(
                tenantId,
                from,
                to,
                approverFilter,
                policyId,
                exceptions.size(),
                activeExceptions,
                expiredExceptions,
                requests.size(),
                approvedCount,
                rejectedCount,
                pendingCount,
                byApprover,
                byPolicyAndReason,
                entries);
    }

    public String exportPolicyComplianceCsv(PolicyComplianceResponse report) {
        StringBuilder sb = new StringBuilder(CSV_HEADER).append('\n');
        for (ComplianceDetailRow row : report.entries()) {
            sb.append(csvCell(row.recordType())).append(',')
                    .append(csvCell(row.recordId() == null ? null : row.recordId().toString())).append(',')
                    .append(csvCell(row.quoteId())).append(',')
                    .append(csvCell(row.policyId() == null ? null : row.policyId().toString())).append(',')
                    .append(csvCell(row.approverId())).append(',')
                    .append(csvCell(row.approvalTier())).append(',')
                    .append(csvCell(row.status())).append(',')
                    .append(csvCell(row.breachTypes())).append(',')
                    .append(csvCell(row.reasonOrJustification())).append(',')
                    .append(csvCell(row.recordedAt() == null ? null : row.recordedAt().toString())).append(',')
                    .append(csvCell(row.expiresAt() == null ? null : row.expiresAt().toString()))
                    .append('\n');
        }
        return sb.toString();
    }

    /**
     * Formula-injection-safe RFC-4180 CSV encoder: any cell starting with {@code =}, {@code +}, {@code -},
     * {@code @}, {@code \t}, or {@code \r} is prefixed with a single quote ({@code '}) before CSV quoting.
     */
    static String csvCell(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String safe = isFormulaPrefix(raw.charAt(0)) ? "'" + raw : raw;
        if (safe.indexOf(',') >= 0 || safe.indexOf('"') >= 0 || safe.indexOf('\n') >= 0 || safe.indexOf('\r') >= 0) {
            return "\"" + safe.replace("\"", "\"\"") + "\"";
        }
        return safe;
    }

    private static boolean isFormulaPrefix(char c) {
        return c == '=' || c == '+' || c == '-' || c == '@' || c == '\t' || c == '\r';
    }

    private TierSlaBreakdown buildTierBreakdown(String tier, List<ApprovalRequest> rows, long escalatedFromCount, Instant now) {
        long decidedCount = 0;
        long slaTrackedCount = 0;
        long slaMetCount = 0;
        long slaBreachedCount = 0;
        long escalatedCount = 0;
        List<Long> turnaroundMillis = new ArrayList<>();

        for (ApprovalRequest row : rows) {
            Instant decidedAt = decidedAt(row);
            if (decidedAt != null) {
                decidedCount++;
                if (row.getSubmittedAt() != null) {
                    turnaroundMillis.add(Math.max(0L, Duration.between(row.getSubmittedAt(), decidedAt).toMillis()));
                }
            }
            if (row.getSlaDeadline() != null) {
                slaTrackedCount++;
                if (decidedAt != null) {
                    if (!decidedAt.isAfter(row.getSlaDeadline())) {
                        slaMetCount++;
                    } else {
                        slaBreachedCount++;
                    }
                } else if (row.getStatus() == ApprovalStatus.PENDING && now.isAfter(row.getSlaDeadline())) {
                    slaBreachedCount++;
                }
            }
            if (isEscalated(row)) {
                escalatedCount++;
            }
        }

        return new TierSlaBreakdown(
                tier,
                rows.size(),
                decidedCount,
                averageHours(turnaroundMillis),
                slaTrackedCount,
                slaMetCount,
                slaBreachedCount,
                rate(slaBreachedCount, slaTrackedCount),
                escalatedCount,
                escalatedFromCount);
    }

    private static List<String> extractBreachTokens(ApprovalRequest row) {
        String breaches = blankToNull(row.getBreachTypes());
        if (breaches != null) {
            List<String> tokens = new ArrayList<>();
            for (String part : breaches.split(",")) {
                String trimmed = blankToNull(part);
                if (trimmed != null) {
                    tokens.add(trimmed.toUpperCase(Locale.ROOT));
                }
            }
            if (!tokens.isEmpty()) {
                return tokens;
            }
        }
        String reason = blankToNull(row.getReason());
        return List.of(reason == null ? "UNSPECIFIED" : reason);
    }

    private static Instant decidedAt(ApprovalRequest row) {
        if (row.getApprovedAt() != null) {
            return row.getApprovedAt();
        }
        return row.getRejectedAt();
    }

    private static boolean isEscalated(ApprovalRequest row) {
        return row.getEscalatedAt() != null || blankToNull(row.getEscalatedFromTier()) != null;
    }

    private static Instant effectiveTimestamp(ApprovalRequest row) {
        return row.getSubmittedAt() != null ? row.getSubmittedAt() : row.getCreatedAt();
    }

    private static Instant exceptionTimestamp(PolicyException ex) {
        return ex.getCreatedAt() != null ? ex.getCreatedAt() : ex.getExpiresAt();
    }

    private static boolean withinRange(Instant timestamp, Instant from, Instant to) {
        if (from == null && to == null) {
            return true;
        }
        if (timestamp == null) {
            return false;
        }
        if (from != null && timestamp.isBefore(from)) {
            return false;
        }
        return to == null || !timestamp.isAfter(to);
    }

    private static BigDecimal averageHours(List<Long> millis) {
        if (millis.isEmpty()) {
            return null;
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (Long ms : millis) {
            sum = sum.add(BigDecimal.valueOf(ms));
        }
        return sum.divide(BigDecimal.valueOf(millis.size()).multiply(MILLIS_PER_HOUR), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal percentileHours(List<Long> sortedMillis, int percentile) {
        if (sortedMillis.isEmpty()) {
            return null;
        }
        int rank = (int) Math.ceil((percentile / 100.0) * sortedMillis.size()) - 1;
        int index = Math.max(0, Math.min(rank, sortedMillis.size() - 1));
        return BigDecimal.valueOf(sortedMillis.get(index)).divide(MILLIS_PER_HOUR, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal rate(long numerator, long denominator) {
        if (denominator == 0) {
            return ZERO_RATE;
        }
        return BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(denominator), 4, RoundingMode.HALF_UP);
    }

    private static String requireTenant() {
        String tenantId = ApprovalTenancy.currentTenantId();
        if (tenantId == null) {
            throw new BusinessException("A tenant claim is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return tenantId;
    }

    private static Instant parseBound(String raw, boolean endOfDay) {
        String trimmed = blankToNull(raw);
        if (trimmed == null) {
            return null;
        }
        try {
            return Instant.parse(trimmed);
        } catch (DateTimeParseException ignored) {
            try {
                LocalDate date = LocalDate.parse(trimmed);
                return endOfDay
                        ? date.atTime(LocalTime.MAX).toInstant(ZoneOffset.UTC)
                        : date.atStartOfDay().toInstant(ZoneOffset.UTC);
            } catch (DateTimeParseException ex) {
                throw new BusinessException("Invalid ISO-8601 date or instant filter: " + trimmed,
                        HttpStatus.BAD_REQUEST, "INVALID_DATE_FILTER");
            }
        }
    }

    private static void validateRange(Instant from, Instant to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException("from must not be after to", HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE");
        }
    }

    private static ApprovalStatus parseStatus(String raw) {
        String normalized = normalizeUpper(raw);
        if (normalized == null) {
            return null;
        }
        try {
            return ApprovalStatus.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("Invalid approval status filter: " + raw,
                    HttpStatus.BAD_REQUEST, "INVALID_STATUS_FILTER");
        }
    }

    private static String normalizeUpper(String raw) {
        String trimmed = blankToNull(raw);
        return trimmed == null ? null : trimmed.toUpperCase(Locale.ROOT);
    }

    private static String blankToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
