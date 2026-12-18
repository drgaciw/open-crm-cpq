package com.opencrm.configuration.sandbox;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.CandidatePackageRelease;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.ComponentOptionRule;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.OptionGroupSpec;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.PromotionApprovalRequest;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.PromotionDecisionRecord;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.RepresentativeScenario;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.RuleKind;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.SandboxCheckFailure;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.SandboxPromotionVerificationResult;
import com.opencrm.configuration.sandbox.SandboxPromotionDtos.ScenarioVerificationSummary;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * DRG-315 (BC-18-02, Catalog A8.1) pre-promotion sandbox configuration verification and independent
 * promotion approval gate.
 *
 * <p>Validates candidate package releases against representative scenarios per affected offer:
 * references, contradictory require/exclude rules, option defaults &amp; cardinality bounds, price coverage,
 * and fulfillment mapping readiness. Blocking failures report exact component paths and conflicting rule IDs
 * while leaving the active release completely untouched. Promotion requires a passing sandbox gate and an
 * independent authorized reviewer ({@code DealDesk}, {@code SalesVP}, or {@code CFO}) distinct from the proposer.
 */
@Service
public class SandboxPromotionVerificationService {

    public static final String FAIL_CONTRADICTORY_REQUIRE_EXCLUDE = "CONTRADICTORY_REQUIRE_EXCLUDE";
    public static final String FAIL_UNSATISFIABLE_DEFAULT_MIN = "UNSATISFIABLE_DEFAULT_MIN_CARDINALITY";
    public static final String FAIL_DEFAULT_EXCEEDS_MAX = "DEFAULT_EXCEEDS_MAX_CARDINALITY";
    public static final String FAIL_UNRESOLVED_REFERENCE = "UNRESOLVED_COMPONENT_REFERENCE";
    public static final String FAIL_MISSING_PRICE_COVERAGE = "MISSING_PRICE_COVERAGE";
    public static final String FAIL_MISSING_FULFILLMENT_MAPPING = "MISSING_FULFILLMENT_MAPPING";
    public static final String FAIL_NO_REPRESENTATIVE_SCENARIO = "NO_REPRESENTATIVE_SCENARIO";
    public static final String FAIL_SCENARIO_UNSATISFIABLE = "SCENARIO_CONFIGURATION_INVALID";

    public static final String ERR_SELF_APPROVAL_FORBIDDEN = "SELF_APPROVAL_FORBIDDEN";
    public static final String ERR_APPROVER_ROLE_REQUIRED = "APPROVER_ROLE_REQUIRED";
    public static final String ERR_PROMOTION_BLOCKED = "SANDBOX_PROMOTION_BLOCKED";
    public static final String ERR_ACTOR_REQUIRED = "ACTOR_REQUIRED";
    public static final String ERR_VALIDATION = "SANDBOX_VALIDATION_ERROR";

    private static final String FORBIDDEN_GENERIC_ACTOR = "SYSTEM";
    private static final Set<String> APPROVER_AUTHORITIES = Set.of(
            EntraRoleAuthorities.authorityFor("DealDesk"),
            EntraRoleAuthorities.authorityFor("SalesVP"),
            EntraRoleAuthorities.authorityFor("CFO")
    );

    private final Clock clock;
    private final Map<OfferKey, String> activeReleases = new ConcurrentHashMap<>();
    private final Map<VerificationKey, StoredVerification> verifications = new ConcurrentHashMap<>();

    @Autowired
    public SandboxPromotionVerificationService(ObjectProvider<Clock> clockProvider) {
        this(clockProvider.getIfAvailable(Clock::systemUTC));
    }

