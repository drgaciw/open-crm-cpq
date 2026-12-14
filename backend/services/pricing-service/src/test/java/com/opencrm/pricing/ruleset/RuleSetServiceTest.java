package com.opencrm.pricing.ruleset;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.rule.RuleStatus;
import com.opencrm.pricing.rule.RuleType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("RuleSetService")
class RuleSetServiceTest {

    @Mock
    private RuleSetRepository ruleSetRepository;
    @Mock
    private RuleSetMapper ruleSetMapper;
    @Mock
    private RuleRepository ruleRepository;
    @InjectMocks
    private RuleSetService ruleSetService;

    @Test
    void draftCreationDefaultsToDroolsWhenTheClientOmitsItsEngine() {
        var mapper = org.mapstruct.factory.Mappers.getMapper(RuleSetMapper.class);
        var request = RuleSetCreateRequest.builder().name("Pilot draft").engineType(null).build();
        assertThat(mapper.toEntity(request).getEngineType()).isEqualTo("DROOLS");
    }

    @Test
    void create_saves() {
        RuleSetCreateRequest request = RuleSetCreateRequest.builder().name("s1").build();
        RuleSet entity = RuleSet.builder().name("s1").build();
        RuleSet saved = RuleSet.builder().name("s1").build();
        saved.setId(2L);
        RuleSetDto dto = RuleSetDto.builder().id(2L).name("s1").build();
        when(ruleSetMapper.toEntity(request)).thenReturn(entity);
        when(ruleSetRepository.save(entity)).thenReturn(saved);
        when(ruleSetMapper.toDto(saved)).thenReturn(dto);
        assertThat(ruleSetService.create(request).getId()).isEqualTo(2L);
    }

    @Test
    void getById_missing() {
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> ruleSetService.getById(1L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getById_ok() {
        RuleSet entity = RuleSet.builder().name("s1").build();
        RuleSetDto dto = RuleSetDto.builder().id(1L).name("s1").build();
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(entity));
        when(ruleSetMapper.toDto(entity)).thenReturn(dto);
        assertThat(ruleSetService.getById(1L).getName()).isEqualTo("s1");
    }

    @Test
    void update_rejectsActive() {
        RuleSet entity = RuleSet.builder().name("s1").status(RuleSetStatus.ACTIVE).build();
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(entity));
        assertThatThrownBy(() -> ruleSetService.update(1L, new RuleSetUpdateRequest()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void update_savesDraft() {
        RuleSet entity = RuleSet.builder().name("s1").status(RuleSetStatus.DRAFT).build();
        RuleSetDto dto = RuleSetDto.builder().id(1L).name("s2").build();
        RuleSetUpdateRequest request = new RuleSetUpdateRequest();
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(entity));
        when(ruleSetRepository.save(entity)).thenReturn(entity);
        when(ruleSetMapper.toDto(entity)).thenReturn(dto);
        assertThat(ruleSetService.update(1L, request).getName()).isEqualTo("s2");
        verify(ruleSetMapper).updateEntity(request, entity);
    }

    @Test
    void delete_rejectsActive() {
        RuleSet entity = RuleSet.builder().name("s1").status(RuleSetStatus.ACTIVE).build();
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(entity));
        assertThatThrownBy(() -> ruleSetService.delete(1L)).isInstanceOf(BusinessException.class);
    }

    @Test
    void delete_softDeletesDraft() {
        RuleSet entity = RuleSet.builder().name("s1").status(RuleSetStatus.DRAFT).build();
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(entity));
        ruleSetService.delete(1L);
        assertThat(entity.isDeleted()).isTrue();
        verify(ruleSetRepository).save(entity);
    }

    @Test
    void list_filtersByStatus() {
        RuleSet entity = RuleSet.builder().name("s1").status(RuleSetStatus.DRAFT).build();
        RuleSetDto dto = RuleSetDto.builder().name("s1").build();
        when(ruleSetRepository.findByStatusAndDeletedFalse(RuleSetStatus.DRAFT, Pageable.unpaged()))
                .thenReturn(new PageImpl<>(List.of(entity)));
        when(ruleSetMapper.toDto(entity)).thenReturn(dto);
        assertThat(ruleSetService.list(Pageable.unpaged(), RuleSetStatus.DRAFT).getContent()).containsExactly(dto);
    }

    @Test
    void list_allWhenStatusNull() {
        when(ruleSetRepository.findByDeletedFalse(any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        assertThat(ruleSetService.list(Pageable.unpaged(), null)).isEmpty();
    }

    @Test
    void activate_fromDraft() {
        RuleSet entity = RuleSet.builder().name("s1").status(RuleSetStatus.DRAFT).build();
        RuleSetDto dto = RuleSetDto.builder().status(RuleSetStatus.ACTIVE).build();
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(entity));
        when(ruleRepository.findByRuleSetIdAndDeletedFalse(1L)).thenReturn(List.of(
                Rule.builder()
                        .name("live")
                        .status(RuleStatus.ACTIVE)
                        .content("rule \"x\" when then end")
                        .ruleType(RuleType.PRICING)
                        .priority(100)
                        .build()));
        when(ruleSetRepository.save(entity)).thenReturn(entity);
        when(ruleSetMapper.toDto(entity)).thenReturn(dto);
        assertThat(ruleSetService.activate(1L).getStatus()).isEqualTo(RuleSetStatus.ACTIVE);
        verify(ruleRepository, never()).save(any());
    }

    @Test
    void activate_rejectsNonDraft() {
        RuleSet entity = RuleSet.builder().name("s1").status(RuleSetStatus.ACTIVE).build();
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(entity));
        assertThatThrownBy(() -> ruleSetService.activate(1L)).isInstanceOf(BusinessException.class);
    }

