package com.opencrm.pricing.guidance;

import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface GuidanceBandMapper {
    GuidanceBandDto toDto(GuidanceBand band);
}
