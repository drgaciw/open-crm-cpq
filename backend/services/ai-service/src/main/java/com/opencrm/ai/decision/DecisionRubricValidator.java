package com.opencrm.ai.decision;

import com.opencrm.ai.decision.DecisionModels.CapabilityProfile;
import com.opencrm.ai.decision.DecisionModels.HardRule;
import com.opencrm.ai.decision.DecisionModels.ProviderKind;
import com.opencrm.ai.decision.DecisionModels.QuestionKind;
import com.opencrm.ai.decision.DecisionModels.RubricDefinition;
import com.opencrm.ai.decision.DecisionModels.RubricLevel;
import com.opencrm.ai.decision.DecisionModels.RubricQuestion;
import com.opencrm.ai.decision.DecisionModels.ValidationError;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Exhaustive pre-publish &amp; pre-test validator enforcing DRG-1069 N1.1, N1.3, N1.4, and N1.5.
 * Collects EVERY validation error in one pass so callers never fix errors one by one and active
 * rubric versions are never mutated on invalid submissions.
 */
@Component
public class DecisionRubricValidator {

    public static final int MAX_QUESTION_KEY_LENGTH = 64;
    public static final int JEV_MAX_SCORE_LEVELS = 10;
    public static final int GEMINI_MAX_SCORE_LEVELS = 11;
    public static final int GEMINI_MAX_CHOICE_OPTIONS = 255;

    private static final BigDecimal WEIGHT_TARGET = new BigDecimal("1.0000");

    public List<ValidationError> validate(RubricDefinition definition, CapabilityProfile capabilityProfile) {
        List<ValidationError> errors = new ArrayList<>();
        if (definition == null) {
            errors.add(new ValidationError("definition", null, "REQUIRED", "Rubric definition is required"));
            return errors;
        }
        if (isBlank(definition.rubricKey())) {
            errors.add(new ValidationError("rubricKey", null, "REQUIRED", "rubricKey must not be blank"));
        }
        if (capabilityProfile == null || capabilityProfile.permittedProviders() == null
                || capabilityProfile.permittedProviders().isEmpty()) {
            errors.add(new ValidationError("capabilityProfile.permittedProviders", null, "REQUIRED",
                    "At least one permitted provider is required"));
        }

        List<RubricQuestion> questions = definition.questions() == null ? List.of() : definition.questions();
        if (questions.isEmpty()) {
            errors.add(new ValidationError("questions", null, "REQUIRED", "At least one question is required"));
            return errors;
        }

        Set<ProviderKind> providers = capabilityProfile == null || capabilityProfile.permittedProviders() == null
                ? Set.of() : capabilityProfile.permittedProviders();
        Set<String> approvedFeatures = definition.approvedFeatures() == null ? Set.of() : definition.approvedFeatures();

        Set<String> seenQuestionIds = new HashSet<>();
        BigDecimal scoreWeightSum = BigDecimal.ZERO;
        boolean hasWeightedScoreQuestion = false;

        for (int idx = 0; idx < questions.size(); idx++) {
            RubricQuestion q = questions.get(idx);
            String qid = q == null ? null : q.questionId();
            if (q == null) {
                errors.add(new ValidationError("questions[" + idx + "]", null, "REQUIRED", "Question must not be null"));
                continue;
            }
            if (qid == null || qid.isBlank()) {
                errors.add(new ValidationError("questions[" + idx + "].questionId", null, "REQUIRED",
                        "questionId must not be blank"));
            } else {
                String trimmedId = qid.strip();
                if (trimmedId.length() > MAX_QUESTION_KEY_LENGTH) {
                    errors.add(new ValidationError("questions[" + idx + "].questionId", trimmedId,
                            "QUESTION_KEY_TOO_LONG",
                            "questionId length " + trimmedId.length() + " exceeds max " + MAX_QUESTION_KEY_LENGTH));
                }
                if (!seenQuestionIds.add(trimmedId)) {
                    errors.add(new ValidationError("questions[" + idx + "].questionId", trimmedId,
                            "DUPLICATE_QUESTION_ID", "Duplicate questionId: " + trimmedId));
                }
            }
            if (q.kind() == null) {
                errors.add(new ValidationError("questions[" + idx + "].kind", qid, "REQUIRED", "Question kind is required"));
                continue;
            }
            if (isBlank(q.prompt())) {
                errors.add(new ValidationError("questions[" + idx + "].prompt", qid, "REQUIRED", "Prompt is required"));
            }
            if (q.featureRefs() != null) {
                for (String ref : q.featureRefs()) {
                    if (isBlank(ref) || !approvedFeatures.contains(ref)) {
                        errors.add(new ValidationError("questions[" + idx + "].featureRefs", qid,
                                "UNAPPROVED_FEATURE_REFERENCE", "Unapproved feature reference: " + ref));
                    }
                }
            }

            if (q.kind() == QuestionKind.SCORE) {
                validateScoreQuestion(idx, q, providers, errors);
                if (q.weight() != null) {
                    hasWeightedScoreQuestion = true;
                    if (q.weight().compareTo(BigDecimal.ZERO) < 0) {
                        errors.add(new ValidationError("questions[" + idx + "].weight", qid,
                                "NEGATIVE_WEIGHT", "Score question weight must be non-negative"));
                    } else {
                        scoreWeightSum = scoreWeightSum.add(q.weight());
                    }
                }
            } else if (q.kind() == QuestionKind.CHOICE) {
                validateChoiceQuestion(idx, q, providers, errors);
            }
        }

        if (hasWeightedScoreQuestion
                && scoreWeightSum.setScale(4, RoundingMode.HALF_UP).compareTo(WEIGHT_TARGET) != 0) {
            errors.add(new ValidationError("questions.weight", null, "WEIGHT_SUM_INVALID",
                    "Score criterion weights must sum to 1.0000 but summed to "
                            + scoreWeightSum.setScale(4, RoundingMode.HALF_UP)));
        }

        return List.copyOf(errors);
    }

