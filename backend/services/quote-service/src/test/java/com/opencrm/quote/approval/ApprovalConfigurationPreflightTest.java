package com.opencrm.quote.approval;

import com.opencrm.common.dto.ConfigurationValidationResult;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.ProductServiceClient;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.quote.QuoteConfigurationPreflight;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.quote.QuoteTenantResolver;
import com.opencrm.quote.ramp.RampScheduleGuard;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class ApprovalConfigurationPreflightTest {
    private final QuoteRepository quotes = mock(QuoteRepository.class);
    private final ApprovalRoutingClient routing = mock(ApprovalRoutingClient.class);
    private final QuotePolicyEvaluation policy = mock(QuotePolicyEvaluation.class);
    private final ProductServiceClient products = mock(ProductServiceClient.class);

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void unavailableConfigurationLeavesDraftUntouched(boolean matrix) {
        when(products.validateConfiguration(List.of(23L))).thenThrow(
                new BusinessException("Try again later", HttpStatus.BAD_GATEWAY, "CONFIGURATION_VALIDATE_UNAVAILABLE"));
        assertRefused(matrix, "CONFIGURATION_VALIDATE_UNAVAILABLE");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void invalidConfigurationCannotOpenAnApproval(boolean matrix) {
        when(products.validateConfiguration(List.of(23L))).thenReturn(
                ConfigurationValidationResult.builder().valid(false).build());
        assertRefused(matrix, "CONFIGURATION_PREFLIGHT_FAILED");
    }

    private void assertRefused(boolean matrix, String code) {
        Quote quote = Quote.builder().id(7L).status(QuoteStatus.DRAFT).tenantId("tenant-a")
                .lineItems(List.of(QuoteLineItem.builder().productExternalId("23").build())).build();
        quote.setVersion(3L);
        when(policy.evaluate(quote)).thenThrow(new AssertionError("Reached policy evaluation before configuration passed"));
        when(quotes.findByIdAndDeletedFalse(7L)).thenReturn(Optional.of(quote));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(7L, "tenant-a")).thenReturn(Optional.of(quote));
        try (var tenant = mockStatic(QuoteTenantResolver.class)) {
            tenant.when(QuoteTenantResolver::currentTenantId).thenReturn("tenant-a");
            assertThatThrownBy(() -> {
                if (matrix) {
                    new ApprovalMatrixBff(
                            new QuoteConfigurationPreflight(products),
                            quotes, routing, policy)
                            .submitForApproval(7L, MatrixApprovalSubmitRequest.builder().build());
                } else {
                    new ApprovalService(
                            new QuoteConfigurationPreflight(products),
                            mock(ApprovalRequestRepository.class), quotes, routing,
                            false, mock(RampScheduleGuard.class), policy)
                            .submitForApproval(7L, ApprovalSubmitRequest.builder().expectedVersion(3L).build());
                }
            }).isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getErrorCode()).isEqualTo(code));
        }
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.DRAFT);
        verify(quotes, never()).save(any());
        verifyNoInteractions(routing, policy);
    }
}
