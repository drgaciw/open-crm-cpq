package com.opencrm.pricing.managed;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.Instant;
import java.time.Duration;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Lifecycle for tenant-scoped pricing policy revisions. Revisions are immutable; rollback is a new draft cloned from
 * an older definition. Publish is allowed only when the line-rule stage and the tenant allowlist are both on.
 */
@Service
public class PolicyRegistry {

    private static final Duration COMPARISON_LIFETIME = Duration.ofMinutes(30);
    public static final String COMPARISON_REQUIRED = "COMPARISON_REQUIRED";
    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";
    public static final String ROLE_FORBIDDEN = "ROLE_FORBIDDEN";
    public static final String DISTINCT_HUMAN_REQUIRED = "DISTINCT_HUMAN_REQUIRED";
    public static final String AUTHOR_MISMATCH = "AUTHOR_MISMATCH";
    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String DIGEST_REQUIRED = "DIGEST_REQUIRED";
    public static final String DIGEST_MISMATCH = "DIGEST_MISMATCH";
    public static final String INVALID_STATE = "INVALID_STATE";
    public static final String AMBIGUOUS_POLICY = "AMBIGUOUS_POLICY";
    public static final String SCOPE_OVERLAP = "SCOPE_OVERLAP";
    public static final String MANAGED_POLICY_DISABLED = "MANAGED_POLICY_DISABLED";
    public static final String POLICY_INVALID = "POLICY_INVALID";
    public static final String CONCURRENT_REVISION = "CONCURRENT_REVISION";
    public static final String IDENTITY_NOT_ACCEPTED = "IDENTITY_NOT_ACCEPTED";
    public static final String MALFORMED_REQUEST = "MALFORMED_REQUEST";

    private final PolicyCompiler compiler;
    private final ManagedPolicyStore store;
    private final ManagedPolicyAuth auth;
    private final ManagedPolicyProperties properties;

    public PolicyRegistry(PolicyCompiler compiler, ManagedPolicyStore store, ManagedPolicyAuth auth,
                          ManagedPolicyProperties properties) {
        this.compiler = compiler;
        this.store = store;
        this.auth = auth;
        this.properties = properties;
    }

    public PolicyRevision createDraft(PolicyDefinition definition) {
        ManagedPolicyAuth.Actor actor = auth.requireDealDesk();
        validate(definition);
        String digest = seal(definition);
        ManagedPolicyRow row = store.createDraft(actor.tenantId(), actor.id(), definition.key().trim(), definition, digest);
        return present(actor, row);
    }

    public List<PolicyRevision> history() {
        ManagedPolicyAuth.Actor actor = auth.requirePreview();
        return store.history(actor.tenantId()).stream().map(row -> present(actor, row)).toList();
    }

    /** A preview by a reviewer never replaces the author's comparison. No lock spans a simulation. */
    public String beginComparison(long id, String digest) {
        ManagedPolicyAuth.Actor actor = auth.requirePreview();
        ManagedPolicyRow peek = require(actor.tenantId(), id);
        requireDigest(peek, digest);
        if (!"DRAFT".equals(peek.status()) || !actor.dealDesk() || !actor.id().equalsIgnoreCase(peek.author())) {
            return null;
        }
        return store.locked(actor.tenantId(), peek.policyKey(), () -> {
            ManagedPolicyRow row = require(actor.tenantId(), id);
            if (!"DRAFT".equals(row.status())) throw invalidState();
            String token = UUID.randomUUID().toString();
            store.saveComparison(row, new ManagedPolicyStore.Comparison(token, baseline(row), null));
            return token;
        });
    }

    /** Only called by the comparison service after every context succeeded. */
    public void recordComparison(long id, String digest, String token) {
        if (token == null) return;
        ManagedPolicyAuth.Actor actor = auth.requireDealDesk();
        ManagedPolicyRow peek = require(actor.tenantId(), id);
        store.locked(actor.tenantId(), peek.policyKey(), () -> {
            ManagedPolicyRow row = require(actor.tenantId(), id);
            requireDigest(row, digest);
            auth.requireAuthor(actor, row.author());
            if (!"DRAFT".equals(row.status())) throw invalidState();
            var pending = store.comparison(row)
                    .filter(c -> token.equals(c.token()) && c.completedAt() == null && baseline(row).equals(c.baseline()))
                    .orElseThrow(PolicyRegistry::comparisonRequired);
            store.saveComparison(row, new ManagedPolicyStore.Comparison(token, pending.baseline(), Instant.now()));
            return null;
        });
    }

