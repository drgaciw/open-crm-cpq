package com.opencrm.pricing.releasecheck;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.releasecheck.ReleaseReport.*;
import com.opencrm.pricing.releasecheck.ReleaseSimulation.ComparisonVersion;
import com.opencrm.pricing.releasecheck.ReleaseSimulation.Evidence;
import com.opencrm.security.web.EntraRoleAuthorities;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.stream.Stream;

import static com.opencrm.pricing.releasecheck.ReleasePricing.*;

/** Offline release checks. Only serialized evidence and the independent verdict cross runs. */
@Service
@RequiredArgsConstructor
class ReleaseCheckService {
    private final ReleaseCheckProperties properties;
    private final PricingExecutionService bulk;
    private final ObjectMapper json;
    private final ReleaseRunStore store;

    private record Run(UUID id, String author, ReleasePlan plan, Evidence evidence, String digest,
                       ComparisonVersion version, boolean current, String reviewer, String reason) {
        boolean blocked() {
            return !current || !evidence.failed().isEmpty() || evidence.currencies().isEmpty()
                    || rows().anyMatch(row -> !row.candidate().permitted());
        }

        Stream<Row> rows() {
            return evidence.currencies().values().stream().flatMap(collection -> collection.stream());
        }

        boolean hold() {
            return blocked() || (reviewer == null && rows().anyMatch(item -> item.needsReview()));
        }
    }

    ReleaseReport run(Authentication caller, ReleasePlan plan) {
        String author = authorize(caller, "Admin");
        if (plan == null || !named(plan.book())) {
            throw invalidRelease("INVALID_RELEASE");
        }
        if (plan.promotionsEnabled()) {
            throw new BusinessException("Promotions are disabled for offline release checks",
                    HttpStatus.BAD_REQUEST, "PROMOTIONS_DISABLED");
        }
        UUID id = UUID.randomUUID();
        String planJson = json.writeValueAsString(plan);
        // Commit invalidation before bulk simulation: a failed or slower run must not restore an old pass.
        store.begin(properties.tenantId(), id, plan.book(), author, planJson);
        var snapshot = json.readValue(planJson, ReleasePlan.class);
        var evidence = new ReleaseSimulation(properties.tenantId(), ComparisonVersion.V2)
                .simulate(snapshot, bulk, null);
        var run = new Run(id, author, snapshot, evidence,
                digest(ComparisonVersion.V2, snapshot, evidence), ComparisonVersion.V2, true, null, null);
        require(store.complete(properties.tenantId(), id, json.writeValueAsString(evidence), run.digest(), run.hold()),
                "RELEASE_SUPERSEDED");
        return report(run, caller);
    }

    ReleaseReport review(Authentication caller, UUID id, Review review) {
        String subject = authorize(caller, "CFO", "Admin");
        Run run = recorded(id);
        require(!subject.equals(run.author()), "INDEPENDENT_REVIEW_REQUIRED");
        if (review == null || !named(review.reason()) || review.reason().length() > 500
                || !run.digest().equals(review.digest())) {
            throw invalidRelease("INVALID_REVIEW");
        }
        require(run.hold() && !run.blocked() && run.reviewer() == null, "NOT_REVIEWABLE");
        require(store.review(properties.tenantId(), id, run.digest(), subject, review.reason().trim()),
                "NOT_REVIEWABLE");
        return report(recorded(id), caller);
    }

    ReleaseReport read(Authentication caller, UUID id) {
        authorizeReader(caller);
        return report(recorded(id), caller);
    }

    ReleaseReport replay(Authentication caller, UUID id) {
        authorizeReader(caller);
        Run run = recorded(id);
        var evidence = new ReleaseSimulation(properties.tenantId(), run.version())
                .simulate(run.plan(), null, run.evidence().observations());
        require(run.digest().equals(digest(run.version(), run.plan(), evidence)), "INCOMPLETE_EVIDENCE");
        return report(run, caller);
    }

