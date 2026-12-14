package com.opencrm.quote.evidence;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.approval.ApprovalRequestDto;
import com.opencrm.quote.approval.ApprovalService;
import com.opencrm.quote.approval.ApprovalStatus;
import com.opencrm.quote.approval.QuoteVisibility;
import com.opencrm.quote.client.PricingAuditView;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.document.QuoteDocument;
import com.opencrm.quote.document.QuoteDocumentRepository;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * GetEvidenceChain(quoteId) (DRG-312 / BC-20-04): one ordered view of a quote's configuration, calculation,
 * decision and document evidence, for auditors and deal desk.
 *
 * <p>Read-only. It links to evidence held elsewhere (pricing-service audits and traces, approval decisions, stored
 * documents); it does not copy or recompute it. Every stage always yields at least one link, so absent evidence is
 * an explicit {@link EvidenceStatus#MISSING} (or {@link EvidenceStatus#UNAVAILABLE} when the owning service could
 * not be read), never a silent gap.
 *
 * <p>Access: the quote is resolved with {@link QuoteVisibility}, the same tenant ({@code tid}) and account
 * ({@code account_id}) scope as the approval reads, before anything else is read. Another tenant's or account's
 * quote is a 404; a token without {@code tid} is a 403. Only a transport failure (5xx) of a downstream read becomes
 * UNAVAILABLE; a 4xx such as not-found or access-denied propagates.
 *
 * <p>Not transactional: each repository read runs in its own short read-only transaction, so no database
 * transaction is held open across the pricing-service HTTP call.
 *
 * <p>Decisions are read through {@link ApprovalService#getByQuoteId}, so the approvals dual-read setting applies
 * unchanged. DRG-310 (BC-20-02) decision records are not linked yet.
 */
@Slf4j
@Service
public class EvidenceChainService {

    public static final String INVALID_EVIDENCE_REVISION = "INVALID_EVIDENCE_REVISION";
    private static final Comparator<Instant> NULLS_LAST = Comparator.nullsLast(Comparator.naturalOrder());

    /** Upper bound on calculation links in one chain (and so on the PDF); the latest ones are kept. */
    static final int MAX_CALCULATION_LINKS = 200;

    private final QuoteRepository quoteRepository;
    private final QuoteLineItemRepository lineItemRepository;
    private final PricingServiceClient pricingServiceClient;
    private final ApprovalService approvalService;
    private final QuoteDocumentRepository documentRepository;
    private final TemplateEngine templateEngine;
    private final QuoteAdvisoryEvidenceRepository advisoryEvidenceRepository;

    @Autowired
    public EvidenceChainService(
            QuoteRepository quoteRepository,
            QuoteLineItemRepository lineItemRepository,
            PricingServiceClient pricingServiceClient,
            ApprovalService approvalService,
            QuoteDocumentRepository documentRepository,
            TemplateEngine templateEngine,
            ObjectProvider<QuoteAdvisoryEvidenceRepository> advisoryEvidenceRepositoryProvider) {
        this(quoteRepository, lineItemRepository, pricingServiceClient, approvalService,
                documentRepository, templateEngine,
                advisoryEvidenceRepositoryProvider == null ? null : advisoryEvidenceRepositoryProvider.getIfAvailable());
    }

    /** Preserves 100% backward compatibility for callers constructing EvidenceChainService with 6 dependencies. */
    public EvidenceChainService(
            QuoteRepository quoteRepository,
            QuoteLineItemRepository lineItemRepository,
            PricingServiceClient pricingServiceClient,
            ApprovalService approvalService,
            QuoteDocumentRepository documentRepository,
            TemplateEngine templateEngine) {
        this(quoteRepository, lineItemRepository, pricingServiceClient, approvalService,
                documentRepository, templateEngine, (QuoteAdvisoryEvidenceRepository) null);
    }

    public EvidenceChainService(
            QuoteRepository quoteRepository,
            QuoteLineItemRepository lineItemRepository,
            PricingServiceClient pricingServiceClient,
            ApprovalService approvalService,
            QuoteDocumentRepository documentRepository,
            TemplateEngine templateEngine,
            QuoteAdvisoryEvidenceRepository advisoryEvidenceRepository) {
        this.quoteRepository = quoteRepository;
        this.lineItemRepository = lineItemRepository;
        this.pricingServiceClient = pricingServiceClient;
        this.approvalService = approvalService;
        this.documentRepository = documentRepository;
        this.templateEngine = templateEngine;
        this.advisoryEvidenceRepository = advisoryEvidenceRepository;
    }

    public EvidenceChainDto getEvidenceChain(Long quoteId) {
        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);

        List<EvidenceLink> links = buildOrderedLinks(quote);
        boolean complete = links.stream().noneMatch(l ->
                l.status() == EvidenceStatus.MISSING || l.status() == EvidenceStatus.UNAVAILABLE);
        return new EvidenceChainDto(quoteId, quote.getQuoteNumber(), Instant.now(), complete, List.copyOf(links));
    }

    /**
     * DRG-312 (A3.1..A3.3): Read-only revision-bound evidence chain lookup by canonical quote UUID.
     * Returns ALL persisted advisory records for {@code (tenantId, quoteUuid, quoteVersion)} including
     * {@code STALE}, {@code SUPERSEDED}, and {@code QUARANTINED}, traces persisted immutable IDs even when
     * models are offline, explicitly lists missing evidence, and NEVER invokes any live AI/evaluator client.
     */
    public EvidenceChainDto getEvidenceChainForRevision(UUID quoteUuid, int quoteVersion) {
        requireValidVersion(quoteVersion);
        Quote quote = QuoteVisibility.requireVisibleByUuid(quoteRepository, quoteUuid);
        return buildRevisionEvidenceChain(quote, quoteUuid, quoteVersion);
    }

    /**
     * DRG-312 (A3.1..A3.3): Read-only revision-bound evidence chain lookup by numeric quote ID and revision.
     */
    public EvidenceChainDto getEvidenceChainForRevision(Long quoteId, int quoteVersion) {
        requireValidVersion(quoteVersion);
        Quote quote = QuoteVisibility.requireVisible(quoteRepository, quoteId);
        return buildRevisionEvidenceChain(quote, resolveQuoteUuid(quote), quoteVersion);
    }

    /**
     * DRG-312 (A3.1): Strict exact-binding advisory lookup enforcing zero cross-subject, cross-version,
     * cross-rubric, or cross-tenant reuse even when feature hashes are identical.
     */
    public Optional<QuoteAdvisoryEvidenceRecord> findReusableAdvisoryEvidence(
            String tenantId,
            UUID quoteUuid,
            int quoteVersion,
            String rubricVersion,
            String rubricDigest,
            String featureHash,
            String evaluatorVersion,
            String calibrationVersion) {
        if (advisoryEvidenceRepository == null
                || tenantId == null || tenantId.isBlank()
                || quoteUuid == null || quoteVersion < 1
                || rubricVersion == null || rubricVersion.isBlank()
                || rubricDigest == null || rubricDigest.isBlank()
                || featureHash == null || featureHash.isBlank()
                || evaluatorVersion == null || evaluatorVersion.isBlank()) {
            return Optional.empty();
        }
        String normalizedTenant = tenantId.strip();
        return advisoryEvidenceRepository.findReusableExactMatch(
                        normalizedTenant, quoteUuid, quoteVersion, rubricVersion.strip(),
                        rubricDigest.strip(), featureHash.strip(), evaluatorVersion.strip(),
                        calibrationVersion == null ? null : calibrationVersion.strip())
                .filter(record -> record.isReusableFor(
                        normalizedTenant, quoteUuid, quoteVersion, rubricVersion.strip(),
                        rubricDigest.strip(), featureHash.strip(), evaluatorVersion.strip(),
                        calibrationVersion == null ? null : calibrationVersion.strip()));
    }

    private EvidenceChainDto buildRevisionEvidenceChain(Quote quote, UUID quoteUuid, int quoteVersion) {
        List<EvidenceLink> links = buildOrderedLinks(quote);
        String tenantId = quote.getTenantId();
        List<QuoteAdvisoryEvidenceRecord> advisoryRows = (advisoryEvidenceRepository == null
                || tenantId == null || tenantId.isBlank())
                ? List.of()
                : List.copyOf(advisoryEvidenceRepository.findByRevision(tenantId, quoteUuid, quoteVersion));

        List<String> missingEvidence = new ArrayList<>();
        for (EvidenceLink link : links) {
            if (link.status() == EvidenceStatus.MISSING || link.status() == EvidenceStatus.UNAVAILABLE) {
                missingEvidence.add(link.stage() + ":" + link.status() + ":" + link.detail());
            }
        }
        if (advisoryRows.isEmpty()) {
            missingEvidence.add("ADVISORY:MISSING:no advisory evidence recorded for quote revision " + quoteVersion);
        } else {
            for (QuoteAdvisoryEvidenceRecord row : advisoryRows) {
                if (isBlank(row.pricingCalculationId())) {
                    missingEvidence.add("ADVISORY:MISSING:pricingCalculationId absent on " + row.advisoryEvaluationId());
                }
                if (isBlank(row.policyVerdictId())) {
                    missingEvidence.add("ADVISORY:MISSING:policyVerdictId absent on " + row.advisoryEvaluationId());
                }
                if (isBlank(row.authorizedActionId())) {
                    missingEvidence.add("ADVISORY:MISSING:authorizedActionId absent on " + row.advisoryEvaluationId());
                }
            }
        }

        boolean complete = missingEvidence.isEmpty();
        return new EvidenceChainDto(
                quote.getId(),
                quote.getQuoteNumber(),
                Instant.now(),
                complete,
                List.copyOf(links),
                quoteVersion,
                quoteUuid,
                advisoryRows,
                List.copyOf(missingEvidence),
                Boolean.FALSE);
    }

    private List<EvidenceLink> buildOrderedLinks(Quote quote) {
        Long quoteId = quote.getId();
        List<Draft> drafts = new ArrayList<>();
        drafts.addAll(configuration(quoteId));
        drafts.addAll(calculation(quote.getQuoteNumber()));
        drafts.addAll(decision(quote));
        drafts.addAll(documents(quoteId));

        List<EvidenceLink> links = new ArrayList<>(drafts.size());
        for (int i = 0; i < drafts.size(); i++) {
            Draft d = drafts.get(i);
            links.add(new EvidenceLink(i + 1, d.stage, d.status, d.reference, d.occurredAt, d.detail, d.links));
        }
        return links;
    }

    private static void requireValidVersion(int quoteVersion) {
        if (quoteVersion < 1) {
            throw new BusinessException("Quote revision version must be >= 1",
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_EVIDENCE_REVISION);
        }
    }

    private static UUID resolveQuoteUuid(Quote quote) {
        if (quote.getUuid() != null && !quote.getUuid().isBlank()) {
            try {
                return UUID.fromString(quote.getUuid().strip());
            } catch (IllegalArgumentException ignored) {
                // Fall through to deterministic UUIDv3 derivation for non-UUID synthetic test fixtures.
            }
        }
        return UUID.nameUUIDFromBytes(("quote:" + quote.getId()).getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** Renders a chain as a PDF (AC3); the JSON export is the {@link EvidenceChainDto} itself. */
    public byte[] exportPdf(EvidenceChainDto chain) {
        Context ctx = new Context();
        ctx.setVariable("chain", chain);
        String html = templateEngine.process("evidence-chain", ctx);
        try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            builder.withHtmlContent(html, null);
            builder.toStream(os);
            builder.run();
            return os.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Evidence chain PDF generation failed for quote " + chain.quoteId(), e);
        }
    }

    private List<Draft> configuration(Long quoteId) {
        List<QuoteLineItem> lines = lineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(quoteId);
        if (lines.isEmpty()) {
            return List.of(Draft.missing(EvidenceStage.CONFIGURATION, null, "quote has no line items to configure"));
        }
        List<Draft> drafts = new ArrayList<>();
        for (QuoteLineItem line : lines) {
            String ref = "line:" + (line.getLineNumber() != null ? line.getLineNumber() : line.getId());
            String label = "line " + (line.getLineNumber() != null ? line.getLineNumber() : line.getId())
                    + (line.getProductName() != null ? " (" + line.getProductName() + ")" : "");
            if (line.getConfigurationHash() == null || line.getConfigurationHash().isBlank()) {
                drafts.add(Draft.missing(EvidenceStage.CONFIGURATION, ref, label + " has no configuration hash"));
            } else {
                drafts.add(new Draft(EvidenceStage.CONFIGURATION, EvidenceStatus.PRESENT, ref, line.getCreatedAt(),
                        label + " configuration hash " + line.getConfigurationHash(), Map.of()));
            }
        }
        return drafts;
    }

    private List<Draft> calculation(String quoteNumber) {
        List<PricingAuditView> audits;
        try {
            audits = pricingServiceClient.getAuditTrail(quoteNumber);
        } catch (RestClientException ex) {
            log.warn("Evidence chain: pricing audit trail unavailable for quote {}: {}", quoteNumber, ex.getMessage());
            return List.of(Draft.unavailable(EvidenceStage.CALCULATION, "pricing-service audit trail could not be read"));
        }
        if (audits.isEmpty()) {
            return List.of(Draft.missing(EvidenceStage.CALCULATION, null, "no pricing calculation recorded"));
        }
        List<PricingAuditView> ordered = audits.stream()
                .sorted(Comparator.comparing((PricingAuditView pricingAuditView) -> pricingAuditView.executedAt(), NULLS_LAST)
                        .thenComparing(pricingAuditView -> pricingAuditView.id(), Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        int omitted = Math.max(0, ordered.size() - MAX_CALCULATION_LINKS);
        List<Draft> drafts = new ArrayList<>(ordered.subList(omitted, ordered.size()).stream()
                .map(audit -> calculationLink(quoteNumber, audit))
                .toList());
        if (omitted > 0) {
            Draft first = drafts.get(0);
            drafts.set(0, new Draft(first.stage, first.status, first.reference, first.occurredAt,
                    omitted + " earlier calculations omitted (see /api/v1/pricing/audit/" + quoteNumber + "); "
                            + first.detail, first.links));
        }
        return drafts;
    }

    private static Draft calculationLink(String quoteNumber, PricingAuditView audit) {
        Map<String, String> links = new LinkedHashMap<>();
        links.put("waterfall", "/api/v1/pricing/waterfall/" + quoteNumber + "?auditId=" + audit.id());
        String versions = "price book " + audit.priceBookVersion() + ", procedure " + audit.procedureVersion()
                + (audit.configHash() != null ? ", configuration hash " + audit.configHash() : "");
        if ("CAPTURED".equals(audit.traceStatus())) {
            links.put("trace", "/api/v1/pricing/traces/" + audit.id() + "/replay");
            return new Draft(EvidenceStage.CALCULATION, EvidenceStatus.PRESENT, "pricing-audit:" + audit.id(),
                    audit.executedAt(), "calculation recorded with trace (" + versions + ")", Map.copyOf(links));
        }
        String why = audit.traceStatus() == null ? "recorded before trace capture" : "trace " + audit.traceStatus();
        return new Draft(EvidenceStage.CALCULATION, EvidenceStatus.MISSING, "pricing-audit:" + audit.id(),
                audit.executedAt(), "calculation has no replayable calculation trace (" + why + "; " + versions + ")",
                Map.copyOf(links));
    }

    private List<Draft> decision(Quote quote) {
        Long quoteId = quote.getId();
        List<ApprovalRequestDto> approvals;
        try {
            approvals = approvalService.getByQuoteId(quoteId);
        } catch (BusinessException ex) {
            if (ex.getStatus() == null || !ex.getStatus().is5xxServerError()) {
                throw ex; // not-found / access-denied are answers, not an unavailable source
            }
            log.warn("Evidence chain: approval decisions unavailable for quote {}: {}", quoteId, ex.getMessage());
            return List.of(Draft.unavailable(EvidenceStage.DECISION, "approval decisions could not be read"));
        }
        String history = "/api/v1/quotes/" + quoteId + "/approvals/history";
        if (approvals.isEmpty()) {
            ApprovalState state = quote.getApprovalState() == null ? ApprovalState.NONE : quote.getApprovalState();
            if (state == ApprovalState.NONE) {
                return List.of(new Draft(EvidenceStage.DECISION, EvidenceStatus.NOT_REQUIRED, null, null,
                        "no approval was required for this quote", Map.of()));
            }
            return List.of(Draft.missing(EvidenceStage.DECISION, null,
                    "quote approval state is " + state + " but no approval decision is recorded"));
        }
        return approvals.stream()
                .sorted(Comparator.comparing(EvidenceChainService::decidedOrRequestedAt, NULLS_LAST))
                .map(a -> {
                    boolean decided = a.getStatus() != ApprovalStatus.PENDING;
                    String detail = (a.getTier() != null ? a.getTier() + " approval " : "approval ") + a.getStatus()
                            + (a.getApprover() != null ? " by " + a.getApprover() : "")
                            + (decided ? "" : ": no decision recorded yet");
                    return new Draft(EvidenceStage.DECISION, decided ? EvidenceStatus.PRESENT : EvidenceStatus.MISSING,
                            "approval:" + a.getId(), decidedOrRequestedAt(a), detail, Map.of("decision", history));
                })
                .toList();
    }

    private static Instant decidedOrRequestedAt(ApprovalRequestDto approval) {
        return approval.getRespondedAt() != null ? approval.getRespondedAt() : approval.getRequestedAt();
    }

    private List<Draft> documents(Long quoteId) {
        List<QuoteDocument> docs = documentRepository.findByQuoteIdAndDeletedFalse(quoteId);
        if (docs.isEmpty()) {
            return List.of(Draft.missing(EvidenceStage.DOCUMENT, null, "no quote document generated"));
        }
        return docs.stream()
                .sorted(Comparator.comparing((QuoteDocument quoteDocument) -> quoteDocument.getCreatedAt(), NULLS_LAST))
                .map(doc -> new Draft(EvidenceStage.DOCUMENT, EvidenceStatus.PRESENT, "document:" + doc.getId(),
                        doc.getCreatedAt(), doc.getDocumentType() + " " + Objects.toString(doc.getFileName(), ""),
                        Map.of("document", "/api/v1/quotes/" + quoteId + "/documents/" + doc.getId() + "/download")))
                .toList();
    }

    private record Draft(EvidenceStage stage, EvidenceStatus status, String reference, Instant occurredAt,
                         String detail, Map<String, String> links) {
        static Draft missing(EvidenceStage stage, String reference, String detail) {
            return new Draft(stage, EvidenceStatus.MISSING, reference, null, detail, Map.of());
        }

        static Draft unavailable(EvidenceStage stage, String detail) {
            return new Draft(stage, EvidenceStatus.UNAVAILABLE, null, null, detail, Map.of());
        }
    }
}
