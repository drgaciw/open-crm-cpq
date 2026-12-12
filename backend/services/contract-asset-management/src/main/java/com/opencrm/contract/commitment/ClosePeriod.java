package com.opencrm.contract.commitment;

import java.util.List;
import java.util.UUID;

import static com.opencrm.contract.commitment.MinimumSpend.*;

/** Complete replacement of a period's billed lines. A correction names the preceding settlement. */
public record ClosePeriod(Agreement agreement, int revision, UUID supersedes,
                          List<Charge> charges, List<Credit> newCredits) {
    public ClosePeriod {
        if (charges != null) charges = List.copyOf(charges);
        if (newCredits != null) newCredits = List.copyOf(newCredits);
    }
}
