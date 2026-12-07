package com.opencrm.crm.organization;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Audit store for hierarchy link / unlink decisions (DRG-714).
 */
public interface AccountHierarchyChangeRepository extends JpaRepository<AccountHierarchyChange, Long> {
}
