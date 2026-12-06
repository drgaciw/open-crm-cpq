package com.opencrm.quote.approval;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

/**
 * Quote-BFF body for {@code SubmitForApproval}. Tenant and quote version come from the quote row.
 * DRG-960 AC-4: the verdict and the breaches are derived on the server from EvaluateQuote. Any value sent in this body
 * is accepted for compatibility and ignored; only {@code matrixId} is read.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MatrixApprovalSubmitRequest {

    /** Ignored. The server evaluates the quote and uses its own verdict. */
    private String verdict;

    private Long matrixId;

    @Valid
    private List<Breach> breaches;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Breach {
        @NotNull
        private String breachType;
        private BigDecimal actual;
        private BigDecimal limit;
        @NotNull
        private BigDecimal amount;
        private String clauseCode;
    }
}