    public SandboxPromotionVerificationService(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public void registerActiveRelease(String tenantId, String offerCode, String activeReleaseId) {
        requireNonBlank(tenantId, "tenantId");
        requireNonBlank(offerCode, "offerCode");
        requireNonBlank(activeReleaseId, "activeReleaseId");
        activeReleases.put(new OfferKey(tenantId.trim(), offerCode.trim()), activeReleaseId.trim());
    }

    public Optional<String> activeRelease(String tenantId, String offerCode) {
        if (isBlank(tenantId) || isBlank(offerCode)) {
            return Optional.empty();
        }
        return Optional.ofNullable(activeReleases.get(new OfferKey(tenantId.trim(), offerCode.trim())));
    }

    public SandboxPromotionVerificationResult verifyCandidate(CandidatePackageRelease candidate) {
        if (candidate == null
                || isBlank(candidate.tenantId())
                || isBlank(candidate.offerCode())
                || isBlank(candidate.releaseId())) {
            throw new BusinessException("tenantId, offerCode, and releaseId are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, ERR_VALIDATION);
        }
        String proposer = requireHumanActor(candidate.proposedBy(), "proposedBy");
        String tenantId = candidate.tenantId().trim();
        String offerCode = candidate.offerCode().trim();
        String candidateReleaseId = candidate.releaseId().trim();
        OfferKey offerKey = new OfferKey(tenantId, offerCode);
        String activeBefore = activeReleases.get(offerKey);

        Set<String> knownPaths = candidate.knownComponentPaths() == null
                ? Set.of()
                : candidate.knownComponentPaths().stream()
                .filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        List<OptionGroupSpec> groups = candidate.optionGroups() == null ? List.of() : candidate.optionGroups();
        List<ComponentOptionRule> rules = candidate.rules() == null ? List.of() : candidate.rules();
        List<RepresentativeScenario> scenarios = candidate.scenarios() == null ? List.of() : candidate.scenarios();

        List<SandboxCheckFailure> failures = new ArrayList<>();

        // 1. Validate component references
        if (candidate.referencedComponentPaths() != null) {
            for (String path : candidate.referencedComponentPaths()) {
                if (isBlank(path) || !knownPaths.contains(path)) {
                    failures.add(new SandboxCheckFailure(
                            FAIL_UNRESOLVED_REFERENCE,
                            path,
                            List.of(),
                            null,
                            "Referenced component path '" + path + "' does not exist in candidate catalog"));
                }
            }
        }
        for (ComponentOptionRule rule : rules) {
            if (rule == null) {
                continue;
            }
            if (!isGlobalScope(rule.sourceComponentPath()) && !knownPaths.contains(rule.sourceComponentPath().trim())) {
                failures.add(new SandboxCheckFailure(
                        FAIL_UNRESOLVED_REFERENCE,
                        rule.sourceComponentPath(),
                        List.of(rule.ruleId()),
                        null,
                        "Rule " + rule.ruleId() + " references unknown source path '" + rule.sourceComponentPath() + "'"));
            }
            if (isBlank(rule.targetComponentPath()) || !knownPaths.contains(rule.targetComponentPath().trim())) {
                failures.add(new SandboxCheckFailure(
                        FAIL_UNRESOLVED_REFERENCE,
                        rule.targetComponentPath(),
                        List.of(rule.ruleId()),
                        null,
                        "Rule " + rule.ruleId() + " references unknown target path '" + rule.targetComponentPath() + "'"));
            }
        }

        // 2. Detect contradictory REQUIRES + EXCLUDES targeting the same component path
        Map<RuleScopeKey, List<String>> requiresByScope = new LinkedHashMap<>();
        Map<RuleScopeKey, List<String>> excludesByScope = new LinkedHashMap<>();
        Map<String, List<String>> scopedExcludesByTarget = new LinkedHashMap<>();
        for (ComponentOptionRule rule : rules) {
            if (rule == null || isBlank(rule.targetComponentPath())) {
                continue;
            }
            String source = isGlobalScope(rule.sourceComponentPath()) ? "*" : rule.sourceComponentPath().trim();
            String target = rule.targetComponentPath().trim();
            RuleScopeKey key = new RuleScopeKey(source, target);
            if (rule.kind() == RuleKind.REQUIRES) {
                requiresByScope.computeIfAbsent(key, k -> new ArrayList<>()).add(rule.ruleId());
            } else if (rule.kind() == RuleKind.EXCLUDES) {
                excludesByScope.computeIfAbsent(key, k -> new ArrayList<>()).add(rule.ruleId());
                if (!"*".equals(source)) {
                    scopedExcludesByTarget.computeIfAbsent(target, k -> new ArrayList<>()).add(rule.ruleId());
                }
            }
        }
        for (Map.Entry<RuleScopeKey, List<String>> reqEntry : requiresByScope.entrySet()) {
            RuleScopeKey scope = reqEntry.getKey();
            Set<String> matchingExcludes = new LinkedHashSet<>(excludesByScope.getOrDefault(scope, List.of()));
            if (!"*".equals(scope.sourcePath())) {
                matchingExcludes.addAll(excludesByScope.getOrDefault(new RuleScopeKey("*", scope.targetPath()), List.of()));
            } else {
                matchingExcludes.addAll(scopedExcludesByTarget.getOrDefault(scope.targetPath(), List.of()));
            }
            if (!matchingExcludes.isEmpty()) {
                Set<String> conflictIds = new LinkedHashSet<>(reqEntry.getValue());
                conflictIds.addAll(matchingExcludes);
                failures.add(new SandboxCheckFailure(
                        FAIL_CONTRADICTORY_REQUIRE_EXCLUDE,
                        scope.targetPath(),
                        List.copyOf(conflictIds),
                        null,
                        "Component '" + scope.targetPath() + "' is both required and excluded by rules " + conflictIds));
            }
        }

        // Exclusions active under the default configuration (global exclusions or exclusions triggered by another default)
        Set<String> allDefaultPaths = new LinkedHashSet<>();
        for (OptionGroupSpec group : groups) {
            if (group != null && group.defaultSelectedPaths() != null) {
                group.defaultSelectedPaths().stream()
                        .filter(Objects::nonNull)
                        .map(String::trim)
                        .filter(p -> !p.isEmpty())
                        .forEach(allDefaultPaths::add);
            }
        }
        Map<String, List<String>> defaultExclusions = new LinkedHashMap<>();
        for (ComponentOptionRule rule : rules) {
            if (rule == null || rule.kind() != RuleKind.EXCLUDES || isBlank(rule.targetComponentPath())) {
                continue;
            }
            boolean activeForDefaults = isGlobalScope(rule.sourceComponentPath())
                    || allDefaultPaths.contains(rule.sourceComponentPath().trim());
            if (activeForDefaults) {
                defaultExclusions.computeIfAbsent(rule.targetComponentPath().trim(), k -> new ArrayList<>())
                        .add(rule.ruleId());
            }
        }

        // 3. Validate option group defaults, bounds, price coverage, and fulfillment mappings
        for (OptionGroupSpec group : groups) {
            if (group == null) {
                continue;
            }
            List<String> available = group.availableOptionPaths() == null ? List.of() : group.availableOptionPaths();
            List<String> defaults = group.defaultSelectedPaths() == null ? List.of() : group.defaultSelectedPaths();

            for (String optionPath : available) {
                if (isBlank(optionPath) || !knownPaths.contains(optionPath)) {
                    failures.add(new SandboxCheckFailure(
                            FAIL_UNRESOLVED_REFERENCE,
                            optionPath,
                            List.of(group.groupId()),
                            null,
                            "Available option '" + optionPath + "' in group " + group.groupId()
                                    + " does not exist in candidate catalog"));
                }
            }

            Set<String> validDefaults = new LinkedHashSet<>();
            Set<String> blockingRules = new LinkedHashSet<>();
            blockingRules.add(group.groupId());

            for (String defPath : defaults) {
                if (isBlank(defPath) || !available.contains(defPath)) {
                    failures.add(new SandboxCheckFailure(
                            FAIL_UNRESOLVED_REFERENCE,
                            defPath,
                            List.of(group.groupId()),
                            null,
                            "Default option '" + defPath + "' is not an available option in group " + group.groupId()));
                    continue;
                }
                if (!knownPaths.contains(defPath)) {
                    continue;
                }
                List<String> exclRules = defaultExclusions.getOrDefault(defPath, List.of());
                if (!exclRules.isEmpty()) {
                    blockingRules.addAll(exclRules);
                    continue;
                }
                validDefaults.add(defPath);
            }

            if (validDefaults.size() < group.minCardinality()) {
                failures.add(new SandboxCheckFailure(
                        FAIL_UNSATISFIABLE_DEFAULT_MIN,
                        group.componentPath(),
                        List.copyOf(blockingRules),
                        null,
                        "Option group '" + group.componentPath() + "' defaults satisfy only "
                                + validDefaults.size() + " option(s) but require minimum cardinality " + group.minCardinality()));
            }
            if (group.maxCardinality() > 0 && validDefaults.size() > group.maxCardinality()) {
                failures.add(new SandboxCheckFailure(
                        FAIL_DEFAULT_EXCEEDS_MAX,
                        group.componentPath(),
                        List.of(group.groupId()),
                        null,
                        "Option group '" + group.componentPath() + "' defaults exceed maximum cardinality " + group.maxCardinality()));
            }
            if (!group.priceCovered()) {
                failures.add(new SandboxCheckFailure(
                        FAIL_MISSING_PRICE_COVERAGE,
                        group.componentPath(),
                        List.of(group.groupId()),
                        null,
                        "Option group '" + group.componentPath() + "' lacks active price coverage"));
            }
            if (!group.fulfillmentMapped()) {
                failures.add(new SandboxCheckFailure(
                        FAIL_MISSING_FULFILLMENT_MAPPING,
                        group.componentPath(),
                        List.of(group.groupId()),
                        null,
                        "Option group '" + group.componentPath() + "' lacks fulfillment mapping"));
            }
        }

        // 4. Evaluate representative scenarios per affected offer
        List<ScenarioVerificationSummary> scenarioSummaries = new ArrayList<>();
        if (scenarios.isEmpty()) {
            failures.add(new SandboxCheckFailure(
                    FAIL_NO_REPRESENTATIVE_SCENARIO,
                    offerCode,
                    List.of(),
                    null,
                    "At least one representative scenario is required for offer " + offerCode));
        } else {
            for (RepresentativeScenario scenario : scenarios) {
                if (scenario == null) {
                    continue;
                }
                ScenarioVerificationSummary summary = evaluateScenario(offerCode, scenario, knownPaths, groups, rules);
                scenarioSummaries.add(summary);
                failures.addAll(summary.failures());
            }
            if (scenarioSummaries.isEmpty()) {
                failures.add(new SandboxCheckFailure(
                        FAIL_NO_REPRESENTATIVE_SCENARIO,
                        offerCode,
                        List.of(),
                        null,
                        "At least one representative scenario is required for offer " + offerCode));
            }
        }

        boolean promotionAllowed = failures.isEmpty()
                && !scenarioSummaries.isEmpty()
                && scenarioSummaries.stream().allMatch(ScenarioVerificationSummary::validConfigurationProduced);

        String activeAfter = activeReleases.get(offerKey);
        UUID verificationId = UUID.randomUUID();
        Instant now = clock.instant();

        SandboxPromotionVerificationResult result = new SandboxPromotionVerificationResult(
                verificationId,
                tenantId,
                offerCode,
                candidateReleaseId,
                activeBefore,
                activeAfter,
                promotionAllowed,
                Objects.equals(activeBefore, activeAfter),
                List.copyOf(failures),
                List.copyOf(scenarioSummaries),
                now);

        verifications.put(new VerificationKey(tenantId, verificationId), new StoredVerification(result, proposer));
        return result;
    }

    public PromotionDecisionRecord approveAndPromote(PromotionApprovalRequest request) {
        if (request == null
                || isBlank(request.tenantId())
                || isBlank(request.offerCode())
                || isBlank(request.candidateReleaseId())
                || request.verificationId() == null) {
            throw new BusinessException("tenantId, offerCode, candidateReleaseId, and verificationId are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, ERR_VALIDATION);
        }
        String approverId = requireHumanActor(request.approverId(), "approverId");
        String tenantId = request.tenantId().trim();
        String offerCode = request.offerCode().trim();
        String candidateReleaseId = request.candidateReleaseId().trim();

        StoredVerification stored = verifications.get(new VerificationKey(tenantId, request.verificationId()));
        if (stored == null
                || !stored.result().offerCode().equals(offerCode)
                || !stored.result().candidateReleaseId().equals(candidateReleaseId)) {
            throw new ResourceNotFoundException("SandboxPromotionVerification", request.verificationId().toString());
        }

        // Independent reviewer separation (proposer != approver)
        if (stored.proposedBy().equalsIgnoreCase(approverId)) {
            throw new BusinessException(
                    "Proposer '" + approverId + "' cannot self-approve promotion of release " + candidateReleaseId,
                    HttpStatus.FORBIDDEN,
                    ERR_SELF_APPROVAL_FORBIDDEN);
        }

        // Approver must hold DealDesk, SalesVP, or CFO role authority
        Set<String> authorities = request.approverAuthorities() == null ? Set.of() : request.approverAuthorities();
        if (authorities.stream().filter(Objects::nonNull).noneMatch(APPROVER_AUTHORITIES::contains)) {
            throw new BusinessException(
                    "Promotion approval requires DealDesk, SalesVP, or CFO authority",
                    HttpStatus.FORBIDDEN,
                    ERR_APPROVER_ROLE_REQUIRED);
        }

        // Gate MUST have passed
        if (!stored.result().promotionAllowed()) {
            throw new BusinessException(
                    "Candidate release " + candidateReleaseId + " failed sandbox verification and cannot be promoted",
                    HttpStatus.CONFLICT,
                    ERR_PROMOTION_BLOCKED);
        }

        OfferKey offerKey = new OfferKey(tenantId, offerCode);
        String previousActive = activeReleases.put(offerKey, candidateReleaseId);
        return new PromotionDecisionRecord(
                UUID.randomUUID(),
                tenantId,
                offerCode,
                candidateReleaseId,
                previousActive,
                stored.proposedBy(),
                approverId,
                clock.instant());
    }

    private ScenarioVerificationSummary evaluateScenario(
            String candidateOfferCode,
            RepresentativeScenario scenario,
            Set<String> knownPaths,
            List<OptionGroupSpec> groups,
            List<ComponentOptionRule> rules) {
        List<SandboxCheckFailure> scenarioFailures = new ArrayList<>();

        if (!isBlank(scenario.offerCode()) && !candidateOfferCode.equals(scenario.offerCode().trim())) {
            scenarioFailures.add(new SandboxCheckFailure(
                    FAIL_SCENARIO_UNSATISFIABLE,
                    scenario.offerCode(),
                    List.of(),
                    scenario.scenarioId(),
                    "Scenario '" + scenario.scenarioId() + "' targets offer '" + scenario.offerCode()
                            + "' instead of candidate offer '" + candidateOfferCode + "'"));
        }

        Set<String> explicitSelections = new LinkedHashSet<>();
        if (scenario.selectedPaths() != null) {
            for (String selected : scenario.selectedPaths()) {
                if (isBlank(selected) || !knownPaths.contains(selected)) {
                    scenarioFailures.add(new SandboxCheckFailure(
                            FAIL_UNRESOLVED_REFERENCE,
                            selected,
                            List.of(),
                            scenario.scenarioId(),
                            "Scenario '" + scenario.scenarioId() + "' references unknown component path '" + selected + "'"));
                } else {
                    explicitSelections.add(selected);
                }
            }
        }

        Set<String> resolved = new LinkedHashSet<>(explicitSelections);
        for (OptionGroupSpec group : groups) {
            if (group == null) {
                continue;
            }
            List<String> available = group.availableOptionPaths() == null ? List.of() : group.availableOptionPaths();
            boolean hasExplicitChoice = available.stream().anyMatch(explicitSelections::contains);
            if (!hasExplicitChoice && group.defaultSelectedPaths() != null) {
                group.defaultSelectedPaths().stream()
                        .filter(Objects::nonNull)
                        .forEach(resolved::add);
            }
        }

        Map<String, List<String>> requiredReasons = new LinkedHashMap<>();
        Map<String, List<String>> excludedReasons = new LinkedHashMap<>();

        boolean expanded = true;
        int guard = 0;
        int maxIterations = Math.max(16, rules.size() + 1);
        while (expanded && guard++ < maxIterations) {
            expanded = false;
            for (ComponentOptionRule rule : rules) {
                if (rule == null || isBlank(rule.targetComponentPath())) {
                    continue;
                }
                boolean applies = isGlobalScope(rule.sourceComponentPath())
                        || resolved.contains(rule.sourceComponentPath().trim());
                if (!applies) {
                    continue;
                }
                String target = rule.targetComponentPath().trim();
                if (rule.kind() == RuleKind.REQUIRES) {
                    requiredReasons.computeIfAbsent(target, k -> new ArrayList<>());
                    if (!requiredReasons.get(target).contains(rule.ruleId())) {
                        requiredReasons.get(target).add(rule.ruleId());
                    }
                    if (resolved.add(target)) {
                        expanded = true;
                    }
                } else if (rule.kind() == RuleKind.EXCLUDES) {
                    excludedReasons.computeIfAbsent(target, k -> new ArrayList<>());
                    if (!excludedReasons.get(target).contains(rule.ruleId())) {
                        excludedReasons.get(target).add(rule.ruleId());
                    }
                }
            }
        }

        for (String path : resolved) {
            List<String> excl = excludedReasons.getOrDefault(path, List.of());
            if (!excl.isEmpty()) {
                List<String> req = requiredReasons.getOrDefault(path, List.of());
                Set<String> conflictIds = new LinkedHashSet<>(req);
                conflictIds.addAll(excl);
                scenarioFailures.add(new SandboxCheckFailure(
                        FAIL_CONTRADICTORY_REQUIRE_EXCLUDE,
                        path,
                        List.copyOf(conflictIds),
                        scenario.scenarioId(),
                        "Scenario '" + scenario.scenarioId() + "' selects/requires '" + path + "' which is excluded by " + conflictIds));
            }
        }

        for (OptionGroupSpec group : groups) {
            if (group == null) {
                continue;
            }
            List<String> available = group.availableOptionPaths() == null ? List.of() : group.availableOptionPaths();
            long selectedInGroup = available.stream()
                    .filter(resolved::contains)
                    .filter(p -> !excludedReasons.containsKey(p))
                    .count();
            if (selectedInGroup < group.minCardinality()) {
                Set<String> blockingRules = new LinkedHashSet<>();
                blockingRules.add(group.groupId());
                for (String opt : available) {
                    if (resolved.contains(opt) && excludedReasons.containsKey(opt)) {
                        blockingRules.addAll(excludedReasons.get(opt));
                    }
                }
                scenarioFailures.add(new SandboxCheckFailure(
                        FAIL_SCENARIO_UNSATISFIABLE,
                        group.componentPath(),
                        List.copyOf(blockingRules),
                        scenario.scenarioId(),
                        "Scenario '" + scenario.scenarioId() + "' satisfies only " + selectedInGroup
                                + " option(s) for '" + group.componentPath() + "' (min " + group.minCardinality() + ")"));
            }
            if (group.maxCardinality() > 0 && selectedInGroup > group.maxCardinality()) {
                scenarioFailures.add(new SandboxCheckFailure(
                        FAIL_SCENARIO_UNSATISFIABLE,
                        group.componentPath(),
                        List.of(group.groupId()),
                        scenario.scenarioId(),
                        "Scenario '" + scenario.scenarioId() + "' exceeds max cardinality " + group.maxCardinality()
                                + " for '" + group.componentPath() + "'"));
            }
        }

        return new ScenarioVerificationSummary(
                scenario.scenarioId(),
                scenario.offerCode(),
                scenarioFailures.isEmpty(),
                List.copyOf(resolved),
                List.copyOf(scenarioFailures));
    }

    private static boolean isGlobalScope(String sourcePath) {
        return isBlank(sourcePath) || "*".equals(sourcePath.trim());
    }

    private static String requireHumanActor(String actor, String fieldName) {
        if (isBlank(actor) || FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(actor.trim())) {
            throw new BusinessException(
                    "Verified human actor is required for " + fieldName,
                    HttpStatus.FORBIDDEN,
                    ERR_ACTOR_REQUIRED);
        }
        return actor.trim();
    }

    private static void requireNonBlank(String value, String fieldName) {
        if (isBlank(value)) {
            throw new BusinessException(fieldName + " is required", HttpStatus.UNPROCESSABLE_CONTENT, ERR_VALIDATION);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record OfferKey(String tenantId, String offerCode) {
    }

    private record VerificationKey(String tenantId, UUID verificationId) {
    }

    private record RuleScopeKey(String sourcePath, String targetPath) {
    }

    private record StoredVerification(SandboxPromotionVerificationResult result, String proposedBy) {
    }
}
