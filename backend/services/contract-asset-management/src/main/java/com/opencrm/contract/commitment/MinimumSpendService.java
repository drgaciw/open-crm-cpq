package com.opencrm.contract.commitment;

import com.opencrm.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.UUID;

import static com.opencrm.contract.commitment.CommitmentLedger.conflict;
import static com.opencrm.contract.commitment.MinimumSpend.*;

@Service
@RequiredArgsConstructor
public class MinimumSpendService {
    private final CommitmentLedger ledger;
    private final CommitmentProperties properties;
    private final CommitmentCloseAuditor auditor;

    public Settlement close(UUID tenant, String actor, ClosePeriod request) {
        return auditor.close(tenant, actor, request, () -> settle(tenant, actor, request));
    }

    private CommitmentCloseAuditor.Outcome settle(UUID tenant, String actor, ClosePeriod request) {
        checkAccess(tenant);
        if (!key(actor) || request == null || !key(request.agreementId()) || request.agreementId().contains("\0")
                || request.agreementVersion() <= 0 || request.periodStart() == null) {
            throw MinimumSpend.invalid("Actor, agreement ID and version, and period start required");
        }
        // Serialize even the first close. Version is evidence, not part of the period's identity.
        ledger.lock(tenant, request.agreementId());
        var recorded = ledger.recorded(tenant, request.agreementId(), request.agreementVersion(), request.periodStart())
                .orElseThrow(MinimumSpendService::notFound);
        var a = recorded.agreement();
        if (!a.id().equals(request.agreementId()) || a.version() != request.agreementVersion()
                || !a.start().equals(request.periodStart())) throw conflict();
        String ref = recorded.latestStatement().orElseThrow(MinimumSpendService::notFound);
        var latest = ledger.latest(tenant, a.id());
        boolean frozen = latest.isPresent() && latest.get().input().agreement().start().isAfter(a.start());
        var current = frozen ? ledger.latestForPeriod(tenant, a.id(), a.start())
                : latest.filter(row -> row.input().agreement().start().equals(a.start()));
        var input = resolveInput(recorded, ref, current.orElse(null));
        if ((request.revision() != null && request.revision() != input.revision())
                || (request.supersedes() != null && !request.supersedes().equals(input.supersedes()))
                || (request.billedEvidenceRef() != null && !request.billedEvidenceRef().equals(ref))) throw conflict();
        if (current.isPresent() && current.get().input().equals(input)) {
            return new CommitmentCloseAuditor.Outcome(current.get(), true);
        }
        // A closed period can still replay, but changing its carry would invalidate downstream debits.
        if (frozen) throw conflict();

        var opening = new ArrayList<Credit>();
        Result previous = null;
        if (current.isEmpty()) {
            if (latest.isPresent()) {
                var prior = latest.get();
                if (!a.start().isAfter(prior.input().agreement().end())) throw conflict();
                opening.addAll(prior.result().carryForward());
            }
            opening.addAll(input.newCredits());
        } else {
            // A correction replays the original opening balances, not the already drawn balances.
            previous = current.get().result();
            previous.drawdowns().forEach(draw -> opening.add(draw.credit()));
        }
        var result = calculate(a, input.charges(), opening);
        var id = UUID.randomUUID();
        var event = new Settlement.SettlementReadyV1(id, tenant, a.id(), a.version(), a.start(), a.end(),
                input.revision(), input.supersedes(), a.currency(),
                result.due().subtract(previous == null ? BigDecimal.ZERO : previous.due()),
                result.payment().subtract(previous == null ? BigDecimal.ZERO : previous.payment()),
                result.priceReduction().subtract(previous == null ? BigDecimal.ZERO : previous.priceReduction()));
        var row = new Settlement(id, tenant, actor, input, result, event);
        ledger.append(row);
        return new CommitmentCloseAuditor.Outcome(row, false);
    }

    private static Settlement.Input resolveInput(RecordedAgreement recorded, String ref, Settlement current) {
        var charges = recorded.billedEvidence().get(ref);
        if (current == null) {
            return new Settlement.Input(recorded.agreement(), 1, null, charges, recorded.newCredits(), ref);
        }
        var prior = current.input();
        if (!prior.agreement().equals(recorded.agreement()) || !prior.newCredits().equals(recorded.newCredits())) {
            throw conflict();
        }
        if (prior.billedEvidenceRef().equals(ref)) {
            if (!prior.charges().equals(charges)) throw conflict();
            return prior;
        }
        return new Settlement.Input(recorded.agreement(), prior.revision() + 1, current.id(),
                charges, recorded.newCredits(), ref);
    }

    private static BusinessException notFound() {
        return new BusinessException("Agreement period not found", HttpStatus.NOT_FOUND,
                "COMMITMENT_AGREEMENT_NOT_FOUND");
    }

    @Transactional(readOnly = true)
    public Settlement get(UUID tenant, String agreement, LocalDate start, int revision) {
        checkAccess(tenant);
        return ledger.find(tenant, agreement, start, revision).orElseThrow(() ->
                new BusinessException("Settlement not found", HttpStatus.NOT_FOUND, "SETTLEMENT_NOT_FOUND"));
    }

    private void checkAccess(UUID tenant) {
        if (!properties.enabled()) {
            throw new BusinessException("Minimum spend disabled", HttpStatus.NOT_FOUND, "MINIMUM_SPEND_DISABLED");
        }
        if (tenant == null) {
            throw new BusinessException("Verified tenant required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
    }
}
