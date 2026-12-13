package com.opencrm.quote.continuation;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.ContinuationRelationshipDecision;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.RelationshipDecisionType;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.RelationshipEdge;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.RelationshipType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * DRG-576 (Catalog A7.1) continuation product relationship &amp; lifecycle-eligibility service.
 *
 * <p>Persists {@code {sourceSku, targetSku, lifecycleIntent, relationshipVersion, decision, decidedAt}}
 * on each affected continuation/amendment/renewal line, distinguishes same-SKU renewal from cross-SKU
 * substitution (requiring a versioned {@code SUCCESSOR} edge — never authorizing renewal substitution
 * from an {@code UPGRADE} edge alone), and rechecks persisted decisions before application.</p>
 */
@Service
public class ContinuationRelationshipService {

    public static final String ENTITLEMENT_INVALID = "ENTITLEMENT_INVALID";
    public static final String UPGRADE_CANNOT_AUTHORIZE_RENEWAL_SUBSTITUTION = "UPGRADE_CANNOT_AUTHORIZE_RENEWAL_SUBSTITUTION";
    public static final String SUCCESSOR_RELATIONSHIP_REQUIRED = "SUCCESSOR_RELATIONSHIP_REQUIRED";
    public static final String RELATIONSHIP_DECISION_STALE = "RELATIONSHIP_DECISION_STALE";
    public static final String RELATIONSHIP_DECISION_REJECTED = "RELATIONSHIP_DECISION_REJECTED";
    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";

    private final ObjectProvider<ContinuationRelationshipRepository> repositoryProvider;
    private final Clock clock;
    private final Map<String, Map<Integer, ContinuationRelationshipDecision>> memDecisions = new ConcurrentHashMap<>();

    @Autowired
    public ContinuationRelationshipService(ObjectProvider<ContinuationRelationshipRepository> repositoryProvider) {
        this(repositoryProvider, Clock.systemUTC());
    }

    ContinuationRelationshipService(
            ObjectProvider<ContinuationRelationshipRepository> repositoryProvider,
            Clock clock) {
        this.repositoryProvider = repositoryProvider;
        this.clock = clock;
    }

    /**
     * Evaluates and persists the relationship decision for a single continuation line.
     */
    public ContinuationRelationshipDecision evaluateAndPersistLineDecision(
            String tenantId,
            String continuationId,
            int lineNumber,
            String sourceSku,
            String targetSku,
            String lifecycleIntent,
            boolean entitlementValid,
            List<RelationshipEdge> availableRelationships) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String contId = requireNonBlank(continuationId, "CONTINUATION_ID_REQUIRED", "continuationId is required");
        String src = requireNonBlank(sourceSku, "SOURCE_SKU_REQUIRED", "sourceSku is required");
        String tgt = requireNonBlank(targetSku, "TARGET_SKU_REQUIRED", "targetSku is required");
        String intent = requireNonBlank(lifecycleIntent, "LIFECYCLE_INTENT_REQUIRED", "lifecycleIntent is required")
                .toUpperCase(Locale.ROOT);
        Instant now = clock.instant();

        if (!entitlementValid) {
            ContinuationRelationshipDecision rejected = new ContinuationRelationshipDecision(
                    UUID.randomUUID(), tenant, contId, lineNumber, src, tgt, intent,
                    RelationshipType.NONE, null, RelationshipDecisionType.REJECTED, ENTITLEMENT_INVALID, now);
            saveDecision(rejected);
            throw new BusinessException("Line " + lineNumber + " lacks valid entitlement for continuation",
                    HttpStatus.UNPROCESSABLE_CONTENT, ENTITLEMENT_INVALID);
        }

        // A7.1: Same-SKU renewal path allowed under renewal policy — no SUCCESSOR relationship required
        if (src.equalsIgnoreCase(tgt)) {
            ContinuationRelationshipDecision allowed = new ContinuationRelationshipDecision(
                    UUID.randomUUID(), tenant, contId, lineNumber, src, tgt, intent,
                    RelationshipType.NONE, "SAME_SKU_POLICY", RelationshipDecisionType.ALLOWED_SAME_SKU,
                    "SAME_SKU_RENEWAL_ALLOWED", now);
            saveDecision(allowed);
            return allowed;
        }

        List<RelationshipEdge> edges = availableRelationships == null ? List.of() : availableRelationships;
        boolean isRenewalIntent = intent.equals("RENEW") || intent.equals("RENEWAL") || intent.equals("EXTENSION");

        Optional<RelationshipEdge> activeSuccessor = edges.stream()
                .filter(e -> e.active()
                        && e.relationshipType() == RelationshipType.SUCCESSOR
                        && src.equalsIgnoreCase(e.sourceSku())
                        && tgt.equalsIgnoreCase(e.targetSku())
                        && e.relationshipVersion() != null
                        && !e.relationshipVersion().isBlank())
                .findFirst();

        if (activeSuccessor.isPresent()) {
            RelationshipEdge edge = activeSuccessor.get();
            ContinuationRelationshipDecision allowed = new ContinuationRelationshipDecision(
                    UUID.randomUUID(), tenant, contId, lineNumber, src, tgt, intent,
                    RelationshipType.SUCCESSOR, edge.relationshipVersion().strip(),
                    RelationshipDecisionType.ALLOWED_SUCCESSOR, "SUCCESSOR_SUBSTITUTION_ALLOWED", now);
            saveDecision(allowed);
            return allowed;
        }

