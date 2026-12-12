package com.opencrm.ai.enrichment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.ai.audit.AgentAuditLogger;
import com.opencrm.ai.enrichment.EnrichmentFactLedgerClient.FactWriteOutcome;
import com.opencrm.ai.enrichment.EnrichmentModels.EnrichmentPayload;
import com.opencrm.ai.enrichment.EnrichmentModels.EnrichmentRunResult;
import com.opencrm.ai.enrichment.EnrichmentModels.FactEvidenceBody;
import com.opencrm.ai.enrichment.EnrichmentModels.FactProposalBody;
import com.opencrm.ai.enrichment.EnrichmentModels.StopReason;
import com.opencrm.ai.enrichment.EnrichmentModels.SubjectType;
import com.opencrm.ai.enrichment.EnrichmentSafeFetcher.FetchResult;
import com.opencrm.ai.llm.LlmAdapter;
import com.opencrm.ai.task.AgentTask;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Contact and organization enrichment agent running inside {@code ai-service} (DRG-513).
 *
 * <p>Fetches public HTTPS sources through {@link EnrichmentSafeFetcher}, enforces a per-task
 * {@link EnrichmentResearchBudget}, extracts structured candidate facts through {@link LlmAdapter},
 * and proposes facts strictly through crm-service's ADR-028 fact ledger via
 * {@link EnrichmentFactLedgerClient} (never mutating CRM record fields directly).
 */
@Slf4j
@Service
public class EnrichmentAgentService {

    static final String AGENT_ID = "crm-enrichment-agent";
    private static final Pattern EMAIL_PII_PATTERN = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE_PII_PATTERN = Pattern.compile("(?:\\+?\\d[\\d\\s().-]{7,}\\d)");
    private static final Set<String> TRACKING_QUERY_PARAMS = Set.of(
            "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
            "fbclid", "gclid", "mc_cid", "mc_eid", "ref");
    private static final String EXTRACTION_INSTRUCTIONS = """
            You are a CRM enrichment extractor. Given fetched public web text for a contact or organization,
            extract ONLY factual attributes directly supported by the text.
            Allowed fieldKey values: title, industry, company_size, website, linkedin_url, location, summary.
            Respond with ONLY a JSON array of objects:
            [{"fieldKey":"...","value":"...","evidenceKind":"CITED_WEB_ANSWER","sourceUrl":"..."}].
            Do not include scores, weights, or markdown fences. If nothing is supported, return [].
            """;

    private final EnrichmentProperties properties;
    private final EnrichmentSafeFetcher safeFetcher;
    private final LlmAdapter llmAdapter;
    private final EnrichmentFactLedgerClient factLedgerClient;
    private final ObjectMapper objectMapper;
    private final AgentAuditLogger auditLogger;
    private final Clock clock;

    @Autowired
    public EnrichmentAgentService(
            EnrichmentProperties properties,
            EnrichmentSafeFetcher safeFetcher,
            ObjectProvider<LlmAdapter> llmAdapterProvider,
            EnrichmentFactLedgerClient factLedgerClient,
            ObjectMapper objectMapper,
            ObjectProvider<AgentAuditLogger> auditLoggerProvider,
            ObjectProvider<Clock> clockProvider) {
        this(properties,
                safeFetcher,
                llmAdapterProvider.getIfAvailable(),
                factLedgerClient,
                objectMapper,
                auditLoggerProvider.getIfAvailable(),
                clockProvider.getIfAvailable(Clock::systemUTC));
    }

