package com.opencrm.contract.documents;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentRevision;
import com.opencrm.contract.domain.documents.AmendmentIntent;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.domain.documents.DocumentKind;
import com.opencrm.contract.domain.documents.EvidenceClass;
import com.opencrm.contract.domain.documents.PolicySlot;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * Unit tests for DRG-548 canonical intent policy & DRG-942 Gap 2 server-side header-edit detection.
 */
@Tag("unit")
class AmendmentIntentAndHeaderGateTest {

    private static final UUID QUOTE_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final LocalDate CONTRACT_END = LocalDate.of(2026, 12, 31);

    @ParameterizedTest
    @EnumSource(AmendmentIntent.class)
    void parseCanonicalAcceptsAllNineCanonicalTokens(AmendmentIntent expected) {
        assertThat(AmendmentIntentPolicy.parseCanonical(expected.name())).isEqualTo(expected);
        assertThat(AmendmentIntentPolicy.parseCanonical("  " + expected.name().toLowerCase() + "  ")).isEqualTo(expected);
    }

    @Test
    void parseCanonicalDefaultsNullAndBlankToAmend() {
        assertThat(AmendmentIntentPolicy.parseCanonical(null)).isEqualTo(AmendmentIntent.AMEND);
        assertThat(AmendmentIntentPolicy.parseCanonical("")).isEqualTo(AmendmentIntent.AMEND);
        assertThat(AmendmentIntentPolicy.parseCanonical("   ")).isEqualTo(AmendmentIntent.AMEND);
    }

    @ParameterizedTest
    @ValueSource(strings = {"EXTEND", "EXPAND", "EXTENSION", "EXPANSION", "AMENDMENT", "RENEWAL", "UNKNOWN"})
    void parseCanonicalRejectsNonCanonicalAndLegacyTokens(String invalid) {
        BusinessException ex = catchThrowableOfType(
                () -> AmendmentIntentPolicy.parseCanonical(invalid),
                BusinessException.class);
        assertThat(ex).isNotNull();
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(ex.getErrorCode()).isEqualTo(AmendmentIntentPolicy.INVALID_AMENDMENT_INTENT);
    }

    @Test
    void defaultPolicySlotMapsAmendAndRenewCodeOnly() {
        assertThat(AmendmentIntentPolicy.defaultPolicySlot(AmendmentIntent.AMEND)).contains(PolicySlot.AMENDMENT);
        assertThat(AmendmentIntentPolicy.defaultPolicySlot(AmendmentIntent.RENEW)).contains(PolicySlot.RENEWAL);
        for (AmendmentIntent other : List.of(
                AmendmentIntent.CANCEL,
                AmendmentIntent.SUSPEND,
                AmendmentIntent.RESUME,
                AmendmentIntent.TRANSFER,
                AmendmentIntent.CONVERT,
                AmendmentIntent.TRUE_UP,
                AmendmentIntent.RESTRUCTURE)) {
            assertThat(AmendmentIntentPolicy.defaultPolicySlot(other)).isEmpty();
        }
        assertThat(AmendmentIntentPolicy.defaultPolicySlot(null)).isEmpty();
    }

    @Test
    void standardHeadersAndFreeHeadersSkipLegalReview() {
        AmendmentDocument doc = standardDocument();
        ContractHeader contract = contract(CONTRACT_END);
        AmendmentDocumentRevision rev = revision();

        Set<String> noEdits = AmendmentWorkflow.detectHeaderEdits(doc, contract, rev, evidenceReturning(Set.of()));
        assertThat(noEdits).isEmpty();
        assertThat(classify(evidenceReturning(Set.of()), noEdits).legalReviewRequired()).isFalse();

        Set<String> freeEdits = AmendmentWorkflow.detectHeaderEdits(
                doc, contract, rev, evidenceReturning(Set.of("price", "term")));
        assertThat(freeEdits).containsExactlyInAnyOrder("price", "term");
        assertThat(classify(evidenceReturning(Set.of("price", "term")), freeEdits).legalReviewRequired()).isFalse();

        doc.setCoTermDate(CONTRACT_END);
        assertThat(AmendmentWorkflow.detectHeaderEdits(doc, contract, rev, evidenceReturning(Set.of()))).isEmpty();
    }

