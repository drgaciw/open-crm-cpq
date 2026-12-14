package com.opencrm.quote.dealroom;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteService;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("Deal room sharing, activity and acceptance capture (DRG-453)")
class DealRoomServiceTest {

    private static final long QUOTE_ID = 42L;
    private static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");

    private QuoteRepository quotes;
    private QuoteLineItemRepository lines;
    private DealRoomShareRepository shares;
    private DealRoomActivityRepository activities;
    private QuoteService quoteService;
    private DealRoomService service;
    private DealRoomController controller;
    private Quote quote;

    @BeforeEach
    void setUp() {
        quotes = mock(QuoteRepository.class);
        lines = mock(QuoteLineItemRepository.class);
        shares = mock(DealRoomShareRepository.class);
        activities = mock(DealRoomActivityRepository.class);
        quoteService = mock(QuoteService.class);
        service = new DealRoomService(quotes, lines, shares, activities, quoteService,
                new CurrentActor("service:quote-service", true));
        service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
        controller = new DealRoomController(service);

        quote = Quote.builder().id(QUOTE_ID).version(3L).quoteNumber("Q-A-1").name("A").tenantId("tenant-a")
                .customerExternalId("account-a").status(QuoteStatus.SENT).validUntil(LocalDate.of(2027, 1, 31))
                .build();
        when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, "tenant-a")).thenReturn(Optional.of(quote));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, "tenant-b")).thenReturn(Optional.empty());
        when(lines.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(anyLong())).thenReturn(List.of());
        when(shares.save(any())).thenAnswer(call -> {
            DealRoomShare share = call.getArgument(0);
            share.setId(7L);
            return share;
        });
        when(activities.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("share issues a token bound to the quote version, stores only its hash and revokes earlier tokens")
    void shareBindsTokenToQuoteVersion() {
        DealRoomShareDto result = service.share(QUOTE_ID);

        DealRoomShare stored = storedShare();
        assertThat(result.acceptanceToken()).hasSizeGreaterThanOrEqualTo(43);
        assertThat(result.quoteVersion()).isEqualTo(3L);
        assertThat(stored.getQuoteVersion()).isEqualTo(3L);
        assertThat(stored.getTenantId()).isEqualTo("tenant-a");
        assertThat(stored.getTokenHash()).hasSize(64).doesNotContain(result.acceptanceToken());
        assertThat(stored.getQuoteDigest()).hasSize(64);
        assertThat(stored.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(14)));
        assertThat(result.toString()).doesNotContain(result.acceptanceToken());
        verify(shares).revokeOpen(QUOTE_ID, NOW);
        assertThat(lastActivity().getType()).isEqualTo(DealRoomActivityType.SHARED);
    }

    @Test
    @DisplayName("the token never outlives the quote's validity period")
    void tokenExpiryIsCappedByValidity() {
        quote.setValidUntil(LocalDate.of(2026, 12, 6));

        assertThat(service.share(QUOTE_ID).expiresAt()).isEqualTo(Instant.parse("2026-12-07T00:00:00Z"));
    }

    @Test
    @DisplayName("only a SENT quote inside its validity period can be shared")
    void onlySentAndValidQuotesCanBeShared() {
        quote.setStatus(QuoteStatus.APPROVED);
        refused(() -> service.share(QUOTE_ID), "INVALID_STATUS_TRANSITION");

        quote.setStatus(QuoteStatus.SENT);
        quote.setValidUntil(LocalDate.of(2026, 12, 4));
        refused(() -> service.share(QUOTE_ID), "QUOTE_VALIDITY_EXPIRED");
        verify(shares, never()).save(any());
    }

    @Test
    @DisplayName("views and comments are recorded against the latest share with the server-side actor and listed")
    void viewsAndCommentsAreListed() {
        signIn("tenant-a", null);
        when(shares.findFirstByQuoteIdOrderByIdDesc(QUOTE_ID))
                .thenReturn(Optional.of(DealRoomShare.builder().id(7L).quoteId(QUOTE_ID).build()));

        DealRoomActivityDto view = service.recordView(QUOTE_ID);
        DealRoomActivityDto comment = service.comment(QUOTE_ID, "  Looks good  ");

        assertThat(view.type()).isEqualTo(DealRoomActivityType.VIEW);
        assertThat(view.actor()).isEqualTo("user");
        assertThat(view.shareId()).isEqualTo(7L);
        assertThat(comment.type()).isEqualTo(DealRoomActivityType.COMMENT);
        assertThat(comment.comment()).isEqualTo("Looks good");

        Pageable page = PageRequest.of(0, 50);
        when(activities.findByQuoteIdOrderByOccurredAtDescIdDesc(QUOTE_ID, page)).thenReturn(new PageImpl<>(List.of(
                DealRoomActivity.builder().id(2L).quoteId(QUOTE_ID).shareId(7L).type(DealRoomActivityType.COMMENT)
                        .actor("user").comment("Looks good").occurredAt(NOW).build(),
                DealRoomActivity.builder().id(1L).quoteId(QUOTE_ID).shareId(7L).type(DealRoomActivityType.VIEW)
                        .actor("user").occurredAt(NOW).build())));
        assertThat(controller.activity(QUOTE_ID, page).getData().getContent())
                .extracting(dealRoomActivity -> dealRoomActivity.type())
                .containsExactly(DealRoomActivityType.COMMENT, DealRoomActivityType.VIEW);
    }

    @Test
    @DisplayName("a quote that was never shared has no deal room to view or comment in")
    void unsharedQuoteHasNoDealRoom() {
        when(shares.findFirstByQuoteIdOrderByIdDesc(QUOTE_ID)).thenReturn(Optional.empty());

        refused(() -> service.recordView(QUOTE_ID), "DEAL_ROOM_NOT_SHARED");
        refused(() -> service.comment(QUOTE_ID, "hi"), "DEAL_ROOM_NOT_SHARED");
        verify(activities, never()).save(any());
    }

    @Test
    @DisplayName("a valid token is consumed before the quote is accepted through the existing accept path")
    void captureAcceptanceConsumesThenAccepts() {
        Issued issued = shareAndFind();
        when(shares.consume(7L, "service:quote-service", NOW)).thenReturn(1);

        service.captureAcceptance(QUOTE_ID, issued.token());

        InOrder order = inOrder(shares, quoteService);
        order.verify(shares).consume(7L, "service:quote-service", NOW);
        order.verify(quoteService).accept(QUOTE_ID);
        assertThat(lastActivity().getType()).isEqualTo(DealRoomActivityType.ACCEPTED);
    }

    @Test
    @DisplayName("a used token is refused, including when a concurrent caller used it first")
    void tokenIsSingleUse() {
        Issued issued = shareAndFind();
        when(shares.consume(anyLong(), any(), any())).thenReturn(0);
        refused(() -> service.captureAcceptance(QUOTE_ID, issued.token()), "ACCEPTANCE_TOKEN_CONSUMED");

        issued.share().setConsumedAt(NOW);
        refused(() -> service.captureAcceptance(QUOTE_ID, issued.token()), "ACCEPTANCE_TOKEN_CONSUMED");
        verify(quoteService, never()).accept(anyLong());
    }

    @Test
    @DisplayName("unknown, revoked and expired tokens are refused")
    void unusableTokensAreRefused() {
        Issued issued = shareAndFind();

        refused(() -> service.captureAcceptance(QUOTE_ID, "not-the-token"), "ACCEPTANCE_TOKEN_INVALID");
        issued.share().setRevokedAt(NOW);
        refused(() -> service.captureAcceptance(QUOTE_ID, issued.token()), "ACCEPTANCE_TOKEN_REVOKED");
        issued.share().setRevokedAt(null);
        service.setClock(Clock.fixed(NOW.plus(Duration.ofDays(15)), ZoneOffset.UTC));
        refused(() -> service.captureAcceptance(QUOTE_ID, issued.token()), "ACCEPTANCE_TOKEN_EXPIRED");
        verify(quoteService, never()).accept(anyLong());
    }

    @Test
    @DisplayName("a token does not carry over to another version or changed commercial content of the quote")
    void tokenIsBoundToTheQuoteVersion() {
        Issued issued = shareAndFind();

        quote.setVersion(4L);
        refused(() -> service.captureAcceptance(QUOTE_ID, issued.token()), "ACCEPTANCE_TOKEN_STALE_VERSION");
        quote.setVersion(3L);
        quote.setDurationInMonths(24);
        refused(() -> service.captureAcceptance(QUOTE_ID, issued.token()), "ACCEPTANCE_TOKEN_STALE_VERSION");
        verify(shares, never()).consume(anyLong(), any(), any());
        verify(quoteService, never()).accept(anyLong());
    }

    @Test
    @DisplayName("another tenant and another account get 404 on every endpoint and touch no deal room data")
    void crossTenantAndCrossAccountAreNotFound() {
        for (String[] caller : new String[][]{{"tenant-b", null}, {"tenant-a", "account-b"}}) {
            signIn(caller[0], caller[1]);
            everyEndpoint().forEach(call -> assertThatThrownBy(call::run)
                    .isInstanceOf(ResourceNotFoundException.class));
        }
        verify(quotes, never()).findByIdAndDeletedFalse(anyLong());
        verifyNoInteractions(shares, activities, quoteService, lines);
    }

    @Test
    @DisplayName("a JWT without tid is refused with 403 on every endpoint")
    void tokenWithoutTenantIsForbidden() {
        signIn(null, null);

        everyEndpoint().forEach(call -> assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getErrorCode()).isEqualTo("TENANT_REQUIRED");
                }));
        verifyNoInteractions(shares, activities, quoteService, lines);
    }

    private List<Runnable> everyEndpoint() {
        return List.of(
                () -> controller.share(QUOTE_ID),
                () -> controller.recordView(QUOTE_ID),
                () -> controller.comment(QUOTE_ID, new DealRoomCommentRequest("hi")),
                () -> controller.activity(QUOTE_ID, PageRequest.of(0, 50)),
                () -> controller.captureAcceptance(QUOTE_ID, new CaptureAcceptanceRequest("token")));
    }

    private record Issued(String token, DealRoomShare share) {
    }

    private Issued shareAndFind() {
        String token = service.share(QUOTE_ID).acceptanceToken();
        DealRoomShare share = storedShare();
        when(shares.findByTokenHashAndQuoteId(share.getTokenHash(), QUOTE_ID)).thenReturn(Optional.of(share));
        return new Issued(token, share);
    }

    private DealRoomShare storedShare() {
        ArgumentCaptor<DealRoomShare> captor = ArgumentCaptor.forClass(DealRoomShare.class);
        verify(shares).save(captor.capture());
        return captor.getValue();
    }

    private DealRoomActivity lastActivity() {
        ArgumentCaptor<DealRoomActivity> captor = ArgumentCaptor.forClass(DealRoomActivity.class);
        verify(activities, atLeastOnce()).save(captor.capture());
        return captor.getValue();
    }

    private static void refused(Runnable call, String errorCode) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(errorCode));
    }

    private static void signIn(String tenantId, String accountId) {
        Jwt.Builder jwt = Jwt.withTokenValue("test-token").header("alg", "none").subject("user")
                .claim("oid", "user")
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
