package com.opencrm.quote.evidence;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CapabilityEvidenceBinding;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.PricingRuleOutcomeLineage;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.RecordCommercialDecisionCommand;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-612 commercial-decision audit quote tenant and account isolation")
class CommercialDecisionAuditAccessTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final Instant T0 = Instant.parse("2026-12-12T14:00:00Z");

    private QuoteRepository quotes;
    private CommercialDecisionAuditService service;

    @BeforeEach
    void setUp() {
        quotes = mock(QuoteRepository.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<CommercialDecisionAuditRepository> repoProvider = mock(ObjectProvider.class);
        when(repoProvider.getIfAvailable()).thenReturn(null);
        @SuppressWarnings("unchecked")
        ObjectProvider<QuoteRepository> quoteProvider = mock(ObjectProvider.class);
        when(quoteProvider.getIfAvailable()).thenReturn(quotes);
        service = new CommercialDecisionAuditService(repoProvider, quoteProvider, Clock.fixed(T0, ZoneOffset.UTC));

        Quote quote = Quote.builder().id(42L).quoteNumber("Q-ACC-1").tenantId(TENANT_A)
                .customerExternalId("account-a").build();
        quote.setUuid("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        when(quotes.findByQuoteNumberAndDeletedFalse("Q-ACC-1")).thenReturn(Optional.of(quote));
        when(quotes.findByIdAndDeletedFalse(42L)).thenReturn(Optional.of(quote));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(42L, TENANT_A)).thenReturn(Optional.of(quote));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(42L, TENANT_B)).thenReturn(Optional.empty());
        when(quotes.findByUuidAndDeletedFalse("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")).thenReturn(Optional.of(quote));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("another tenant and another account get 404 for trace and replay")
    void crossTenantAndAccountAreNotFound() {
        signIn(TENANT_A, "account-a");
        service.recordDecision(TENANT_A, "desk-1", command());

        signIn(TENANT_B, null);
        assertThatThrownBy(() -> service.traceByImmutableIds(TENANT_B, "Q-ACC-1", 1))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.replayRevision(TENANT_B, "Q-ACC-1", 1))
                .isInstanceOf(ResourceNotFoundException.class);

        signIn(TENANT_A, "account-b");
        assertThatThrownBy(() -> service.traceByImmutableIds(TENANT_A, "Q-ACC-1", 1))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.replayRevision(TENANT_A, "Q-ACC-1", 1))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("the owning tenant and account can trace the recorded revision")
    void owningAccountCanTrace() {
        signIn(TENANT_A, "account-a");
        service.recordDecision(TENANT_A, "desk-1", command());
        assertThat(service.traceByImmutableIds(TENANT_A, "Q-ACC-1", 1).complete()).isTrue();
    }

    @Test
    @DisplayName("subjectType OTHER cannot skip account isolation or return another account's duplicate audit")
    void unsupportedSubjectTypeCannotBypassAccountIsolation() {
        signIn(TENANT_A, "account-a");
        service.recordDecision(TENANT_A, "desk-1", command());

        signIn(TENANT_A, "account-b");
        RecordCommercialDecisionCommand bypass = new RecordCommercialDecisionCommand(
                "scope-emea", "OTHER", "Q-ACC-1", 1, "RENEW", T0,
                "trace-acc", "f".repeat(64), "rubric-v1", "1".repeat(64),
                "jev-eval-1", "cal-v1", "eval-acc", "adv-acc",
                new PricingRuleOutcomeLineage("calc-acc", "POL-1", "v1", "EXCESS_ONLY",
                        List.of("RULE-1"), "c".repeat(64), "d".repeat(64)),
                "verdict-acc", "auth-acc", "line-acc",
                new CapabilityEvidenceBinding(
                        "cap-v2", "REST_TLS", "ENTERPRISE",
                        "typesafe/jev", "typesafe/jev",
                        "jev-1.13", "jev-1.13", true,
                        "e".repeat(64), List.of()));
        assertThatThrownBy(() -> service.recordDecision(TENANT_A, "desk-1", bypass))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo("UNSUPPORTED_SUBJECT_TYPE");
                });
    }

    private static RecordCommercialDecisionCommand command() {
        return new RecordCommercialDecisionCommand(
                "scope-emea", "QUOTE", "Q-ACC-1", 1, "RENEW", T0,
                "trace-acc", "f".repeat(64), "rubric-v1", "1".repeat(64),
                "jev-eval-1", "cal-v1", "eval-acc", "adv-acc",
                new PricingRuleOutcomeLineage("calc-acc", "POL-1", "v1", "EXCESS_ONLY",
                        List.of("RULE-1"), "c".repeat(64), "d".repeat(64)),
                "verdict-acc", "auth-acc", "line-acc",
                new CapabilityEvidenceBinding(
                        "cap-v2", "REST_TLS", "ENTERPRISE",
                        "typesafe/jev", "typesafe/jev",
                        "jev-1.13", "jev-1.13", true,
                        "e".repeat(64), List.of()));
    }

    private static void signIn(String tenantId, String accountId) {
        Jwt.Builder jwt = Jwt.withTokenValue("test-jwt").header("alg", "none").subject("user-1")
                .issuedAt(T0).expiresAt(T0.plusSeconds(3600));
        if (tenantId != null) {
            jwt.claim("tid", tenantId);
        }
        if (accountId != null) {
            jwt.claim("account_id", accountId);
        }
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt.build(), List.of(new SimpleGrantedAuthority("ROLE_DealDesk"))));
    }
}