    private String baseline(ManagedPolicyRow row) {
        // Revision IDs are immutable. Include configuration and every potentially competing release.
        return properties.lineStageEnabled() + ":" + properties.live(row.tenantId()) + ":" +
                store.published(row.tenantId()).stream()
                        .filter(r -> ManagedPolicyScope.overlaps(start(row), end(row), start(r), end(r)))
                        .filter(r -> !ManagedPolicyScope.disjoint(region(r), segment(r), deal(r),
                                region(row), segment(row), deal(row)))
                        .map(ManagedPolicyRow::id).sorted().map(String::valueOf).collect(Collectors.joining(","));
    }

    private void requireComparison(ManagedPolicyRow row, boolean submitting) {
        store.comparison(row)
                .filter(c -> c.completedAt() != null && (!submitting
                        || c.completedAt().isAfter(Instant.now().minus(COMPARISON_LIFETIME))))
                .filter(c -> c.baseline().equals(baseline(row)))
                .orElseThrow(PolicyRegistry::comparisonRequired);
    }

    private static BusinessException comparisonRequired() {
        return new BusinessException("Compare this draft again against the current baseline before submitting. "
                + "For an outdated approval, save a new draft first.", HttpStatus.CONFLICT, COMPARISON_REQUIRED);
    }

    public PolicyRevision submit(long id, String digest) {
        ManagedPolicyAuth.Actor actor = auth.requireHuman();
        ManagedPolicyRow peek = require(actor.tenantId(), id);
        return store.locked(actor.tenantId(), peek.policyKey(), () -> submitLocked(actor, id, digest));
    }

    private PolicyRevision submitLocked(ManagedPolicyAuth.Actor actor, long id, String digest) {
        ManagedPolicyRow row = require(actor.tenantId(), id);
        requireDigest(row, digest);
        if (!"DRAFT".equals(row.status())) {
            throw invalidState();
        }
        auth.requireAuthor(actor, row.author());
        requireComparison(row, true);
        return present(actor, store.transition(actor.tenantId(), id, "DRAFT", "SUBMITTED", digest, null)
                .orElseThrow(this::concurrent));
    }

    public PolicyRevision approve(long id, String digest) {
        ManagedPolicyAuth.Actor actor = auth.requireHuman();
        ManagedPolicyRow row = require(actor.tenantId(), id);
        requireDigest(row, digest);
        if (!"SUBMITTED".equals(row.status())) {
            throw invalidState();
        }
        auth.requireApprover(actor, row.author());
        return present(actor, store.transition(actor.tenantId(), id, "SUBMITTED", "APPROVED", digest, actor.id())
                .orElseThrow(this::concurrent));
    }

    public PolicyRevision publish(long id, String digest) {
        ManagedPolicyAuth.Actor actor = auth.requireHuman();
        ManagedPolicyRow peek = require(actor.tenantId(), id);
        return store.locked(actor.tenantId(), peek.policyKey(), () -> publishLocked(actor, id, digest));
    }

    /** Preview one revision for an authorized manager. The digest must still match the compiler. */
    public PolicyRevision candidate(long id, String digest) {
        ManagedPolicyAuth.Actor actor = auth.requirePreview();
        ManagedPolicyRow row = require(actor.tenantId(), id);
        requireDigest(row, digest);
        return present(actor, row);
    }

    /**
     * The one published snapshot for this date and scope, or empty when this tenant is not live. More than one
     * equally specific match fails closed.
     */
    public Optional<PolicyRevision> resolve(LocalDate date, String region, String segment, String dealType) {
        Optional<String> tenant = auth.tenant();
        if (tenant.isEmpty() || !properties.live(tenant.get()) || date == null) {
            return Optional.empty();
        }
        String queryRegion = ManagedPolicyScope.normalize(region);
        String querySegment = ManagedPolicyScope.normalize(segment);
        String queryDeal = ManagedPolicyScope.normalize(dealType);
        List<ManagedPolicyRow> matches = new ArrayList<>();
        for (ManagedPolicyRow row : store.published(tenant.get())) {
            if (ManagedPolicyScope.contains(start(row), end(row), date)
                    && ManagedPolicyScope.matches(region(row), segment(row), deal(row),
                    queryRegion, querySegment, queryDeal)) {
                matches.add(row);
            }
        }
        if (matches.isEmpty()) {
            return Optional.empty();
        }
        int best = matches.stream()
                .mapToInt(row -> ManagedPolicyScope.specificity(region(row), segment(row), deal(row)))
                .max()
                .orElseThrow();
        List<ManagedPolicyRow> winners = matches.stream()
                .filter(row -> ManagedPolicyScope.specificity(region(row), segment(row), deal(row)) == best)
                .toList();
        if (winners.size() != 1) {
            throw ambiguous();
        }
        requireDigest(winners.get(0), winners.get(0).digest());
        return Optional.of(presentResolved(winners.get(0)));
    }

