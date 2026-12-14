package com.opencrm.pricing.allocation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.CannotSerializeTransactionException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
@RequiredArgsConstructor
class JdbcDealAllocationLedger implements DealAllocationLedger {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    @Override
    public void insert(String tenant, String actor, DealAllocation allocation) {
        try {
            int inserted = jdbc.update("""
                    INSERT INTO pricing.deal_allocations (tenant_id, quote_id, digest, accepted_by, allocation)
                    VALUES (?, ?, ?, ?, CAST(? AS jsonb)) ON CONFLICT DO NOTHING
                    """, tenant, allocation.quoteId(), allocation.digest(), actor,
                    json.writeValueAsString(allocation.accepted()));
            if (inserted == 0) throw conflict();
        } catch (CannotSerializeTransactionException concurrentAcceptance) {
            throw conflict();
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot record commercial allocation", ex);
        }
    }

    @Override
    public Optional<DealAllocation> consume(String tenant, String actor, String digest) {
        // The conditional update is the claim. A concurrent retry cannot return a second set of credits.
        return jdbc.query("""
                UPDATE pricing.deal_allocations SET reversed_by = ?, reversed_at = CURRENT_TIMESTAMP
                WHERE tenant_id = ? AND digest = ? AND reversed_at IS NULL
                RETURNING allocation
                """, (rs, row) -> {
            try {
                return json.readValue(rs.getString(1), DealAllocation.class);
            } catch (JsonProcessingException ex) {
                throw new IllegalStateException("Cannot restore commercial allocation", ex);
            }
        }, actor, tenant, digest).stream().findFirst();
    }

    private static BusinessException conflict() {
        return new BusinessException("Allocation already recorded or quote has an active concession",
                HttpStatus.CONFLICT, "ALLOCATION_CONFLICT");
    }
}
