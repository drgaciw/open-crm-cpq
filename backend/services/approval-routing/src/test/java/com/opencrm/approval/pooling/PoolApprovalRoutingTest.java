package com.opencrm.approval.pooling;

import com.opencrm.approval.pooling.PoolApprovalRouting.Facts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static com.opencrm.approval.domain.PolicyVerdict.*;
import static com.opencrm.approval.domain.QuoteApprovalTier.*;
import static org.assertj.core.api.Assertions.assertThat;

class PoolApprovalRoutingTest {

    @ParameterizedTest
    @ValueSource(strings = {"MARGIN_GUIDANCE_BREACH", "AGREEMENT_REVIEW", "DISCOUNT_CEILING", "MARGIN_COST_MISSING"})
    void reviewReasonsRequireDealDesk(String reason) {
        var decision = PoolApprovalRouting.evaluate(new Facts("APPROVED", null, List.of(reason)));
        assertThat(decision.verdict()).isEqualTo(REQUIRES_APPROVAL);
        assertThat(decision.requiredTiers()).containsExactly(DEAL_DESK);
    }

    @Test
    void earlierRequirementsAndRepeatedBreachesFormOneRankedUnion() {
        var reasons = List.of("MARGIN_GUIDANCE_BREACH", "AGREEMENT_REVIEW", "DISCOUNT_CEILING", "DISCOUNT_CEILING");
        assertThat(PoolApprovalRouting.evaluate(new Facts("PENDING", "CFO", reasons)).requiredTiers())
                .containsExactly(DEAL_DESK, CFO);
        assertThat(PoolApprovalRouting.evaluate(new Facts("PENDING", "SALES_VP", reasons)).requiredTiers())
                .containsExactly(DEAL_DESK, SALES_VP);
        assertThat(PoolApprovalRouting.evaluate(new Facts("PENDING", "DEAL_DESK", reasons)).requiredTiers())
                .containsExactly(DEAL_DESK);
    }

    @Test
    void informationalReasonsAloneNeedNoApproval() {
        var facts = new Facts("APPROVED", null, List.of("BOOK_SUPERSEDES_CATALOG", "NO_CONTRACT", "BELOW_TIER"));
        assertThat(PoolApprovalRouting.evaluate(facts).verdict()).isEqualTo(PASS);
        assertThat(PoolApprovalRouting.evaluate(facts).requiredTiers()).isEmpty();
    }

    @Test
    void unmappedOrMissingFactsCannotBecomePassOrBeHiddenByOtherApprovals() {
        for (var facts : List.of(
                new Facts("APPROVED", null, List.of("MARGIN_GUIDANCE_BREACH", "UNKNOWN_REASON")),
                new Facts("PENDING", "UNKNOWN_TIER", List.of("AGREEMENT_REVIEW")),
                new Facts("PENDING", null, List.of("NO_CONTRACT")),
                new Facts("REJECTED", null, List.of("DISCOUNT_CEILING")),
                new Facts("APPROVED", null, List.of()),
                new Facts("APPROVED", null, null))) {
            assertThat(PoolApprovalRouting.evaluate(facts).verdict()).isEqualTo(BLOCKED);
            assertThat(PoolApprovalRouting.evaluate(facts).requiredTiers()).isEmpty();
        }
    }
}
