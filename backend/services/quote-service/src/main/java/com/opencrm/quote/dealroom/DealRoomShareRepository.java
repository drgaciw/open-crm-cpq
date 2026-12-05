package com.opencrm.quote.dealroom;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface DealRoomShareRepository extends JpaRepository<DealRoomShare, Long> {

    Optional<DealRoomShare> findByTokenHashAndQuoteId(String tokenHash, Long quoteId);

    Optional<DealRoomShare> findFirstByQuoteIdOrderByIdDesc(Long quoteId);

    /** Ends every token of the quote that was neither used nor already revoked. */
    @Modifying(flushAutomatically = true)
    @Query("update DealRoomShare s set s.revokedAt = :now "
            + "where s.quoteId = :quoteId and s.consumedAt is null and s.revokedAt is null")
    int revokeOpen(@Param("quoteId") Long quoteId, @Param("now") Instant now);

    /**
     * Single use, decided by the database: the row is claimed only while it is unused, unrevoked and unexpired.
     * A concurrent second claim waits on the row lock and then updates nothing.
     *
     * @return 1 when this call used the token, otherwise 0
     */
    @Modifying(flushAutomatically = true)
    @Query("update DealRoomShare s set s.consumedAt = :now, s.consumedBy = :actor "
            + "where s.id = :id and s.consumedAt is null and s.revokedAt is null and s.expiresAt > :now")
    int consume(@Param("id") Long id, @Param("actor") String actor, @Param("now") Instant now);
}
