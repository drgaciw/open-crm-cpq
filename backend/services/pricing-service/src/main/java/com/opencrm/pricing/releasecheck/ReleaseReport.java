package com.opencrm.pricing.releasecheck;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A verdict on the price-drop check only. Never a promotion command or quote authorization. */
public record ReleaseReport(UUID runId, String book, String baselineVersion, String candidateVersion,
                            String digest, Map<String, List<Row>> currencies, List<Problem> failed,
                            List<Problem> skipped, boolean hold, String reviewer, String reason) {
    public record Row(String caseId, String lineId, String period, String population, String kind,
                      LocalDate date, BigDecimal quantity, Price baseline, Price candidate,
                      BigDecimal change, boolean approvalsChanged, Drop drop) {
        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public BigDecimal marginChange() {
            return baseline.margin() == null || candidate.margin() == null ? null
                    : candidate.margin().amount().subtract(baseline.margin().amount());
        }

        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        public String risk() {
            if (!candidate.permitted()) return "BLOCKED";
            return needsReview() ? "REVIEW" : "UNCHANGED_OR_HIGHER";
        }

        boolean needsReview() {
            return change.signum() < 0 || drop != null || approvalsChanged || candidate.approvals().contains("PENDING");
        }
    }

    public record Price(BigDecimal unit, BigDecimal net, Integer tier, String rounding, String source,
                        List<String> applied, List<String> rejected, List<String> approvals,
                        BigDecimal erosionPct, BigDecimal discretionaryPct, boolean permitted,
                        @JsonInclude(JsonInclude.Include.NON_NULL) Margin margin) {}

    public record Margin(BigDecimal amount, BigDecimal minimumNet, String guidanceConfidence) {}
    public record Drop(BigDecimal previousNet, BigDecimal amount) {}
    public record Problem(String lineId, String period, LocalDate date, BigDecimal quantity, String code) {}
    public record Review(String digest, String reason) {}
    public enum Outcome { SELECTED, TIMEOUT }
    public record Fixture(UUID runId, String digest, String version, String caseId, Outcome outcome) {}
    public record Draft(UUID runId, String caseId, String status, Price price) {}
}
