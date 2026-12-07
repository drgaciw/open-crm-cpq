package com.opencrm.crm.merge;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Audit store for account merges. The unique constraint on the merged-away organization
 * rejects a second merge of the same loser.
 */
public interface AccountMergeRepository extends JpaRepository<AccountMerge, Long> {
}
