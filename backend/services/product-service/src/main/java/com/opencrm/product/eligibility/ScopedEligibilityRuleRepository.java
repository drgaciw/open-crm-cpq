package com.opencrm.product.eligibility;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ScopedEligibilityRuleRepository extends JpaRepository<ScopedEligibilityRule, Long> {

    List<ScopedEligibilityRule> findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(
            String tenantId, Long productId);

    List<ScopedEligibilityRule> findByTenantIdAndDeletedFalseOrderByProductIdAscPolicyVersionDescIdDesc(
            String tenantId);

    Optional<ScopedEligibilityRule> findByIdAndTenantIdAndDeletedFalse(Long id, String tenantId);
}