        // A7.1: Explicitly reject UPGRADE-only edge on a renewal substitution!
        Optional<RelationshipEdge> upgradeOnly = edges.stream()
                .filter(e -> e.active()
                        && e.relationshipType() == RelationshipType.UPGRADE
                        && src.equalsIgnoreCase(e.sourceSku())
                        && tgt.equalsIgnoreCase(e.targetSku()))
                .findFirst();

        if (isRenewalIntent && upgradeOnly.isPresent()) {
            RelationshipEdge upg = upgradeOnly.get();
            ContinuationRelationshipDecision rejected = new ContinuationRelationshipDecision(
                    UUID.randomUUID(), tenant, contId, lineNumber, src, tgt, intent,
                    RelationshipType.UPGRADE, upg.relationshipVersion(),
                    RelationshipDecisionType.REJECTED, UPGRADE_CANNOT_AUTHORIZE_RENEWAL_SUBSTITUTION, now);
            saveDecision(rejected);
            throw new BusinessException(
                    "UPGRADE relationship (" + src + " -> " + tgt
                            + ") cannot authorize a renewal substitution; an active versioned SUCCESSOR relationship is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, UPGRADE_CANNOT_AUTHORIZE_RENEWAL_SUBSTITUTION);
        }

        ContinuationRelationshipDecision rejected = new ContinuationRelationshipDecision(
                UUID.randomUUID(), tenant, contId, lineNumber, src, tgt, intent,
                RelationshipType.NONE, null, RelationshipDecisionType.REJECTED,
                SUCCESSOR_RELATIONSHIP_REQUIRED, now);
        saveDecision(rejected);
        throw new BusinessException(
                "No active versioned SUCCESSOR relationship authorizes substitution " + src + " -> " + tgt,
                HttpStatus.UNPROCESSABLE_CONTENT, SUCCESSOR_RELATIONSHIP_REQUIRED);
    }

    /**
     * A7.1: Rechecks EVERY persisted line relationship decision for a continuation before application.
     * Fails closed if any persisted decision is REJECTED or if an authorized SUCCESSOR edge was deactivated.
     */
    public List<ContinuationRelationshipDecision> recheckBeforeApplication(
            String tenantId,
            String continuationId,
            List<RelationshipEdge> currentActiveRelationships) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        List<ContinuationRelationshipDecision> persisted = listDecisions(tenant, continuationId);
        List<RelationshipEdge> current = currentActiveRelationships == null ? List.of() : currentActiveRelationships;

        for (ContinuationRelationshipDecision d : persisted) {
            if (d.decision() == RelationshipDecisionType.REJECTED) {
                throw new BusinessException(
                        "Continuation " + continuationId + " line " + d.lineNumber()
                                + " has rejected relationship decision (" + d.reasonCode() + ")",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        d.reasonCode() != null ? d.reasonCode() : RELATIONSHIP_DECISION_REJECTED);
            }
            if (d.decision() == RelationshipDecisionType.ALLOWED_SUCCESSOR) {
                boolean stillValid = current.stream().anyMatch(e -> e.active()
                        && e.relationshipType() == RelationshipType.SUCCESSOR
                        && d.sourceSku().equalsIgnoreCase(e.sourceSku())
                        && d.targetSku().equalsIgnoreCase(e.targetSku())
                        && d.relationshipVersion().equals(e.relationshipVersion()));
                if (!stillValid) {
                    throw new BusinessException(
                            "SUCCESSOR relationship " + d.sourceSku() + " -> " + d.targetSku()
                                    + " (version " + d.relationshipVersion() + ") is no longer active before application",
                            HttpStatus.CONFLICT, RELATIONSHIP_DECISION_STALE);
                }
            }
        }
        return persisted;
    }

    public List<ContinuationRelationshipDecision> listDecisions(String tenantId, String continuationId) {
        ContinuationRelationshipRepository repo = repo();
        if (repo != null) {
            return repo.findDecisions(tenantId, continuationId);
        }
        Map<Integer, ContinuationRelationshipDecision> byLine = memDecisions.get(key(tenantId, continuationId));
        if (byLine == null) {
            return List.of();
        }
        return byLine.values().stream()
                .sorted(Comparator.comparingInt(ContinuationRelationshipDecision::lineNumber))
                .toList();
    }

    private void saveDecision(ContinuationRelationshipDecision decision) {
        ContinuationRelationshipRepository repo = repo();
        if (repo != null) {
            repo.upsertDecision(decision);
        } else {
            memDecisions
                    .computeIfAbsent(key(decision.tenantId(), decision.continuationId()), k -> new ConcurrentHashMap<>())
                    .put(decision.lineNumber(), decision);
        }
    }

    private ContinuationRelationshipRepository repo() {
        return repositoryProvider == null ? null : repositoryProvider.getIfAvailable();
    }

    private static String key(String tenantId, String continuationId) {
        return tenantId + "|" + continuationId;
    }

    private static String requireNonBlank(String value, String code, String message) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(message, HttpStatus.FORBIDDEN, code);
        }
        return value.strip();
    }
}
