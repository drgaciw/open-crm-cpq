package com.opencrm.pricing.allocation;

import com.opencrm.pricing.pooling.PoolEvidence;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Commercial concessions only. Amounts are extended, rates are fractions; a null rate is not applicable. */
public record DealAllocation(String quoteId, String version, String currency, String digest, Status status,
                             BigDecimal requested, BigDecimal available, BigDecimal shortfall,
                             List<String> routes, List<Share> shares) {
    public enum Status { PROPOSED, BLOCKED, REQUIRES_APPROVAL, ACCEPTED }

    DealAllocation accepted() {
        return new DealAllocation(quoteId, version, currency, digest, Status.ACCEPTED,
                requested, available, shortfall, routes, shares);
    }

    public record Reversal(String quoteId, String version, String currency, String digest, List<Credit> shares) {}
    public record Credit(String lineId, LocalDate period, BigDecimal discount) {}

    /** Target net covers the whole quote, including amounts that cannot be discounted. */
    public record Request(@NotBlank String quoteId, @NotBlank String version,
                          BigDecimal concession, BigDecimal targetNet) {}

    public record Acceptance(@Valid @NotNull Request request, @NotNull @Pattern(regexp = "[a-f0-9]{64}") String digest) {}

    public record Share(String lineId, LocalDate period, BigDecimal discount, BigDecimal net,
                        BigDecimal erosion, BigDecimal discretionary, List<String> reasons, PoolEvidence before) {}
}
