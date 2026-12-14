package com.opencrm.pricing.rule;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/**
 * Repository for Rule entity.
 */
public interface RuleRepository extends JpaRepository<Rule, Long> {

    /**
     * Find rule by ID (excluding deleted).
     */
    Optional<Rule> findByIdAndDeletedFalse(Long id);

    /**
     * Find rules by rule set ID (excluding deleted).
     */
    Page<Rule> findByRuleSetIdAndDeletedFalse(Long ruleSetId, Pageable pageable);

    /**
     * Find all rules of a rule set (excluding deleted), used by definition-time conflict checks.
     */
    List<Rule> findByRuleSetIdAndDeletedFalse(Long ruleSetId);

    /**
     * Find rules by rule set ID and status (excluding deleted).
     */
    List<Rule> findByRuleSetIdAndStatusAndDeletedFalse(Long ruleSetId, RuleStatus status);

    /**
     * Find rules by rule set ID and status, ordered by priority descending (excluding deleted).
     */
    List<Rule> findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(Long ruleSetId, RuleStatus status);

    /**
     * Count all rules in a rule set (excluding deleted).
     */
    long countByRuleSetIdAndDeletedFalse(Long ruleSetId);

    /**
     * Count rules by rule set and status (excluding deleted).
     */
    long countByRuleSetIdAndStatusAndDeletedFalse(Long ruleSetId, RuleStatus status);

    List<Rule> findByRuleSetIdInAndDeletedFalse(List<Long> setIds);

    // One predicate for content, pagination totals and distinct sets. No raw DRL substring search.
    String LIBRARY = """
            FROM Rule r, com.opencrm.pricing.ruleset.RuleSet s
            WHERE r.ruleSetId = s.id AND r.deleted = false AND s.deleted = false
              AND (:#{#f.setId} IS NULL OR r.ruleSetId = :#{#f.setId})
              AND (:#{#f.status} IS NULL OR r.status = :#{#f.status})
              AND (:#{#f.type} IS NULL OR r.ruleType = :#{#f.type})
              AND (:#{#f.restrictDate} = false OR (
                    (s.effectiveDate IS NULL OR s.effectiveDate <= :#{#f.day})
                    AND (s.expirationDate IS NULL OR s.expirationDate >= :#{#f.day})))
              AND (:#{#f.restrictScope} = false OR replace(r.content, :#{#f.crlf()}, :#{#f.lf()}) IN :#{#f.scopes})
              AND (
                :#{#f.text} IS NULL
                OR LOWER(r.name) LIKE LOWER(CONCAT('%', :#{#f.text}, '%')) ESCAPE '\\'
                OR LOWER(s.name) LIKE LOWER(CONCAT('%', :#{#f.text}, '%')) ESCAPE '\\'
                OR LOWER(COALESCE(r.description, '')) LIKE LOWER(CONCAT('%', :#{#f.text}, '%')) ESCAPE '\\'
                OR LOWER(COALESCE(r.explanationCode, '')) LIKE LOWER(CONCAT('%', :#{#f.text}, '%')) ESCAPE '\\'
                OR replace(r.content, :#{#f.crlf()}, :#{#f.lf()}) IN :#{#f.summaries}
              )
              AND (:#{#f.readiness} IS NULL OR :#{#f.readiness} =
                CASE
                  WHEN r.content IS NULL OR TRIM(r.content) = '' THEN 'INERT'
                  WHEN r.status = com.opencrm.pricing.rule.RuleStatus.ACTIVE
                    AND s.id = :#{#f.selectedSet}
                    AND (s.expirationDate IS NULL OR s.expirationDate >= :#{#f.day})
                    AND (:#{#f.linesEnabled} = true OR replace(r.content, :#{#f.crlf()}, :#{#f.lf()}) NOT IN :#{#f.lineBodies})
                  THEN 'READY'
                  ELSE 'NOT_READY'
                END)
            """;

    @Query(value = "SELECT r " + LIBRARY, countQuery = "SELECT COUNT(r) " + LIBRARY)
    Page<Rule> searchLibrary(@Param("f") RuleLibraryFilter filter, Pageable pageable);

    @Query("SELECT COUNT(DISTINCT r.ruleSetId) " + LIBRARY)
    long countLibraryRuleSets(@Param("f") RuleLibraryFilter filter);
}
