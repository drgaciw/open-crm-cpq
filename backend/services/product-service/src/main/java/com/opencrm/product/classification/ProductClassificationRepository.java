package com.opencrm.product.classification;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ProductClassificationRepository extends JpaRepository<ProductClassification, Long> {

    Optional<ProductClassification> findByProductIdAndDeletedFalse(Long productId);
}
