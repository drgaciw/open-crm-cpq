package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.client.ProductServiceClient;
import com.opencrm.quote.event.QuoteEventPublisher;
import com.opencrm.quote.lineitem.BulkLineItemRemovalRequest;
import com.opencrm.quote.lineitem.GroupLinesRequest;
import com.opencrm.quote.lineitem.LineItemCreateRequest;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.lineitem.QuoteLineItemService;
import com.opencrm.quote.lineitem.QuoteTermExtensionAuditWriter;
import com.opencrm.quote.ramp.RampEscalatorExpander;
import com.opencrm.quote.ramp.RampExpandRequest;
import com.opencrm.quote.ramp.RampExtendRequest;
import com.opencrm.quote.ramp.RampPricingProperties;
import com.opencrm.quote.ramp.RampScheduleAttacher;
import com.opencrm.quote.ramp.RampScheduleGuard;
import com.opencrm.quote.ramp.RampScheduleQueryService;
import com.opencrm.security.CurrentActor;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mapstruct.factory.Mappers;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("Quote routes are scoped to the caller's tenant and account (DRG-955)")
class QuoteRouteVisibilityTest {

    private static final long QUOTE_ID = 42L;
    private static final long LINE_ID = 7L;
    private static final String NUMBER = "Q-A-1";

    private final QuoteRepository quotes = mock(QuoteRepository.class);
    private final QuoteLineItemRepository lines = mock(QuoteLineItemRepository.class);
    private final QuoteEventPublisher events = mock(QuoteEventPublisher.class);
    private final OutboxEventPublisher outbox = mock(OutboxEventPublisher.class);

    private final QuoteService quoteService = new QuoteService(quotes, Mappers.getMapper(QuoteMapper.class),
            mock(QuoteNumberGenerator.class), events, lines, mock(PricingServiceClient.class),
            mock(ProductServiceClient.class), new ObjectMapper(), outbox,
            new CurrentActor("service:quote-service", false), RampScheduleTestSupport.guard(lines, outbox));
    private final QuoteLineItemService lineService = new QuoteLineItemService(lines, quotes,
            mock(RampScheduleAttacher.class), mock(RampScheduleGuard.class),
            mock(QuoteTermExtensionAuditWriter.class), outbox);
    private final RampScheduleQueryService rampService = new RampScheduleQueryService(quotes,
            new RampPricingProperties(), mock(RampEscalatorExpander.class), lineService);

    private final EntityManager entityManager = mock(EntityManager.class);

    private Quote quote;

    enum Route {
        GET, GET_BY_NUMBER, UPDATE, DELETE, SUBMIT, APPROVE, REJECT, SEND, ACCEPT, EXPIRE, CANCEL, CLONE, CALCULATE,
        LIST_LINES, ADD_LINE, UPDATE_LINE, REMOVE_LINE, GROUP, BULK_REMOVE, EXTEND_SAVE, RAMP_EXPAND, RAMP_EXTEND
    }

