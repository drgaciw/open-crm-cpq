package com.opencrm.pricing.procedure;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** Stores the ordered stage list as comma-separated names; position in the string is execution order. */
@Converter
public class StageListConverter implements AttributeConverter<List<ProcedureStageType>, String> {

    @Override
    public String convertToDatabaseColumn(List<ProcedureStageType> stages) {
        return stages.stream().map(item -> item.name()).collect(Collectors.joining(","));
    }

    @Override
    public List<ProcedureStageType> convertToEntityAttribute(String column) {
        return Arrays.stream(column.split(",")).map(ProcedureStageType::valueOf).toList();
    }
}
