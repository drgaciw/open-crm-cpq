package com.opencrm.configuration.mapper;

import com.opencrm.configuration.dto.ConfigurationSessionDto;
import com.opencrm.configuration.session.ConfigurationSession;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValuePropertyMappingStrategy;

import java.util.List;

@Mapper(componentModel = "spring", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
public interface ConfigurationSessionMapper {

    // Services compute these fields for the requested operation.
    @Mapping(target = "skippedDefaults", ignore = true)
    @Mapping(target = "defaultsTruncated", ignore = true)
    @Mapping(target = "openViolations", ignore = true)
    @Mapping(target = "availableOptionIds", ignore = true)
    @Mapping(target = "newlyAvailableOptionIds", ignore = true)
    @Mapping(target = "newlyUnavailableOptionIds", ignore = true)
    @Mapping(target = "drift", ignore = true)
    ConfigurationSessionDto toDto(ConfigurationSession session);

    List<ConfigurationSessionDto> toDtoList(List<ConfigurationSession> sessions);
}
