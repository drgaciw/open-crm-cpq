package com.opencrm.quote.evidence;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.approval.ApprovalRequestDto;
import com.opencrm.quote.approval.ApprovalService;
import com.opencrm.quote.approval.ApprovalStatus;
import com.opencrm.quote.approval.ApprovalTier;
import com.opencrm.quote.client.PricingAuditView;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.document.DocumentType;
import com.opencrm.quote.document.QuoteDocument;
import com.opencrm.quote.document.QuoteDocumentRepository;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientException;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("GetEvidenceChain(quoteId) — DRG-312 / BC-20-04")
class EvidenceChainServiceTest {

    private static final long QUOTE_ID = 42L;
    private static final Instant T0 = Instant.parse("2026-11-01T10:00:00Z");

    private QuoteRepository quotes;
    private QuoteLineItemRepository lines;
    private PricingServiceClient pricing;
    private ApprovalService approvals;
    private QuoteDocumentRepository documents;
    private EvidenceChainService service;
    private Quote quote;

    @BeforeEach
    void setUp() {
        quotes = mock(QuoteRepository.class);
        lines = mock(QuoteLineItemRepository.class);
        pricing = mock(PricingServiceClient.class);
        approvals = mock(ApprovalService.class);
        documents = mock(QuoteDocumentRepository.class);
        service = new EvidenceChainService(quotes, lines, pricing, approvals, documents, templateEngine());
        quote = Quote.builder().id(QUOTE_ID).quoteNumber("Q-EVID-1").name("Synthetic")
                .approvalState(ApprovalState.APPROVED).build();
        when(quotes.findByIdAndDeletedFalse(QUOTE_ID)).thenReturn(Optional.of(quote));
    }

    @Test
    @DisplayName("AC1: chain is ordered configuration -> calculation -> decision -> document, with trace and decision links")
    void fullChainIsOrderedWithLinks() {
        givenConfiguredLine();
        when(pricing.getAuditTrail("Q-EVID-1")).thenReturn(List.of(
                audit(12L, T0.plusSeconds(120), "CAPTURED"),
                audit(11L, T0.plusSeconds(60), "CAPTURED")));
        when(approvals.getByQuoteId(QUOTE_ID)).thenReturn(List.of(approval(5L, T0.plusSeconds(300))));
        when(documents.findByQuoteIdAndDeletedFalse(QUOTE_ID)).thenReturn(List.of(document(9L, T0.plusSeconds(600))));

        EvidenceChainDto chain = service.getEvidenceChain(QUOTE_ID);

        assertThat(chain.quoteId()).isEqualTo(QUOTE_ID);
        assertThat(chain.quoteNumber()).isEqualTo("Q-EVID-1");
        assertThat(chain.complete()).isTrue();
        assertThat(chain.links()).extracting(evidenceLink -> evidenceLink.stage()).containsExactly(
                EvidenceStage.CONFIGURATION, EvidenceStage.CALCULATION, EvidenceStage.CALCULATION,
                EvidenceStage.DECISION, EvidenceStage.DOCUMENT);
        assertThat(chain.links()).extracting(evidenceLink -> evidenceLink.sequence()).containsExactly(1, 2, 3, 4, 5);
        assertThat(chain.links()).allMatch(l -> l.status() == EvidenceStatus.PRESENT);
        // calculations are ordered by when they ran, not by the order pricing returned them
        assertThat(chain.links().get(1).reference()).isEqualTo("pricing-audit:11");
        assertThat(chain.links().get(1).links())
                .containsEntry("waterfall", "/api/v1/pricing/waterfall/Q-EVID-1?auditId=11")
                .containsEntry("trace", "/api/v1/pricing/traces/11/replay");
        assertThat(chain.links().get(3).reference()).isEqualTo("approval:5");
        assertThat(chain.links().get(3).links())
                .containsEntry("decision", "/api/v1/quotes/42/approvals/history");
        assertThat(chain.links().get(4).links())
                .containsEntry("document", "/api/v1/quotes/42/documents/9/download");
    }

    @Test
    @DisplayName("AC2: absent evidence at every stage is an explicit MISSING link, never omitted")
    void missingEvidenceIsExplicit() {
        when(lines.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(QUOTE_ID)).thenReturn(List.of());
        when(pricing.getAuditTrail("Q-EVID-1")).thenReturn(List.of());
        when(approvals.getByQuoteId(QUOTE_ID)).thenReturn(List.of());
        when(documents.findByQuoteIdAndDeletedFalse(QUOTE_ID)).thenReturn(List.of());

        EvidenceChainDto chain = service.getEvidenceChain(QUOTE_ID);

        assertThat(chain.complete()).isFalse();
        assertThat(chain.links()).extracting(evidenceLink -> evidenceLink.stage()).containsExactly(
                EvidenceStage.CONFIGURATION, EvidenceStage.CALCULATION, EvidenceStage.DECISION, EvidenceStage.DOCUMENT);
        assertThat(chain.links()).allMatch(l -> l.status() == EvidenceStatus.MISSING);
        assertThat(chain.links()).allMatch(l -> l.detail() != null && !l.detail().isBlank());
    }

