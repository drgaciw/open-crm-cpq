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

import static com.opencrm.contract.commitment.MinimumSpend.*;

@Service
@RequiredArgsConstructor
public class MinimumSpendService {
    private final CommitmentLedger ledger;
    private final CommitmentProperties properties;

    @Transactional
    public Settlement close(UUID tenant, String actor, ClosePeriod request) {
        checkAccess(tenant);
        require(key(actor) && request != null && request.revision() > 0 && key(request.agreementId())
                        && request.agreementVersion() > 0 && request.periodStart() != null
                        && key(request.billedEvidenceRef()),
                "Actor, agreement ID and version, period start, revision and billed evidence reference required");
        // Serialize even the first close. Version is evidence, not part of the period's identity.
        ledger.lock(tenant, request.agreementId());
        var recorded = ledger.recorded(tenant, request.agreementId(), request.agreementVersion(), request.periodStart())
                .orElseThrow(() -> new BusinessException("Agreement period not found", HttpStatus.NOT_FOUND,
                        "COMMITMENT_AGREEMENT_NOT_FOUND"));
        var a = recorded.agreement();
        if (!a.id().equals(request.agreementId()) || a.version() != request.agreementVersion()
                || !a.start().equals(request.periodStart())) throw conflict();
        var charges = recorded.billedEvidence().get(request.billedEvidenceRef());
        if (charges == null) {
            throw new BusinessException("Billed evidence not found", HttpStatus.NOT_FOUND,
                    "COMMITMENT_EVIDENCE_NOT_FOUND");
        }
        var input = new Settlement.Input(a, request.revision(), request.supersedes(), charges,
                recorded.newCredits(), request.billedEvidenceRef());
        var existing = ledger.find(tenant, a.id(), a.start(), input.revision());
        if (existing.isPresent()) {
            if (!existing.get().input().equals(input)) throw conflict();
            return existing.get();
        }

        var latest = ledger.latest(tenant, a.id());
        var opening = new ArrayList<Credit>();
        Result previous = null;
        if (input.revision() == 1) {
            if (input.supersedes() != null) throw conflict();
            if (latest.isPresent()) {
                var prior = latest.get();
                if (!a.start().isAfter(prior.input().agreement().end())) throw conflict();
                opening.addAll(prior.result().carryForward());
            }
            opening.addAll(input.newCredits());
        } else {
            // A correction replays the original opening balances, not the already drawn balances.
            // Rewriting an older period after its carry was used would invalidate downstream debits.
            var parent = latest.orElseThrow(MinimumSpendService::conflict);
            if (!parent.id().equals(input.supersedes()) || input.revision() != parent.input().revision() + 1
                    || !parent.input().agreement().equals(a) || !parent.input().newCredits().equals(input.newCredits())) {
                throw conflict();
            }
            previous = parent.result();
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
        return row;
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

    static BusinessException conflict() {
        return new BusinessException("Conflicting period, revision or source", HttpStatus.CONFLICT,
                "MINIMUM_SPEND_CONFLICT");
    }
}
