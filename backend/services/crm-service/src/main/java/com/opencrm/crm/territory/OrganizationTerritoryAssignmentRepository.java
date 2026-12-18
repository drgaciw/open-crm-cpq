package com.opencrm.crm.territory;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/**
 * One row per organization, including a soft-deleted row that records an unassigned account.
 */
public interface OrganizationTerritoryAssignmentRepository
        extends JpaRepository<OrganizationTerritoryAssignment, Long> {

    Optional<OrganizationTerritoryAssignment> findByOrganizationId(Long organizationId);
}
