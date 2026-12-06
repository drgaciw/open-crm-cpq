package com.opencrm.quote.version;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import jakarta.persistence.EntityManager;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/** DRG-450: revise and the version reads are scoped by the verified token's tenant and account. */
@DisplayName("DRG-450: quote version tenant and account isolation")
class QuoteVersionAccessTest {

    private static final long QUOTE_ID = 42L;

    private QuoteRepository quotes;
    private QuoteLineItemRepository lines;
    private QuoteVersionRepository versions;
    private EntityManager entityManager;
    private OutboxEventPublisher outbox;
    private QuoteVersionController controller;

    @BeforeEach
    void setUp() {
        quotes = mock(QuoteRepository.class);
        lines = mock(QuoteLineItemRepository.class);
        versions = mock(QuoteVersionRepository.class);
        entityManager = mock(EntityManager.class);
        outbox = mock(OutboxEventPublisher.class);
        controller = new QuoteVersionController(new QuoteVersionService(quotes, lines, versions, entityManager,
                new ObjectMapper(), outbox));
        Quote quoteOfTenantAAccountA = Quote.builder().id(QUOTE_ID).quoteNumber("Q-A-1").tenantId("tenant-a")
                .customerExternalId("account-a").version(0L).build();
        when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quoteOfTenantAAccountA));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, "tenant-a"))
                .thenReturn(Optional.of(quoteOfTenantAAccountA));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, "tenant-b")).thenReturn(Optional.empty());
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("another tenant gets 404 from all four routes, and nothing is read or written")
    void crossTenantIsNotFound() {
        signIn("tenant-b", null);

        assertEveryRouteNotFound();
    }

    @Test
    @DisplayName("another account in the same tenant gets 404 from all four routes")
    void crossAccountIsNotFound() {
        signIn("tenant-a", "account-b");

        assertEveryRouteNotFound();
    }

    @Test
    @DisplayName("a token without tid is refused with 403 TENANT_REQUIRED on all four routes")
    void tokenWithoutTenantIsForbidden() {
        signIn(null, null);

        assertTenantRequired(() -> controller.revise(QUOTE_ID, new ReviseQuoteRequest(0L, null)));
        assertTenantRequired(() -> controller.list(QUOTE_ID));
        assertTenantRequired(() -> controller.get(QUOTE_ID, 1));
        assertTenantRequired(() -> controller.compare(QUOTE_ID, 1, 1));
        verifyNoInteractions(quotes, lines, versions, entityManager, outbox);
    }

    @Test
    @DisplayName("the owning tenant and account can list the working version")
    void ownTenantWorks() {
        signIn("tenant-a", "account-a");

        assertThat(controller.list(QUOTE_ID).getData()).singleElement()
                .satisfies(v -> assertThat(v.current()).isTrue());
    }

    private void assertEveryRouteNotFound() {
        assertThatThrownBy(() -> controller.revise(QUOTE_ID, new ReviseQuoteRequest(0L, null)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> controller.list(QUOTE_ID)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> controller.get(QUOTE_ID, 1)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> controller.compare(QUOTE_ID, 1, 1)).isInstanceOf(ResourceNotFoundException.class);
        verify(quotes, never()).findByIdAndDeletedFalse(anyLong());
        verifyNoInteractions(lines, versions, entityManager, outbox);
    }

    private static void assertTenantRequired(ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class, ex -> {
            assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(ex.getErrorCode()).isEqualTo("TENANT_REQUIRED");
        });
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
