package com.opencrm.pricing.continuation;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.ruleset.RuleSetStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-974 / DRG-609 option B. Validates the continuation lines, selects exactly one policy and returns one decision
 * identity per line. It never invents a price: the Daily proration procedure and the accepted-rate evidence it needs
 * are not bound in pricing-service, so every line is {@code UNBOUND} with no unit rate and no amount (accepted design,
 * "API and contract sketch"). It does not touch {@code execute}, {@code simulate} or the rule files, and writes nothing.
 */
@Service
@RequiredArgsConstructor
public class ContinuationEvaluationService {

    static final int MAX_LINES = 200;
    static final String UNBOUND = "UNBOUND";
    static final String PROCEDURE_UNBOUND = "PRORATION_PROCEDURE_UNBOUND";
    private static final Set<String> ACTIONS = Set.of("ADD", "UPDATE", "REMOVE");
    private static final Set<String> NOT_IN_SLICE = Set.of("SWAP", "UPGRADE", "DOWNGRADE");
    private static final Set<String> SEMANTICS = Set.of("DELTA", "ABSOLUTE");

    private final RuleSetRepository ruleSets;
    private final Clock clock;

    @Transactional(readOnly = true)
    public ContinuationEvaluateResponse evaluate(ContinuationEvaluateRequest request) {
        if (request.currency() == null || !request.currency().matches("[A-Z]{3}")) {
            throw rejected("currency must be a three-letter upper-case code");
        }
        // DRG-983 AC-2: an absent policyAsOf is today's date in UTC, not the server's default zone. Jev decided this
        // with LOW confidence (0.60); it is an owner-revisable default, not a settled rule.
        LocalDate asOf = request.policyAsOf() == null
                ? LocalDate.now(clock.withZone(ZoneOffset.UTC)) : date(request.policyAsOf(), "policyAsOf");
        List<ValidLine> lines = validate(request.lines());
        RuleSet policy = selectPolicy(request, asOf);
        String policyId = policy.getUuid();
        String policyVersion = String.valueOf(policy.getRuleSetVersion());
        String traceId = UUID.randomUUID().toString();

        List<ContinuationEvaluateResponse.Line> priced = new ArrayList<>();
        for (ValidLine line : lines) {
            priced.add(new ContinuationEvaluateResponse.Line(
                    line.ref(), UUID.randomUUID().toString(), policyId, policyVersion, traceId,
                    line.product(), line.end().toPlainString(), UNBOUND,
                    digest(request.currency(), line, policyId, policyVersion), List.of(PROCEDURE_UNBOUND)));
        }
        return new ContinuationEvaluateResponse(traceId, policyId, policyVersion, priced);
    }

    private RuleSet selectPolicy(ContinuationEvaluateRequest request, LocalDate asOf) {
        boolean hasId = request.policyId() != null;
        if (hasId != (request.policyVersion() != null)) {
            throw rejected("policyId and policyVersion are given together or not at all");
        }
        if (hasId) {
            RuleSet pinned = ruleSets.findByUuidAndDeletedFalse(request.policyId())
                    .filter(set -> eligible(set, asOf)
                            && String.valueOf(set.getRuleSetVersion()).equals(request.policyVersion()))
                    .orElseThrow(() -> new BusinessException("The pinned policy is not an active policy as of the date",
                            HttpStatus.UNPROCESSABLE_CONTENT, "POLICY_NOT_FOUND"));
            return pinned;
        }
        List<RuleSet> eligible = ruleSets
                .findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(RuleSetStatus.ACTIVE, asOf).stream()
                .filter(set -> eligible(set, asOf))
                .toList();
        if (eligible.isEmpty()) {
            throw new BusinessException("No active policy as of the date", HttpStatus.UNPROCESSABLE_CONTENT,
                    "POLICY_NOT_FOUND");
        }
        if (eligible.size() > 1) {
            throw new BusinessException("More than one active policy as of the date; nothing was priced",
                    HttpStatus.CONFLICT, "POLICY_SELECTION_AMBIGUOUS");
        }
        return eligible.get(0);
    }

