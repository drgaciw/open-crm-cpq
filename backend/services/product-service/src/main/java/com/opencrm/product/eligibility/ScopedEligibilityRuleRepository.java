package com.opencrm.product.eligibility;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ScopedEligibilityRuleRepository extends JpaRepository<ScopedEligibilityRule, Long> {

    List<ScopedEligibilityRule> findByTenantIdAndProductIdAndActiveTrueAndDeletedFalseOrderByPolicyVersionDescIdDesc(
            String tenantId, Long productId);

    List<ScopedEligibilityRule> findByTenantIdAndDeletedFalseOrderByProductIdAscPolicyVersionDescIdDesc(
            String tenantId);

    Optional<ScopedEligibilityRule> findByIdAndTenantIdAndDeletedFalse(Long id, String tenantId);
}