    /**
     * N1.3: verifies a tenant override preserves every parent shared hard rule verbatim (no removal or relaxation).
     */
    public List<ValidationError> validateSharedHardRulesNotRelaxed(
            List<HardRule> parentSharedHardRules,
            List<HardRule> overrideSharedHardRules) {
        if (parentSharedHardRules == null || parentSharedHardRules.isEmpty()) {
            return List.of();
        }
        Map<String, HardRule> overrideById = new LinkedHashMap<>();
        if (overrideSharedHardRules != null) {
            for (HardRule rule : overrideSharedHardRules) {
                if (rule != null && !isBlank(rule.ruleId())) {
                    overrideById.put(rule.ruleId().strip(), rule);
                }
            }
        }
        List<ValidationError> errors = new ArrayList<>();
        for (HardRule parent : parentSharedHardRules) {
            HardRule candidate = overrideById.get(parent.ruleId().strip());
            if (candidate == null || !parent.expression().strip().equals(
                    candidate.expression() == null ? "" : candidate.expression().strip())) {
                errors.add(new ValidationError("sharedHardRules." + parent.ruleId(), null,
                        "SHARED_HARD_RULE_RELAXED",
                        "Tenant override cannot remove or weaken shared hard rule: " + parent.ruleId()));
            }
        }
        return List.copyOf(errors);
    }

    private void validateScoreQuestion(int idx, RubricQuestion q, Set<ProviderKind> providers,
                                       List<ValidationError> errors) {
        String qid = q.questionId();
        List<RubricLevel> levels = q.levels() == null ? List.of() : q.levels();
        if (levels.size() < 2) {
            errors.add(new ValidationError("questions[" + idx + "].levels", qid, "MIN_SCORE_LEVELS",
                    "SCORE question requires at least 2 levels"));
            return;
        }
        Set<String> seenAnchors = new HashSet<>();
        for (int l = 0; l < levels.size(); l++) {
            RubricLevel level = levels.get(l);
            if (level == null || isBlank(level.anchorId()) || isBlank(level.label())) {
                errors.add(new ValidationError("questions[" + idx + "].levels[" + l + "]", qid,
                        "BLANK_RUBRIC_LEVEL", "Rubric level anchorId and label must not be blank"));
                continue;
            }
            if (!seenAnchors.add(level.anchorId().strip())) {
                errors.add(new ValidationError("questions[" + idx + "].levels[" + l + "].anchorId", qid,
                        "DUPLICATE_LEVEL_ANCHOR", "Duplicate level anchorId: " + level.anchorId()));
            }
        }

        // N1.4 capability checks: Jev max 10 levels, Gemini max 11 levels; never silently collapse!
        if (providers.contains(ProviderKind.JEV) && levels.size() > JEV_MAX_SCORE_LEVELS) {
            errors.add(new ValidationError("questions[" + idx + "].levels", qid, "SCORE_LEVEL_LIMIT_EXCEEDED",
                    "Jev supports at most " + JEV_MAX_SCORE_LEVELS + " score levels (found " + levels.size()
                            + "); joint publication cannot silently collapse levels"));
        }
        if (providers.contains(ProviderKind.GEMINI) && levels.size() > GEMINI_MAX_SCORE_LEVELS) {
            errors.add(new ValidationError("questions[" + idx + "].levels", qid, "SCORE_LEVEL_LIMIT_EXCEEDED",
                    "Gemini supports at most " + GEMINI_MAX_SCORE_LEVELS + " score levels (found " + levels.size() + ")"));
        }
    }

    private void validateChoiceQuestion(int idx, RubricQuestion q, Set<ProviderKind> providers,
                                        List<ValidationError> errors) {
        String qid = q.questionId();
        List<String> options = q.options() == null ? List.of() : q.options();
        if (options.size() < 2) {
            errors.add(new ValidationError("questions[" + idx + "].options", qid, "MIN_CHOICE_OPTIONS",
                    "CHOICE question requires at least 2 options"));
            return;
        }
        Set<String> seenOptions = new HashSet<>();
        for (int o = 0; o < options.size(); o++) {
            String opt = options.get(o);
            if (isBlank(opt)) {
                errors.add(new ValidationError("questions[" + idx + "].options[" + o + "]", qid,
                        "BLANK_CHOICE_OPTION", "Choice option must not be blank"));
                continue;
            }
            if (!seenOptions.add(opt.strip())) {
                errors.add(new ValidationError("questions[" + idx + "].options[" + o + "]", qid,
                        "DUPLICATE_CHOICE_OPTION", "Duplicate choice option: " + opt));
            }
        }
        if (providers.contains(ProviderKind.GEMINI) && options.size() > GEMINI_MAX_CHOICE_OPTIONS) {
            errors.add(new ValidationError("questions[" + idx + "].options", qid, "CHOICE_OPTIONS_LIMIT_EXCEEDED",
                    "Gemini CHOICE supports at most " + GEMINI_MAX_CHOICE_OPTIONS + " options (found "
                            + options.size() + ")"));
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
