package com.opencrm.product.configrule;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ConfigurationRuleRepository extends JpaRepository<ConfigurationRule, Long> {

    Optional<ConfigurationRule> findByIdAndDeletedFalse(Long id);

    List<ConfigurationRule> findBySourceProductIdAndDeletedFalseOrderByPriorityDesc(Long sourceProductId);

    List<ConfigurationRule> findBySourceProductIdAndRuleTypeAndDeletedFalse(Long sourceProductId, ConfigRuleType ruleType);

    List<ConfigurationRule> findBySourceProductIdInAndDeletedFalse(List<Long> sourceProductIds);

    Page<ConfigurationRule> findByDeletedFalse(Pageable pageable);

    /** DRG-970: rules whose source product belongs to the tenant; a null tenant matches only null-tenant products. */
    @Query(value = "SELECT r FROM ConfigurationRule r WHERE r.deleted = false AND r.sourceProductId IN "
            + "(SELECT p.id FROM Product p WHERE p.deleted = false AND "
            + "((:tenantId IS NULL AND p.tenantId IS NULL) OR p.tenantId = :tenantId))",
            countQuery = "SELECT COUNT(r) FROM ConfigurationRule r WHERE r.deleted = false AND r.sourceProductId IN "
            + "(SELECT p.id FROM Product p WHERE p.deleted = false AND "
            + "((:tenantId IS NULL AND p.tenantId IS NULL) OR p.tenantId = :tenantId))")
    Page<ConfigurationRule> findOwnedByTenant(@Param("tenantId") String tenantId, Pageable pageable);
}
