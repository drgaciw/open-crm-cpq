package com.opencrm.approval.repository;

import com.opencrm.approval.domain.PolicyException;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PolicyExceptionRepository extends JpaRepository<PolicyException, Long> {

    List<PolicyException> findByQuoteIdAndQuoteVersionAndTenantIdAndDeletedFalse(
            String quoteId, Long quoteVersion, String tenantId);

    List<PolicyException> findByTenantIdAndDeletedFalse(String tenantId);
}
