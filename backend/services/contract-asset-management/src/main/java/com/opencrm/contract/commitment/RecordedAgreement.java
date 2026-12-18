package com.opencrm.contract.commitment;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static com.opencrm.contract.commitment.MinimumSpend.*;

/** CAM records complete statements oldest first in statementOrder. References are opaque, not sortable. */
record RecordedAgreement(Agreement agreement, List<Credit> newCredits, Map<String, List<Charge>> billedEvidence,
                         List<String> statementOrder) {
    RecordedAgreement(Agreement agreement, List<Credit> newCredits, Map<String, List<Charge>> billedEvidence) {
        this(agreement, newCredits, billedEvidence, null);
    }

    RecordedAgreement {
        validate(agreement);
        newCredits = List.copyOf(newCredits);
        billedEvidence = billedEvidence.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(item -> item.getKey(), entry -> List.copyOf(entry.getValue())));
        // Legacy snapshots without ordering are unambiguous only for a single statement.
        if (statementOrder == null) {
            statementOrder = billedEvidence.size() == 1 ? List.copyOf(billedEvidence.keySet()) : List.of();
        } else {
            statementOrder = List.copyOf(statementOrder);
        }
    }

    Optional<String> latestStatement() {
        if (statementOrder.isEmpty() || statementOrder.size() != billedEvidence.size()
                || !Set.copyOf(statementOrder).equals(billedEvidence.keySet())) return Optional.empty();
        return Optional.of(statementOrder.getLast()).filter(MinimumSpend::key);
    }
}