    /** Given the winner of the baseline lookup, will it still win after this candidate is released? */
    public boolean wouldBeShadowed(PolicyRevision candidate, PolicyRevision live) {
        if (live == null) return false;
        PolicyDefinition current = live.definition();
        PolicyDefinition proposed = candidate.definition();
        return ManagedPolicyScope.specificity(ManagedPolicyScope.normalize(current.region()),
                ManagedPolicyScope.normalize(current.segment()), ManagedPolicyScope.normalize(current.dealType()))
                > ManagedPolicyScope.specificity(ManagedPolicyScope.normalize(proposed.region()),
                ManagedPolicyScope.normalize(proposed.segment()), ManagedPolicyScope.normalize(proposed.dealType()));
    }

    /** True only when the line-rule stage is on and the token tenant is on the allowlist. */
    public boolean liveEnabled() {
        return auth.tenant().map(properties::live).orElse(false);
    }

    private PolicyRevision publishLocked(ManagedPolicyAuth.Actor actor, long id, String digest) {
        ManagedPolicyRow row = require(actor.tenantId(), id);
        requireDigest(row, digest);
        if (!"APPROVED".equals(row.status()) || row.approver() == null || row.approver().isBlank()) {
            throw invalidState();
        }
        auth.requirePublisher(actor, row.author(), row.approver());
        if (!properties.live(actor.tenantId())) {
            throw new BusinessException("Managed pricing is not enabled for this tenant",
                    HttpStatus.CONFLICT, MANAGED_POLICY_DISABLED);
        }
        requireComparison(row, false);
        requireCompilable(row.definition());
        for (ManagedPolicyRow previous : conflicts(row)) {
            store.transition(actor.tenantId(), previous.id(), "PUBLISHED", "SUPERSEDED", previous.digest(), null)
                    .orElseThrow(this::concurrent);
        }
        ManagedPolicyRow published = store.transition(actor.tenantId(), id, "APPROVED", "PUBLISHED", digest, null)
                .orElseThrow(this::concurrent);
        return present(actor, published);
    }

    private List<ManagedPolicyRow> conflicts(ManagedPolicyRow candidate) {
        List<ManagedPolicyRow> supersede = new ArrayList<>();
        for (ManagedPolicyRow other : store.published(candidate.tenantId())) {
            if (other.id() == candidate.id() || !ManagedPolicyScope.overlaps(start(candidate), end(candidate),
                    start(other), end(other))) {
                continue;
            }
            boolean sameScope = ManagedPolicyScope.same(region(candidate), segment(candidate), deal(candidate),
                    region(other), segment(other), deal(other));
            if (sameScope && candidate.policyKey().equals(other.policyKey())) {
                if (ManagedPolicyScope.covers(start(candidate), end(candidate), start(other), end(other))) {
                    supersede.add(other);
                } else {
                    throw overlap();
                }
                continue;
            }
            if (sameScope || ManagedPolicyScope.tie(region(candidate), segment(candidate), deal(candidate),
                    region(other), segment(other), deal(other))) {
                throw ambiguous();
            }
        }
        return supersede;
    }

    private PolicyRevision presentResolved(ManagedPolicyRow row) {
        return auth.human()
                .filter(actor -> actor.tenantId().equals(row.tenantId()))
                .map(actor -> present(actor, row))
                .orElseGet(() -> revision(row, List.of()));
    }

    private PolicyRevision present(ManagedPolicyAuth.Actor actor, ManagedPolicyRow row) {
        return revision(row, actions(actor, row));
    }

    private static PolicyRevision revision(ManagedPolicyRow row, List<String> actions) {
        return new PolicyRevision(row.id(), row.version(), row.status(), row.definition(), row.digest(),
                row.author(), row.approver(), actions);
    }

