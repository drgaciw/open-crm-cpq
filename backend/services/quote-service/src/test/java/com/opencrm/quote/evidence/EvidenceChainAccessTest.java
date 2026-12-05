package com.opencrm.quote.evidence;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.approval.ApprovalService;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.document.QuoteDocumentRepository;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.thymeleaf.TemplateEngine;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-312 security fix: the evidence chain and its export are scoped by the verified token's tenant ({@code tid})
 * and account ({@code account_id}) exactly like the approval reads, and a scope refusal is never turned into an
 * UNAVAILABLE link.
 */
@DisplayName("Evidence chain tenant and account isolation (DRG-312)")
class EvidenceChainAccessTest {

    private static final long QUOTE_ID = 42L;

    private QuoteRepository quotes;
    private QuoteLineItemRepository lines;
    private PricingServiceClient pricing;
    private ApprovalService approvals;
    private QuoteDocumentRepository documents;
    private EvidenceChainController controller;

    @BeforeEach
    void setUp() {
        quotes = mock(QuoteRepository.class);
        lines = mock(QuoteLineItemRepository.class);
        pricing = mock(PricingServiceClient.class);
        approvals = mock(ApprovalService.class);
        documents = mock(QuoteDocumentRepository.class);
        EvidenceChainService service = new EvidenceChainService(quotes, lines, pricing, approvals, documents,
                mock(TemplateEngine.class));
        controller = new EvidenceChainController(service);

        Quote quoteOfTenantAAccountA = Quote.builder().id(QUOTE_ID).quoteNumber("Q-A-1").tenantId("tenant-a")
                .customerExternalId("account-a").build();
        when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quoteOfTenantAAccountA));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, "tenant-a"))
                .thenReturn(Optional.of(quoteOfTenantAAccountA));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, "tenant-b")).thenReturn(Optional.empty());
        when(lines.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(anyLong())).thenReturn(List.of());
        when(pricing.getAuditTrail(any())).thenReturn(List.of());
        when(approvals.getByQuoteId(anyLong())).thenReturn(List.of());
        when(documents.findByQuoteIdAndDeletedFalse(anyLong())).thenReturn(List.of());
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("another tenant gets 404 for the chain and both exports, and nothing downstream is read")
    void crossTenantIsNotFound() {
        signIn("tenant-b", null);

        assertThatThrownBy(() -> controller.get(QUOTE_ID)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> controller.export(QUOTE_ID, "json")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> controller.export(QUOTE_ID, "pdf")).isInstanceOf(ResourceNotFoundException.class);
        verify(quotes, never()).findByIdAndDeletedFalse(anyLong());
        verify(pricing, never()).getAuditTrail(any());
        verify(lines, never()).findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(anyLong());
        verify(documents, never()).findByQuoteIdAndDeletedFalse(anyLong());
    }

    @Test
    @DisplayName("another account in the same tenant gets 404 for the chain and both exports")
    void crossAccountIsNotFound() {
        signIn("tenant-a", "account-b");

        assertThatThrownBy(() -> controller.get(QUOTE_ID)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> controller.export(QUOTE_ID, "json")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> controller.export(QUOTE_ID, "pdf")).isInstanceOf(ResourceNotFoundException.class);
        verify(pricing, never()).getAuditTrail(any());
    }

    @Test
    @DisplayName("a token without tid is refused with 403")
    void tokenWithoutTenantIsForbidden() {
        signIn(null, null);

        assertThatThrownBy(() -> controller.get(QUOTE_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    @DisplayName("the same tenant and account still get the chain and the JSON export")
    void sameTenantAndAccountWorks() {
        signIn("tenant-a", "account-a");

        assertThat(controller.get(QUOTE_ID).getData().quoteNumber()).isEqualTo("Q-A-1");
        assertThat(controller.export(QUOTE_ID, "json").getStatusCode().is2xxSuccessful()).isTrue();
    }

    @Test
    @DisplayName("a not-found or access refusal from the approval read propagates instead of becoming UNAVAILABLE")
    void approvalScopeRefusalPropagates() {
        signIn("tenant-a", "account-a");
        when(approvals.getByQuoteId(QUOTE_ID)).thenThrow(new ResourceNotFoundException("Quote", QUOTE_ID));
        assertThatThrownBy(() -> controller.get(QUOTE_ID)).isInstanceOf(ResourceNotFoundException.class);

        doThrow(new BusinessException("Tenant is not on the verified token", HttpStatus.FORBIDDEN, "TENANT_REQUIRED"))
                .when(approvals).getByQuoteId(QUOTE_ID);
        assertThatThrownBy(() -> controller.export(QUOTE_ID, "json"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    private static void signIn(String tenantId, String accountId) {
        Jwt.Builder jwt = Jwt.withTokenValue("test-token").header("alg", "none").subject("user")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600));
        if (tenantId != null) {
            jwt.claim("tid", tenantId);
        }
        if (accountId != null) {
            jwt.claim("account_id", accountId);
        }
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt.build(), List.of(new SimpleGrantedAuthority("ROLE_User"))));
    }
}