    @Test
    void activate_rejectsEmptySetWithoutChangingRules() {
        RuleSet entity = RuleSet.builder().name("Legacy empty").status(RuleSetStatus.DRAFT).build();
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(entity));
        when(ruleRepository.findByRuleSetIdAndDeletedFalse(1L)).thenReturn(List.of());

        assertThatThrownBy(() -> ruleSetService.activate(1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("no rules")
                .hasMessageContaining("does not bulk-activate")
                .hasMessageContaining("managed policies")
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo("INERT_RULE_SET");

        verify(ruleSetRepository, never()).save(any());
        assertThat(entity.getStatus()).isEqualTo(RuleSetStatus.DRAFT);
    }

    @Test
    void activate_rejectsDraftOrBlankRulesWithoutBulkActivatingThem() {
        RuleSet entity = RuleSet.builder().name("Legacy inert").status(RuleSetStatus.DRAFT).build();
        Rule draft = Rule.builder()
                .name("draft")
                .status(RuleStatus.DRAFT)
                .content("rule \"x\" when then end")
                .ruleType(RuleType.PRICING)
                .priority(100)
                .build();
        Rule blank = Rule.builder()
                .name("blank")
                .status(RuleStatus.ACTIVE)
                .content("   ")
                .ruleType(RuleType.PRICING)
                .priority(110)
                .build();
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(entity));
        when(ruleRepository.findByRuleSetIdAndDeletedFalse(1L)).thenReturn(List.of(draft, blank));

        assertThatThrownBy(() -> ruleSetService.activate(1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("no active rule with content")
                .hasMessageContaining("managed policies")
                .extracting(ex -> ((BusinessException) ex).getStatus())
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);

        assertThat(draft.getStatus()).isEqualTo(RuleStatus.DRAFT);
        assertThat(blank.getStatus()).isEqualTo(RuleStatus.ACTIVE);
        verify(ruleRepository, never()).save(any());
        verify(ruleSetRepository, never()).save(any());
    }

    @Test
    void deprecate_fromActive() {
        RuleSet entity = RuleSet.builder().name("s1").status(RuleSetStatus.ACTIVE).build();
        RuleSetDto dto = RuleSetDto.builder().status(RuleSetStatus.DEPRECATED).build();
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(entity));
        when(ruleSetRepository.save(entity)).thenReturn(entity);
        when(ruleSetMapper.toDto(entity)).thenReturn(dto);
        assertThat(ruleSetService.deprecate(1L).getStatus()).isEqualTo(RuleSetStatus.DEPRECATED);
    }

    @Test
    void deprecate_rejectsNonActive() {
        RuleSet entity = RuleSet.builder().name("s1").status(RuleSetStatus.DRAFT).build();
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(entity));
        assertThatThrownBy(() -> ruleSetService.deprecate(1L)).isInstanceOf(BusinessException.class);
    }

    private static Rule rule(long id, RuleType type, int priority, String cond, RuleStatus status) {
        Rule r = Rule.builder().ruleSetId(1L).name("r" + id).ruleType(type).priority(priority)
                .conditionGroup(cond).status(status)
                .content("rule \"r" + id + "\" when then end")
                .build();
        r.setId(id);
        return r;
    }

    @Test
    void activate_rejectsConflictingRules() {
        RuleSet entity = RuleSet.builder().name("s1").status(RuleSetStatus.DRAFT).build();
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(entity));
        when(ruleRepository.findByRuleSetIdAndDeletedFalse(1L)).thenReturn(List.of(
                rule(1L, RuleType.PRICING, 500, "c", RuleStatus.ACTIVE),
                rule(2L, RuleType.PRICING, 500, "c", RuleStatus.DRAFT)));
        assertThatThrownBy(() -> ruleSetService.activate(1L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", "RULE_CONFLICT")
                .hasFieldOrPropertyWithValue("status", org.springframework.http.HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(entity.getStatus()).isEqualTo(RuleSetStatus.DRAFT);
        verify(ruleSetRepository, never()).save(any());
    }

    @Test
    void activate_allowsNonConflictingRules() {
        RuleSet entity = RuleSet.builder().name("s1").status(RuleSetStatus.DRAFT).build();
        RuleSetDto dto = RuleSetDto.builder().status(RuleSetStatus.ACTIVE).build();
        when(ruleSetRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(entity));
        when(ruleRepository.findByRuleSetIdAndDeletedFalse(1L)).thenReturn(List.of(
                rule(1L, RuleType.PRICING, 500, "c", RuleStatus.ACTIVE),
                rule(2L, RuleType.PRICING, 501, "c", RuleStatus.ACTIVE),
                rule(3L, RuleType.APPROVAL, 500, "c", RuleStatus.ACTIVE),
                rule(4L, RuleType.PRICING, 500, "other", RuleStatus.ACTIVE),
                rule(5L, RuleType.PRICING, 500, "c", RuleStatus.DISABLED)));
        when(ruleSetRepository.save(entity)).thenReturn(entity);
        when(ruleSetMapper.toDto(entity)).thenReturn(dto);
        assertThat(ruleSetService.activate(1L).getStatus()).isEqualTo(RuleSetStatus.ACTIVE);
    }
}
