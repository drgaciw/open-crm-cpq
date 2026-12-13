package com.opencrm.quote.quote;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface QuoteRepository extends JpaRepository<Quote, Long>, JpaSpecificationExecutor<Quote> {

    Optional<Quote> findByIdAndDeletedFalse(Long id);

    Optional<Quote> findByIdAndTenantIdAndDeletedFalse(Long id, String tenantId);

    List<Quote> findByIdInAndTenantIdAndDeletedFalse(Collection<Long> ids, String tenantId);

    List<Quote> findByTenantIdAndDeletedFalseOrderByCreatedAtAsc(String tenantId);

    java.util.List<Quote> findByTenantIdAndDealExternalIdAndDeletedFalseOrderByIdAsc(
            String tenantId, String dealExternalId);

    Optional<Quote> findByUuidAndDeletedFalse(String uuid);

    Optional<Quote> findByQuoteNumberAndDeletedFalse(String quoteNumber);

    Optional<Quote> findByQuoteNumberAndTenantIdAndDeletedFalse(String quoteNumber, String tenantId);

    Page<Quote> findByDeletedFalse(Pageable pageable);

    Page<Quote> findByStatusAndDeletedFalse(QuoteStatus status, Pageable pageable);

    Page<Quote> findByCustomerExternalIdAndDeletedFalse(String customerExternalId, Pageable pageable);

    Page<Quote> findByDealTypeAndDeletedFalse(DealType dealType, Pageable pageable);

    Page<Quote> findByApprovalStateAndDeletedFalse(ApprovalState approvalState, Pageable pageable);

    /**
     * DRG-451 / BC-05-05. Ids of live quotes in {@code status} whose last valid day is before {@code today}, after
     * {@code afterId} in id order (keyset paging for the expiry sweep). Across every tenant: the sweep is a system
     * process and each quote is then expired in its own transaction, carrying its own stored tenant.
     */
    @Query("select q.id from Quote q where q.status = :status and q.deleted = false and q.validUntil is not null"
            + " and q.validUntil < :today and q.id > :afterId order by q.id asc")
    List<Long> findExpiryCandidateIds(@Param("status") QuoteStatus status, @Param("today") LocalDate today,
                                      @Param("afterId") Long afterId, Pageable pageable);
}