    @Test
    @DisplayName("AC2: unconfigured line and untraced calculation are MISSING; no approval needed is NOT_REQUIRED")
    void partialEvidenceIsExplicit() {
        QuoteLineItem unconfigured = QuoteLineItem.builder().id(2L).lineNumber(1).productName("Plain").build();
        when(lines.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(QUOTE_ID)).thenReturn(List.of(unconfigured));
        when(pricing.getAuditTrail("Q-EVID-1")).thenReturn(List.of(audit(11L, T0, null)));
        quote.setApprovalState(ApprovalState.NONE);
        when(approvals.getByQuoteId(QUOTE_ID)).thenReturn(List.of());
        when(documents.findByQuoteIdAndDeletedFalse(QUOTE_ID)).thenReturn(List.of(document(9L, T0)));

        EvidenceChainDto chain = service.getEvidenceChain(QUOTE_ID);

        assertThat(chain.complete()).isFalse();
        assertThat(chain.links()).extracting(evidenceLink -> evidenceLink.status()).containsExactly(
                EvidenceStatus.MISSING, EvidenceStatus.MISSING, EvidenceStatus.NOT_REQUIRED, EvidenceStatus.PRESENT);
        assertThat(chain.links().get(0).detail()).contains("no configuration");
        assertThat(chain.links().get(1).detail()).contains("no replayable calculation trace");
        assertThat(chain.links().get(1).links()).containsKey("waterfall").doesNotContainKey("trace");
    }

    @Test
    @DisplayName("AC2: an unreachable source is UNAVAILABLE, not silently empty")
    void unreachableSourcesAreUnavailable() {
        givenConfiguredLine();
        when(pricing.getAuditTrail("Q-EVID-1")).thenThrow(new RestClientException("down"));
        when(approvals.getByQuoteId(QUOTE_ID)).thenThrow(new BusinessException("routing down",
                org.springframework.http.HttpStatus.BAD_GATEWAY, "APPROVAL_ROUTING_UNAVAILABLE"));
        when(documents.findByQuoteIdAndDeletedFalse(QUOTE_ID)).thenReturn(List.of(document(9L, T0)));

        EvidenceChainDto chain = service.getEvidenceChain(QUOTE_ID);

        assertThat(chain.complete()).isFalse();
        assertThat(chain.links()).extracting(evidenceLink -> evidenceLink.status()).containsExactly(
                EvidenceStatus.PRESENT, EvidenceStatus.UNAVAILABLE, EvidenceStatus.UNAVAILABLE, EvidenceStatus.PRESENT);
    }

    @Test
    @DisplayName("calculation links are bounded: the latest are kept and the omission is stated")
    void calculationLinksAreBounded() {
        givenConfiguredLine();
        int total = EvidenceChainService.MAX_CALCULATION_LINKS + 5;
        List<PricingAuditView> audits = new java.util.ArrayList<>();
        for (int i = 1; i <= total; i++) {
            audits.add(audit(i, T0.plusSeconds(i), "CAPTURED"));
        }
        when(pricing.getAuditTrail("Q-EVID-1")).thenReturn(audits);
        when(approvals.getByQuoteId(QUOTE_ID)).thenReturn(List.of(approval(5L, T0)));
        when(documents.findByQuoteIdAndDeletedFalse(QUOTE_ID)).thenReturn(List.of(document(9L, T0)));

        List<EvidenceLink> calculations = service.getEvidenceChain(QUOTE_ID).links().stream()
                .filter(l -> l.stage() == EvidenceStage.CALCULATION).toList();

        assertThat(calculations).hasSize(EvidenceChainService.MAX_CALCULATION_LINKS);
        assertThat(calculations.get(0).reference()).isEqualTo("pricing-audit:6");
        assertThat(calculations.get(0).detail()).startsWith("5 earlier calculations omitted");
    }

    @Test
    @DisplayName("unknown quote is a 404, not an empty chain")
    void unknownQuote() {
        when(quotes.findByIdAndDeletedFalse(7L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getEvidenceChain(7L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("AC3: the chain renders to a PDF that lists each link and its status")
    void exportsPdf() throws Exception {
        givenConfiguredLine();
        when(pricing.getAuditTrail("Q-EVID-1")).thenReturn(List.of());
        when(approvals.getByQuoteId(QUOTE_ID)).thenReturn(List.of(approval(5L, T0)));
        when(documents.findByQuoteIdAndDeletedFalse(QUOTE_ID)).thenReturn(List.of());

        byte[] pdf = service.exportPdf(service.getEvidenceChain(QUOTE_ID));

        try (PDDocument doc = PDDocument.load(pdf)) {
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("Evidence chain", "Q-EVID-1", "CONFIGURATION", "CALCULATION", "DECISION",
                    "DOCUMENT", "MISSING", "PRESENT", "approval:5", "INCOMPLETE");
        }
    }

    private void givenConfiguredLine() {
        QuoteLineItem line = QuoteLineItem.builder().id(1L).lineNumber(1).productName("Configured")
                .configurationHash("cfg-abc").build();
        line.setCreatedAt(T0);
        when(lines.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(QUOTE_ID)).thenReturn(List.of(line));
    }

    private static PricingAuditView audit(long id, Instant at, String traceStatus) {
        return new PricingAuditView(id, at, "cfg-abc", "PB-1", "P-1", traceStatus);
    }

    private static ApprovalRequestDto approval(long id, Instant at) {
        return ApprovalRequestDto.builder().id(id).quoteId(QUOTE_ID).tier(ApprovalTier.values()[0])
                .status(ApprovalStatus.APPROVED).approver("user:approver").requestedAt(at.minusSeconds(30))
                .respondedAt(at).build();
    }

    private static QuoteDocument document(long id, Instant at) {
        QuoteDocument doc = QuoteDocument.builder().id(id).quoteId(QUOTE_ID).documentType(DocumentType.PROPOSAL)
                .fileName("Q-EVID-1-proposal.pdf").build();
        doc.setCreatedAt(at);
        return doc;
    }

    private static SpringTemplateEngine templateEngine() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode("HTML");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        return engine;
    }
}
