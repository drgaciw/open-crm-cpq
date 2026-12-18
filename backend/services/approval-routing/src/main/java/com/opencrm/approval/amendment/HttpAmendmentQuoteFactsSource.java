package com.opencrm.approval.amendment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.approval.domain.PolicyStatus;
import com.opencrm.approval.repository.CommercialPolicyRepository;
import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Reads the existing quote GET and, for an amendment, the existing subscription ramp-schedule GET.
 * Both calls relay the inbound token. There is no new gateway route.
 *
 * <p>The ARR delta is {@code quote.arr - schedule.activeArr} when
 * {@code schedule.commercialRevision} equals the quote's {@code observedRevision}.
 * A missing or unreadable baseline does not skip the check.</p>
 */
final class HttpAmendmentQuoteFactsSource implements AmendmentQuoteFactsSource {

    private final RestClient quotes;
    private final RestClient schedules;
    private final CommercialPolicyRepository policies;
    private final ObjectMapper json;

    HttpAmendmentQuoteFactsSource(
            RestClient quotes,
            RestClient schedules,
            CommercialPolicyRepository policies,
            ObjectMapper json) {
        this.quotes = quotes;
        this.schedules = schedules;
        this.policies = policies;
        this.json = json;
    }

    @Override
    public Optional<AmendmentQuoteFacts> find(String quoteId) {
        if (quoteId == null || quoteId.isBlank()) {
            return Optional.empty();
        }
        String body;
        try {
            body = readQuote(quoteId.trim());
        } catch (QuoteMissing missing) {
            return Optional.empty();
        } catch (RestClientException ex) {
            throw quoteReadFailed();
        }
        Oq17Derivation.Snapshot quote = parseQuote(body);
        if (quote == null) {
            throw quoteReadFailed();
        }
        Oq17Derivation.Baseline baseline = Oq17Derivation.Baseline.notApplicable();
        if (Oq17Derivation.amendment(quote)) {
            requireComplete(quote);
            baseline = readBaseline(quote);
        }
        return Optional.of(toFacts(quote, financeThreshold(), baseline));
    }

    AmendmentQuoteFacts toFacts(String body, BigDecimal financeThreshold, Oq17Derivation.Baseline baseline) {
        Oq17Derivation.Snapshot quote = parseQuote(body);
        if (quote == null) {
            throw quoteReadFailed();
        }
        if (Oq17Derivation.amendment(quote)) {
            requireComplete(quote);
        }
        return toFacts(quote, financeThreshold, baseline == null ? Oq17Derivation.Baseline.notApplicable() : baseline);
    }

    private AmendmentQuoteFacts toFacts(
            Oq17Derivation.Snapshot quote,
            BigDecimal financeThreshold,
            Oq17Derivation.Baseline baseline) {
        Oq17Derivation.ArrResult arr = Oq17Derivation.arrDelta(quote, baseline);
        return new AmendmentQuoteFacts(
                quote.tenantId(),
                quote.currency(),
                quote.version() == null ? null : Long.toString(quote.version()),
                Oq17Derivation.overrideTriggered(quote),
                Oq17Derivation.backdatingTriggered(quote),
                arr.delta(),
                arr.unknown(),
                financeThreshold,
                quote.accountId());
    }

    private void requireComplete(Oq17Derivation.Snapshot quote) {
        if (!Oq17Derivation.linesPresent(quote) || !Oq17Derivation.datesPresent(quote)) {
            throw new BusinessException(
                    "Amendment quote is missing lines or dates, so OQ17 cannot be evaluated",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    AmendmentApprovalService.AMENDMENT_FACTS_INCOMPLETE);
        }
    }

