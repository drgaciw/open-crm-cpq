package com.opencrm.crm.retention;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * JDBC persistence for {@code crm.legal_hold} (V25). Every query is scoped by tenant. There is no delete: the table's
 * trigger refuses DELETE, and the only update is releasing an active hold once.
 */
@Repository
public class LegalHoldStore {

    /** One hold. {@code releasedAt == null} means it is active. */
    public record HoldRow(
            String holdId,
            String tenant,
            RetentionRecordType recordType,
            String recordId,
            String reason,
            String placedBy,
            Instant placedAt,
            String releasedBy,
            Instant releasedAt,
            String releaseReason) {

        public boolean active() {
            return releasedAt == null;
        }

        HoldRow released(String by, Instant at, String why) {
            return new HoldRow(holdId, tenant, recordType, recordId, reason, placedBy, placedAt, by, at, why);
        }
    }

    private static final String COLUMNS = """
            uuid, tenant, record_type, record_id, reason, placed_by, placed_at,
            released_by, released_at, release_reason
            """;

    private static final RowMapper<HoldRow> MAPPER = (rs, rowNum) -> new HoldRow(
            rs.getString("uuid"),
            rs.getString("tenant"),
            RetentionRecordType.valueOf(rs.getString("record_type")),
            rs.getString("record_id"),
            rs.getString("reason"),
            rs.getString("placed_by"),
            instant(rs.getTimestamp("placed_at")),
            rs.getString("released_by"),
            instant(rs.getTimestamp("released_at")),
            rs.getString("release_reason"));

    private final NamedParameterJdbcTemplate jdbc;

    public LegalHoldStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Inserts the hold unless the record already has an active hold in the tenant. Empty when one exists: the
     * partial unique index decides, so two concurrent placements produce one row and one event.
     */
    public Optional<HoldRow> insertIfAbsent(HoldRow hold) {
        String sql = """
                INSERT INTO crm.legal_hold (uuid, tenant, record_type, record_id, reason, placed_by, placed_at)
                VALUES (:uuid, :tenant, :recordType, :recordId, :reason, :placedBy, :placedAt)
                ON CONFLICT (tenant, record_type, record_id) WHERE released_at IS NULL DO NOTHING
                RETURNING
                """ + COLUMNS;
        List<HoldRow> rows = jdbc.query(sql, new MapSqlParameterSource()
                .addValue("uuid", hold.holdId())
                .addValue("tenant", hold.tenant())
                .addValue("recordType", hold.recordType().name())
                .addValue("recordId", hold.recordId())
                .addValue("reason", hold.reason())
                .addValue("placedBy", hold.placedBy())
                .addValue("placedAt", Timestamp.from(hold.placedAt())), MAPPER);
        return rows.stream().findFirst();
    }

    public Optional<HoldRow> findActive(String tenant, RetentionRecordType recordType, String recordId) {
        return jdbc.query("SELECT " + COLUMNS + """
                         FROM crm.legal_hold
                        WHERE tenant = :tenant AND record_type = :recordType AND record_id = :recordId
                          AND released_at IS NULL
                        """, new MapSqlParameterSource()
                        .addValue("tenant", tenant)
                        .addValue("recordType", recordType.name())
                        .addValue("recordId", recordId), MAPPER)
                .stream().findFirst();
    }

    public Optional<HoldRow> findByHoldId(String tenant, String holdId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM crm.legal_hold WHERE tenant = :tenant AND uuid = :uuid",
                        new MapSqlParameterSource().addValue("tenant", tenant).addValue("uuid", holdId), MAPPER)
                .stream().findFirst();
    }

    public List<HoldRow> list(String tenant, boolean activeOnly) {
        String sql = "SELECT " + COLUMNS + " FROM crm.legal_hold WHERE tenant = :tenant"
                + (activeOnly ? " AND released_at IS NULL" : "")
                + " ORDER BY placed_at DESC, id DESC";
        return jdbc.query(sql, new MapSqlParameterSource("tenant", tenant), MAPPER);
    }

    /** The subset of {@code recordIds} that has an active hold in the tenant. */
    public Set<String> activeRecordIds(String tenant, RetentionRecordType recordType, Collection<String> recordIds) {
        if (recordIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.queryForList("""
                SELECT record_id FROM crm.legal_hold
                 WHERE tenant = :tenant AND record_type = :recordType AND record_id IN (:recordIds)
                   AND released_at IS NULL
                """, new MapSqlParameterSource()
                .addValue("tenant", tenant)
                .addValue("recordType", recordType.name())
                .addValue("recordIds", recordIds), String.class));
    }

    /** Releases an active hold. Empty when it is not active in the tenant (or does not exist there). */
    public Optional<HoldRow> release(String tenant, String holdId, String releasedBy, String reason, Instant at) {
        String sql = """
                UPDATE crm.legal_hold
                   SET released_by = :releasedBy, released_at = :releasedAt, release_reason = :reason
                 WHERE tenant = :tenant AND uuid = :uuid AND released_at IS NULL
                RETURNING
                """ + COLUMNS;
        return jdbc.query(sql, new MapSqlParameterSource()
                        .addValue("tenant", tenant)
                        .addValue("uuid", holdId)
                        .addValue("releasedBy", releasedBy)
                        .addValue("releasedAt", Timestamp.from(at))
                        .addValue("reason", reason), MAPPER)
                .stream().findFirst();
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
