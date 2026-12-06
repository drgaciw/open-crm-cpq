package com.opencrm.pricing.execution;

import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.pricing.execution.margin.CostEvidence;
import com.opencrm.pricing.execution.margin.LineMargin;
import com.opencrm.pricing.execution.margin.MarginAssessment;
import com.opencrm.pricing.execution.margin.PeriodMargin;
import com.opencrm.pricing.waterfall.FinancialMetrics;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** DRG-972: the cost-free audit shape, and a fail-closed choice of shape. */
@Tag("unit")
@DisplayName("DRG-972 audit views")
class PricingAuditViewsTest {

    private final PricingAuditViews views = new PricingAuditViews();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static PricingAuditLog audit(String waterfallTrace, String outputSnapshot) {
        return PricingAuditLog.builder().id(1L).uuid("u").quoteExternalId("Q").inputSnapshot("{\"a\":1}")
                .outputSnapshot(outputSnapshot).waterfallTrace(waterfallTrace)
                .executedAt(Instant.parse("2026-12-06T10:00:00Z")).calculationTrace(new byte[]{1, 2}).build();
    }

    @Test
    @DisplayName("a cost-basis trace keeps only its waterfall; margin and cost leave the output snapshot")
    void stripsCost() {
        TestCallers.signInUser("bob", "CPQ.User");
        PricingAuditLog log = audit("{\"margin\":{\"lines\":[{\"cost\":5}]},\"waterfall\":{\"steps\":[]}}",
                "{\"financialMetrics\":{\"tcv\":9,\"marginFraction\":0.4,\"estimatedMarginPct\":40.0},"
                        + "\"lineResults\":[{\"metadata\":{\"margin\":{\"cost\":5},\"keep\":1}}]}");
        PricingAuditEntryDto dto = (PricingAuditEntryDto) views.forCaller(List.of(log)).get(0);
        assertThat(dto.waterfallTrace()).isEqualTo("{\"steps\":[]}");
        assertThat(dto.outputSnapshot()).contains("tcv", "keep")
                .doesNotContain("marginFraction", "estimatedMarginPct", "\"cost\"", "\"margin\"");
    }

    @Test
    @DisplayName("an unreadable snapshot is withheld, not passed through")
    void unreadableWithheld() {
        TestCallers.signInUser("bob", "CPQ.User");
        PricingAuditEntryDto dto = (PricingAuditEntryDto) views.forCaller(List.of(audit("not json", "{{"))).get(0);
        assertThat(dto.waterfallTrace()).isNull();
        assertThat(dto.outputSnapshot()).isNull();
    }