    private Oq17Derivation.Baseline readBaseline(Oq17Derivation.Snapshot quote) {
        String number = quote.targetSubscriptionNumber();
        if (number == null || number.isBlank() || quote.observedRevision() == null || quote.quoteArr() == null) {
            return Oq17Derivation.Baseline.unknown();
        }
        String body;
        try {
            body = schedules.get()
                    .uri("/api/v1/subscriptions/by-number/{number}/ramp-schedule", number.trim())
                    .retrieve()
                    .onStatus(status -> status.value() == HttpStatus.NOT_FOUND.value(), (_, _) -> {
                        throw new ScheduleMissing();
                    })
                    .onStatus(httpStatusCode -> httpStatusCode.isError(), (_, _) -> {
                        throw quoteReadFailed();
                    })
                    .body(String.class);
        } catch (ScheduleMissing missing) {
            return Oq17Derivation.Baseline.unknown();
        } catch (BusinessException failed) {
            throw failed;
        } catch (RestClientException ex) {
            throw quoteReadFailed();
        }
        return parseBaseline(body);
    }

    private Oq17Derivation.Baseline parseBaseline(String body) {
        try {
            JsonNode data = json.readTree(body == null ? "" : body).path("data");
            if (data.isMissingNode() || data.isNull() || !data.isObject()) {
                return Oq17Derivation.Baseline.unknown();
            }
            Long revision = data.path("commercialRevision").isNumber()
                    ? data.path("commercialRevision").longValue()
                    : null;
            return new Oq17Derivation.Baseline(decimal(data, "activeArr"), revision, false, false);
        } catch (Exception ex) {
            throw quoteReadFailed();
        }
    }

    private String readQuote(String quoteId) {
        boolean numeric = quoteId.chars().allMatch(Character::isDigit);
        return quotes.get()
                .uri(numeric ? "/api/v1/quotes/{id}" : "/api/v1/quotes/number/{quoteNumber}", quoteId)
                .retrieve()
                .onStatus(status -> status.value() == HttpStatus.NOT_FOUND.value(), (_, _) -> {
                    throw new QuoteMissing();
                })
                .onStatus(httpStatusCode -> httpStatusCode.isError(), (_, _) -> {
                    throw quoteReadFailed();
                })
                .body(String.class);
    }

    private Oq17Derivation.Snapshot parseQuote(String body) {
        try {
            JsonNode data = json.readTree(body == null ? "" : body).path("data");
            if (data.isMissingNode() || data.isNull() || !data.isObject()) {
                return null;
            }
            List<Oq17Derivation.Line> lines = null;
            if (data.has("lineItems") && data.get("lineItems").isArray()) {
                lines = new ArrayList<>();
                for (JsonNode line : data.get("lineItems")) {
                    lines.add(new Oq17Derivation.Line(
                            decimal(line, "listPrice"),
                            decimal(line, "unitPrice"),
                            decimal(line, "discountRate"),
                            decimal(line, "discountAmount"),
                            text(line, "pricingExplanationCode")));
                }
            }
            Long version = data.path("version").isNumber() ? data.path("version").longValue() : null;
            Long observed = data.path("observedRevision").isNumber() ? data.path("observedRevision").longValue() : null;
            String accountId = firstNonBlank(text(data, "customerExternalId"), text(data, "accountId"));
            return new Oq17Derivation.Snapshot(
                    text(data, "tenantId"),
                    accountId,
                    text(data, "currency"),
                    version,
                    text(data, "dealType"),
                    text(data, "targetSubscriptionNumber"),
                    observed,
                    decimal(data, "arr"),
                    date(data, "startDate"),
                    date(data, "subscriptionEffectiveDate"),
                    instant(data, "createdAt"),
                    lines);
        } catch (BusinessException failed) {
            throw failed;
        } catch (Exception ex) {
            throw quoteReadFailed();
        }
    }

    private BigDecimal financeThreshold() {
        return Oq17PolicyThreshold.minimumNonNegative(
                policies.findByStatusAndDeletedFalse(PolicyStatus.ACTIVE));
    }

    private static BusinessException quoteReadFailed() {
        return new BusinessException("Quote read is unavailable", HttpStatus.BAD_GATEWAY, "QUOTE_READ_FAILED");
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return text == null || text.isBlank() ? null : text;
    }

    private static String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary.strip();
        }
        if (fallback != null && !fallback.isBlank()) {
            return fallback.strip();
        }
        return null;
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
        @java.io.Serial
        private static final long serialVersionUID = 1394055562229469183L;
    }

    private static final class ScheduleMissing extends RuntimeException {
        @java.io.Serial
        private static final long serialVersionUID = 6124436092170726170L;
    }
}
