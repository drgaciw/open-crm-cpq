package com.opencrm.contract.mapper;

import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.dto.SubscriptionDto;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValuePropertyMappingStrategy;

import java.util.List;

@Mapper(componentModel = "spring", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
public interface SubscriptionMapper {

    // SubscriptionDetailService adds these only for single-subscription reads.
    @Mapping(target = "termMonths", ignore = true)
    @Mapping(target = "lines", ignore = true)
    @Mapping(target = "rampSchedule", ignore = true)
    SubscriptionDto toDto(Subscription subscription);

    List<SubscriptionDto> toDtoList(List<Subscription> subscriptions);
}
