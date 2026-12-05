package com.opencrm.product.categorytree;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CategoryNodeAttributeRepository extends JpaRepository<CategoryNodeAttribute, Long> {

    List<CategoryNodeAttribute> findByCategoryNodeIdInAndDeletedFalse(Collection<Long> categoryNodeIds);

    Optional<CategoryNodeAttribute> findByCategoryNodeIdAndAttributeIdAndDeletedFalse(
            Long categoryNodeId, Long attributeId);
}
