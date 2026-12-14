package com.opencrm.ai.decision;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.opencrm.ai.decision.DecisionModels.CapabilityProfile;
import com.opencrm.ai.decision.DecisionModels.HardRule;
import com.opencrm.ai.decision.DecisionModels.RubricDefinition;
import com.opencrm.ai.decision.DecisionModels.RubricStatus;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;
import com.opencrm.ai.decision.DecisionModels.ValidationError;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * DRG-1069 (BC-18-06, N1.1..N1.5) versioned decision rubric &amp; signed package lifecycle service.
 * Enforces {@code DRAFT -> TESTED -> APPROVED -> ACTIVE -> RETIRED}, independent approval,
 * SHA-256 package digest invalidation on edit, tenant hard-rule preservation, and non-destructive rollback.
 */
@Service
public class DecisionRubricService {

    public static final String RUBRIC_VALIDATION_FAILED = "RUBRIC_VALIDATION_FAILED";
    public static final String SELF_APPROVAL_FORBIDDEN = "SELF_APPROVAL_FORBIDDEN";
    public static final String INVALID_LIFECYCLE_TRANSITION = "INVALID_LIFECYCLE_TRANSITION";
    public static final String SHARED_HARD_RULE_RELAXED = "SHARED_HARD_RULE_RELAXED";
    public static final String IMMUTABLE_VERSION = "IMMUTABLE_RUBRIC_VERSION";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";
    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";

    private static final String FORBIDDEN_GENERIC_ACTOR = "SYSTEM";

    private final DecisionRubricRepository repository;
    private final DecisionRubricValidator validator;
    private final Clock clock;
    private final ObjectMapper canonicalMapper;

    @Autowired
    public DecisionRubricService(DecisionRubricRepository repository, DecisionRubricValidator validator) {
        this(repository, validator, Clock.systemUTC());
    }

    DecisionRubricService(DecisionRubricRepository repository, DecisionRubricValidator validator, Clock clock) {
        this.repository = repository;
        this.validator = validator;
        this.clock = clock;
        this.canonicalMapper = new ObjectMapper().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    }

    @Transactional
    public RubricVersionRecord createDraft(
            String tenantId,
            String authorId,
            RubricDefinition definition,
            CapabilityProfile capabilityProfile,
            UUID parentVersionId) {
        String tenant = requireTenant(tenantId);
        String author = requireActor(authorId);

        List<ValidationError> errors = new java.util.ArrayList<>(validator.validate(definition, capabilityProfile));
        String parentHardRulesHash = null;
        if (parentVersionId != null) {
            RubricVersionRecord parent = repository.findById(tenant, parentVersionId)
                    .orElseThrow(() -> new ResourceNotFoundException("RubricVersion", parentVersionId.toString()));
            List<HardRule> parentRules = parent.definition().sharedHardRules();
            errors.addAll(validator.validateSharedHardRulesNotRelaxed(
                    parentRules, definition == null ? List.of() : definition.sharedHardRules()));
            parentHardRulesHash = hashHardRules(parentRules);
        }
        if (definition == null || !errors.isEmpty()) {
            boolean relaxed = errors.stream().anyMatch(e -> SHARED_HARD_RULE_RELAXED.equals(e.constraint()));
            throw new DecisionValidationException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    relaxed ? SHARED_HARD_RULE_RELAXED : RUBRIC_VALIDATION_FAILED,
                    "Rubric validation failed with " + errors.size() + " error(s)",
                    errors);
        }

        String rubricKey = definition.rubricKey().strip();
        int nextVersion = repository.nextVersionNumber(tenant, rubricKey);
        String digest = computePackageDigest(definition, capabilityProfile);
        Instant now = clock.instant();

