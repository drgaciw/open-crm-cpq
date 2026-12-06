package com.opencrm.product.categorytree;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ProductCategoryAssignmentRepository extends JpaRepository<ProductCategoryAssignment, Long> {

    Optional<ProductCategoryAssignment> findByProductIdAndDeletedFalse(Long productId);
}
