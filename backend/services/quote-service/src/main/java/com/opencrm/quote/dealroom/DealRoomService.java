package com.opencrm.quote.dealroom;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.approval.QuoteVisibility;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteDto;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteService;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.ramp.RampPricingSnapshot;
import com.opencrm.security.CurrentActor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;

/**
 * DRG-453 / BC-05-07. ShareToDealRoom, GetDealRoomActivity and CaptureAcceptance for an authenticated caller. Every
 * operation first resolves the quote through {@link QuoteVisibility}, so another tenant's or account's quote is a 404
 * and a token without {@code tid} a 403. Acceptance goes through {@link QuoteService#accept}, which stays the single
 * emitter of {@code QuoteAccepted}.
 */
@Service
@Transactional
public class DealRoomService {

    /** Longest life of an acceptance token; the quote's validity period shortens it. */
    static final Duration TOKEN_TTL = Duration.ofDays(14);

    private static final SecureRandom RANDOM = new SecureRandom();

    private final QuoteRepository quoteRepository;
    private final QuoteLineItemRepository quoteLineItemRepository;
    private final DealRoomShareRepository shares;
    private final DealRoomActivityRepository activities;
    private final QuoteService quoteService;
    private final CurrentActor currentActor;
    private Clock clock = Clock.systemUTC();

    public DealRoomService(QuoteRepository quoteRepository, QuoteLineItemRepository quoteLineItemRepository,
                           DealRoomShareRepository shares, DealRoomActivityRepository activities,
                           QuoteService quoteService, CurrentActor currentActor) {
        this.quoteRepository = quoteRepository;
        this.quoteLineItemRepository = quoteLineItemRepository;
        this.shares = shares;
        this.activities = activities;
        this.quoteService = quoteService;
        this.currentActor = currentActor;
    }

    /** Test seam. Production uses the UTC system clock. */
    void setClock(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Issues a new single-use token for a SENT quote and revokes any earlier unused one. */
    public DealRoomShareDto share(Long quoteId) {
        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);
        if (quote.getStatus() != QuoteStatus.SENT) {
            throw new BusinessException("Only sent quotes can be shared to a deal room", "INVALID_STATUS_TRANSITION");
        }
        Instant now = clock.instant();
        LocalDate validUntil = quote.getValidUntil();
        if (validUntil != null && validUntil.isBefore(LocalDate.ofInstant(now, ZoneOffset.UTC))) {
            throw conflict("Quote " + quote.getQuoteNumber() + " was valid until " + validUntil
                    + " and can no longer be shared", "QUOTE_VALIDITY_EXPIRED");
        }
        Instant expiresAt = now.plus(TOKEN_TTL);
        if (validUntil != null) {
            Instant validityEnd = validUntil.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
            if (validityEnd.isBefore(expiresAt)) {
                expiresAt = validityEnd;
            }
        }

        String token = newToken();
        shares.revokeOpen(quoteId, now);
        DealRoomShare share = shares.save(DealRoomShare.builder()
                .quoteId(quoteId)
                .tenantId(quote.getTenantId())
                .quoteVersion(versionOf(quote))
                .quoteDigest(digestOf(quote))
                .tokenHash(sha256(token))
                .expiresAt(expiresAt)
                .build());
        append(quote, share.getId(), DealRoomActivityType.SHARED, null);
        return new DealRoomShareDto(share.getId(), quoteId, share.getQuoteVersion(), token, expiresAt);
    }

    public DealRoomActivityDto recordView(Long quoteId) {
        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);
        return append(quote, latestShare(quoteId).getId(), DealRoomActivityType.VIEW, null);
    }

    public DealRoomActivityDto comment(Long quoteId, String text) {
        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);
        return append(quote, latestShare(quoteId).getId(), DealRoomActivityType.COMMENT, text.strip());
    }

    /** GetDealRoomActivity, newest first. Reading the timeline does not itself record a view. */
    @Transactional(readOnly = true)
    public Page<DealRoomActivityDto> activity(Long quoteId, Pageable pageable) {
        QuoteVisibility.requireVisible(quoteRepository, quoteId);
        // The query fixes the order, so a caller-supplied sort is dropped.
        return activities
                .findByQuoteIdOrderByOccurredAtDescIdDesc(quoteId,
                        PageRequest.of(pageable.getPageNumber(), pageable.getPageSize()))
                .map(DealRoomActivityDto::from);
    }

    /**
     * CaptureAcceptance. The token must be this quote's, unused, unrevoked, unexpired and the quote must still be the
     * version it was issued for. It is claimed and the quote accepted in one transaction, so a refused acceptance
     * leaves the token unused.
     */
    public QuoteDto captureAcceptance(Long quoteId, String token) {
        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);
        DealRoomShare share = shares.findByTokenHashAndQuoteId(sha256(token), quoteId)
                .orElseThrow(() -> new BusinessException("The acceptance token is not valid for this quote",
                        "ACCEPTANCE_TOKEN_INVALID"));
        Instant now = clock.instant();
        if (share.getConsumedAt() != null) {
            throw consumed();
        }
        if (share.getRevokedAt() != null) {
            throw conflict("The acceptance token was replaced by a newer share", "ACCEPTANCE_TOKEN_REVOKED");
        }
        if (!share.getExpiresAt().isAfter(now)) {
            throw conflict("The acceptance token has expired", "ACCEPTANCE_TOKEN_EXPIRED");
        }
        if (share.getQuoteVersion() != versionOf(quote) || !share.getQuoteDigest().equals(digestOf(quote))) {
            throw conflict("The quote changed after it was shared; share it again",
                    "ACCEPTANCE_TOKEN_STALE_VERSION");
        }
        if (shares.consume(share.getId(), currentActor.id(), now) != 1) {
            throw consumed();
        }
        QuoteDto accepted = quoteService.accept(quoteId);
        append(quote, share.getId(), DealRoomActivityType.ACCEPTED, null);
        return accepted;
    }

    private DealRoomShare latestShare(Long quoteId) {
        return shares.findFirstByQuoteIdOrderByIdDesc(quoteId)
                .orElseThrow(() -> conflict("The quote has not been shared to a deal room", "DEAL_ROOM_NOT_SHARED"));
    }

    private DealRoomActivityDto append(Quote quote, Long shareId, DealRoomActivityType type, String text) {
        return DealRoomActivityDto.from(activities.save(DealRoomActivity.builder()
                .quoteId(quote.getId())
                .shareId(shareId)
                .tenantId(quote.getTenantId())
                .type(type)
                .actor(currentActor.id())
                .comment(text)
                .occurredAt(clock.instant())
                .build()));
    }

    private static long versionOf(Quote quote) {
        return Objects.requireNonNullElse(quote.getVersion(), 0L);
    }

    /** The quote's commercial content (terms, totals, lines and ramp steps), checked beside its optimistic version. */
    private String digestOf(Quote quote) {
        return RampPricingSnapshot.fingerprint(quote,
                quoteLineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(quote.getId()));
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static BusinessException consumed() {
        return conflict("The acceptance token has already been used", "ACCEPTANCE_TOKEN_CONSUMED");
    }

    private static BusinessException conflict(String message, String code) {
        return new BusinessException(message, HttpStatus.CONFLICT, code);
    }
}
