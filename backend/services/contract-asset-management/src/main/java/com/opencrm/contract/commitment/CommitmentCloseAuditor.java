package com.opencrm.contract.commitment;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.function.Supplier;

/** Owns the transaction boundary so the chain head and the settlement commit together. */
@Component
@Slf4j
class CommitmentCloseAuditor {
    record Outcome(Settlement settlement, boolean replayed) {}

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ObjectProvider<AuditTrailService> trail;
    private final TransactionTemplate transaction;

    CommitmentCloseAuditor(ObjectProvider<AuditTrailService> trail, PlatformTransactionManager manager) {
        this.trail = trail;
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
    }

    Settlement close(UUID tenant, String caller, ClosePeriod request, Supplier<Outcome> work) {
        try {
            return serializable(() -> {
                var result = work.get();
                var row = result.settlement();
                String outcome = result.replayed() ? "REPLAYED" : row.input().revision() == 1 ? "ACCEPTED" : "CORRECTED";
                append(tenant, caller, request, outcome, 200, null, row);
                return row;
            });
        } catch (BusinessException refusal) {
            rejected(tenant, caller, request, refusal.getStatus().value(), refusal.getErrorCode(), refusal);
            throw refusal;
        }
    }

    void malformed(UUID tenant, String caller) {
        rejected(tenant, caller, null, 400, "INVALID_MINIMUM_SPEND", null);
    }

    private void rejected(UUID tenant, String caller, ClosePeriod request, int status, String code,
                          BusinessException refusal) {
        if (tenant == null || !MinimumSpend.key(caller)) return;
        try {
            serializable(() -> {
                append(tenant, caller, request, refusal == null ? "MALFORMED" : "REJECTED", status, code, null);
                return null;
            });
        } catch (RuntimeException failure) {
            // Preserve the original HTTP refusal. Never log parser errors, request data or SQL parameters.
            log.error("Commitment refusal audit failed for tenant {} (HTTP {}, {})",
                    tenant, status, failure.getClass().getSimpleName());
            if (refusal != null) refusal.addSuppressed(failure);
        }
    }

    private <T> T serializable(Supplier<T> work) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.execute(_ -> work.get());
            } catch (RuntimeException failure) {
                // A concurrent append or close can invalidate our snapshot, even at commit.
                if (attempt >= 3 || !serializationFailure(failure)) throw failure;
            }
        }
    }

    private static boolean serializationFailure(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && "40001".equals(sql.getSQLState())) return true;
        }
        return false;
    }

    private void append(UUID tenant, String caller, ClosePeriod request, String outcome, int status,
                        String errorCode, Settlement row) {
        var details = new LinkedHashMap<String, Object>();
        details.put("outcome", outcome);
        details.put("status", status);
        if (errorCode != null) details.put("errorCode", errorCode);
        String id = "unknown";
        if (request != null) {
            if (MinimumSpend.key(request.agreementId())) {
                id = request.agreementId();
                details.put("agreementId", id);
            }
            details.put("agreementVersion", request.agreementVersion());
            details.put("periodStart", request.periodStart());
            details.put("requestedRevision", request.revision());
            details.put("requestedSupersedes", request.supersedes());
        }
        // Only CAM-selected evidence is trusted. Never serialize the request or an exception message.
        if (row != null) {
            details.put("settlementId", row.id());
            details.put("eventId", row.event().eventId());
            details.put("revision", row.input().revision());
            details.put("supersedes", row.input().supersedes());
            details.put("billedEvidenceRef", row.input().billedEvidenceRef());
            details.put("originalActor", row.actor());
        }
        String aggregate = id.length() <= 100 && !id.contains("\0")
                ? id : UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)).toString();
        try {
            trail.getObject().append(new AppendAuditEntryCommand(tenant.toString(), "COMMITMENT", aggregate, caller,
                    "COMMITMENT_CLOSE_" + (row == null ? "REJECTED" : outcome), JSON.writeValueAsString(details), null));
        } catch (RuntimeException failure) {
            // Do not let the HTTP advice classify an audit storage error as a domain refusal.
            throw new RuntimeException("Commitment close audit failed", failure);
        }
    }
}
