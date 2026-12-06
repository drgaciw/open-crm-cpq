package com.opencrm.quote.version;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.QuoteRevisedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.approval.QuoteVisibility;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.opencrm.quote.quote.QuoteStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-450 / BC-05-04. ReviseQuote, GetVersion and CompareVersions.
 *
 * <p>Frozen versions are numbered from 1. The live quote is always the working version, numbered one above the highest
 * frozen one. ReviseQuote freezes the working version, so history is never rewritten, and reopens the quote as a draft
 * under the next number. Every method resolves the quote through {@link QuoteVisibility} first.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuoteVersionService {

    /** PENDING_APPROVAL is decided in approval-routing first; ACCEPTED, EXPIRED and CANCELLED are terminal. */
    private static final Set<QuoteStatus> REVISABLE = Set.of(QuoteStatus.DRAFT, QuoteStatus.IN_REVIEW,
            QuoteStatus.APPROVED, QuoteStatus.SENT, QuoteStatus.REJECTED);

    private final QuoteRepository quoteRepository;
    private final QuoteLineItemRepository lineItemRepository;
    private final QuoteVersionRepository versionRepository;
    private final EntityManager entityManager;
    private final ObjectMapper objectMapper;
    private final OutboxEventPublisher outboxEventPublisher;

    @Transactional
    public QuoteRevisionDto revise(Long quoteId, ReviseQuoteRequest request) {
        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);
        // Row lock plus re-read: line writes and other revisions of this quote wait, and the checks see current state.
        entityManager.refresh(quote, LockModeType.PESSIMISTIC_WRITE);
        if (quote.isDeleted()) {
            throw new ResourceNotFoundException("Quote", quoteId);
        }
        if (!Objects.equals(request.expectedQuoteVersion(), quote.getVersion())) {
            throw conflict("Quote changed; reload before revising", "QUOTE_VERSION_CONFLICT");
        }
        QuoteStatus previous = quote.getStatus();
        if (previous == QuoteStatus.PENDING_APPROVAL) {
            throw conflict("Quote " + quote.getQuoteNumber()
                    + " is waiting on a tiered approval; decide that approval first", "APPROVAL_PENDING");
        }
        if (!REVISABLE.contains(previous)) {
            throw conflict("A quote in " + previous + " cannot be revised", "QUOTE_NOT_REVISABLE");
        }

        int revised = versionRepository.findMaxVersionNumber(quoteId) + 1;
        String reason = request.reason() == null || request.reason().isBlank() ? null : request.reason().strip();
        versionRepository.save(QuoteVersion.builder()
                .quoteId(quoteId)
                .tenantId(quote.getTenantId())
                .versionNumber(revised)
                .quoteStatus(previous.name())
                .revisionReason(reason)
                .snapshotJson(write(snapshotOf(quote)))
                .build());

        // The next version is a new draft: any approval or send belonged to the frozen one and does not carry over.
        quote.setStatus(QuoteStatus.DRAFT);
        quote.setApprovalState(ApprovalState.NONE);
        quote.setApprovalTier(null);
        quote.setApprovalSubmissionId(null);
        quote.setApprovalSubmissionVersion(null);
        // Always dirty the row, so revising a draft also advances @Version and a retried request conflicts.
        quote.setUpdatedAt(Instant.now());
        quoteRepository.saveAndFlush(quote);

        recordRevised(quote, revised, previous);
        log.info("Quote {} revised: version {} frozen from {}", quote.getQuoteNumber(), revised, previous);
        return new QuoteRevisionDto(quoteId, revised, revised + 1, quote.getStatus().name(), quote.getVersion());
    }

    /** One snapshot of the database for the frozen rows and the live quote, so the numbers cannot disagree. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<QuoteVersionDto> list(Long quoteId) {
        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);
        List<QuoteVersionDto> versions = new ArrayList<>();
        int highest = 0;
        for (QuoteVersion frozen : versionRepository.findByQuoteIdOrderByVersionNumberAsc(quoteId)) {
            versions.add(dto(frozen, null));
            highest = frozen.getVersionNumber();
        }
        versions.add(working(quote, highest + 1, null));
        return versions;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public QuoteVersionDto get(Long quoteId, int versionNumber) {
        return version(QuoteVisibility.requireVisible(quoteRepository, quoteId), versionNumber);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public QuoteVersionDiff compare(Long quoteId, int from, int to) {
        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);
        return QuoteVersionDiffer.diff(quoteId, from, to, version(quote, from).snapshot(),
                version(quote, to).snapshot());
    }

    /** DRG-450. Stable QuoteRevised event id: a version number of a quote is frozen once. */
    static UUID revisedEventIdFor(String quoteUuid, int revisedVersionNumber) {
        return UUID.nameUUIDFromBytes(("QuoteRevised:" + quoteUuid + ":" + revisedVersionNumber)
                .getBytes(StandardCharsets.UTF_8));
    }

    /** The single emission point of {@code QuoteRevised} (ADR-018 D9), in revise's transaction. */
    private void recordRevised(Quote quote, int revised, QuoteStatus previous) {
        UUID eventId = revisedEventIdFor(quote.getUuid(), revised);
        QuoteRevisedEvent event = QuoteRevisedEvent.builder()
                .eventId(eventId.toString())
                .eventType(QuoteRevisedEvent.EVENT_TYPE)
                .eventVersion(QuoteRevisedEvent.EVENT_VERSION)
                .occurredAt(Instant.now())
                .quoteId(String.valueOf(quote.getId()))
                .quoteUuid(quote.getUuid())
                .quoteNumber(quote.getQuoteNumber())
                .tenantId(quote.getTenantId())
                .revisedVersionNumber(revised)
                .currentVersionNumber(revised + 1)
                .previousStatus(previous.name())
                .build();
        outboxEventPublisher.publish("Quote", String.valueOf(quote.getId()), EventContractRegistry.QUOTE_REVISED_V1,
                event, eventId);
    }

    private QuoteVersionDto version(Quote quote, int versionNumber) {
        int working = versionRepository.findMaxVersionNumber(quote.getId()) + 1;
        if (versionNumber == working) {
            return working(quote, working, snapshotOf(quote));
        }
        QuoteVersion frozen = versionRepository.findByQuoteIdAndVersionNumber(quote.getId(), versionNumber)
                .orElseThrow(() -> new ResourceNotFoundException("Quote version", (long) versionNumber));
        return dto(frozen, read(frozen.getSnapshotJson()));
    }

    private QuoteSnapshot snapshotOf(Quote quote) {
        return QuoteSnapshot.of(quote,
                lineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(quote.getId()));
    }

    private static QuoteVersionDto working(Quote quote, int number, QuoteSnapshot snapshot) {
        return new QuoteVersionDto(quote.getId(), number, true, quote.getStatus().name(), null, null, null, snapshot);
    }

    private static QuoteVersionDto dto(QuoteVersion frozen, QuoteSnapshot snapshot) {
        return new QuoteVersionDto(frozen.getQuoteId(), frozen.getVersionNumber(), false, frozen.getQuoteStatus(),
                frozen.getRevisionReason(), frozen.getCreatedAt(), frozen.getCreatedBy(), snapshot);
    }

    private String write(QuoteSnapshot snapshot) {
        try {
            return objectMapper.writeValueAsString(snapshot);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Quote snapshot could not be serialised", ex);
        }
    }

    private QuoteSnapshot read(String json) {
        try {
            return objectMapper.readValue(json, QuoteSnapshot.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Stored quote snapshot could not be read", ex);
        }
    }

    private static BusinessException conflict(String message, String code) {
        return new BusinessException(message, HttpStatus.CONFLICT, code);
    }
}
