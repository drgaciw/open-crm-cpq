package com.opencrm.approval.repository;

import com.opencrm.approval.domain.ApprovalCaseComment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ApprovalCaseCommentRepository extends JpaRepository<ApprovalCaseComment, Long> {

    Optional<ApprovalCaseComment> findByIdAndDeletedFalse(Long id);
}