    private List<String> actions(ManagedPolicyAuth.Actor actor, ManagedPolicyRow row) {
        List<String> allowed = new ArrayList<>();
        if ("DRAFT".equals(row.status()) && actor.dealDesk() && actor.id().equalsIgnoreCase(row.author())) {
            allowed.add("submit");
        }
        if ("SUBMITTED".equals(row.status()) && actor.cfo() && !actor.id().equalsIgnoreCase(row.author())) {
            allowed.add("approve");
        }
        if ("APPROVED".equals(row.status()) && actor.admin() && row.approver() != null
                && !actor.id().equalsIgnoreCase(row.author())
                && !actor.id().equalsIgnoreCase(row.approver())
                && properties.live(actor.tenantId())) {
            allowed.add("publish");
        }
        if (!allowed.isEmpty() || ("PUBLISHED".equals(row.status())
                && (actor.dealDesk() || actor.cfo() || actor.admin()))) {
            allowed.add("compare");
        }
        return List.copyOf(allowed);
    }

    private void validate(PolicyDefinition definition) {
        if (definition == null || definition.key() == null || definition.key().isBlank()
                || definition.key().trim().length() > 200 || definition.effectiveDate() == null) {
            throw invalidPolicy("Policy definition is incomplete");
        }
        if (definition.expirationDate() != null && !definition.expirationDate().isAfter(definition.effectiveDate())) {
            throw invalidPolicy("Expiration must be after the effective date");
        }
    }

    private String seal(PolicyDefinition definition) {
        requireCompilable(definition);
        try {
            String digest = compiler.digest(definition);
            if (digest == null || digest.isBlank()) {
                throw invalidPolicy("Policy definition is not compilable");
            }
            return digest;
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw invalidPolicy(message(ex));
        }
    }

    private void requireCompilable(PolicyDefinition definition) {
        try {
            String drl = compiler.compile(definition);
            if (drl == null || drl.isBlank()) {
                throw invalidPolicy("Policy definition is not compilable");
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw invalidPolicy(message(ex));
        }
    }

    private void requireDigest(ManagedPolicyRow row, String digest) {
        if (digest == null || digest.isBlank()) {
            throw new BusinessException("Digest is required", HttpStatus.BAD_REQUEST, DIGEST_REQUIRED);
        }
        if (!digest.equals(row.digest())) {
            throw digestMismatch();
        }
        String current;
        try {
            current = compiler.digest(row.definition());
        } catch (RuntimeException ex) {
            throw digestMismatch();
        }
        if (!digest.equals(current)) {
            throw digestMismatch();
        }
    }

    private ManagedPolicyRow require(String tenantId, long id) {
        return store.find(tenantId, id).orElseThrow(() -> new BusinessException(
                "Managed policy revision not found", HttpStatus.NOT_FOUND, NOT_FOUND));
    }

    private static String region(ManagedPolicyRow row) {
        return ManagedPolicyScope.normalize(row.definition().region());
    }

    private static String segment(ManagedPolicyRow row) {
        return ManagedPolicyScope.normalize(row.definition().segment());
    }

    private static String deal(ManagedPolicyRow row) {
        return ManagedPolicyScope.normalize(row.definition().dealType());
    }

    private static LocalDate start(ManagedPolicyRow row) {
        return row.definition().effectiveDate();
    }

    private static LocalDate end(ManagedPolicyRow row) {
        return row.definition().expirationDate();
    }

    private static BusinessException invalidPolicy(String message) {
        return new BusinessException(message, HttpStatus.BAD_REQUEST, POLICY_INVALID);
    }

    private static BusinessException invalidState() {
        return new BusinessException("Revision cannot take that action", HttpStatus.CONFLICT, INVALID_STATE);
    }

    private static BusinessException digestMismatch() {
        return new BusinessException("Digest does not match this revision", HttpStatus.CONFLICT, DIGEST_MISMATCH);
    }

    private static BusinessException ambiguous() {
        return new BusinessException("Published scope and dates are ambiguous", HttpStatus.CONFLICT, AMBIGUOUS_POLICY);
    }

    private static BusinessException overlap() {
        return new BusinessException("Published date range overlaps another snapshot of the same scope",
                HttpStatus.CONFLICT, SCOPE_OVERLAP);
    }

    private BusinessException concurrent() {
        return new BusinessException("Revision was updated concurrently", HttpStatus.CONFLICT, CONCURRENT_REVISION);
    }

    private static String message(RuntimeException ex) {
        return ex.getMessage() == null || ex.getMessage().isBlank()
                ? "Policy definition is not compilable" : ex.getMessage();
    }
}
