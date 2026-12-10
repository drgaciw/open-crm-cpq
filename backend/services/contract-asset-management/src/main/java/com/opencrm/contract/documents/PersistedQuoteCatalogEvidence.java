package com.opencrm.contract.documents;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Reads the persisted quote lines and the product catalog. It does not accept a client classification.
 */
@Component
class PersistedQuoteCatalogEvidence implements LegalReviewEvidence {

    private final EntityManager entityManager;

    PersistedQuoteCatalogEvidence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public LegalReviewClassifier.QuoteMembership quoteMembership(UUID quoteId) {
        if (quoteId == null) {
            return new LegalReviewClassifier.QuoteMembership(false, Set.of());
        }
        List<?> quoteRows = entityManager.createNativeQuery(
                        "select q.id from quote.quotes q where q.uuid = :uuid and q.is_deleted = false")
                .setParameter("uuid", quoteId.toString())
                .getResultList();
        if (quoteRows.size() != 1 || !(quoteRows.get(0) instanceof Number quoteRowId)) {
            return new LegalReviewClassifier.QuoteMembership(false, Set.of());
        }
        List<?> skuRows = entityManager.createNativeQuery(
                        "select li.product_external_id from quote.quote_line_items li "
                                + "where li.quote_id = :quoteId and li.is_deleted = false")
                .setParameter("quoteId", quoteRowId.longValue())
                .getResultList();
        Set<String> skus = new LinkedHashSet<>();
        for (Object sku : skuRows) {
            if (sku != null && !sku.toString().isBlank()) {
                skus.add(sku.toString().trim());
            }
        }
        return new LegalReviewClassifier.QuoteMembership(true, Set.copyOf(skus));
    }

    @Override
    public List<String> quoteIdentifiers(UUID quoteId) {
        if (quoteId == null) {
            return List.of();
        }
        List<?> rows = entityManager.createNativeQuery(
                        "select q.id, q.quote_number from quote.quotes q where q.uuid = :uuid and q.is_deleted = false")
                .setParameter("uuid", quoteId.toString())
                .getResultList();
        if (rows.size() != 1 || !(rows.get(0) instanceof Object[] row) || row.length < 2) {
            return List.of();
        }
        List<String> identifiers = new ArrayList<>(2);
        if (row[0] instanceof Number rowId) {
            identifiers.add(String.valueOf(rowId.longValue()));
        }
        if (row[1] != null && !row[1].toString().isBlank()) {
            identifiers.add(row[1].toString().trim());
        }
        return List.copyOf(identifiers);
    }

    @Override
    public LegalReviewClassifier.CatalogProduct catalogProduct(String sku) {
        if (sku == null || sku.isBlank()) {
            return new LegalReviewClassifier.CatalogProduct(false, null);
        }
        String reference = sku.trim();
        // Quotes store the numeric product id in product_external_id; other callers use the catalog SKU.
        String column = reference.matches("[0-9]+") ? "cast(p.id as varchar)" : "p.sku";
        List<?> types = entityManager.createNativeQuery(
                        "select p.product_type from product.products p where " + column
                                + " = :reference and p.is_deleted = false")
                .setParameter("reference", reference)
                .getResultList();
        if (types.size() != 1 || types.get(0) == null || types.get(0).toString().isBlank()) {
            return new LegalReviewClassifier.CatalogProduct(false, null);
        }
        return new LegalReviewClassifier.CatalogProduct(true, types.get(0).toString().trim());
    }

    @Override
    public String sourceProduct(UUID subscriptionId, String acceptedLineUuid) {
        if (subscriptionId == null || acceptedLineUuid == null || acceptedLineUuid.isBlank()) {
            return null;
        }
        List<?> products = entityManager.createNativeQuery(
                        "select distinct p.product_external_id from subscription_rate_periods p "
                                + "join subscriptions s on s.id = p.subscription_id "
                                + "where s.uuid = :subscription and p.accepted_line_uuid = :line "
                                + "and s.is_deleted = false and p.is_deleted = false and p.retired = false")
                .setParameter("subscription", subscriptionId.toString())
                .setParameter("line", acceptedLineUuid)
                .getResultList();
        if (products.size() != 1 || products.get(0) == null || products.get(0).toString().isBlank()) {
            return null;
        }
        return products.get(0).toString().trim();
    }

    @Override
    public Set<String> headerEdits(UUID documentId, UUID contractId, UUID quoteId) {
        if (documentId == null || contractId == null) {
            return Set.of("evidence_unavailable");
        }
        @SuppressWarnings("unchecked")
        List<Object[]> currentRows = entityManager.createNativeQuery("""
                        select currency_code, signature_policy, document_kind, evidence_class
                        from amendment_documents
                        where id = :documentId and is_deleted = false
                        """)
                .setParameter("documentId", documentId)
                .getResultList();
        if (currentRows.size() != 1) {
            return Set.of("evidence_unavailable");
        }
        Object[] current = currentRows.get(0);
        String docCurrency = normalizeUpper(current[0]);
        String docSignaturePolicy = normalizeUpper(current[1]);
        String docKind = normalizeUpper(current[2]);
        String docEvidenceClass = normalizeUpper(current[3]);

        Set<String> edits = new LinkedHashSet<>();

        List<?> subCurrencies = entityManager.createNativeQuery("""
                        select distinct currency_code
                        from subscriptions
                        where contract_id = :contractId
                          and is_deleted = false
                          and status <> 'CANCELLED'
                          and currency_code is not null
                        """)
                .setParameter("contractId", contractId)
                .getResultList();
        for (Object rawCurrency : subCurrencies) {
            String subCurrency = normalizeUpper(rawCurrency);
            if (subCurrency != null && !subCurrency.equals(docCurrency)) {
                edits.add("currency");
                break;
            }
        }

        @SuppressWarnings("unchecked")
        List<Object[]> priorRows = entityManager.createNativeQuery("""
                        select currency_code, signature_policy, document_kind, evidence_class
                        from amendment_documents
                        where contract_id = :contractId
                          and id <> :documentId
                          and is_deleted = false
                          and status in ('EXECUTED', 'APPLIED', 'PARTIALLY_APPLIED', 'APPLY_BLOCKED')
                        order by amendment_seq desc nulls last, executed_at desc nulls last
                        limit 1
                        """)
                .setParameter("contractId", contractId)
                .setParameter("documentId", documentId)
                .getResultList();
        if (!priorRows.isEmpty()) {
            Object[] prior = priorRows.get(0);
            if (!Objects.equals(docCurrency, normalizeUpper(prior[0]))) {
                edits.add("currency");
            }
            if (!Objects.equals(docSignaturePolicy, normalizeUpper(prior[1]))) {
                edits.add("signature_policy");
            }
            if (!Objects.equals(docKind, normalizeUpper(prior[2]))) {
                edits.add("document_kind");
            }
            if (!Objects.equals(docEvidenceClass, normalizeUpper(prior[3]))) {
                edits.add("evidence_class");
            }
        }

        return Set.copyOf(edits);
    }

    private static String normalizeUpper(Object value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.toString().trim();
        return trimmed.isEmpty() ? null : trimmed.toUpperCase(Locale.ROOT);
    }
}
