package com.opencrm.approval.amendment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.approval.domain.PolicyStatus;
import com.opencrm.approval.repository.CommercialPolicyRepository;
import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Reads {@code GET /api/v1/quotes/{id}} (or by quote number) on quote-service and the local
 * commercial policy. The call uses the inbound token. There is no new gateway route.
 */
final class HttpAmendmentQuoteFactsSource implements AmendmentQuoteFactsSource {

    private final RestClient quotes;
    private final CommercialPolicyRepository policies;
    private final ObjectMapper json;

    HttpAmendmentQuoteFactsSource(RestClient quotes, CommercialPolicyRepository policies, ObjectMapper json) {
        this.quotes = quotes;
        this.policies = policies;
        this.json = json;
    }

    @Override
    public Optional<AmendmentQuoteFacts> find(String quoteId) {
        if (quoteId == null || quoteId.isBlank()) {
            return Optional.empty();
        }
        String id = quoteId.trim();
        String body;
        try {
            body = read(id);
        } catch (QuoteMissing missing) {
            return Optional.empty();
        } catch (RestClientException ex) {
            throw new BusinessException("Quote read is unavailable", HttpStatus.BAD_GATEWAY, "QUOTE_READ_FAILED");
        }
        return Optional.of(toFacts(body, financeThreshold()));
    }

    private String read(String quoteId) {
        boolean numeric = quoteId.chars().allMatch(Character::isDigit);
        return quotes.get()
                .uri(numeric ? "/api/v1/quotes/{id}" : "/api/v1/quotes/number/{quoteNumber}", quoteId)
                .retrieve()
                .onStatus(status -> status.value() == HttpStatus.NOT_FOUND.value(), (request, response) -> {
                    throw new QuoteMissing();
                })
                .onStatus(HttpStatusCode::isError, (request, response) -> {
                    throw new BusinessException(
                            "Quote read failed with HTTP " + response.getStatusCode().value(),
                            HttpStatus.BAD_GATEWAY,
                            "QUOTE_READ_FAILED");
                })
                .body(String.class);
    }

    private BigDecimal financeThreshold() {
        return Oq17PolicyThreshold.minimumNonNegative(
                policies.findByStatusAndDeletedFalse(PolicyStatus.ACTIVE));
    }

    AmendmentQuoteFacts toFacts(String body, BigDecimal financeThreshold) {
        JsonNode data;
        try {
            JsonNode root = json.readTree(body == null ? "" : body);
            data = root.path("data");
        } catch (Exception ex) {
            throw new BusinessException("Quote read returned a body that could not be read",
                    HttpStatus.BAD_GATEWAY, "QUOTE_READ_FAILED");
        }
        if (data.isMissingNode() || data.isNull() || !data.isObject()) {
            throw new BusinessException("Quote read returned no quote",
                    HttpStatus.BAD_GATEWAY, "QUOTE_READ_FAILED");
        }
        List<Oq17Derivation.Line> lines = new ArrayList<>();
        JsonNode lineNodes = data.path("lineItems");
        if (lineNodes.isArray()) {
            for (JsonNode line : lineNodes) {
                lines.add(new Oq17Derivation.Line(
                        decimal(line, "listPrice"),
                        decimal(line, "unitPrice"),
                        decimal(line, "discountRate"),
                        decimal(line, "discountAmount"),
                        text(line, "pricingExplanationCode")));
            }
        }
        Long version = data.path("version").isNumber() ? data.path("version").longValue() : null;
        Oq17Derivation.Snapshot snapshot = new Oq17Derivation.Snapshot(
                text(data, "tenantId"),
                text(data, "currency"),
                version,
                date(data, "startDate"),
                date(data, "subscriptionEffectiveDate"),
                instant(data, "createdAt"),
                decimal(data, "arrDelta"),
                lines);
        return new AmendmentQuoteFacts(
                snapshot.tenantId(),
                snapshot.currency(),
                version == null ? null : Long.toString(version),
                Oq17Derivation.overrideTriggered(snapshot),
                Oq17Derivation.backdatingTriggered(snapshot),
                snapshot.arrDelta(),
                financeThreshold);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return text == null || text.isBlank() ? null : text;
    }

    private static BigDecimal decimal(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || value.asText().isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.asText());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static LocalDate date(JsonNode node, String field) {
        String text = text(node, field);
        if (text == null) {
            return null;
        }
        try {
            return LocalDate.parse(text);
        } catch (Exception ex) {
            return null;
        }
    }

    private static Instant instant(JsonNode node, String field) {
        String text = text(node, field);
        if (text == null) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (Exception ex) {
            return null;
        }
    }

    private static final class QuoteMissing extends RuntimeException {
    }
}
