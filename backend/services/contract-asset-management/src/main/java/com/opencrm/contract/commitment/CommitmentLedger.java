package com.opencrm.contract.commitment;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

interface CommitmentLedger {
    void lock(UUID tenant, String agreement);
    /** Empty if the requested version is unknown; otherwise return the period's newest recorded version. */
    Optional<RecordedAgreement> recorded(UUID tenant, String agreement, int version, LocalDate start);
    Optional<Settlement> latest(UUID tenant, String agreement);
    Optional<Settlement> latestForPeriod(UUID tenant, String agreement, LocalDate start);
    Optional<Settlement> find(UUID tenant, String agreement, LocalDate start, int revision);
    void append(Settlement settlement);
}
