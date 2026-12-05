package com.opencrm.crm.fields;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * JDBC persistence for {@code crm.saved_view} (V23, ADR-031 D-06). Filter conditions and column keys are stored as
 * JSON text: they are view configuration, never queried by value, so this is not the JSON-per-record shape ADR-031
 * D-01 rejects. Every statement binds parameters; nothing is concatenated from request input.
 */
@Repository
public class SavedViewStore {

    public record Row(
            Long id,
            String tenant,
            FieldEntityKind entity,
            String owner,
            String name,
            SavedViewVisibility visibility,
            List<SavedViewCondition> filter,
            SavedViewSort sort,
            List<String> columnKeys,
            String createdBy,
            String updatedBy,
            long version) {
    }

    private static final String COLUMNS = """
            id, tenant, entity, owner, name, visibility, filter_spec, sort_key, sort_direction, column_keys,
            created_by, updated_by, version
            """;

    private static final TypeReference<List<SavedViewCondition>> CONDITIONS = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> KEYS = new TypeReference<>() {
    };

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final RowMapper<Row> rowMapper;

    public SavedViewStore(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.rowMapper = (rs, rowNum) -> {
            String sortKey = rs.getString("sort_key");
            return new Row(
                    rs.getLong("id"),
                    rs.getString("tenant"),
                    FieldEntityKind.fromStored(rs.getString("entity")),
                    rs.getString("owner"),
                    rs.getString("name"),
                    SavedViewVisibility.fromStored(rs.getString("visibility")),
                    objectMapper.readValue(rs.getString("filter_spec"), CONDITIONS),
                    sortKey == null ? null : new SavedViewSort(sortKey,
                            SavedViewSort.Direction.valueOf(rs.getString("sort_direction").toUpperCase(Locale.ROOT))),
                    objectMapper.readValue(rs.getString("column_keys"), KEYS),
                    rs.getString("created_by"),
                    rs.getString("updated_by"),
                    rs.getLong("version"));
        };
    }

    public Row insert(Row row) {
        String sql = """
                INSERT INTO crm.saved_view (
                    tenant, entity, owner, name, visibility, filter_spec, sort_key, sort_direction, column_keys,
                    created_by, updated_by
                ) VALUES (
                    :tenant, :entity, :owner, :name, :visibility, :filter, :sortKey, :sortDirection, :columns,
                    :actor, :actor
                )
                """;
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(sql, params(row).addValue("actor", row.createdBy()), keys, new String[]{"id"});
        long id = keys.getKey().longValue();
        return find(row.tenant(), id).orElseThrow();
    }

    public Optional<Row> find(String tenant, long id) {
        String sql = "SELECT " + COLUMNS + " FROM crm.saved_view WHERE tenant = :tenant AND id = :id";
        return jdbc.query(sql, new MapSqlParameterSource().addValue("tenant", tenant).addValue("id", id), rowMapper)
                .stream().findFirst();
    }

    /** The actor's own views plus views shared within the tenant. */
    public List<Row> listVisible(String tenant, FieldEntityKind entity, String actor) {
        String sql = "SELECT " + COLUMNS + """
                 FROM crm.saved_view
                 WHERE tenant = :tenant AND entity = :entity AND (owner = :actor OR visibility = 'tenant')
                 ORDER BY name, id
                """;
        return jdbc.query(sql, new MapSqlParameterSource()
                .addValue("tenant", tenant)
                .addValue("entity", entity.stored())
                .addValue("actor", actor), rowMapper);
    }

    /** Owner-scoped optimistic update. Returns false when the version is stale or the row is gone. */
    public boolean update(Row row, long expectedVersion) {
        String sql = """
                UPDATE crm.saved_view
                SET name = :name,
                    visibility = :visibility,
                    filter_spec = :filter,
                    sort_key = :sortKey,
                    sort_direction = :sortDirection,
                    column_keys = :columns,
                    updated_at = NOW(),
                    updated_by = :actor,
                    version = version + 1
                WHERE tenant = :tenant AND id = :id AND owner = :owner AND version = :expectedVersion
                """;
        return jdbc.update(sql, params(row)
                .addValue("id", row.id())
                .addValue("actor", row.updatedBy())
                .addValue("expectedVersion", expectedVersion)) == 1;
    }

    public boolean delete(String tenant, long id, String owner) {
        String sql = "DELETE FROM crm.saved_view WHERE tenant = :tenant AND id = :id AND owner = :owner";
        return jdbc.update(sql, new MapSqlParameterSource()
                .addValue("tenant", tenant)
                .addValue("id", id)
                .addValue("owner", owner)) == 1;
    }

    private MapSqlParameterSource params(Row row) {
        return new MapSqlParameterSource()
                .addValue("tenant", row.tenant())
                .addValue("entity", row.entity().stored())
                .addValue("owner", row.owner())
                .addValue("name", row.name())
                .addValue("visibility", row.visibility().stored())
                .addValue("filter", objectMapper.writeValueAsString(row.filter()))
                .addValue("sortKey", row.sort() == null ? null : row.sort().key())
                .addValue("sortDirection", row.sort() == null ? null
                        : row.sort().direction().name().toLowerCase(Locale.ROOT))
                .addValue("columns", objectMapper.writeValueAsString(row.columnKeys()));
    }
}
