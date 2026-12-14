package com.opencrm.crm.fields;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** DRG-901 / ADR-031 D-06: saved view rules without a database. */
@ExtendWith(MockitoExtension.class)
class SavedViewServiceTest {

    private static final String OWNER = "owner-oid";
    private static final String OTHER = "other-oid";

    @Mock
    private SavedViewStore store;

    @Mock
    private FieldRegistryStore fieldStore;

    private SavedViewService service;

    @BeforeEach
    void setUp() {
        service = new SavedViewService(store, fieldStore, new CurrentActor("service:crm-service", false));
        authenticatePerson(OWNER);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createStoresTheCallerAsOwnerAndAcceptsStandardAndActiveCustomKeys() {
        when(fieldStore.listDefinitions(FixtureTenants.A, FieldEntityKind.ORGANIZATION))
                .thenReturn(List.of(definition("region_code", null)));
        when(store.insert(any())).thenAnswer(invocation -> withId(invocation.getArgument(0), 7L));

        SavedViewResponse created = service.create(FixtureTenants.A, new SavedViewCreateRequest(
                FieldEntityKind.ORGANIZATION,
                "  My accounts  ",
                SavedViewVisibility.PRIVATE,
                List.of(new SavedViewCondition("region_code", SavedViewOperator.EQ, "EMEA")),
                new SavedViewSort("name", SavedViewSort.Direction.ASC),
                List.of("name", "industry", "region_code")));

        ArgumentCaptor<SavedViewStore.Row> row = ArgumentCaptor.forClass(SavedViewStore.Row.class);
        verify(store).insert(row.capture());
        assertThat(row.getValue().owner()).isEqualTo(OWNER);
        assertThat(row.getValue().createdBy()).isEqualTo(OWNER);
        assertThat(row.getValue().name()).isEqualTo("My accounts");
        assertThat(row.getValue().columnKeys()).containsExactly("name", "industry", "region_code");
        assertThat(created.id()).isEqualTo(7L);
        assertThat(created.owner()).isEqualTo(OWNER);
        assertThat(created.filter()).containsExactly(new SavedViewCondition("region_code", SavedViewOperator.EQ, "EMEA"));
        assertThat(created.sort()).isEqualTo(new SavedViewSort("name", SavedViewSort.Direction.ASC));
    }

    @Test
    void unknownColumnSortOrFilterKeysAreRejectedNotIgnored() {
        when(fieldStore.listDefinitions(FixtureTenants.A, FieldEntityKind.ORGANIZATION))
                .thenReturn(List.of(definition("old_code", Instant.parse("2026-11-01T00:00:00Z"))));

        assertUnknownField(request(List.of(), null, List.of("name", "no_such_field")));
        assertUnknownField(request(List.of(), new SavedViewSort("no_such_field", SavedViewSort.Direction.DESC),
                List.of("name")));
        assertUnknownField(request(List.of(new SavedViewCondition("no_such_field", SavedViewOperator.EQ, "x")), null,
                List.of("name")));
        // Archived custom fields are not offered to new views.
        assertUnknownField(request(List.of(), null, List.of("old_code")));
        verify(store, never()).insert(any());
    }

    @Test
    void conditionValuesMustMatchTheOperator() {
        when(fieldStore.listDefinitions(FixtureTenants.A, FieldEntityKind.ORGANIZATION)).thenReturn(List.of());

        assertThatThrownBy(() -> service.create(FixtureTenants.A, request(
                List.of(new SavedViewCondition("industry", SavedViewOperator.EQ, null)), null, List.of("name"))))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("SAVED_VIEW_INVALID_FILTER"));
        assertThatThrownBy(() -> service.create(FixtureTenants.A, request(
                List.of(new SavedViewCondition("industry", SavedViewOperator.IS_EMPTY, "x")), null, List.of("name"))))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("SAVED_VIEW_INVALID_FILTER"));
    }

    @Test
    void duplicateColumnsAreRejected() {
        when(fieldStore.listDefinitions(FixtureTenants.A, FieldEntityKind.ORGANIZATION)).thenReturn(List.of());

        assertThatThrownBy(() -> service.create(FixtureTenants.A, request(List.of(), null, List.of("name", "name"))))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("SAVED_VIEW_DUPLICATE_COLUMN"));
    }

    @Test
    void unknownTenantIsNotFoundBeforeAnyStoreCall() {
        assertThatThrownBy(() -> service.create("tenant-x", request(List.of(), null, List.of("name"))))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.list("tenant-x", FieldEntityKind.ORGANIZATION))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(store, fieldStore);
    }

    @Test
    void serviceCallersCannotOwnViews() {
        authenticateService();

        assertThatThrownBy(() -> service.create(FixtureTenants.A, request(List.of(), null, List.of("name"))))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo("SAVED_VIEW_PERSON_REQUIRED");
                });
        verifyNoInteractions(store);
    }

    @Test
    void listAndGetOnlyReturnOwnOrTenantSharedViews() {
        when(store.listVisible(FixtureTenants.A, FieldEntityKind.ORGANIZATION, OWNER))
                .thenReturn(List.of(row(1L, OWNER, SavedViewVisibility.PRIVATE)));
        assertThat(service.list(FixtureTenants.A, FieldEntityKind.ORGANIZATION)).extracting(savedViewResponse -> savedViewResponse.id())
                .containsExactly(1L);

        when(store.find(FixtureTenants.A, 2L)).thenReturn(Optional.of(row(2L, OTHER, SavedViewVisibility.PRIVATE)));
        assertThatThrownBy(() -> service.get(FixtureTenants.A, 2L)).isInstanceOf(ResourceNotFoundException.class);

        when(store.find(FixtureTenants.A, 3L)).thenReturn(Optional.of(row(3L, OTHER, SavedViewVisibility.TENANT)));
        assertThat(service.get(FixtureTenants.A, 3L).owner()).isEqualTo(OTHER);
    }

    @Test
    void onlyTheOwnerCanUpdateOrDelete() {
        when(store.find(FixtureTenants.A, 3L)).thenReturn(Optional.of(row(3L, OTHER, SavedViewVisibility.TENANT)));

        assertThatThrownBy(() -> service.delete(FixtureTenants.A, 3L))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo("SAVED_VIEW_OWNER_REQUIRED");
                });
        assertThatThrownBy(() -> service.update(FixtureTenants.A, 3L, update(0L)))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("SAVED_VIEW_OWNER_REQUIRED"));
        verify(store, never()).delete(anyString(), anyLong(), anyString());
        verify(store, never()).update(any(), anyLong());
    }

    @Test
    void staleVersionIsAConflict() {
        when(store.find(FixtureTenants.A, 4L)).thenReturn(Optional.of(row(4L, OWNER, SavedViewVisibility.PRIVATE)));
        when(fieldStore.listDefinitions(FixtureTenants.A, FieldEntityKind.ORGANIZATION)).thenReturn(List.of());
        when(store.update(any(), eq(5L))).thenReturn(false);

        assertThatThrownBy(() -> service.update(FixtureTenants.A, 4L, update(5L)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo("SAVED_VIEW_VERSION_CONFLICT");
                });
    }

    private void assertUnknownField(SavedViewCreateRequest request) {
        assertThatThrownBy(() -> service.create(FixtureTenants.A, request))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo("SAVED_VIEW_UNKNOWN_FIELD");
                });
    }

    private static SavedViewCreateRequest request(List<SavedViewCondition> filter, SavedViewSort sort,
                                                  List<String> columns) {
        return new SavedViewCreateRequest(FieldEntityKind.ORGANIZATION, "View", SavedViewVisibility.PRIVATE,
                filter, sort, columns);
    }

    private static SavedViewUpdateRequest update(long version) {
        return new SavedViewUpdateRequest("Renamed", SavedViewVisibility.TENANT, List.of(), null, List.of("name"),
                version);
    }

    private static SavedViewStore.Row row(long id, String owner, SavedViewVisibility visibility) {
        return new SavedViewStore.Row(id, FixtureTenants.A, FieldEntityKind.ORGANIZATION, owner, "View " + id,
                visibility, List.of(), null, List.of("name"), owner, owner, 0L);
    }

    private static SavedViewStore.Row withId(SavedViewStore.Row row, long id) {
        return new SavedViewStore.Row(id, row.tenant(), row.entity(), row.owner(), row.name(), row.visibility(),
                row.filter(), row.sort(), row.columnKeys(), row.createdBy(), row.updatedBy(), row.version());
    }

    private static FieldRows.Definition definition(String key, Instant archivedAt) {
        return new FieldRows.Definition(11L, FixtureTenants.A, FieldEntityKind.ORGANIZATION, key, "Label",
                FieldType.TEXT, false, true, true, 1, false, null, archivedAt, "a", "a", 0L);
    }

    private static void authenticatePerson(String oid) {
        Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject(oid).claim("oid", oid)
                .claim("scp", "user").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }

    private static void authenticateService() {
        Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject("agent-client").claim("idtyp", "app")
                .claim("azp", "enrichment-agent").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }
}
