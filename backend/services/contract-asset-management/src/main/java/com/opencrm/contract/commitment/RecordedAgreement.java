package com.opencrm.contract.commitment;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.opencrm.contract.commitment.MinimumSpend.*;

/** CAM-owned inputs. Each evidence reference identifies a complete set of billed lines for this period. */
record RecordedAgreement(Agreement agreement, List<Credit> newCredits, Map<String, List<Charge>> billedEvidence) {
    RecordedAgreement {
        validate(agreement);
        newCredits = List.copyOf(newCredits);
        billedEvidence = billedEvidence.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
    }
}
