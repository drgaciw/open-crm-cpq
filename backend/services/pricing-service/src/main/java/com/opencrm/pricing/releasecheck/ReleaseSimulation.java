package com.opencrm.pricing.releasecheck;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.releasecheck.ReleaseBoundaries.Probe;
import com.opencrm.pricing.releasecheck.ReleasePlan.Line;
import com.opencrm.pricing.releasecheck.ReleaseReport.*;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static com.opencrm.pricing.releasecheck.ReleasePricing.*;

/** Run-local state. Only the minimal, ordered bulk observations are needed for offline replay. */
final class ReleaseSimulation {
    enum ComparisonVersion {
        V1("release-check-v1"),
        V2("release-check-v2");

        private final String digestTag;

        ComparisonVersion(String digestTag) {
            this.digestTag = digestTag;
        }

        String digestTag() {
            return digestTag;
        }
    }

    record Observation(String failure, String state, String approvalTier) {}
    record Evidence(Map<String, List<Row>> currencies, List<Problem> failed, List<Problem> skipped,
                    List<Observation> observations) {}
    private record Pair(Probe probe, Price baseline, Price candidate) {}
    private record Bundle(String group, String period, String currency, LocalDate date, BigDecimal quantity) {}
    private record Identity(String lineId, String period) {}

    private final List<Pair> pairs = new ArrayList<>();
    private final List<PricingContext> contexts = new ArrayList<>();
    private final List<Probe> missingInputs = new ArrayList<>();
    private final List<Problem> failed = new ArrayList<>();
    private final List<Problem> skipped = new ArrayList<>();
    private final String tenant;
    private final ComparisonVersion version;

    ReleaseSimulation(String tenant) {
        this(tenant, ComparisonVersion.V2);
    }

    ReleaseSimulation(String tenant, ComparisonVersion version) {
        this.tenant = tenant;
        this.version = Objects.requireNonNull(version, "version");
    }

    Evidence simulate(ReleasePlan plan, PricingExecutionService bulk, List<Observation> recorded) {
        if (plan == null || !named(plan.book()) || !named(plan.baselineVersion()) || !named(plan.candidateVersion())
                || plan.candidateVersion().equals(plan.baselineVersion()) || plan.lines() == null
                || plan.lines().isEmpty() || plan.lines().size() > 100) {
            throw invalidRelease("INVALID_RELEASE");
        }
        if (plan.promotionsEnabled()) {
            throw new BusinessException("Promotions are disabled for offline release checks",
                    HttpStatus.BAD_REQUEST, "PROMOTIONS_DISABLED");
        }
        var identities = new HashSet<Identity>();
        int count = 0;
        for (Line line : plan.lines()) {
            if (line == null || !identities.add(new Identity(line.lineId(), line.period()))) {
                throw invalidRelease("INVALID_LINE_ID");
            }
            var request = new Probe(line, "REQUEST", line.date(), line.quantity(), false);
            skipped.add(request.problem("PROMOTIONS_DISABLED"));
            List<Probe> probes;
            try {
                probes = ReleaseBoundaries.generate(line);
            } catch (BusinessException e) {
                failed.add(request.problem(e.getErrorCode()));
                continue;
            }
            count += probes.size();
            require(count <= 500, "RELEASE_TOO_LARGE");
            for (Probe probe : probes) prepare(plan, probe);
        }
        for (Probe missing : missingInputs) {
            contexts.add(context(missing, null, plan.baselineVersion()));
            contexts.add(context(missing, null, plan.candidateVersion()));
        }
        var observations = recorded == null ? observe(bulk) : recorded;
        require(observations.size() == contexts.size(), "INCOMPLETE_EVIDENCE");
        for (int i = 0; i < missingInputs.size(); i++) {
            int offset = 2 * (pairs.size() + i);
            var failure = observations.get(offset).failure();
            if (failure == null) failure = observations.get(offset + 1).failure();
            if (failure != null) failed.add(missingInputs.get(i).problem(failure));
        }
        return compare(observations);
    }

