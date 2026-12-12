package com.opencrm.ai.enrichment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.ai.enrichment.EnrichmentModels.EnrichmentPayload;
import com.opencrm.ai.enrichment.EnrichmentModels.SubjectType;
import com.opencrm.ai.task.AgentTask;
import com.opencrm.ai.task.AgentTaskEnqueue;
import com.opencrm.ai.task.AgentTaskService;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Entry point that translates {@code ContactCreated} / {@code OrganizationCreated} domain events
 * and on-demand "Re-enrich" actions into durable PostgreSQL {@code agent_task} rows (ADR-029 D-06).
 *
 * <p>Relies on ADR-029 D-04's partial unique index on {@code (tenant_id, kind, subject_type, subject_id)}
 * so duplicate events or double-clicks enqueue idempotently.
 */
@Component
public class EnrichmentEventTrigger {

    private final AgentTaskService taskService;
    private final EnrichmentProperties properties;
    private final ObjectMapper objectMapper;

    public EnrichmentEventTrigger(AgentTaskService taskService,
                                  EnrichmentProperties properties,
                                  ObjectMapper objectMapper) {
        this.taskService = taskService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public Optional<AgentTask> onContactCreated(String tenantId, long contactId, EnrichmentPayload payload) {
        if (!properties.isEnabledForTenant(tenantId)) {
            return Optional.empty();
        }
        return Optional.of(enqueueTask(tenantId, SubjectType.CONTACT, contactId, "ContactCreated", payload, 5));
    }

    public Optional<AgentTask> onOrganizationCreated(String tenantId, long organizationId, EnrichmentPayload payload) {
        if (!properties.isEnabledForTenant(tenantId)) {
            return Optional.empty();
        }
        return Optional.of(enqueueTask(tenantId, SubjectType.ORGANIZATION, organizationId, "OrganizationCreated", payload, 5));
    }

    /**
     * Parses a serialized {@code ContactCreated} event payload and enqueues contact enrichment
     * when the tenant is enabled.
     */
    public Optional<AgentTask> handleContactCreatedEvent(String messageJson) {
        ParsedEvent event = parseEventJson(messageJson, "contactId");
        return onContactCreated(event.tenantId(), event.subjectId(), event.payload());
    }

    /**
     * Parses a serialized {@code OrganizationCreated} event payload and enqueues organization
     * enrichment when the tenant is enabled.
     */
    public Optional<AgentTask> handleOrganizationCreatedEvent(String messageJson) {
        ParsedEvent event = parseEventJson(messageJson, "organizationId");
        return onOrganizationCreated(event.tenantId(), event.subjectId(), event.payload());
    }

    /**
     * Enqueues an interactive on-demand "Re-enrich" task at elevated priority.
     */
    public AgentTask enqueueReEnrich(String tenantId, SubjectType subjectType, long subjectId, EnrichmentPayload payload) {
        String reason = payload != null && payload.reason() != null && !payload.reason().isBlank()
                ? payload.reason()
                : "Re-enrich requested";
        return enqueueTask(tenantId, subjectType, subjectId, reason, payload, 10);
    }

    private AgentTask enqueueTask(String tenantId, SubjectType subjectType, long subjectId,
                                  String reason, EnrichmentPayload payload, int priority) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId is required");
        }
        if (subjectId <= 0L) {
            throw new IllegalArgumentException("subjectId must be positive");
        }
        String kind = subjectType == SubjectType.CONTACT
                ? EnrichmentModels.CONTACT_TASK_KIND
                : EnrichmentModels.ORGANIZATION_TASK_KIND;
        String payloadJson = serializePayload(payload);
        AgentTaskEnqueue request = new AgentTaskEnqueue(
                tenantId.trim(),
                kind,
                subjectType.name(),
                String.valueOf(subjectId),
                reason,
                payloadJson,
                priority,
                properties.getMaxFetches(),
                null,
                null);
        return taskService.enqueue(request);
    }

    private String serializePayload(EnrichmentPayload payload) {
        if (payload == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Failed to serialize enrichment payload", ex);
        }
    }

    private ParsedEvent parseEventJson(String messageJson, String idField) {
        if (messageJson == null || messageJson.isBlank()) {
            throw new IllegalArgumentException("Event payload is required");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(messageJson);
        } catch (IOException ex) {
            throw new IllegalArgumentException("Invalid event JSON", ex);
        }
        String tenantId = text(root, "tenantId");
        if (tenantId == null) {
            throw new IllegalArgumentException("Event missing tenantId");
        }
        long subjectId = root.hasNonNull(idField) ? root.get(idField).asLong(-1L) : root.path("id").asLong(-1L);
        if (subjectId <= 0L) {
            throw new IllegalArgumentException("Event missing positive " + idField);
        }
        List<String> urls = new ArrayList<>();
        if (root.has("sourceUrls") && root.get("sourceUrls").isArray()) {
            for (JsonNode u : root.get("sourceUrls")) {
                if (u.isTextual() && !u.asText().isBlank()) {
                    urls.add(u.asText().trim());
                }
            }
        }
        String website = text(root, "website");
        if (website != null) {
            urls.add(website);
        }
        EnrichmentPayload payload = new EnrichmentPayload(
                text(root, "name"),
                text(root, "domain"),
                text(root, "email"),
                urls,
                null);
        return new ParsedEvent(tenantId, subjectId, payload);
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        String v = node.get(field).asText();
        return v == null || v.isBlank() ? null : v.trim();
    }

    private record ParsedEvent(String tenantId, long subjectId, EnrichmentPayload payload) {
    }
}
