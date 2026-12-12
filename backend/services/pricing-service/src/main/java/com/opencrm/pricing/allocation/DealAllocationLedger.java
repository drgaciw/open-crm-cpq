package com.opencrm.pricing.allocation;

import java.util.Optional;

interface DealAllocationLedger {
    void insert(String tenant, String actor, DealAllocation allocation);
    Optional<DealAllocation> consume(String tenant, String actor, String digest);
}
