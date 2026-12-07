package com.opencrm.order.saga.port;

/**
 * Claim-once inbox abstraction backed by {@link com.opencrm.common.event.KafkaInbox#claimKey(String, String)}
 * in PostgreSQL production/integration contexts and an in-memory double in Docker-free unit tests.
 */
@FunctionalInterface
public interface SagaInboxClaimer {
    /**
     * @return {@code true} the first time {@code (namespace, key)} is claimed; {@code false} if already claimed
     */
    boolean claimKey(String namespace, String key);
}