    EnrichmentAgentService(
            EnrichmentProperties properties,
            EnrichmentSafeFetcher safeFetcher,
            LlmAdapter llmAdapter,
            EnrichmentFactLedgerClient factLedgerClient,
            ObjectMapper objectMapper,
            AgentAuditLogger auditLogger,
            Clock clock) {
        this.properties = properties;
        this.safeFetcher = safeFetcher;
        this.llmAdapter = llmAdapter;
        this.factLedgerClient = factLedgerClient;
        this.objectMapper = objectMapper;
        this.auditLogger = auditLogger;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public EnrichmentRunResult enrich(AgentTask task) {
        if (task == null) {
            throw new IllegalArgumentException("task is required");
        }
        SubjectType subjectType = parseSubjectType(task.getSubjectType());
        long subjectId = parseSubjectId(task.getSubjectId());
        String tenantId = task.getTenantId();
        String sessionId = task.getId() != null ? task.getId().toString() : subjectType + ":" + subjectId;

        if (!properties.isEnabledForTenant(tenantId)) {
            EnrichmentRunResult disabled = new EnrichmentRunResult(
                    task.getId(), tenantId, subjectType, task.getSubjectId(),
                    StopReason.DISABLED, "Enrichment disabled for tenant",
                    0, 0, 0, 0, List.of(), clock.instant());
            recordAudit(sessionId, disabled);
            return disabled;
        }

        EnrichmentPayload payload = parsePayload(task.getPayload());
        List<String> candidateUrls = resolveCandidateUrls(payload);
        if (candidateUrls.isEmpty()) {
            EnrichmentRunResult noSources = new EnrichmentRunResult(
                    task.getId(), tenantId, subjectType, task.getSubjectId(),
                    StopReason.NO_SOURCES, "No candidate public URLs supplied for enrichment",
                    0, 0, 0, 0, List.of(), clock.instant());
            recordAudit(sessionId, noSources);
            return noSources;
        }

        EnrichmentResearchBudget budget = EnrichmentResearchBudget.from(properties, task.getBudget());
        List<FetchResult> fetchedPages = new ArrayList<>();
        List<String> fetchErrors = new ArrayList<>();
        boolean stoppedOnBudget = false;

        for (String url : candidateUrls) {
            if (!budget.tryConsumeFetch()) {
                stoppedOnBudget = true;
                break;
            }
            try {
                FetchResult fetched = safeFetcher.fetch(url);
                int admitted = budget.consumeChars(fetched.plainText().length());
                if (admitted <= 0 && !fetched.plainText().isEmpty()) {
                    stoppedOnBudget = true;
                    break;
                }
                String boundedText = admitted < fetched.plainText().length()
                        ? fetched.plainText().substring(0, admitted)
                        : fetched.plainText();
                fetchedPages.add(new FetchResult(fetched.finalUrl(), boundedText, fetched.redirectsFollowed(), fetched.fetchedAt()));
                if (budget.isExhausted()) {
                    stoppedOnBudget = true;
                    break;
                }
            } catch (IllegalArgumentException ex) {
                fetchErrors.add(url + ": " + ex.getMessage());
            }
        }

        if (fetchedPages.isEmpty()) {
            StopReason reason = stoppedOnBudget ? StopReason.BUDGET_EXHAUSTED : StopReason.NO_SOURCES;
            String detail = stoppedOnBudget
                    ? budget.exhaustedReason()
                    : "All candidate sources were rejected or unavailable: " + String.join("; ", fetchErrors);
            EnrichmentRunResult result = new EnrichmentRunResult(
                    task.getId(), tenantId, subjectType, task.getSubjectId(),
                    reason, detail,
                    budget.fetchesUsed(), budget.llmCallsUsed(), budget.charsConsumed(),
                    0, List.of(), clock.instant());
            recordAudit(sessionId, result);
            return result;
        }

        if (llmAdapter == null) {
            throw new IllegalStateException("LlmAdapter bean is not available for enrichment extraction");
        }

        List<String> proposedFields = new ArrayList<>();
        int factsProposed = 0;
        int terminalRejections = 0;
        int transientFailures = 0;
        int deduplicatedObservations = 0;
        List<String> transientErrors = new ArrayList<>();
        Set<String> seenRunClaimKeys = new LinkedHashSet<>();
        Set<String> seenObservationKeys = new LinkedHashSet<>();
        Map<String, Double> auditOnlyModelConfidence = new LinkedHashMap<>();

        for (FetchResult page : fetchedPages) {
            if (!budget.tryConsumeLlmCall()) {
                stoppedOnBudget = true;
                break;
            }
            String userPrompt = buildExtractionPrompt(subjectType, subjectId, payload, page, task.getSellingProfileContext());
            String rawJson = llmAdapter.generate(EXTRACTION_INSTRUCTIONS, userPrompt);
            List<ParsedCandidate> candidates = parseCandidates(rawJson, subjectType, subjectId, page);
            for (ParsedCandidate candidate : candidates) {
                FactProposalBody proposal = candidate.proposal();
                if (candidate.auditModelConfidence() != null) {
                    auditOnlyModelConfidence.putIfAbsent(proposal.fieldKey(), candidate.auditModelConfidence());
                }
                // DRG-513 A4: deduplicate repeated web observations within a single run so repeated fetches /
                // syndications are never auto-asserted as independent corroboration.
                boolean newClaim = seenRunClaimKeys.add(candidate.runClaimKey());
                boolean newObservation = seenObservationKeys.add(candidate.primaryObservationKey());
                if (!newClaim || !newObservation) {
                    deduplicatedObservations++;
                    continue;
                }
                FactWriteOutcome outcome = factLedgerClient.proposeFact(subjectType, subjectId, proposal);
                if (outcome.accepted()) {
                    factsProposed++;
                    proposedFields.add(proposal.fieldKey());
                } else if (outcome.retryable()) {
                    transientFailures++;
                    transientErrors.add(proposal.fieldKey() + ": " + outcome.error());
                } else {
                    terminalRejections++;
                }
            }
        }

        if (transientFailures > 0) {
            String detail = "Transient fact-ledger write failures (" + transientFailures + "): "
                    + String.join("; ", transientErrors);
            EnrichmentRunResult failedResult = new EnrichmentRunResult(
                    task.getId(), tenantId, subjectType, task.getSubjectId(),
                    stoppedOnBudget ? StopReason.BUDGET_EXHAUSTED : StopReason.COMPLETED, detail,
                    budget.fetchesUsed(), budget.llmCallsUsed(), budget.charsConsumed(),
                    factsProposed, proposedFields, clock.instant());
            recordAudit(sessionId, failedResult, transientFailures, terminalRejections,
                    deduplicatedObservations, auditOnlyModelConfidence);
            throw new RetryableFactWriteException(detail, transientFailures, terminalRejections, factsProposed);
        }

        StopReason finalReason = stoppedOnBudget ? StopReason.BUDGET_EXHAUSTED : StopReason.COMPLETED;
        String detail = stoppedOnBudget
                ? budget.exhaustedReason()
                : "Completed enrichment across " + fetchedPages.size() + " source(s)";
        EnrichmentRunResult result = new EnrichmentRunResult(
                task.getId(), tenantId, subjectType, task.getSubjectId(),
                finalReason, detail,
                budget.fetchesUsed(), budget.llmCallsUsed(), budget.charsConsumed(),
                factsProposed, proposedFields, clock.instant());
        recordAudit(sessionId, result, transientFailures, terminalRejections,
                deduplicatedObservations, auditOnlyModelConfidence);
        return result;
    }

    /**
     * Computes a deterministic canonical {@code primaryObservationKey} ({@code <= 256} chars) for a web observation
     * so repeated fetches or URL tracking-parameter/fragment variants deduplicate consistently both within a single
     * run and across runs in crm-service's {@code FactScoreCalculator.scoreDeduplicated(...)}.
     */
    public static String computePrimaryObservationKey(
            SubjectType subjectType,
            long subjectId,
            String fieldKey,
            String value,
            String sourceUrl) {
        String normalizedField = normalizeToken(fieldKey);
        String normalizedValue = normalizeToken(value);
        String canonicalSource = canonicalizeSourceUrl(sourceUrl);
        String material = "web-obs:v1|" + subjectType.name() + "|" + subjectId + "|"
                + normalizedField + "|" + normalizedValue + "|" + canonicalSource;
        return "obs:" + sha256Hex(material).substring(0, 32);
    }

    private List<ParsedCandidate> parseCandidates(
            String rawJson, SubjectType subjectType, long subjectId, FetchResult page) {
        if (rawJson == null || rawJson.isBlank()) {
            return List.of();
        }
        String trimmed = stripCodeFences(rawJson.trim());
        JsonNode root;
        try {
            root = objectMapper.readTree(trimmed);
        } catch (IOException ex) {
            log.warn("Enrichment LLM output was not valid JSON: {}", ex.getMessage());
            return List.of();
        }
        if (!root.isArray()) {
            return List.of();
        }
        List<ParsedCandidate> results = new ArrayList<>();
        for (JsonNode item : root) {
            String fieldKey = text(item, "fieldKey");
            String value = text(item, "value");
            if (fieldKey == null || value == null || !EnrichmentModels.ALLOWED_FIELDS.contains(fieldKey)) {
                continue;
            }
            // Derive provenance strictly from the acquisition channel (EnrichmentSafeFetcher public web fetch),
            // never trusting LLM-supplied evidenceKind or spoofed sourceUrl (PR #1385 Codex #1).
            String evidenceKind = EnrichmentModels.WEB_EVIDENCE_KIND;
            String verifiedUrl = page != null && page.finalUrl() != null && !page.finalUrl().isBlank()
                    ? page.finalUrl()
                    : text(item, "sourceUrl");
            Instant observedAt = page != null && page.fetchedAt() != null ? page.fetchedAt() : clock.instant();
            String primaryObservationKey = computePrimaryObservationKey(
                    subjectType, subjectId, fieldKey, value, verifiedUrl);
            String runClaimKey = normalizeToken(fieldKey) + "|" + normalizeToken(value);
            // Any model extraction confidence stays strictly audit-only inside ai-service and is NEVER sent to CRM.
            Double auditModelConfidence = optionalConfidence(item);
            FactEvidenceBody evidence = new FactEvidenceBody(
                    evidenceKind, verifiedUrl, observedAt, value, primaryObservationKey);
            FactProposalBody proposal = new FactProposalBody(
                    fieldKey, value, EnrichmentModels.ENRICHMENT_METHOD, List.of(evidence));
            results.add(new ParsedCandidate(proposal, runClaimKey, primaryObservationKey, auditModelConfidence));
        }
        return results;
    }

    private String buildExtractionPrompt(
            SubjectType subjectType,
            long subjectId,
            EnrichmentPayload payload,
            FetchResult page,
            String sellingProfileContext) {
        StringBuilder sb = new StringBuilder();
        sb.append("Subject type: ").append(subjectType.name()).append('\n');
        sb.append("Subject ref: ").append(subjectType.name()).append(':').append(subjectId).append('\n');
        if (payload.subjectName() != null && !payload.subjectName().isBlank()) {
            sb.append("Subject name: ").append(redactDirectPii(payload.subjectName())).append('\n');
        }
        if (payload.domain() != null && !payload.domain().isBlank()) {
            sb.append("Domain: ").append(payload.domain().trim()).append('\n');
        }
        if (payload.email() != null && !payload.email().isBlank()) {
            // Never expose raw contact email PII in outbound model prompts; pass opaque reference only.
            sb.append("Email ref: email-").append(sha256Hex(payload.email().trim().toLowerCase(Locale.ROOT)).substring(0, 12)).append('\n');
        }
        sb.append("Source URL: ").append(page.finalUrl()).append('\n');
        if (sellingProfileContext != null && !sellingProfileContext.isBlank()) {
            sb.append("Tenant selling profile:\n").append(sellingProfileContext).append('\n');
        }
        sb.append("Page text:\n").append(page.plainText());
        return sb.toString();
    }

    private EnrichmentPayload parsePayload(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return new EnrichmentPayload(null, null, null, List.of(), null);
        }
        try {
            return objectMapper.readValue(payloadJson, EnrichmentPayload.class);
        } catch (IOException ex) {
            throw new IllegalArgumentException("Invalid enrichment task payload JSON", ex);
        }
    }