    private Consumer<Route> invoke() {
        return route -> {
            switch (route) {
                case GET -> quoteService.getById(QUOTE_ID);
                case GET_BY_NUMBER -> quoteService.getByQuoteNumber(NUMBER);
                case UPDATE -> quoteService.update(QUOTE_ID, new QuoteUpdateRequest());
                case DELETE -> quoteService.delete(QUOTE_ID);
                case SUBMIT -> quoteService.submitForReview(QUOTE_ID);
                case APPROVE -> quoteService.approve(QUOTE_ID);
                case REJECT -> quoteService.reject(QUOTE_ID, "no");
                case SEND -> quoteService.send(QUOTE_ID);
                case ACCEPT -> quoteService.accept(QUOTE_ID);
                case EXPIRE -> quoteService.expire(QUOTE_ID);
                case CANCEL -> quoteService.cancel(QUOTE_ID);
                case CLONE -> quoteService.clone(QUOTE_ID);
                case CALCULATE -> quoteService.calculate(QUOTE_ID);
                case LIST_LINES -> lineService.getLineItems(QUOTE_ID);
                case ADD_LINE -> lineService.addLineItem(QUOTE_ID, new LineItemCreateRequest());
                case UPDATE_LINE -> lineService.updateLineItem(QUOTE_ID, LINE_ID, new LineItemCreateRequest());
                case REMOVE_LINE -> lineService.removeLineItem(QUOTE_ID, LINE_ID);
                case GROUP -> lineService.groupLines(QUOTE_ID, new GroupLinesRequest(List.of(LINE_ID), "g", 0L));
                case BULK_REMOVE -> lineService.bulkRemoveLineItems(QUOTE_ID,
                        new BulkLineItemRemovalRequest(List.of(LINE_ID), 0L));
                case EXTEND_SAVE -> lineService.persistExtendedRamp(QUOTE_ID, LINE_ID, 24, 0L, null);
                case RAMP_EXPAND -> rampService.expand(QUOTE_ID, new RampExpandRequest());
                case RAMP_EXTEND -> rampService.extend(QUOTE_ID, new RampExtendRequest());
            }
        };
    }

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(lineService, "entityManager", entityManager);
        quote = Quote.builder().id(QUOTE_ID).quoteNumber(NUMBER).name("A").tenantId("tenant-a")
                .customerExternalId("account-a").status(QuoteStatus.DRAFT).durationInMonths(12).currency("USD")
                .build();
        when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, "tenant-a")).thenReturn(Optional.of(quote));
        when(quotes.findByQuoteNumberAndDeletedFalse(NUMBER)).thenReturn(Optional.of(quote));
        when(quotes.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("another tenant gets not found and nothing is written")
    void anotherTenant(Route route) {
        signIn("tenant-b", null);
        assertNotFound(route);
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("another account gets not found and nothing is written")
    void anotherAccount(Route route) {
        signIn("tenant-a", "account-b");
        assertNotFound(route);
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("a quote without a tenant is not found for a token caller")
    void quoteWithoutTenant(Route route) {
        quote.setTenantId(null);
        when(quotes.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, "tenant-a")).thenReturn(Optional.empty());
        signIn("tenant-a", null);
        assertNotFound(route);
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    @DisplayName("a token without a tenant is refused")
    void tokenWithoutTenant(Route route) {
        signIn(null, null);
        assertTenantRequired(() -> invoke().accept(route));
        assertNothingWritten();
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"tenant-b,-", "tenant-a,account-b", "-,-"})
    @DisplayName("a sent quote cannot be accepted by a caller who cannot see it")
    void acceptSentQuote(String tenantId, String accountId) {
        quote.setStatus(QuoteStatus.SENT);
        signIn(tenantId, accountId);
        if (tenantId == null) {
            assertTenantRequired(() -> quoteService.accept(QUOTE_ID));
        } else {
            assertThatThrownBy(() -> quoteService.accept(QUOTE_ID)).isInstanceOf(ResourceNotFoundException.class);
        }
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.SENT);
        assertThat(quote.getAcceptedAt()).isNull();
        verify(quotes, never()).save(any());
        verifyNoInteractions(lines, events, outbox);
    }

    @Test
    @DisplayName("list refuses a token without a tenant")
    void listWithoutTenant() {
        signIn(null, null);
        assertTenantRequired(() -> quoteService.list(org.springframework.data.domain.Pageable.unpaged(),
                null, null, null));
    }

    @Test
    @DisplayName("the owning account still reads and changes its quote")
    void owner() {
        signIn("tenant-a", "account-a");
        assertThat(quoteService.getById(QUOTE_ID).getQuoteNumber()).isEqualTo(NUMBER);
        assertThat(quoteService.getByQuoteNumber(NUMBER).getQuoteNumber()).isEqualTo(NUMBER);
        assertThat(lineService.getLineItems(QUOTE_ID)).isEmpty();
        assertThat(quoteService.cancel(QUOTE_ID).getStatus()).isEqualTo(QuoteStatus.CANCELLED);
    }

    @Test
    @DisplayName("without a token behaviour is unchanged, including an empty line list for an unknown quote")
    void withoutToken() {
        quote.setTenantId(null);
        assertThat(quoteService.getById(QUOTE_ID).getQuoteNumber()).isEqualTo(NUMBER);
        assertThat(quoteService.getByQuoteNumber(NUMBER).getQuoteNumber()).isEqualTo(NUMBER);
        assertThat(lineService.getLineItems(999L)).isEmpty();
        assertThat(quoteService.cancel(QUOTE_ID).getStatus()).isEqualTo(QuoteStatus.CANCELLED);
    }

    @ParameterizedTest
    @EnumSource(value = Route.class, names = {"GROUP", "BULK_REMOVE"})
    @DisplayName("a service token cannot change lines of a quote without a tenant")
    void serviceTokenAndQuoteWithoutTenant(Route route) {
        quote.setTenantId(null);
        when(quotes.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, null)).thenReturn(Optional.of(quote));
        when(quotes.findByIdAndTenantIdAndDeletedFalse(QUOTE_ID, "tenant-a")).thenReturn(Optional.empty());

        signInService("tenant-a");
        assertNotFound(route);
        signInService(null);
        assertTenantRequired(() -> invoke().accept(route));
        assertNothingWritten();
    }

    private static void signInService(String tenantId) {
        Jwt.Builder jwt = Jwt.withTokenValue("test-token").header("alg", "none").subject("service")
                .claim("azp", "client").claim("idtyp", "app")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600));
        if (tenantId != null) {
            jwt.claim("tid", tenantId);
        }
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt.build(), List.of(new SimpleGrantedAuthority("ROLE_User"))));
    }

    private void assertNotFound(Route route) {
        assertThatThrownBy(() -> invoke().accept(route)).isInstanceOf(ResourceNotFoundException.class);
        assertNothingWritten();
    }

    private void assertTenantRequired(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(BusinessException.class, refused -> {
                    assertThat(refused.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(refused.getErrorCode()).isEqualTo("TENANT_REQUIRED");
                });
    }

    private void assertNothingWritten() {
        verify(quotes, never()).save(any());
        verifyNoInteractions(lines, events, outbox, entityManager);
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.DRAFT);
        assertThat(quote.isDeleted()).isFalse();
    }

    private static void signIn(String tenantId, String accountId) {
        Jwt.Builder jwt = Jwt.withTokenValue("test-token").header("alg", "none").subject("user").claim("scp", "cpq")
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