    private static boolean eligible(RuleSet set, LocalDate asOf) {
        return set.getStatus() == RuleSetStatus.ACTIVE
                && set.getEffectiveDate() != null && !set.getEffectiveDate().isAfter(asOf)
                && (set.getExpirationDate() == null || !set.getExpirationDate().isBefore(asOf));
    }

    private record ValidLine(String ref, String action, String semantics, BigDecimal start, BigDecimal delta,
                             BigDecimal end, String amendMode, String proration, LocalDate from, LocalDate to,
                             String product) { }

    private List<ValidLine> validate(List<ContinuationEvaluateRequest.Line> raw) {
        if (raw == null || raw.isEmpty() || raw.size() > MAX_LINES) {
            throw rejected("between 1 and " + MAX_LINES + " lines are required");
        }
        Set<String> refs = new HashSet<>();
        List<ValidLine> out = new ArrayList<>();
        for (ContinuationEvaluateRequest.Line line : raw) {
            if (line == null || blank(line.lineRef()) || !refs.add(line.lineRef())) {
                throw rejected("every line needs a distinct lineRef");
            }
            String action = line.action();
            if (action != null && NOT_IN_SLICE.contains(action)) {
                throw new BusinessException("Action " + action + " is not supported in this slice",
                        HttpStatus.UNPROCESSABLE_CONTENT, "ACTION_NOT_SUPPORTED_IN_SLICE");
            }
            if (action == null || !ACTIONS.contains(action)) {
                throw rejected("action must be ADD, UPDATE or REMOVE");
            }
            if (line.quantitySemantics() == null || !SEMANTICS.contains(line.quantitySemantics())) {
                throw rejected("quantitySemantics must be DELTA or ABSOLUTE");
            }
            if (blank(line.productExternalId()) || line.productExternalId().length() > 255) {
                throw rejected("productExternalId is required");
            }
            BigDecimal start = decimal(line.startQuantity(), "startQuantity");
            BigDecimal delta = decimal(line.deltaQuantity(), "deltaQuantity");
            BigDecimal end = decimal(line.endQuantity(), "endQuantity");
            if (end.signum() < 0 || start.signum() < 0) {
                throw rejected("quantities must not be negative");
            }
            if ("DELTA".equals(line.quantitySemantics()) && start.add(delta).compareTo(end) != 0) {
                throw rejected("startQuantity + deltaQuantity must equal endQuantity");
            }
            LocalDate from = date(line.effectiveFrom(), "effectiveFrom");
            LocalDate to = line.effectiveTo() == null ? null : date(line.effectiveTo(), "effectiveTo");
            if (to != null && to.isBefore(from)) {
                throw rejected("effectiveTo is before effectiveFrom");
            }
            out.add(new ValidLine(line.lineRef(), action, line.quantitySemantics(), start, delta, end,
                    line.amendMode(), line.prorationMethod(), from, to, line.productExternalId()));
        }
        return out;
    }

    private static String digest(String currency, ValidLine l, String policyId, String policyVersion) {
        String canonical = String.join("|", currency, l.ref(), l.action(), l.semantics(), l.start().toPlainString(),
                l.delta().toPlainString(), l.end().toPlainString(), String.valueOf(l.amendMode()),
                String.valueOf(l.proration()), l.from().toString(), String.valueOf(l.to()), l.product(),
                policyId, policyVersion);
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static BigDecimal decimal(String value, String field) {
        if (blank(value)) {
            throw rejected(field + " is required");
        }
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException ex) {
            throw rejected(field + " is not a decimal");
        }
    }

    private static LocalDate date(String value, String field) {
        if (blank(value)) {
            throw rejected(field + " is required");
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException ex) {
            throw rejected(field + " is not an ISO date");
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static BusinessException rejected(String message) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_REJECTED");
    }
}
