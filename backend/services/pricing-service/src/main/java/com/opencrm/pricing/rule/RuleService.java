package com.opencrm.pricing.rule;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.ruleset.RuleSetStatus;
import com.opencrm.rules.drools.DroolsCompilationResult;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.stream.Collectors;
import java.util.List;
import java.util.Map;

/**
 * Service for managing rules.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class RuleService {

    private final RuleRepository ruleRepository;
    private final RuleSetRepository ruleSetRepository;
    private final PricingAuditLogRepository pricingAuditLogRepository;
    private final RuleMapper ruleMapper;
    private final DroolsRuleCompiler droolsRuleCompiler;

    @Value("${opencrm.pricing.line-rules.enabled:false}")
    boolean linesEnabled;

    /**
     * Create a new rule. Rejects with 400 {@code RULE_PRIORITY_INVALID} / {@code RULE_CONFLICT_POLICY_INVALID}
     * and 422 {@code RULE_CONFLICT} (see {@link RuleDefinitionValidator} for the overlap definition).
     */
    public RuleDto create(RuleCreateRequest request) {
        log.debug("Creating rule with name: {} for rule set ID: {}", request.getName(), request.getRuleSetId());

        // Verify rule set exists
        RuleSet ruleSet = ruleSetRepository.findByIdAndDeletedFalse(request.getRuleSetId())
                .orElseThrow(() -> new ResourceNotFoundException("RuleSet", request.getRuleSetId()));

        // Cannot add rules to active rule sets
        if (ruleSet.getStatus() == RuleSetStatus.ACTIVE) {
            throw new BusinessException(
                    "Cannot add rules to an ACTIVE rule set. Create a new version instead.",
                    "INVALID_STATE_TRANSITION"
            );
        }

        RuleDefinitionValidator.validateMetadata(request.getPriority(), request.getConflictPolicy());
        assertCompiles(request.getContent(), request.getName());
        // Conflict check runs on the request fields (the mapper output is only the persistence shape).
        RuleDefinitionValidator.assertNoConflict(
                Rule.builder().ruleSetId(request.getRuleSetId()).name(request.getName())
                        .ruleType(request.getRuleType()).priority(request.getPriority())
                        .conditionGroup(request.getConditionGroup()).status(RuleStatus.DRAFT).build(),
                ruleRepository.findByRuleSetIdAndDeletedFalse(request.getRuleSetId()));

        Rule rule = ruleMapper.toEntity(request);
        Rule saved = ruleRepository.save(rule);
        log.info("Created rule with ID: {}", saved.getId());

        return ruleMapper.toDto(saved);
    }

    /**
     * Get rule by ID.
     */
    @Transactional(readOnly = true)
    public RuleDto getById(Long id) {
        log.debug("Fetching rule by ID: {}", id);

        Rule rule = ruleRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Rule", id));

        return ruleMapper.toDto(rule);
    }

    /**
     * Update a rule; same definition-time validation as {@link #create}, excluding the rule itself from the conflict check.
     */
    public RuleDto update(Long id, RuleUpdateRequest request) {
        log.debug("Updating rule ID: {}", id);

        Rule rule = ruleRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Rule", id));

        // Verify rule set exists and is editable
        RuleSet ruleSet = ruleSetRepository.findByIdAndDeletedFalse(rule.getRuleSetId())
                .orElseThrow(() -> new ResourceNotFoundException("RuleSet", rule.getRuleSetId()));

        if (ruleSet.getStatus() == RuleSetStatus.ACTIVE) {
            throw new BusinessException(
                    "Cannot update rules in an ACTIVE rule set. Create a new version instead.",
                    "INVALID_STATE_TRANSITION"
            );
        }

        ruleMapper.updateEntity(request, rule);
        RuleDefinitionValidator.validateMetadata(rule.getPriority(), rule.getConflictPolicy());
        assertCompiles(rule.getContent(), rule.getName());
        RuleDefinitionValidator.assertNoConflict(rule, ruleRepository.findByRuleSetIdAndDeletedFalse(rule.getRuleSetId()));

        Rule updated = ruleRepository.save(rule);
        log.info("Updated rule ID: {}", updated.getId());

        return ruleMapper.toDto(updated);
    }

    /**
     * Soft delete a rule.
     */
    public void delete(Long id) {
        log.debug("Deleting rule ID: {}", id);

        Rule rule = ruleRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Rule", id));

        // Verify rule set exists and is editable
        RuleSet ruleSet = ruleSetRepository.findByIdAndDeletedFalse(rule.getRuleSetId())
                .orElseThrow(() -> new ResourceNotFoundException("RuleSet", rule.getRuleSetId()));

        if (ruleSet.getStatus() == RuleSetStatus.ACTIVE) {
            throw new BusinessException(
                    "Cannot delete rules from an ACTIVE rule set. Create a new version instead.",
                    "INVALID_STATE_TRANSITION"
            );
        }

        rule.softDelete();
        ruleRepository.save(rule);

        log.info("Deleted rule ID: {}", id);
    }

    /**
     * List rules by rule set ID.
     */
    @Transactional(readOnly = true)
    public Page<RuleDto> listByRuleSet(Long ruleSetId, Pageable pageable) {
        log.debug("Listing rules for rule set ID: {}", ruleSetId);

        // Verify rule set exists
        ruleSetRepository.findByIdAndDeletedFalse(ruleSetId)
                .orElseThrow(() -> new ResourceNotFoundException("RuleSet", ruleSetId));

        Page<Rule> rules = ruleRepository.findByRuleSetIdAndDeletedFalse(ruleSetId, pageable);
        return rules.map(ruleMapper::toDto);
    }

    /**
     * Search rules across sets. Readiness is computed from status, content, and the parent set.
     * Reviewed summaries are attached only when content matches a seeded template exactly.
     */
    @Transactional(readOnly = true)
    public RuleLibraryPageDto library(
            String q,
            RuleStatus status,
            RuleType ruleType,
            Long ruleSetId,
            RuleReadiness readiness,
            String applicability,
            String owner,
            LocalDate effectiveDate,
            Pageable pageable) {
        LocalDate day = effectiveDate != null ? effectiveDate : LocalDate.now(ZoneOffset.UTC);
        Long selected = RuleLibraryCounts.selectedSet(ruleSetRepository, day);
        RuleLibraryFilter filter = RuleLibraryFilter.of(q, status, ruleType, ruleSetId, readiness, day,
                effectiveDate != null, selected, linesEnabled, applicability, owner);
        Page<Rule> page = ruleRepository.searchLibrary(filter, pageable);
        long distinctRuleSets = ruleRepository.countLibraryRuleSets(filter);
        List<RuleSet> sets = ruleSetRepository.findAllById(page.stream().map(Rule::getRuleSetId).distinct().toList());
        Map<Long, RuleSet> byId = sets.stream().collect(Collectors.toMap(RuleSet::getId, set -> set));
        var counts = RuleLibraryCounts.load(ruleRepository, sets, day, selected, linesEnabled);
        List<RuleLibraryEntryDto> rows = new ArrayList<>();
        for (Rule rule : page.getContent()) {
            Long setId = rule.getRuleSetId();
            var tally = counts.get(setId);
            rows.add(RuleLibraryEntries.toEntry(rule, byId.get(setId), tally.total(), tally.active(), tally.ready(),
                    day, setId.equals(selected), linesEnabled));
        }
        return RuleLibraryPageDto.builder()
                .content(rows)
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .number(page.getNumber())
                .size(page.getSize())
                .distinctRuleSetCount(distinctRuleSets)
                .build();
    }

    static String likeQuery(String q) {
        if (q == null || q.isBlank()) {
            return null;
        }
        return q.trim()
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    /**
     * Validate DRL syntax without executing.
     */
    public void validate(Long id) {
        log.debug("Validating rule ID: {}", id);

        Rule rule = ruleRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Rule", id));

        if (rule.getContent() == null || rule.getContent().trim().isEmpty()) {
            throw new BusinessException("Rule content cannot be empty", "INVALID_RULE_CONTENT");
        }

        DroolsCompilationResult result = droolsRuleCompiler.validateDrl(rule.getContent());
        if (!result.isValid()) {
            throw new BusinessException("Invalid DRL syntax: " + result.joinedErrors(), "INVALID_DRL_SYNTAX");
        }

        log.info("Validated rule ID: {}", id);
    }

    /**
     * Source {@code DroolsService.compileRule} on write: fail the mutation when Kie reports ERROR.
     */
    private void assertCompiles(String content, String name) {
        if (content == null || content.trim().isEmpty()) {
            throw new BusinessException("Rule content cannot be empty", "INVALID_RULE_CONTENT");
        }
        DroolsCompilationResult result = droolsRuleCompiler.validateDrl(content);
        if (!result.isValid()) {
            throw new BusinessException(
                    "Failed to compile rule: " + name + ": " + result.joinedErrors(),
                    "INVALID_DRL_SYNTAX"
            );
        }
    }

    /**
     * Analyze potential impact of a rule using ruleset and audit usage signals.
     */
    @Transactional(readOnly = true)
    public RuleImpactDto getImpact(Long id) {
        Rule rule = ruleRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Rule", id));

        RuleSet ruleSet = ruleSetRepository.findByIdAndDeletedFalse(rule.getRuleSetId())
                .orElseThrow(() -> new ResourceNotFoundException("RuleSet", rule.getRuleSetId()));

        long totalRules = ruleRepository.countByRuleSetIdAndDeletedFalse(rule.getRuleSetId());
        long activeRules = ruleRepository.countByRuleSetIdAndStatusAndDeletedFalse(rule.getRuleSetId(), RuleStatus.ACTIVE);
        long executions = pricingAuditLogRepository.countByRuleSetId(rule.getRuleSetId());
        long executionsLast30Days = pricingAuditLogRepository.countByRuleSetIdAndExecutedAtGreaterThanEqual(
                rule.getRuleSetId(),
                Instant.now().minusSeconds(30L * 24 * 60 * 60)
        );

        return RuleImpactDto.builder()
                .ruleId(rule.getId())
                .ruleName(rule.getName())
                .ruleType(rule.getRuleType())
                .ruleStatus(rule.getStatus())
                .priority(rule.getPriority())
                .ruleSetId(ruleSet.getId())
                .ruleSetStatus(ruleSet.getStatus())
                .activeRuleSet(ruleSet.getStatus() == RuleSetStatus.ACTIVE)
                .totalRulesInRuleSet(totalRules)
                .activeRulesInRuleSet(activeRules)
                .pricingExecutionsWithRuleSet(executions)
                .pricingExecutionsWithRuleSetLast30Days(executionsLast30Days)
                .countScope(RuleImpactDto.COUNT_SCOPE_RULE_SET)
                .countScopeNote(RuleImpactDto.COUNT_SCOPE_NOTE)
                .build();
    }
}
