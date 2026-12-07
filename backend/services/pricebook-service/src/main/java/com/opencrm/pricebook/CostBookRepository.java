package com.opencrm.pricebook;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;

import java.util.Optional;

public interface CostBookRepository extends JpaRepository<CostBook, Long> {

    Optional<CostBook> findByIdAndDeletedFalse(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<CostBook> findWithLockByIdAndDeletedFalse(Long id);

    Page<CostBook> findByDeletedFalse(Pageable pageable);
}
