package com.opencrm.crm.fields;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * ADR-031 D-06 saved views over the field registry. The owner is the current person caller.
 * Column, sort and filter keys must be standard keys or active custom keys of the same tenant and entity;
 * unknown keys are rejected, not ignored. Tenant ids are the registry's fixture tenants until the publication
 * authority in docs/uat/crm-field-registry-publication.md is decided.
 */
@Service
@Transactional
@RequiredArgsConstructor
public class SavedViewService {

    static final int MAX_CONDITIONS = 20;
    static final int MAX_COLUMNS = 50;

    private final SavedViewStore store;
    private final FieldRegistryStore fieldStore;
    private final CurrentActor currentActor;

    @Transactional(readOnly = true)
    public List<SavedViewResponse> list(String tenant, FieldEntityKind entity) {
        FixtureTenants.require(tenant);
        if (entity == null) {
            throw new BusinessException("Entity is required", HttpStatus.BAD_REQUEST, "FIELD_ENTITY_REQUIRED");
        }
        String actor = requirePerson();
        return store.listVisible(tenant, entity, actor).stream().map(SavedViewService::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public SavedViewResponse get(String tenant, long id) {
        FixtureTenants.require(tenant);
        return toResponse(requireVisible(tenant, id, requirePerson()));
    }

    public SavedViewResponse create(String tenant, SavedViewCreateRequest request) {
        FixtureTenants.require(tenant);
        String actor = requirePerson();
        List<SavedViewCondition> filter = request.filter() == null ? List.of() : List.copyOf(request.filter());
        validateKeys(tenant, request.entity(), filter, request.sort(), request.columns());
        SavedViewStore.Row row = new SavedViewStore.Row(null, tenant, request.entity(), actor,
                requireName(request.name()), request.visibility(), filter, request.sort(),
                List.copyOf(request.columns()), actor, actor, 0L);
        try {
            return toResponse(store.insert(row));
        } catch (DataIntegrityViolationException ex) {
            throw translate(ex);
        }
    }

    public SavedViewResponse update(String tenant, long id, SavedViewUpdateRequest request) {
        FixtureTenants.require(tenant);
        String actor = requirePerson();
        SavedViewStore.Row current = requireOwned(tenant, id, actor);
        List<SavedViewCondition> filter = request.filter() == null ? List.of() : List.copyOf(request.filter());
        validateKeys(tenant, current.entity(), filter, request.sort(), request.columns());
        SavedViewStore.Row next = new SavedViewStore.Row(current.id(), tenant, current.entity(), current.owner(),
                requireName(request.name()), request.visibility(), filter, request.sort(),
                List.copyOf(request.columns()), current.createdBy(), actor, current.version());
        boolean updated;
        try {
            updated = store.update(next, request.version());
        } catch (DataIntegrityViolationException ex) {
            throw translate(ex);
        }
        if (!updated) {
            throw new BusinessException("Saved view version is stale", HttpStatus.CONFLICT,
                    "SAVED_VIEW_VERSION_CONFLICT");
        }
        return toResponse(store.find(tenant, id).orElseThrow(() -> notFound(id)));
    }

    public void delete(String tenant, long id) {
        FixtureTenants.require(tenant);
        String actor = requirePerson();
        requireOwned(tenant, id, actor);
        if (!store.delete(tenant, id, actor)) {
            throw notFound(id);
        }
    }

    private String requirePerson() {
        Optional<Caller> caller = currentActor.caller();
        if (caller.filter(c -> c instanceof Caller.Service).isPresent()) {
            throw new BusinessException("Saved views belong to people, not services", HttpStatus.FORBIDDEN,
                    "SAVED_VIEW_PERSON_REQUIRED");
        }
        if (caller.isEmpty() && !currentActor.unverifiedCallersAllowed()) {
            throw new BusinessException("Current actor is missing", HttpStatus.UNAUTHORIZED, "ACTOR_REQUIRED");
        }
        return AgentFieldValueGuard.actorId(currentActor);
    }

    private SavedViewStore.Row requireVisible(String tenant, long id, String actor) {
        SavedViewStore.Row row = store.find(tenant, id).orElseThrow(() -> notFound(id));
        if (!row.owner().equals(actor) && row.visibility() != SavedViewVisibility.TENANT) {
            throw notFound(id);
        }
        return row;
    }

    private SavedViewStore.Row requireOwned(String tenant, long id, String actor) {
        SavedViewStore.Row row = requireVisible(tenant, id, actor);
        if (!row.owner().equals(actor)) {
            throw new BusinessException("Only the owner can change this saved view", HttpStatus.FORBIDDEN,
                    "SAVED_VIEW_OWNER_REQUIRED");
        }
        return row;
    }

    private void validateKeys(String tenant, FieldEntityKind entity, List<SavedViewCondition> filter,
                              SavedViewSort sort, List<String> columns) {
        Set<String> known = new HashSet<>();
        StandardFieldCatalog.forEntity(entity).forEach(field -> known.add(field.key()));
        fieldStore.listDefinitions(tenant, entity).stream()
                .filter(definition -> definition.archivedAt() == null)
                .forEach(definition -> known.add(definition.key()));

        Set<String> seen = new HashSet<>();
        for (String column : columns) {
            requireKnown(known, column);
            if (!seen.add(column)) {
                throw new BusinessException("Column is listed twice: " + column, HttpStatus.BAD_REQUEST,
                        "SAVED_VIEW_DUPLICATE_COLUMN");
            }
        }
        if (sort != null) {
            requireKnown(known, sort.key());
        }
        for (SavedViewCondition condition : filter) {
            requireKnown(known, condition.key());
            boolean hasValue = condition.value() != null && !condition.value().isBlank();
            if (condition.op().takesValue() != hasValue) {
                throw new BusinessException(condition.op().takesValue()
                        ? "Filter operator " + condition.op() + " needs a value"
                        : "Filter operator " + condition.op() + " takes no value",
                        HttpStatus.BAD_REQUEST, "SAVED_VIEW_INVALID_FILTER");
            }
        }
    }

    private static void requireKnown(Set<String> known, String key) {
        if (key == null || !known.contains(key)) {
            throw new BusinessException("Unknown field key: " + key, HttpStatus.BAD_REQUEST,
                    "SAVED_VIEW_UNKNOWN_FIELD");
        }
    }

    private static String requireName(String name) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException("Name is required", HttpStatus.BAD_REQUEST, "SAVED_VIEW_NAME_REQUIRED");
        }
        return trimmed;
    }

    private static ResourceNotFoundException notFound(long id) {
        return new ResourceNotFoundException("Saved view", id);
    }

    private static RuntimeException translate(DataIntegrityViolationException ex) {
        String message = Objects.toString(ex.getMostSpecificCause().getMessage(), "");
        if (message.contains("uq_saved_view_owner_name")) {
            return new BusinessException("You already have a saved view with this name", HttpStatus.CONFLICT,
                    "SAVED_VIEW_NAME_EXISTS");
        }
        return ex;
    }

    private static SavedViewResponse toResponse(SavedViewStore.Row row) {
        return new SavedViewResponse(row.id(), row.tenant(), row.entity(), row.owner(), row.name(), row.visibility(),
                row.filter(), row.sort(), row.columnKeys(), row.createdBy(), row.updatedBy(), row.version());
    }
}