    @Test
    @DisplayName("Admin gets the entity; every other caller, and no caller at all, gets the DTO")
    void shapeByCaller() {
        PricingAuditLog log = audit("{}", "{}");
        TestCallers.signInUser("alice", "Admin");
        assertThat(views.forCaller(List.of(log)).get(0)).isInstanceOf(PricingAuditLog.class);
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            TestCallers.signInUser("bob", role);
            assertThat(views.forCaller(List.of(log)).get(0)).as(role).isInstanceOf(PricingAuditEntryDto.class);
        }
        TestCallers.signInService("quote-service", "Internal.Invoke");
        assertThat(views.forCaller(List.of(log)).get(0)).isInstanceOf(PricingAuditEntryDto.class);
        SecurityContextHolder.clearContext();
        assertThat(views.forCaller(List.of(log)).get(0)).isInstanceOf(PricingAuditEntryDto.class);
    }

    // ---- fix round: precision, caller input, and drift against the real cost-bearing classes ----

    @Test
    @DisplayName("numbers keep their value and scale: 99.10 stays 99.10, a 20-digit value keeps its trailing zero")
    void precisionSurvives() {
        TestCallers.signInUser("bob", "CPQ.User");
        PricingAuditEntryDto dto = (PricingAuditEntryDto) views.forCaller(List.of(audit("{\"steps\":[{\"amount\":99.10}]}",
                "{\"a\":12345678901234567890.10,\"b\":99.10,\"c\":12345678901234567890}"))).get(0);
        assertThat(dto.outputSnapshot()).contains("12345678901234567890.10", "99.10", "12345678901234567890");
        assertThat(dto.waterfallTrace()).contains("99.10");
    }

    @Test
    @DisplayName("caller input named cost or components (bundle components) is not cost data and survives")
    void callerInputKept() {
        TestCallers.signInUser("bob", "CPQ.User");
        PricingAuditEntryDto dto = (PricingAuditEntryDto) views.forCaller(List.of(audit("{}", "{}"))).get(0);
        PricingAuditLog log = PricingAuditLog.builder().id(2L).inputSnapshot(
                "{\"lineItems\":[{\"metadata\":{\"components\":[\"A\",\"B\"],\"cost\":\"caller\"}}]}")
                .outputSnapshot("{}").build();
        dto = (PricingAuditEntryDto) views.forCaller(List.of(log)).get(0);
        assertThat(dto.inputSnapshot()).contains("components", "\"A\"", "cost", "caller");
    }

    private static final String SENTINEL_TEXT = "COSTSENTINEL";
    private static final BigDecimal SENTINEL_NUM = new BigDecimal("7777.77");

    /** Fills every simple field with a sentinel, so a field added to the class later is covered automatically. */
    private static <T> T populated(T target) throws Exception {
        for (Field f : target.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            f.setAccessible(true);
            Class<?> t = f.getType();
            if (t == BigDecimal.class) {
                f.set(target, SENTINEL_NUM);
            } else if (t == String.class) {
                f.set(target, SENTINEL_TEXT);
            } else if (t == Long.class) {
                f.set(target, 7777L);
            } else if (t == Integer.class) {
                f.set(target, 7777);
            } else if (t == Map.class) {
                f.set(target, Map.of("K", SENTINEL_NUM));
            }
        }
        return target;
    }

    @Test
    @DisplayName("drift guard: sentinels in the real margin and metrics classes never reach a commercial caller")
    void realCostClassesLeakNothing() throws Exception {
        TestCallers.signInUser("bob", "CPQ.User");
        ObjectMapper mapper = new ObjectMapper();
        PeriodMargin period = populated(new PeriodMargin());
        period.setUnitCost(populated(new CostEvidence()));
        LineMargin line = populated(new LineMargin());
        line.setUnitCost(populated(new CostEvidence()));
        line.setPeriods(List.of(period));
        MarginAssessment assessment = populated(new MarginAssessment());
        assessment.setLines(List.of(line));
        FinancialMetrics metrics = populated(new FinancialMetrics());
        PricingLineResult lineResult = new PricingLineResult();
        lineResult.setMetadata(Map.of("margin", line, "marginGovernance", Map.of("marginFraction", SENTINEL_NUM),
                "keep", "ok"));
        PricingResult result = new PricingResult();
        result.setFinancialMetrics(metrics);
        result.setLineResults(List.of(lineResult));
        String output = mapper.writeValueAsString(result);
        String trace = mapper.writeValueAsString(Map.of("margin", assessment, "waterfall", Map.of("steps", List.of())));
        assertThat(output).contains("7777.77");   // the sentinels are really there before the view
        assertThat(trace).contains("7777.77");

        PricingAuditEntryDto dto = (PricingAuditEntryDto) views.forCaller(List.of(audit(trace, output))).get(0);
        assertThat(dto.outputSnapshot()).doesNotContain(SENTINEL_TEXT, "unitCost", "\"margin");
        var metadata = mapper.readTree(dto.outputSnapshot()).get("lineResults").get(0).get("metadata");
        assertThat(metadata.toString()).isEqualTo("{\"keep\":\"ok\"}");
        assertThat(dto.waterfallTrace()).doesNotContain("7777", SENTINEL_TEXT);
        Set<String> kept = new HashSet<>();
        mapper.readTree(dto.outputSnapshot()).get("financialMetrics").fieldNames().forEachRemaining(kept::add);
        assertThat(PricingAuditViews.FINANCIAL_METRICS_ALLOWED).containsAll(kept);
    }

    @Test
    @DisplayName("drift guard: every FinancialMetrics field is either allowed through or a known cost-derived field")
    void financialMetricsFieldsAreClassified() {
        Set<String> declared = new HashSet<>();
        Arrays.stream(FinancialMetrics.class.getDeclaredFields()).filter(f -> !Modifier.isStatic(f.getModifiers()))
                .forEach(f -> declared.add(f.getName()));
        Set<String> classified = new HashSet<>(PricingAuditViews.FINANCIAL_METRICS_ALLOWED);
        classified.addAll(Set.of("estimatedMarginPct", "marginFraction", "marginSource"));
        assertThat(classified).as("classify any new FinancialMetrics field in PricingAuditViews").isEqualTo(declared);
    }
}
