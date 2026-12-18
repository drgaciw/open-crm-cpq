package com.opencrm.quote.approval;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.approval.suggestion.ApprovalTierSuggestionDto;
import com.opencrm.quote.approval.suggestion.ApprovalTierSuggestionService;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.quote.QuoteConfigurationPreflight;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.jev.JevClient;
import com.opencrm.jev.advisory.JevAdvisoryRunner;
import com.opencrm.jev.shadow.JevDecisionLogStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** DRG-962: the quote routes that checked tenant only, or nothing, now follow the QuoteVisibility rule. */
@DisplayName("Remaining quote routes use the caller's tenant scope (DRG-962)")
class QuoteScopingGapsTest {

    private final QuoteRepository quotes = mock(QuoteRepository.class);
    private final ApprovalRoutingClient routing = mock(ApprovalRoutingClient.class);

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static Quote quote(String tenant, String account) {
        Quote quote = Quote.builder().quoteNumber("Q-42").name("Acme").customerExternalId(account)
                .status(QuoteStatus.DRAFT).build();
        quote.setId(42L);
        quote.setTenantId(tenant);
        quote.setVersion(3L);
        return quote;
    }

    private static void signIn(String tenant, String account, String authority) {
        Jwt.Builder jwt = Jwt.withTokenValue("t").header("alg", "none").subject("desk-oid").claim("oid", "desk-oid")
                .claim("scp", "access_as_user").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600));
        if (tenant != null) jwt.claim("tid", tenant);
        if (account != null) jwt.claim("account_id", account);
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt.build(), List.of(new SimpleGrantedAuthority(authority))));
    }

    // ---- policy exception ----

    private com.opencrm.quote.approval.RecordQuotePolicyExceptionRequest exceptionRequest() {
        return RecordQuotePolicyExceptionRequest.builder().policyId(7L).quoteVersion(3L).justification("one-off")
                .expiresAt(Instant.parse("2026-12-01T00:00:00Z")).build();
    }

    @Test
    @DisplayName("policy exception: another tenant's quote and a quote without a tenant are not found")
    void policyExceptionIsScoped() {
        QuotePolicyExceptionService service = new QuotePolicyExceptionService(quotes, routing);

        signIn("tenant-a", null, "ROLE_DEAL_DESK");
        when(quotes.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote("tenant-b", "acct-a")));
        assertThatThrownBy(() -> service.record(42L, exceptionRequest())).isInstanceOf(ResourceNotFoundException.class);

        signIn("tenant-a", null, "ROLE_DEAL_DESK");
        Quote untenanted = quote(null, "acct-a");
        when(quotes.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(untenanted));
        assertThatThrownBy(() -> service.record(42L, exceptionRequest())).isInstanceOf(ResourceNotFoundException.class);

        verify(routing, never()).recordPolicyException(any());
    }

    // ---- policy evaluation ----

    @Test
    @DisplayName("policy evaluation: another tenant's quote and a quote without a tenant are not found")
    void policyEvaluationIsScoped() {
        QuotePolicyEvaluation evaluation = mock(QuotePolicyEvaluation.class);
        ApprovalService service = new ApprovalService(
                org.mockito.Mockito.mock(QuoteConfigurationPreflight.class),
                mock(ApprovalRequestRepository.class), quotes, routing, true,
                mock(com.opencrm.quote.ramp.RampScheduleGuard.class), evaluation);

        signIn("tenant-a", null, "ROLE_CPQ_USER");
        when(quotes.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote("tenant-b", "acct-a")));
        assertThatThrownBy(() -> service.evaluatePolicy(42L)).isInstanceOf(ResourceNotFoundException.class);

        signIn("tenant-a", null, "ROLE_CPQ_USER");
        when(quotes.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote(null, "acct-a")));
        assertThatThrownBy(() -> service.evaluatePolicy(42L)).isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(evaluation);
    }

    // ---- tier suggestion ----

    @Test
    @DisplayName("tier suggestion: a quote outside the caller's scope reads as unavailable")
    void tierSuggestionIsScoped() {
        JevClient jev = mock(JevClient.class);
        when(jev.active(any())).thenReturn(true);
        JevDecisionLogStore log = mock(JevDecisionLogStore.class);
        ApprovalTierSuggestionService service = new ApprovalTierSuggestionService(
                quotes, jev, mock(JevAdvisoryRunner.class), log, true);
        signIn("tenant-a", null, "ROLE_CPQ_USER");
        when(quotes.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote("tenant-b", "acct-a")));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(42L, "tenant-a")).thenReturn(Optional.empty());

        assertThat(service.suggest(42L).status()).isEqualTo(ApprovalTierSuggestionDto.Status.UNAVAILABLE);
        verifyNoInteractions(log);
    }
}
