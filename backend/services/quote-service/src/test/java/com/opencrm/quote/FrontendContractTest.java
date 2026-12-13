package com.opencrm.quote;

import com.opencrm.security.test.FrontendContracts;
import com.opencrm.common.dto.ApiResponse;
import org.junit.jupiter.api.Test;
import com.opencrm.quote.approval.ApprovalRequestDto;
import com.opencrm.quote.approval.ApprovalStatus;
import com.opencrm.quote.approval.ApprovalTier;
import com.opencrm.quote.lineitem.QuoteLineItemDto;
import com.opencrm.quote.quote.QuoteContinuationRequest;
import com.opencrm.quote.quote.QuoteCreateRequest;
import com.opencrm.quote.quote.QuoteDto;
import com.opencrm.quote.quote.QuoteStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

class FrontendContractTest {
    @Test
    void controllerContractsMatchAngularInputs() throws Exception {
        var quote = QuoteDto.builder().id(17L).name("Annual seats").uuid("d7db8c57-63b1-4de8-8038-e586eecce0e1")
                        .status(QuoteStatus.DRAFT).customerExternalId("org-1").durationInMonths(12)
                        .createdAt(Instant.EPOCH).updatedAt(Instant.EPOCH).version(2L)
                        .lineItems(List.of(QuoteLineItemDto.builder().id(9L).productExternalId("seat")
                                .quantity(2).listPrice(new BigDecimal("99.125")).sourceSubscriptionLineUuid("line-1").build()))
                        .observedRevision(3L).subscriptionEffectiveDate(LocalDate.of(2026, 1, 1))
                        .continuationOperation(QuoteContinuationRequest.Operation.EXTENSION).build();
        var success = ApiResponse.success(quote);
        success.setTimestamp(Instant.EPOCH);
        var failure = ApiResponse.error("Stale approval", "STALE_APPROVAL_SUBMISSION", "fixture-17");
        failure.setTimestamp(Instant.EPOCH);
        FrontendContracts.snapshot("quote-service.success.fixture.json", success);
        FrontendContracts.snapshot("quote-service.failure.fixture.json", failure);
        FrontendContracts.verify("quote-service", quote,
                ApprovalRequestDto.builder().id(5L).quoteId(17L).tier(ApprovalTier.DEAL_DESK)
                        .status(ApprovalStatus.PENDING).build(),
                QuoteCreateRequest.builder().name("Annual seats").customerExternalId("org-1").build());
    }
}
