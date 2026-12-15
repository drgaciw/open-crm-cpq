package com.opencrm.contract.commitment;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
class JdbcCommitmentLedger implements CommitmentLedger {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;

    @Override
    public void lock(UUID tenant, String agreement) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", _ -> null,
                "minimum-spend:" + tenant + ":" + agreement);
    }

    @Override
    public Optional<RecordedAgreement> recorded(UUID tenant, String agreement, int version, LocalDate start) {
        return jdbc.query("""
                SELECT candidate.snapshot, candidate.snapshot_version FROM commitment_agreements requested
                JOIN commitment_agreements candidate USING (tenant_id, agreement_id, period_start)
                WHERE requested.tenant_id = ? AND requested.agreement_id = ?
                  AND requested.agreement_version = ? AND requested.period_start = ?
                ORDER BY candidate.agreement_version DESC LIMIT 1
                """, (rs, _) -> decode(rs.getString(1), rs.getString(2), RecordedAgreement.class),
                tenant, agreement, version, start).stream().findFirst();
    }

    @Override
    public Optional<Settlement> latest(UUID tenant, String agreement) {
        return load("""
                SELECT evidence, evidence_version FROM commitment_settlements
                WHERE tenant_id = ? AND agreement_id = ?
                ORDER BY period_start DESC, revision DESC LIMIT 1
                """, tenant, agreement);
    }

    @Override
    public Optional<Settlement> latestForPeriod(UUID tenant, String agreement, LocalDate start) {
        return load("""
                SELECT evidence, evidence_version FROM commitment_settlements
                WHERE tenant_id = ? AND agreement_id = ? AND period_start = ?
                ORDER BY revision DESC LIMIT 1
                """, tenant, agreement, start);
    }

    @Override
    public Optional<Settlement> find(UUID tenant, String agreement, LocalDate start, int revision) {
        return load("""
                SELECT evidence, evidence_version FROM commitment_settlements
                WHERE tenant_id = ? AND agreement_id = ? AND period_start = ? AND revision = ?
                """, tenant, agreement, start, revision);
    }

    private Optional<Settlement> load(String sql, Object... args) {
        return jdbc.query(sql, (rs, _) -> decode(rs.getString(1), rs.getString(2), Settlement.class), args)
                .stream().findFirst();
    }

    private static <T> T decode(String json, String version, Class<T> type) {
        if (!"v1".equals(version)) throw new IllegalStateException("Unsupported commitment evidence version");
        return JSON.readValue(json, type);
    }

    @Override
    public void append(Settlement row) {
        var input = row.input();
        var agreement = input.agreement();
        int inserted = jdbc.update("""
                INSERT INTO commitment_settlements
                (tenant_id, agreement_id, period_start, revision, settlement_id, supersedes, evidence, evidence_version)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS json), 'v1')
                ON CONFLICT DO NOTHING
                """, row.tenant(), agreement.id(), agreement.start(), input.revision(), row.id(),
                input.supersedes(), JSON.writeValueAsString(row));
        if (inserted == 0) throw CommitmentLedger.conflict();

        // Stable acquisition order across concurrent agreements. Carried balances already have a claim.
        if (input.revision() == 1) {
            input.newCredits().stream().map(credit -> credit.id()).sorted()
                    .forEach(id -> claim(row, "GRANT", id));
        }
        row.result().lines().stream().filter(line -> line.reason() == MinimumSpend.Reason.ELIGIBLE)
                .forEach(line -> claim(row, "CHARGE", line.charge().id()));
    }

    private void claim(Settlement row, String kind, String source) {
        var a = row.input().agreement();
        int inserted = jdbc.update("""
                INSERT INTO commitment_source_claims
                (tenant_id, kind, source_id, agreement_id, period_start, revision)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, row.tenant(), kind, source, a.id(), a.start(), row.input().revision());
        if (inserted == 1) return;
        if (row.input().revision() == 1 || !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM commitment_source_claims
                WHERE tenant_id = ? AND kind = ? AND source_id = ? AND agreement_id = ? AND period_start = ?)
                """, Boolean.class, row.tenant(), kind, source, a.id(), a.start()))) {
            throw CommitmentLedger.conflict();
        }
    }
}