    @Test
    void nonPriceTermDocumentHeadersRequireLegalReview() {
        ContractHeader contract = contract(CONTRACT_END);
        AmendmentDocumentRevision rev = revision();
        LegalReviewEvidence cleanEvidence = evidenceReturning(Set.of());

        AmendmentDocument backdated = standardDocument();
        backdated.setBackdatingReasonCode("COMMERCIAL_EXCEPTION");
        assertRequiresLegal(backdated, contract, rev, cleanEvidence, "backdating_reason");

        AmendmentDocument nonAmendmentKind = standardDocument();
        nonAmendmentKind.setDocumentKind(DocumentKind.AMENDED_AND_RESTATED);
        assertRequiresLegal(nonAmendmentKind, contract, rev, cleanEvidence, "document_kind");

        AmendmentDocument nonStandardEvidence = standardDocument();
        nonStandardEvidence.setEvidenceClass(EvidenceClass.LEGACY);
        assertRequiresLegal(nonStandardEvidence, contract, rev, cleanEvidence, "evidence_class");

        AmendmentDocument templated = standardDocument();
        templated.setTemplateId("custom-msa-v2");
        assertRequiresLegal(templated, contract, rev, cleanEvidence, "template");

        AmendmentDocument held = standardDocument();
        held.setLegalHold(true);
        assertRequiresLegal(held, contract, rev, cleanEvidence, "legal_hold");

        AmendmentDocument restructure = standardDocument();
        restructure.setIntent(AmendmentIntent.RESTRUCTURE);
        assertRequiresLegal(restructure, contract, rev, cleanEvidence, "intent");

        AmendmentDocument mismatchedCoTerm = standardDocument();
        mismatchedCoTerm.setCoTermDate(CONTRACT_END.minusDays(1));
        assertRequiresLegal(mismatchedCoTerm, contract, rev, cleanEvidence, "co_term_date");

        AmendmentDocument evergreenCoTerm = standardDocument();
        evergreenCoTerm.setCoTermDate(CONTRACT_END);
        assertRequiresLegal(evergreenCoTerm, contract(null), rev, cleanEvidence, "co_term_date");
    }

    @Test
    void evidenceReportedHeaderEditAndLookupFailureFailClosed() {
        AmendmentDocument doc = standardDocument();
        ContractHeader contract = contract(CONTRACT_END);
        AmendmentDocumentRevision rev = revision();

        LegalReviewEvidence govRefEvidence = evidenceReturning(Set.of("governing_agreement_ref"));
        assertRequiresLegal(doc, contract, rev, govRefEvidence, "governing_agreement_ref");

        LegalReviewEvidence throwingEvidence = new LegalReviewEvidence() {
            @Override
            public LegalReviewClassifier.QuoteMembership quoteMembership(UUID quoteId) {
                return new LegalReviewClassifier.QuoteMembership(true, Set.of("SKU-A"));
            }

            @Override
            public LegalReviewClassifier.CatalogProduct catalogProduct(String sku) {
                return new LegalReviewClassifier.CatalogProduct(true, "SAAS_SEAT_NAMED");
            }

            @Override
            public Set<String> headerEdits(UUID documentId, UUID contractId, UUID quoteId) {
                throw new IllegalStateException("evidence store unreachable");
            }
        };
        assertRequiresLegal(doc, contract, rev, throwingEvidence, "evidence_unavailable");
        assertRequiresLegal(doc, contract, rev, null, "evidence_unavailable");
    }

    private static void assertRequiresLegal(
            AmendmentDocument doc,
            ContractHeader contract,
            AmendmentDocumentRevision rev,
            LegalReviewEvidence evidence,
            String expectedHeader) {
        Set<String> edits = AmendmentWorkflow.detectHeaderEdits(doc, contract, rev, evidence);
        assertThat(edits).contains(expectedHeader);
        LegalReviewClassifier.Decision decision = classify(evidence, edits);
        assertThat(decision.legalReviewRequired()).isTrue();
        assertThat(decision.errorCode()).isEqualTo(LegalReviewClassifier.LEGAL_REVIEW_REQUIRED);
    }

    private static LegalReviewClassifier.Decision classify(LegalReviewEvidence evidence, Set<String> headerEdits) {
        return LegalReviewClassifier.classify(
                evidence,
                QUOTE_ID,
                List.of(new LegalReviewClassifier.Line(ActionCode.ADD, "SKU-A")),
                headerEdits);
    }

    private static LegalReviewEvidence evidenceReturning(Set<String> headerEdits) {
        return new LegalReviewEvidence() {
            @Override
            public LegalReviewClassifier.QuoteMembership quoteMembership(UUID quoteId) {
                return new LegalReviewClassifier.QuoteMembership(true, Set.of("SKU-A"));
            }

            @Override
            public LegalReviewClassifier.CatalogProduct catalogProduct(String sku) {
                return new LegalReviewClassifier.CatalogProduct(true, "SAAS_SEAT_NAMED");
            }

            @Override
            public Set<String> headerEdits(UUID documentId, UUID contractId, UUID quoteId) {
                return headerEdits;
            }
        };
    }

    private static AmendmentDocument standardDocument() {
        return AmendmentDocument.builder()
                .id(UUID.randomUUID())
                .contractId(UUID.randomUUID())
                .intent(AmendmentIntent.AMEND)
                .documentKind(DocumentKind.AMENDMENT)
                .evidenceClass(EvidenceClass.STANDARD)
                .legalHold(false)
                .build();
    }

    private static ContractHeader contract(LocalDate endDate) {
        return ContractHeader.builder()
                .id(UUID.randomUUID())
                .endDate(endDate)
                .build();
    }

    private static AmendmentDocumentRevision revision() {
        return AmendmentDocumentRevision.builder()
                .revisionNo(1)
                .targetQuoteId(QUOTE_ID)
                .build();
    }
}
