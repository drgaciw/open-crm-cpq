package com.opencrm.contract.commitment;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

interface CommitmentLedger {
    void lock(UUID tenant, String agreement);
    Optional<RecordedAgreement> recorded(UUID tenant, String agreement, int version, LocalDate start);
    Optional<Settlement> latest(UUID tenant, String agreement);
    Optional<Settlement> find(UUID tenant, String agreement, LocalDate start, int revision);
    void append(Settlement settlement);
}
