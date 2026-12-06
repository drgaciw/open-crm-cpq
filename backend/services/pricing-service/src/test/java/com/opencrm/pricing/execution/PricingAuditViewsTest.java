package com.opencrm.pricing.execution;

import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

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
}