    private static List<String> resolveCandidateUrls(EnrichmentPayload payload) {
        Set<String> urls = new LinkedHashSet<>();
        for (String url : payload.sourceUrls()) {
            if (url != null && !url.isBlank()) {
                urls.add(url.trim());
            }
        }
        if (payload.domain() != null && !payload.domain().isBlank()) {
            String cleanDomain = payload.domain().trim();
            if (!cleanDomain.startsWith("http://") && !cleanDomain.startsWith("https://")) {
                urls.add("https://" + cleanDomain);
            } else {
                urls.add(cleanDomain);
            }
        }
        return List.copyOf(urls);
    }

    private void recordAudit(String sessionId, EnrichmentRunResult result) {
        recordAudit(sessionId, result, 0, 0, 0, Map.of());
    }

    private void recordAudit(
            String sessionId,
            EnrichmentRunResult result,
            int transientFailures,
            int terminalRejections,
            int deduplicatedObservations,
            Map<String, Double> auditOnlyModelConfidence) {
        if (auditLogger == null) {
            return;
        }
        try {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("tenantId", result.tenantId());
            summary.put("subjectType", result.subjectType().name());
            summary.put("subjectId", result.subjectId());
            summary.put("stopReason", result.stopReason().name());
            summary.put("detail", result.detail());
            summary.put("fetchesUsed", result.fetchesUsed());
            summary.put("llmCallsUsed", result.llmCallsUsed());
            summary.put("charsConsumed", result.charsConsumed());
            summary.put("factsProposed", result.factsProposed());
            summary.put("deduplicatedObservations", deduplicatedObservations);
            summary.put("transientFailures", transientFailures);
            summary.put("terminalRejections", terminalRejections);
            if (auditOnlyModelConfidence != null && !auditOnlyModelConfidence.isEmpty()) {
                summary.put("auditOnlyModelConfidence", Map.copyOf(auditOnlyModelConfidence));
            }
            auditLogger.logInvocation(AGENT_ID, sessionId, summary);
            auditLogger.logResponse(AGENT_ID, sessionId,
                    result.stopReason().name() + ": " + result.detail()
                            + " (factsProposed=" + result.factsProposed()
                            + ", deduplicatedObservations=" + deduplicatedObservations
                            + ", transientFailures=" + transientFailures
                            + ", terminalRejections=" + terminalRejections + ")");
        } catch (RuntimeException ex) {
            log.warn("Failed to write enrichment audit log for session {}: {}", sessionId, ex.getMessage());
        }
    }