    private Evidence compare(List<Observation> observations) {
        var groups = new TreeMap<String, List<Row>>();
        var bundles = new HashMap<Bundle, Pair>();
        Pair previous = null;
        for (int i = 0; i < pairs.size(); i++) {
            Pair pair = pairs.get(i);
            Probe probe = pair.probe();
            var oldResult = observations.get(2 * i);
            var newResult = observations.get(2 * i + 1);
            if (oldResult.failure() != null || newResult.failure() != null) {
                failed.add(probe.problem(oldResult.failure() != null ? oldResult.failure() : newResult.failure()));
                previous = null;
                continue;
            }
            var before = governed(pair.baseline(), oldResult);
            var after = governed(pair.candidate(), newResult);
            Drop drop = null;
            if (probe.adjacent() && previous != null && previous.probe().line() == probe.line()
                    && previous.probe().kind().equals(probe.kind())) {
                BigDecimal previousCandidateNet = previous.candidate().net();
                BigDecimal candidateDrop = previousCandidateNet.subtract(after.net());
                if (version == ComparisonVersion.V1) {
                    if (candidateDrop.signum() > 0) {
                        drop = new Drop(previousCandidateNet, candidateDrop);
                    }
                } else {
                    BigDecimal baselineDrop = previous.baseline().net().subtract(before.net());
                    if (candidateDrop.signum() > 0 && candidateDrop.compareTo(baselineDrop) > 0) {
                        drop = new Drop(previousCandidateNet, candidateDrop);
                    }
                }
            }
            previous = pair;
            Line line = probe.line();
            var row = new Row("case-" + i, line.lineId(), line.period(), line.segment(), probe.kind(),
                    probe.date(), probe.quantity(), before, after, after.net().subtract(before.net()),
                    !before.approvals().equals(after.approvals()), drop);
            groups.computeIfAbsent(line.currency(), _ -> new ArrayList<>()).add(row);
            if (named(line.bundleGroup()) && "REQUEST".equals(probe.kind())) {
                var key = new Bundle(line.bundleGroup(), line.period(), line.currency(), probe.date(),
                        probe.quantity().stripTrailingZeros());
                var other = bundles.putIfAbsent(key, pair);
                if (other != null && (other.baseline().net().compareTo(before.net()) != 0
                        || other.candidate().net().compareTo(after.net()) != 0)) {
                    failed.add(probe.problem("BUNDLE_MISMATCH"));
                }
            }
        }
        groups.replaceAll((_, rows) -> List.copyOf(rows));
        return new Evidence(Collections.unmodifiableMap(groups), List.copyOf(failed), List.copyOf(skipped), observations);
    }

    private void prepare(ReleasePlan plan, Probe probe) {
        var line = probe.line();
        if ("MISSING_QUANTITY".equals(probe.kind())) {
            missingInputs.add(probe);
            return;
        }
        try {
            var date = probe.date();
            boolean beforeOld = line.baseline().effectiveFrom() != null && date.isBefore(line.baseline().effectiveFrom());
            boolean beforeNew = line.candidate().effectiveFrom() != null && date.isBefore(line.candidate().effectiveFrom());
            if (beforeOld && beforeNew && probe.kind().startsWith("EFFECTIVE:")) {
                skipped.add(probe.problem("NOT_YET_EFFECTIVE"));
                return;
            }
            require(!beforeOld && !beforeNew, "NO_EFFECTIVE_PRICE");
            Price before = price(tenant, line, line.baseline(), date, probe.quantity());
            Price after = price(tenant, line, line.candidate(), date, probe.quantity());
            pairs.add(new Pair(probe, before, after));
            contexts.add(context(probe, before, plan.baselineVersion()));
            contexts.add(context(probe, after, plan.candidateVersion()));
        } catch (BusinessException ex) {
            failed.add(probe.problem(ex.getErrorCode()));
        }
    }

