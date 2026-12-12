package com.opencrm.pricing.releasecheck;

import java.util.Optional;
import java.util.UUID;

/** A run starts on hold. Completion and review are one-way transitions on the current revision only. */
interface ReleaseRunStore {
    record Entry(String author, String planJson, String evidenceJson, String digest,
                 boolean current, boolean hold, String reviewer, String reason) {}

    void begin(String tenant, UUID id, String book, String author, String planJson);
    boolean complete(String tenant, UUID id, String evidenceJson, String digest, boolean hold);
    boolean review(String tenant, UUID id, String digest, String reviewer, String reason);
    Optional<Entry> find(String tenant, UUID id);
}
