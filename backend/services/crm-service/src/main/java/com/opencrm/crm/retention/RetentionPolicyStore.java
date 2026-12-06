package com.opencrm.crm.retention;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/** JDBC persistence for {@code crm.retention_policy} (V25). Every statement binds parameters. */
@Repository
public class RetentionPolicyStore {

    /** One configured window. {@code updatedAt}/{@code updatedBy} fall back to the create columns. */
    public record PolicyRow(RetentionRecordType recordType, int retentionDays, Instant updatedAt, String updatedBy) {
    }

    private static final RowMapper<PolicyRow> MAPPER = (rs, rowNum) -> {
        Timestamp updated = rs.getTimestamp("changed_at");
        return new PolicyRow(
                RetentionRecordType.valueOf(rs.getString("record_type")),
                rs.getInt("retention_days"),
                updated == null ? null : updated.toInstant(),
                rs.getString("changed_by"));
    };

    private static final String COLUMNS = """
            record_type, retention_days, COALESCE(updated_at, created_at) AS changed_at,
            COALESCE(updated_by, created_by) AS changed_by
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public RetentionPolicyStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<PolicyRow> findAll(String tenant) {
        return jdbc.query("SELECT " + COLUMNS + " FROM crm.retention_policy WHERE tenant = :tenant",
                new MapSqlParameterSource("tenant", tenant), MAPPER);
    }

    /** Creates or replaces the window for one tenant and record type. */
    public PolicyRow upsert(String tenant, RetentionRecordType recordType, int retentionDays, String actor) {
        String sql = """
                INSERT INTO crm.retention_policy (tenant, record_type, retention_days, created_by)
                VALUES (:tenant, :recordType, :days, :actor)
                ON CONFLICT (tenant, record_type) DO UPDATE
                   SET retention_days = EXCLUDED.retention_days,
                       updated_at = NOW(),
                       updated_by = :actor,
                       version = crm.retention_policy.version + 1
                RETURNING
                """ + COLUMNS;
        return jdbc.queryForObject(sql, new MapSqlParameterSource()
                .addValue("tenant", tenant)
                .addValue("recordType", recordType.name())
                .addValue("days", retentionDays)
                .addValue("actor", actor), MAPPER);
    }
}
