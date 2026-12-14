package com.opencrm.pricing.ruleset;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.rule.RuleDefinitionValidator;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.rule.RuleLibraryCounts;
import org.springframework.beans.factory.annotation.Value;
import java.time.LocalDate;
import java.time.ZoneOffset;
import com.opencrm.pricing.rule.RuleStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Service for managing rule sets.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class RuleSetService {

    private final RuleSetRepository ruleSetRepository;
    private final RuleSetMapper ruleSetMapper;
    private final RuleRepository ruleRepository;

    @Value("${opencrm.pricing.line-rules.enabled:false}")
    private boolean linesEnabled;

    /**
     * Create a new rule set.
     */
    public RuleSetDto create(RuleSetCreateRequest request) {
        log.debug("Creating rule set with name: {}", request.getName());

        RuleSet ruleSet = ruleSetMapper.toEntity(request);
        RuleSet saved = ruleSetRepository.save(ruleSet);
        log.info("Created rule set with ID: {}", saved.getId());

        return ruleSetMapper.toDto(saved);
    }

    /**
     * Get rule set by ID.
     */
    @Transactional(readOnly = true)
    public RuleSetDto getById(Long id) {
        log.debug("Fetching rule set by ID: {}", id);

        RuleSet ruleSet = ruleSetRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("RuleSet", id));

        LocalDate day = LocalDate.now(ZoneOffset.UTC);
        var counts = RuleLibraryCounts.load(ruleRepository, List.of(ruleSet), day,
                RuleLibraryCounts.selectedSet(ruleSetRepository, day), linesEnabled);
        return counts.get(ruleSet.getId()).attach(ruleSetMapper.toDto(ruleSet));
    }

    /**
     * Update a rule set.
     */
    public RuleSetDto update(Long id, RuleSetUpdateRequest request) {
        log.debug("Updating rule set ID: {}", id);

        RuleSet ruleSet = ruleSetRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("RuleSet", id));

        if (ruleSet.getStatus() == RuleSetStatus.ACTIVE) {
            throw new BusinessException(
                    "Cannot update an ACTIVE rule set. Deprecate it first and create a new version.",
                    "INVALID_STATE_TRANSITION"
            );
        }

        ruleSetMapper.updateEntity(request, ruleSet);

        RuleSet updated = ruleSetRepository.save(ruleSet);
        log.info("Updated rule set ID: {}", updated.getId());

        return ruleSetMapper.toDto(updated);
    }

    /**
     * Soft delete a rule set.
     */
    public void delete(Long id) {
        log.debug("Deleting rule set ID: {}", id);

        RuleSet ruleSet = ruleSetRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("RuleSet", id));

        if (ruleSet.getStatus() == RuleSetStatus.ACTIVE) {
            throw new BusinessException(
                    "Cannot delete an ACTIVE rule set. Deprecate it first.",
                    "INVALID_STATE_TRANSITION"
            );
        }

        ruleSet.softDelete();
        ruleSetRepository.save(ruleSet);

        log.info("Deleted rule set ID: {}", id);
    }

    /**
     * List rule sets with optional filtering.
     */
    @Transactional(readOnly = true)
    public Page<RuleSetDto> list(Pageable pageable, RuleSetStatus status) {
        log.debug("Listing rule sets with status: {}", status);

        Page<RuleSet> ruleSets;

        if (status != null) {
            ruleSets = ruleSetRepository.findByStatusAndDeletedFalse(status, pageable);
        } else {
            ruleSets = ruleSetRepository.findByDeletedFalse(pageable);
        }

        LocalDate day = LocalDate.now(ZoneOffset.UTC);
        var counts = RuleLibraryCounts.load(ruleRepository, ruleSets.getContent(), day,
                RuleLibraryCounts.selectedSet(ruleSetRepository, day), linesEnabled);
        return ruleSets.map(set -> counts.get(set.getId()).attach(ruleSetMapper.toDto(set)));
    }

    /**
     * Activate a rule set. Cross-rule safety net: rejects with 422 {@code RULE_CONFLICT} when two
     * non-disabled rules share priority, rule type and condition group
     * (see {@link RuleDefinitionValidator}); covers rules inserted outside RuleService (seeds/imports).
     */
    @CacheEvict(value = "rules", allEntries = true)
    public RuleSetDto activate(Long id) {
        log.debug("Activating rule set ID: {}", id);

        RuleSet ruleSet = ruleSetRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("RuleSet", id));

        if (ruleSet.getStatus() != RuleSetStatus.DRAFT) {
            try {
                ruleSet.activate();
            } catch (IllegalStateException e) {
                throw new BusinessException(e.getMessage(), "INVALID_STATE_TRANSITION");
            }
        }

        List<Rule> rules = ruleRepository.findByRuleSetIdAndDeletedFalse(id);
        if (rules == null) {
            rules = List.of();
        }
        boolean executable = rules.stream().anyMatch(RuleSetService::hasActiveContent);
        if (!executable) {
            String message = rules.isEmpty()
                    ? "This rule set has no rules. Activating it would not change pricing, because pricing only loads active rules that have content. Add a rule and mark that rule active first. Activating the set does not bulk-activate rules and does not change managed policies."
                    : "This rule set has no active rule with content. Activating it would not change pricing, because pricing only loads active rules that have content. Mark one of its rules active after it has content. Activating the set does not bulk-activate rules and does not change managed policies.";
            throw new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, "INERT_RULE_SET");
        }

        RuleDefinitionValidator.assertNoConflicts(rules);

        try {
            ruleSet.activate();
        } catch (IllegalStateException e) {
            throw new BusinessException(e.getMessage(), "INVALID_STATE_TRANSITION");
        }

        RuleSet updated = ruleSetRepository.save(ruleSet);
        log.info("Activated rule set ID: {}", id);

        return ruleSetMapper.toDto(updated);
    }

    /**
     * Pricing loads only ACTIVE rules whose content is non-blank. Draft or blank rules stay as they are.
     */
    private static boolean hasActiveContent(Rule rule) {
        return rule.getStatus() == RuleStatus.ACTIVE
                && rule.getContent() != null
                && !rule.getContent().isBlank();
    }

    /**
     * Deprecate a rule set.
     */
    @CacheEvict(value = "rules", allEntries = true)
    public RuleSetDto deprecate(Long id) {
        log.debug("Deprecating rule set ID: {}", id);

        RuleSet ruleSet = ruleSetRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("RuleSet", id));

        try {
            ruleSet.deprecate();
        } catch (IllegalStateException e) {
            throw new BusinessException(e.getMessage(), "INVALID_STATE_TRANSITION");
        }

        RuleSet updated = ruleSetRepository.save(ruleSet);
        log.info("Deprecated rule set ID: {}", id);

        return ruleSetMapper.toDto(updated);
    }
}