    private static SubjectType parseSubjectType(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("subjectType is required");
        }
        return SubjectType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }

    private static long parseSubjectId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("subjectId is required");
        }
        long id = Long.parseLong(raw.trim());
        if (id <= 0L) {
            throw new IllegalArgumentException("subjectId must be positive");
        }
        return id;
    }

    private static String stripCodeFences(String raw) {
        if (raw.startsWith("```")) {
            int firstNewline = raw.indexOf('\n');
            int lastFence = raw.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                return raw.substring(firstNewline + 1, lastFence).trim();
            }
        }
        return raw;
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        String value = node.get(field).asText();
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static Double optionalConfidence(JsonNode node) {
        for (String key : List.of("modelConfidence", "confidence")) {
            if (node != null && node.hasNonNull(key) && node.get(key).isNumber()) {
                double val = node.get(key).asDouble();
                if (val >= 0.0 && val <= 1.0) {
                    return val;
                }
            }
        }
        return null;
    }

    private static String normalizeToken(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static String canonicalizeSourceUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme() == null ? "https" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            String portPart = (port > 0 && !((scheme.equals("https") && port == 443) || (scheme.equals("http") && port == 80)))
                    ? ":" + port : "";
            String path = uri.getPath() == null ? "" : uri.getPath().replaceAll("/+$", "");
            String query = canonicalizeQuery(uri.getRawQuery());
            return scheme + "://" + host + portPart + path + (query.isEmpty() ? "" : "?" + query);
        } catch (IllegalArgumentException ex) {
            return rawUrl.trim().toLowerCase(Locale.ROOT);
        }
    }

    private static String canonicalizeQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return "";
        }
        return Arrays.stream(rawQuery.split("&"))
                .filter(p -> !p.isBlank())
                .filter(p -> {
                    int eq = p.indexOf('=');
                    String name = (eq >= 0 ? p.substring(0, eq) : p).toLowerCase(Locale.ROOT);
                    return !TRACKING_QUERY_PARAMS.contains(name);
                })
                .sorted()
                .collect(Collectors.joining("&"));
    }

    private static String redactDirectPii(String value) {
        String redacted = EMAIL_PII_PATTERN.matcher(value).replaceAll("[redacted-email]");
        return PHONE_PII_PATTERN.matcher(redacted).replaceAll("[redacted-phone]");
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private record ParsedCandidate(
            FactProposalBody proposal,
            String runClaimKey,
            String primaryObservationKey,
            Double auditModelConfidence) {
    }
}
