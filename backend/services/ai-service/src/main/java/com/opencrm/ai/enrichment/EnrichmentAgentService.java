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
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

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
        List<String> transientErrors = new ArrayList<>();

        for (FetchResult page : fetchedPages) {
            if (!budget.tryConsumeLlmCall()) {
                stoppedOnBudget = true;
                break;
            }
            String userPrompt = buildExtractionPrompt(subjectType, payload, page, task.getSellingProfileContext());
            String rawJson = llmAdapter.generate(EXTRACTION_INSTRUCTIONS, userPrompt);
            List<FactProposalBody> proposals = parseProposals(rawJson, page);
            for (FactProposalBody proposal : proposals) {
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
            recordAudit(sessionId, failedResult, transientFailures, terminalRejections);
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
        recordAudit(sessionId, result, transientFailures, terminalRejections);
        return result;
    }

    private List<FactProposalBody> parseProposals(String rawJson, FetchResult page) {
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
        List<FactProposalBody> results = new ArrayList<>();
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
            FactEvidenceBody evidence = new FactEvidenceBody(evidenceKind, verifiedUrl, observedAt, value);
            results.add(new FactProposalBody(fieldKey, value, EnrichmentModels.ENRICHMENT_METHOD, List.of(evidence)));
        }
        return results;
    }

    private String buildExtractionPrompt(SubjectType subjectType, EnrichmentPayload payload,
                                         FetchResult page, String sellingProfileContext) {
        StringBuilder sb = new StringBuilder();
        sb.append("Subject type: ").append(subjectType.name()).append('\n');
        if (payload.subjectName() != null && !payload.subjectName().isBlank()) {
            sb.append("Subject name: ").append(payload.subjectName()).append('\n');
        }
        if (payload.domain() != null && !payload.domain().isBlank()) {
            sb.append("Domain: ").append(payload.domain()).append('\n');
        }
        if (payload.email() != null && !payload.email().isBlank()) {
            sb.append("Email: ").append(payload.email()).append('\n');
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
        recordAudit(sessionId, result, 0, 0);
    }

    private void recordAudit(
            String sessionId,
            EnrichmentRunResult result,
            int transientFailures,
            int terminalRejections) {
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
            summary.put("transientFailures", transientFailures);
            summary.put("terminalRejections", terminalRejections);
            auditLogger.logInvocation(AGENT_ID, sessionId, summary);
            auditLogger.logResponse(AGENT_ID, sessionId,
                    result.stopReason().name() + ": " + result.detail()
                            + " (factsProposed=" + result.factsProposed()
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
}
