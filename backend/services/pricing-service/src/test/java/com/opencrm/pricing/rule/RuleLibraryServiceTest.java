package com.opencrm.pricing.rule;

import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.ruleset.RuleSetStatus;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RuleLibraryServiceTest {

    @Mock
    private RuleRepository ruleRepository;
    @Mock
    private RuleSetRepository ruleSetRepository;
    @Mock
    private PricingAuditLogRepository pricingAuditLogRepository;
    @Mock
    private RuleMapper ruleMapper;
    @Mock
    private DroolsRuleCompiler droolsRuleCompiler;

    @InjectMocks
    private RuleService ruleService;

    @Test
    void libraryEscapesLikeWildcardsAndReportsSetCountsFromTheFullFilter() {
        LocalDate today = LocalDate.of(2026, 6, 1);
        Rule rule = Rule.builder()
                .name("100%_off")
                .status(RuleStatus.ACTIVE)
                .content("rule \"custom\" when then end")
                .ruleType(RuleType.PRICING)
                .priority(100)
                .ruleSetId(4L)
                .description("seat")
                .build();
        rule.setId(8L);
        RuleSet set = RuleSet.builder().name("Core Pricing Rules").status(RuleSetStatus.ACTIVE).build();
        set.setId(4L);
        PageRequest pageable = PageRequest.of(0, 20);
        var filter = RuleLibraryFilter.of("100%_off", RuleStatus.ACTIVE, RuleType.PRICING, 4L, null,
                today, true, 4L, false, null, null);
        when(ruleSetRepository.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(RuleSetStatus.ACTIVE, today))
                .thenReturn(List.of(set));
        when(ruleRepository.searchLibrary(filter, pageable)).thenReturn(new PageImpl<>(List.of(rule), pageable, 1));
        when(ruleRepository.countLibraryRuleSets(filter)).thenReturn(1L);
        when(ruleSetRepository.findAllById(List.of(4L))).thenReturn(List.of(set));
        when(ruleRepository.findByRuleSetIdInAndDeletedFalse(List.of(4L)))
                .thenReturn(List.of(rule, Rule.builder().ruleSetId(4L).status(RuleStatus.DRAFT).build()));

        RuleLibraryPageDto page = ruleService.library(
                "  100%_off  ", RuleStatus.ACTIVE, RuleType.PRICING, 4L, null, null, null, today, pageable);

        assertThat(page.getDistinctRuleSetCount()).isEqualTo(1);
        assertThat(page.getTotalElements()).isEqualTo(1);
        RuleLibraryEntryDto row = page.getContent().getFirst();
        assertThat(row.getRuleSetName()).isEqualTo("Core Pricing Rules");
        assertThat(row.getRulesInSet()).isEqualTo(2);
        assertThat(row.getActiveRulesInSet()).isEqualTo(1);
        assertThat(row.getReadyRulesInSet()).isEqualTo(1);
        assertThat(row.getReadiness()).isEqualTo(RuleReadiness.READY);
        assertThat(row.isSummaryReviewed()).isFalse();
    }

    @Test
    void blankSearchIsNotATextFilter() {
        assertThat(RuleService.likeQuery("   ")).isNull();
        assertThat(RuleService.likeQuery(null)).isNull();
        assertThat(RuleService.likeQuery("a%_b")).isEqualTo("a\\%\\_b");
    }
}