    /** Recorded selection only. No free-form provider amounts, recommendations or state changes. */
    Optional<Draft> draft(Authentication caller, UUID id, Fixture fixture) {
        authorizeReader(caller);
        var run = recorded(id);
        if (!properties.recordedAdviceEnabled() || fixture == null || fixture.outcome() != Outcome.SELECTED
                || !id.equals(fixture.runId()) || run.hold() || !run.digest().equals(fixture.digest())
                || !run.plan().candidateVersion().equals(fixture.version())) return Optional.empty();
        return run.rows().filter(row -> "REQUEST".equals(row.kind()) && row.caseId().equals(fixture.caseId())
                        && row.candidate().permitted() && row.candidate().approvals().isEmpty())
                .findFirst().map(row -> new Draft(id, row.caseId(), "DRAFT", visible(row.candidate(), finance(caller))));
    }

    private Run recorded(UUID id) {
        var entry = store.find(properties.tenantId(), id).filter(e -> e.evidenceJson() != null)
                .orElseThrow(() -> new BusinessException("Release evidence unavailable", HttpStatus.NOT_FOUND,
                        "INCOMPLETE_EVIDENCE"));
        var plan = json.readValue(entry.planJson(), ReleasePlan.class);
        var evidence = json.readValue(entry.evidenceJson(), Evidence.class);
        ComparisonVersion version = verifyDigestVersion(plan, evidence, entry.digest());
        var run = new Run(id, entry.author(), plan, evidence, entry.digest(), version, entry.current(),
                entry.reviewer(), entry.reason());
        require(run.hold() == entry.hold(), "INCOMPLETE_EVIDENCE");
        return run;
    }

    private ComparisonVersion verifyDigestVersion(ReleasePlan plan, Evidence evidence, String expectedDigest) {
        if (expectedDigest == null) {
            throw invalidRelease("INCOMPLETE_EVIDENCE");
        }
        if (digest(ComparisonVersion.V2, plan, evidence).equals(expectedDigest)) {
            return ComparisonVersion.V2;
        }
        if (digest(ComparisonVersion.V1, plan, evidence).equals(expectedDigest)) {
            return ComparisonVersion.V1;
        }
        throw invalidRelease("INCOMPLETE_EVIDENCE");
    }

    private String digest(ComparisonVersion version, ReleasePlan plan, Evidence evidence) {
        try {
            var bytes = json.writeValueAsBytes(List.of(version.digestTag(), properties.tenantId(), plan, evidence));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private ReleaseReport report(Run run, Authentication caller) {
        boolean detailed = finance(caller);
        var groups = new TreeMap<String, List<Row>>();
        run.evidence().currencies().forEach((currency, rows) -> groups.put(currency, rows.stream()
                .map(r -> new Row(r.caseId(), r.lineId(), r.period(), r.population(), r.kind(), r.date(), r.quantity(),
                        visible(r.baseline(), detailed), visible(r.candidate(), detailed), r.change(),
                        r.approvalsChanged(), r.drop())).toList()));
        return new ReleaseReport(run.id(), run.plan().book(), run.plan().baselineVersion(), run.plan().candidateVersion(),
                run.digest(), Collections.unmodifiableMap(groups), run.evidence().failed(), run.evidence().skipped(),
                run.hold(), run.reviewer(), run.reason());
    }

    private static Price visible(Price p, boolean detailed) {
        if (detailed) return p;
        return new Price(p.unit(), p.net(), p.tier(), p.rounding(), p.source(), p.applied(), p.rejected(),
                p.approvals(), p.erosionPct(), p.discretionaryPct(), p.permitted(), null);
    }

    private static boolean finance(Authentication caller) {
        return hasRole(caller, "Admin") || hasRole(caller, "CFO");
    }

    private static boolean hasRole(Authentication caller, String role) {
        return caller.getAuthorities().stream().anyMatch(a -> EntraRoleAuthorities.authorityFor(role).equals(a.getAuthority()));
    }

    private void authorizeReader(Authentication caller) {
        authorize(caller, "Admin", "CFO", "SalesVP", "DealDesk", "CPQ.User");
    }

    private String authorize(Authentication caller, String... roles) {
        if (!properties.enabled() || !named(properties.tenantId()) || !(caller instanceof JwtAuthenticationToken jwt)
                || !jwt.isAuthenticated() || !properties.tenantId().equals(jwt.getToken().getClaimAsString("tid"))
                || !named(jwt.getToken().getSubject()) || Arrays.stream(roles).noneMatch(role -> hasRole(jwt, role))) {
            throw new BusinessException("Release check unavailable", HttpStatus.FORBIDDEN, "RELEASE_CHECK_DENIED");
        }
        return jwt.getToken().getSubject();
    }
}
