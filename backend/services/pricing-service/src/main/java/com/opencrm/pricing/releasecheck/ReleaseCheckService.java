package com.opencrm.pricing.releasecheck;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.releasecheck.ReleaseReport.*;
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

/** Bounded offline notebook. Eviction or restart loses evidence and cannot produce a pass. */
@Service
@RequiredArgsConstructor
class ReleaseCheckService {
    private final ReleaseCheckProperties properties;
    private final PricingExecutionService bulk;
    private final ObjectMapper json;
    private final Map<UUID, Run> runs = new LinkedHashMap<>();
    private static final int MAX_RUNS = 32;

    private record Run(UUID id, String author, ReleasePlan plan, Evidence evidence, String digest,
                       boolean current, String reviewer, String reason) {
        Run superseded() {
            return new Run(id, author, plan, evidence, digest, false, reviewer, reason);
        }

        boolean blocked() {
            return !current || !evidence.failed().isEmpty() || evidence.currencies().isEmpty()
                    || rows().anyMatch(row -> !row.candidate().permitted());
        }

        Stream<Row> rows() {
            return evidence.currencies().values().stream().flatMap(Collection::stream);
        }

        boolean hold() {
            return blocked() || (reviewer == null && rows().anyMatch(Row::needsReview));
        }
    }

    synchronized ReleaseReport run(Authentication caller, ReleasePlan plan) {
        String author = authorize(caller, "Admin");
        require(plan != null && named(plan.book()), "INVALID_RELEASE");
        // Invalidate the previous decision even if the new simulation cannot complete.
        runs.replaceAll((id, run) -> run.current() && plan.book().equals(run.plan().book()) ? run.superseded() : run);
        var snapshot = json.readValue(json.writeValueAsBytes(plan), ReleasePlan.class);
        var evidence = new ReleaseSimulation(properties.tenantId()).simulate(snapshot, bulk, null);
        var run = new Run(UUID.randomUUID(), author, snapshot, evidence, digest(snapshot, evidence), true, null, null);
        if (runs.size() == MAX_RUNS) runs.remove(runs.keySet().iterator().next());
        runs.put(run.id(), run);
        return report(run, caller);
    }

    synchronized ReleaseReport review(Authentication caller, UUID id, Review review) {
        String subject = authorize(caller, "CFO", "Admin");
        Run run = recorded(id);
        require(!subject.equals(run.author()), "INDEPENDENT_REVIEW_REQUIRED");
        require(review != null && named(review.reason()) && review.reason().length() <= 500
                && run.digest().equals(review.digest()), "INVALID_REVIEW");
        require(run.hold() && !run.blocked() && run.reviewer() == null, "NOT_REVIEWABLE");
        var reviewed = new Run(id, run.author(), run.plan(), run.evidence(), run.digest(), true,
                subject, review.reason().trim());
        runs.put(id, reviewed);
        return report(reviewed, caller);
    }

    synchronized ReleaseReport read(Authentication caller, UUID id) {
        authorizeReader(caller);
        return report(recorded(id), caller);
    }

    synchronized ReleaseReport replay(Authentication caller, UUID id) {
        authorizeReader(caller);
        Run run = recorded(id);
        var evidence = new ReleaseSimulation(properties.tenantId())
                .simulate(run.plan(), null, run.evidence().observations());
        require(run.digest().equals(digest(run.plan(), evidence)), "INCOMPLETE_EVIDENCE");
        return report(run, caller);
    }

    /** Recorded selection only. No free-form provider amounts, recommendations or state changes. */
    synchronized Optional<Draft> draft(Authentication caller, UUID id, Fixture fixture) {
        authorizeReader(caller);
        var run = recorded(id);
        if (!properties.recordedAdviceEnabled() || fixture == null || fixture.outcome() != Outcome.SELECTED
                || !id.equals(fixture.runId()) || run.blocked() || !run.digest().equals(fixture.digest())
                || !run.plan().candidateVersion().equals(fixture.version())) return Optional.empty();
        return run.rows().filter(row -> "REQUEST".equals(row.kind()) && row.caseId().equals(fixture.caseId())
                        && row.candidate().permitted() && row.candidate().approvals().isEmpty())
                .findFirst().map(row -> new Draft(id, row.caseId(), "DRAFT", visible(row.candidate(), finance(caller))));
    }

    private Run recorded(UUID id) {
        Run run = runs.get(id);
        if (run == null) throw new BusinessException("Release evidence unavailable", HttpStatus.NOT_FOUND,
                "INCOMPLETE_EVIDENCE");
        return run;
    }

    private String digest(ReleasePlan plan, Evidence evidence) {
        try {
            var bytes = json.writeValueAsBytes(List.of("release-check-v1", properties.tenantId(), plan, evidence));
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
                run.hold(), detailed ? run.reviewer() : null, detailed ? run.reason() : null);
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
