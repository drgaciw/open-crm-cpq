package com.opencrm.crm.fields;

import java.util.List;

public record SavedViewResponse(
        Long id,
        String tenant,
        FieldEntityKind entity,
        String owner,
        String name,
        SavedViewVisibility visibility,
        List<SavedViewCondition> filter,
        SavedViewSort sort,
        List<String> columns,
        String createdBy,
        String updatedBy,
        long version) {
}
