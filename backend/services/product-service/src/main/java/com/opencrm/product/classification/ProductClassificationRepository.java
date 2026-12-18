package com.opencrm.product.classification;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ProductClassificationRepository extends JpaRepository<ProductClassification, Long> {

    Optional<ProductClassification> findByProductIdAndDeletedFalse(Long productId);
}
