package com.opencrm.quote.document;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.security.CurrentActor;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.context.IContext;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("Quote documents are scoped to the caller's tenant and account (DRG-952)")
class QuoteDocumentAccessTest {

    private static final long QUOTE_ID = 42L;
    private static final long DOCUMENT_ID = 11L;
    private static final byte[] PDF = "%PDF-test".getBytes(StandardCharsets.UTF_8);

    private final QuoteRepository quotes = mock(QuoteRepository.class);
    private final QuoteDocumentRepository documents = mock(QuoteDocumentRepository.class);
    private final QuoteLineItemRepository lines = mock(QuoteLineItemRepository.class);
    private final SpringTemplateEngine templates = mock(SpringTemplateEngine.class);
    private final QuoteDocumentController controller = new QuoteDocumentController(new QuoteDocumentService(
            documents, quotes, lines, templates, new CurrentActor("service:quote-service", false)));

    @BeforeEach
    void setUp() {
        Quote quote = Quote.builder().id(QUOTE_ID).quoteNumber("Q-A-1").tenantId("tenant-a")
                .customerExternalId("account-a").build();
        QuoteDocument document = QuoteDocument.builder().id(DOCUMENT_ID).quoteId(QUOTE_ID)
                .fileName("proposal.pdf").content(PDF).build();
        when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, "tenant-a")).thenReturn(Optional.of(quote));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, "tenant-b")).thenReturn(Optional.empty());
        when(lines.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(QUOTE_ID)).thenReturn(List.of());
        when(documents.findByQuoteIdAndDeletedFalse(QUOTE_ID)).thenReturn(List.of(document));
        when(documents.findByIdAndDeletedFalse(DOCUMENT_ID)).thenReturn(Optional.of(document));
        when(documents.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(templates.process(eq("quote-template"), any(IContext.class)))
                .thenReturn("<html><body>quote</body></html>");
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("generate is not found for another tenant")
    void generateForAnotherTenant() {
        signIn("tenant-b", null);
        assertNotVisible(() -> controller.generate(QUOTE_ID, DocumentType.PROPOSAL));
    }

    @Test
    @DisplayName("list is not found for another tenant")
    void listForAnotherTenant() {
        signIn("tenant-b", null);
        assertNotVisible(() -> controller.list(QUOTE_ID));
    }

    @Test
    @DisplayName("download is not found for another tenant")
    void downloadForAnotherTenant() {
        signIn("tenant-b", null);
        assertNotVisible(() -> controller.download(QUOTE_ID, DOCUMENT_ID));
    }

    @Test
    @DisplayName("generate is not found for another account")
    void generateForAnotherAccount() {
        signIn("tenant-a", "account-b");
        assertNotVisible(() -> controller.generate(QUOTE_ID, DocumentType.PROPOSAL));
    }

    @Test
    @DisplayName("list is not found for another account")
    void listForAnotherAccount() {
        signIn("tenant-a", "account-b");
        assertNotVisible(() -> controller.list(QUOTE_ID));
    }

    @Test
    @DisplayName("download is not found for another account")
    void downloadForAnotherAccount() {
        signIn("tenant-a", "account-b");
        assertNotVisible(() -> controller.download(QUOTE_ID, DOCUMENT_ID));
    }

    @Test
    @DisplayName("generate requires a tenant on the token")
    void generateWithoutTenant() {
        signIn(null, null);
        assertTenantRequired(() -> controller.generate(QUOTE_ID, DocumentType.PROPOSAL));
    }

    @Test
    @DisplayName("list requires a tenant on the token")
    void listWithoutTenant() {
        signIn(null, null);
        assertTenantRequired(() -> controller.list(QUOTE_ID));
    }

    @Test
    @DisplayName("download requires a tenant on the token")
    void downloadWithoutTenant() {
        signIn(null, null);
        assertTenantRequired(() -> controller.download(QUOTE_ID, DOCUMENT_ID));
    }

    @Test
    @DisplayName("the owner can still generate, list and download")
    void ownerKeepsAccess() {
        signIn("tenant-a", "account-a");
        assertOwnerAccess();
    }

    @Test
    @DisplayName("a token for the owning tenant without an account claim keeps access")
    void owningTenantWithoutAccountKeepsAccess() {
        signIn("tenant-a", null);
        assertOwnerAccess();
    }

    private void assertOwnerAccess() {
        assertThat(controller.generate(QUOTE_ID, DocumentType.PROPOSAL).getData().getQuoteId()).isEqualTo(QUOTE_ID);
        assertThat(controller.list(QUOTE_ID).getData()).hasSize(1);
        assertThat(controller.download(QUOTE_ID, DOCUMENT_ID).getBody()).isEqualTo(PDF);
    }

    private void assertNotVisible(ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Quote not found with identifier: %d", QUOTE_ID);
        verifyNoInteractions(documents, lines, templates);
    }

    private void assertTenantRequired(ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(BusinessException.class, error -> {
            assertThat(error.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(error.getErrorCode()).isEqualTo("TENANT_REQUIRED");
        });
        verifyNoInteractions(quotes, documents, lines, templates);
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
