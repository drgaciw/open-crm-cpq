package com.opencrm.crm.guided;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface GuidedSellingSessionRepository extends JpaRepository<GuidedSellingSession, Long> {

    Optional<GuidedSellingSession> findByIdAndDeletedFalse(Long id);
}
