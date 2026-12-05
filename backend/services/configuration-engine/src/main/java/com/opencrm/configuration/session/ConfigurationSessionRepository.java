package com.opencrm.configuration.session;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ConfigurationSessionRepository extends JpaRepository<ConfigurationSession, Long> {
    
    List<ConfigurationSession> findByProductIdAndStatus(String productId, ConfigurationStatus status);
    
    List<ConfigurationSession> findByUserIdAndStatus(String userId, ConfigurationStatus status);
    
    Optional<ConfigurationSession> findByIdAndUserId(Long id, String userId);

    /**
     * Frozen sessions carrying {@code configurationHash} (DRG-429). A list, not an Optional: the hash is
     * deterministic, so two sessions frozen with the same content share it and the column is not unique.
     */
    List<ConfigurationSession> findByConfigurationHashAndStatus(String configurationHash, ConfigurationStatus status);
}