    // The bulk API only accepts integer quantities. Keep native units where exact; otherwise
    // submit a single rated charge with the original fractional/zero usage in metadata.
    private static int units(Probe probe, Price price) {
        var quantity = probe.quantity();
        if (quantity.signum() > 0 && quantity.stripTrailingZeros().scale() <= 0
                && quantity.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) <= 0
                && price.unit() != null && price.unit().multiply(quantity).compareTo(price.net()) == 0) {
            return quantity.intValueExact();
        }
        return 1;
    }

    private PricingContext context(Probe probe, Price price, String version) {
        var line = probe.line();
        Integer units = price == null ? null : units(probe, price);
        var metadata = new HashMap<String, Object>();
        if (probe.quantity() != null) metadata.put("usage", probe.quantity());
        metadata.put("billingUnit", line.billingUnit());
        metadata.put("lineId", line.lineId());
        metadata.put("period", line.period());
        var item = PricingLineRequest.builder().productExternalId(line.sku()).lineItemType("PRODUCT")
                .quantity(units).listPriceOverride(price == null ? BigDecimal.ONE : Integer.valueOf(1).equals(units) ? price.net() : price.unit())
                .metadata(metadata).build();
        return PricingContext.builder().customerExternalId(line.account()).currency(line.currency())
                .quoteExternalId("RELEASE-CHECK")
                .region(line.region()).pricingDate(probe.date()).termStartDate(probe.date())
                .durationInMonths(1).subscriptionType("NEW").lineItems(List.of(item))
                .metadata(new HashMap<>(Map.of("releaseVersion", version, "channel", line.channel(),
                        "segment", line.segment()))).build();
    }

    private List<Observation> observe(PricingExecutionService bulk) {
        if (contexts.isEmpty()) return List.of();
        var results = bulk.simulateBulk(contexts).getResults();
        if (results == null || results.size() != contexts.size()) {
            throw invalidRelease("INCOMPLETE_EVIDENCE");
        }
        var observations = new ArrayList<Observation>();
        for (int i = 0; i < results.size(); i++) {
            var result = results.get(i);
            if (i >= pairs.size() * 2) {
                String failure = result == null ? "BULK_FAILED" : result.isSuccess() ? "MISSING_INPUT_ACCEPTED" : null;
                observations.add(new Observation(failure, null, null));
                continue;
            }
            var pair = pairs.get(i / 2);
            var expected = i % 2 == 0 ? pair.baseline() : pair.candidate();
            if (result == null || !result.isSuccess() || !named(result.getApprovalState())
                    || result.getLineResults() == null || result.getLineResults().size() != 1) {
                observations.add(new Observation("BULK_FAILED", null, null));
                continue;
            }
            var item = result.getLineResults().getFirst();
            if (item == null || !pair.probe().line().sku().equals(item.getProductExternalId())
                    || !Objects.equals(units(pair.probe(), expected), item.getQuantity()) || item.getFinalPrice() == null
                    || expected.net().compareTo(item.getFinalPrice()) != 0) {
                observations.add(new Observation("BULK_DRIFT", null, null));
                continue;
            }
            observations.add(new Observation(null, result.getApprovalState(), result.getApprovalTier()));
        }
        return List.copyOf(observations);
    }

    private static Price governed(Price price, Observation result) {
        var approvals = new LinkedHashSet<>(price.approvals());
        if (!"APPROVED".equals(result.state())) approvals.add(result.state());
        if (named(result.approvalTier())) approvals.add(result.approvalTier());
        return new Price(price.unit(), price.net(), price.tier(), price.rounding(), price.source(), price.applied(),
                price.rejected(), List.copyOf(approvals), price.erosionPct(), price.discretionaryPct(),
                price.permitted() && ("APPROVED".equals(result.state()) || "PENDING".equals(result.state())),
                price.margin());
    }
}