        RubricVersionRecord draft = new RubricVersionRecord(
                UUID.randomUUID(),
                tenant,
                rubricKey,
                nextVersion,
                RubricStatus.DRAFT,
                author,
                null,
                digest,
                definition,
                capabilityProfile,
                parentHardRulesHash,
                now,
                null,
                null,
                null);
        repository.insertVersion(draft);
        return draft;
    }

    /**
     * N1.2: editing any weight/field on a DRAFT, TESTED, or APPROVED version invalidates prior approval,
     * computes a new SHA-256 package digest, and returns the version to DRAFT requiring re-test and a new
     * independent approval. ACTIVE and RETIRED versions are strictly immutable.
     */
    @Transactional
    public RubricVersionRecord amendUnactivatedVersion(
            String tenantId,
            UUID versionId,
            String editorId,
            RubricDefinition updatedDefinition,
            CapabilityProfile updatedCapabilityProfile) {
        String tenant = requireTenant(tenantId);
        requireActor(editorId);
        RubricVersionRecord existing = repository.findById(tenant, versionId)
                .orElseThrow(() -> new ResourceNotFoundException("RubricVersion", versionId.toString()));
        if (existing.status() == RubricStatus.ACTIVE || existing.status() == RubricStatus.RETIRED) {
            throw new BusinessException("ACTIVE and RETIRED rubric packages are immutable; create a new version",
                    HttpStatus.CONFLICT, IMMUTABLE_VERSION);
        }
        List<ValidationError> errors = new java.util.ArrayList<>(
                validator.validate(updatedDefinition, updatedCapabilityProfile));
        if (existing.parentSharedHardRulesHash() != null) {
            errors.addAll(validator.validateSharedHardRulesNotRelaxed(
                    existing.definition().sharedHardRules(),
                    updatedDefinition == null ? List.of() : updatedDefinition.sharedHardRules()));
        }
        if (!errors.isEmpty()) {
            throw new DecisionValidationException(HttpStatus.UNPROCESSABLE_CONTENT, RUBRIC_VALIDATION_FAILED,
                    "Updated rubric failed validation", errors);
        }
        String newDigest = computePackageDigest(updatedDefinition, updatedCapabilityProfile);
        RubricVersionRecord reset = new RubricVersionRecord(
                existing.id(),
                existing.tenantId(),
                existing.rubricKey(),
                existing.versionNumber(),
                RubricStatus.DRAFT,
                existing.authorId(),
                null,
                newDigest,
                updatedDefinition,
                updatedCapabilityProfile,
                existing.parentSharedHardRulesHash(),
                existing.createdAt(),
                null,
                null,
                null);
        repository.updateVersion(reset);
        return reset;
    }

    @Transactional
    public RubricVersionRecord markTested(String tenantId, UUID versionId) {
        String tenant = requireTenant(tenantId);
        RubricVersionRecord existing = repository.findById(tenant, versionId)
                .orElseThrow(() -> new ResourceNotFoundException("RubricVersion", versionId.toString()));
        if (existing.status() != RubricStatus.DRAFT) {
            throw new BusinessException("Only DRAFT rubric versions can be marked TESTED",
                    HttpStatus.CONFLICT, INVALID_LIFECYCLE_TRANSITION);
        }
        List<ValidationError> errors = validator.validate(existing.definition(), existing.capabilityProfile());
        if (!errors.isEmpty()) {
            throw new DecisionValidationException(HttpStatus.UNPROCESSABLE_CONTENT, RUBRIC_VALIDATION_FAILED,
                    "Rubric validation failed", errors);
        }
        RubricVersionRecord tested = new RubricVersionRecord(
                existing.id(), existing.tenantId(), existing.rubricKey(), existing.versionNumber(),
                RubricStatus.TESTED, existing.authorId(), null,
                computePackageDigest(existing.definition(), existing.capabilityProfile()),
                existing.definition(), existing.capabilityProfile(), existing.parentSharedHardRulesHash(),
                existing.createdAt(), null, null, null);
        repository.updateVersion(tested);
        return tested;
    }

    @Transactional
    public RubricVersionRecord approve(String tenantId, UUID versionId, String approverId) {
        String tenant = requireTenant(tenantId);
        String approver = requireActor(approverId);
        RubricVersionRecord existing = repository.findById(tenant, versionId)
                .orElseThrow(() -> new ResourceNotFoundException("RubricVersion", versionId.toString()));
        if (existing.status() != RubricStatus.TESTED) {
            throw new BusinessException("Only TESTED rubric versions can be approved",
                    HttpStatus.CONFLICT, INVALID_LIFECYCLE_TRANSITION);
        }
        if (approver.equalsIgnoreCase(existing.authorId())) {
            throw new BusinessException("Rubric author cannot self-approve their own version",
                    HttpStatus.FORBIDDEN, SELF_APPROVAL_FORBIDDEN);
        }
        String currentDigest = computePackageDigest(existing.definition(), existing.capabilityProfile());
        if (!currentDigest.equals(existing.packageDigestSha256())) {
            throw new BusinessException("Rubric package digest changed; re-test before approval",
                    HttpStatus.CONFLICT, INVALID_LIFECYCLE_TRANSITION);
        }
        Instant now = clock.instant();
        RubricVersionRecord approved = new RubricVersionRecord(
                existing.id(), existing.tenantId(), existing.rubricKey(), existing.versionNumber(),
                RubricStatus.APPROVED, existing.authorId(), approver, currentDigest,
                existing.definition(), existing.capabilityProfile(), existing.parentSharedHardRulesHash(),
                existing.createdAt(), now, null, null);
        repository.updateVersion(approved);
        return approved;
    }

    @Transactional
    public RubricVersionRecord activate(String tenantId, UUID versionId) {
        String tenant = requireTenant(tenantId);
        RubricVersionRecord target = repository.findById(tenant, versionId)
                .orElseThrow(() -> new ResourceNotFoundException("RubricVersion", versionId.toString()));
        if (target.status() != RubricStatus.APPROVED) {
            throw new BusinessException("Only APPROVED rubric versions can be activated",
                    HttpStatus.CONFLICT, INVALID_LIFECYCLE_TRANSITION);
        }
        if (target.approverId() == null || target.approverId().equalsIgnoreCase(target.authorId())) {
            throw new BusinessException("Independent approval is required before activation",
                    HttpStatus.FORBIDDEN, SELF_APPROVAL_FORBIDDEN);
        }
        Instant now = clock.instant();
        retireCurrentActive(tenant, target.rubricKey(), now);

        RubricVersionRecord active = new RubricVersionRecord(
                target.id(), target.tenantId(), target.rubricKey(), target.versionNumber(),
                RubricStatus.ACTIVE, target.authorId(), target.approverId(), target.packageDigestSha256(),
                target.definition(), target.capabilityProfile(), target.parentSharedHardRulesHash(),
                target.createdAt(), target.approvedAt(), now, null);
        repository.updateVersion(active);
        return active;
    }

    /**
     * N1.3: rolls back by activating a previously approved/retired tenant version for new decisions while
     * retiring the current active version and preserving all historical versions readable.
     */
    @Transactional
    public RubricVersionRecord rollback(String tenantId, String rubricKey, int targetVersionNumber) {
        String tenant = requireTenant(tenantId);
        String key = rubricKey == null ? "" : rubricKey.strip();
        RubricVersionRecord target = repository.findByKeyAndVersion(tenant, key, targetVersionNumber)
                .orElseThrow(() -> new ResourceNotFoundException("RubricVersion", key + "@v" + targetVersionNumber));
        if (target.status() != RubricStatus.RETIRED && target.status() != RubricStatus.APPROVED) {
            throw new BusinessException("Rollback target must be a previously APPROVED or RETIRED version",
                    HttpStatus.CONFLICT, INVALID_LIFECYCLE_TRANSITION);
        }
        if (target.approverId() == null || target.approverId().equalsIgnoreCase(target.authorId())) {
            throw new BusinessException("Rollback target lacks independent approval",
                    HttpStatus.FORBIDDEN, SELF_APPROVAL_FORBIDDEN);
        }
        Instant now = clock.instant();
        retireCurrentActive(tenant, key, now);

        RubricVersionRecord reactivated = new RubricVersionRecord(
                target.id(), target.tenantId(), target.rubricKey(), target.versionNumber(),
                RubricStatus.ACTIVE, target.authorId(), target.approverId(), target.packageDigestSha256(),
                target.definition(), target.capabilityProfile(), target.parentSharedHardRulesHash(),
                target.createdAt(), target.approvedAt(), now, null);
        repository.updateVersion(reactivated);
        return reactivated;
    }

    @Transactional(readOnly = true)
    public List<RubricVersionRecord> listVersions(String tenantId, String rubricKey) {
        return repository.listVersions(requireTenant(tenantId), rubricKey.strip());
    }

    @Transactional(readOnly = true)
    public RubricVersionRecord getVersion(String tenantId, UUID versionId) {
        return repository.findById(requireTenant(tenantId), versionId)
                .orElseThrow(() -> new ResourceNotFoundException("RubricVersion", versionId.toString()));
    }

    public String computePackageDigest(RubricDefinition definition, CapabilityProfile capabilityProfile) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("definition", definition);
        payload.put("capabilityProfile", capabilityProfile);
        return sha256Hex(toCanonicalJson(payload));
    }

    public String hashHardRules(List<HardRule> hardRules) {
        List<HardRule> sorted = hardRules == null ? List.of() : hardRules.stream()
                .sorted(Comparator.comparing((HardRule hardRule) -> hardRule.ruleId()))
                .toList();
        return sha256Hex(toCanonicalJson(sorted));
    }

    private void retireCurrentActive(String tenant, String rubricKey, Instant now) {
        Optional<RubricVersionRecord> current = repository.findActive(tenant, rubricKey);
        if (current.isPresent()) {
            RubricVersionRecord prev = current.get();
            RubricVersionRecord retired = new RubricVersionRecord(
                    prev.id(), prev.tenantId(), prev.rubricKey(), prev.versionNumber(),
                    RubricStatus.RETIRED, prev.authorId(), prev.approverId(), prev.packageDigestSha256(),
                    prev.definition(), prev.capabilityProfile(), prev.parentSharedHardRulesHash(),
                    prev.createdAt(), prev.approvedAt(), prev.activatedAt(), now);
            repository.updateVersion(retired);
        }
    }

    private String toCanonicalJson(Object obj) {
        try {
            return canonicalMapper.writeValueAsString(obj);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to canonicalize rubric package", ex);
        }
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("Verified tenant claim (tid) is required", HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
        return tenantId.strip();
    }

    private static String requireActor(String actorId) {
        if (actorId == null || actorId.isBlank() || FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(actorId.strip())) {
            throw new BusinessException("Verified principal actor is required", HttpStatus.FORBIDDEN, ACTOR_REQUIRED);
        }
        return actorId.strip();
    }
}
