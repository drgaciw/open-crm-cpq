package com.opencrm.approval.service;

import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.repository.ApprovalRequestRepository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Step order on the rows of one matrix route: the matrix rows of one tenant, quote and quote version. Only a PENDING
 * row whose earlier steps are all decided, in a route nobody has rejected, is actionable. Rows that did not come from a
 * matrix are always actionable.
 */
final class MatrixRoute {

    private MatrixRoute() {
    }

    static boolean routed(ApprovalRequest row) {
        return row.getMatrixId() != null && row.getRoutingStep() != null;
    }

    static List<ApprovalRequest> rows(ApprovalRequestRepository repository, ApprovalRequest member) {
        return repository.findByQuoteIdAndQuoteVersionAndDeletedFalse(member.getQuoteId(), member.getQuoteVersion())
                .stream()
                .filter(row -> routed(row) && Objects.equals(member.getTenantId(), row.getTenantId()))
                .toList();
    }

    /** Whether an earlier step still has an undecided row. */
    static boolean waiting(ApprovalRequest row, List<ApprovalRequest> route) {
        return route.stream().anyMatch(other -> other.getStatus() == ApprovalStatus.PENDING
                && other.getRoutingStep() < row.getRoutingStep());
    }

    /**
     * Whether a rejection happened while this row existed. A rejection older than the row belongs to an earlier route
     * of the same quote version.
     */
    static boolean rejected(ApprovalRequest row, List<ApprovalRequest> route) {
        return route.stream().anyMatch(other -> other.getStatus() == ApprovalStatus.REJECTED
                && !other.getRejectedAt().isBefore(row.getSubmittedAt()));
    }

    /** The pending rows somebody can act on now. */
    static List<ApprovalRequest> actionable(ApprovalRequestRepository repository, List<ApprovalRequest> pending) {
        Map<List<String>, List<ApprovalRequest>> routes = new HashMap<>();
        return pending.stream()
                .filter(row -> {
                    if (!routed(row)) {
                        return true;
                    }
                    List<ApprovalRequest> route = routes.computeIfAbsent(
                            java.util.Arrays.asList(row.getTenantId(), row.getQuoteId(), row.getQuoteVersion()),
                            key -> rows(repository, row));
                    return !waiting(row, route) && !rejected(row, route);
                })
                .toList();
    }
}
